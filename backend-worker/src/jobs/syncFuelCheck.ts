import { Env } from "../types";

interface CachedToken {
  accessToken: string;
  expiresAtMs: number;
}

let tokenCache: CachedToken | null = null;

interface FuelCheckStationRaw {
  code: string | number;
  name?: string;
  brand?: string;
  address?: string;
  state?: string;
  location?: { latitude?: number; longitude?: number };
}

interface FuelCheckPriceRaw {
  stationcode: string | number;
  fueltype: string;
  price: number;
  lastupdated?: string;
}

interface FuelCheckPayload {
  stations?: { items?: FuelCheckStationRaw[] } | FuelCheckStationRaw[];
  prices?: { items?: FuelCheckPriceRaw[] } | FuelCheckPriceRaw[];
}

const MAX_FUEL_PRICE_AGE_MS = 14 * 24 * 60 * 60 * 1000; // 剔除超过 14 天未更新的停售/歇业僵尸低价

export function isPlausibleLiquidFuelPriceCents(
  fuelType: string,
  priceCents: number
): boolean {
  if (fuelType === "EV") return false;
  if (!Number.isFinite(priceCents)) return false;
  if (fuelType === "LPG") return priceCents >= 55 && priceCents <= 250;
  return priceCents >= 110 && priceCents <= 350;
}

/**
 * 定时任务（每 30 分钟，约 1,440 次/月，严格控制在 API.NSW 2,500 次/月免费配额内）：
 * 始终拉取权威全量快照 `/FuelPriceCheck/v2/fuel/prices`（彻底避免 `/prices/new` 有状态队列因偶发异常永久丢包），
 * 在 Worker 内存中与 D1 现有记录做差异比对（仅写入变动行），同时自动清理超过 14 天的歇业僵尸低价与录入异常值。
 */
export async function syncFuelCheckJob(env: Env): Promise<void> {
  const clientId = (env.FUELCHECK_CLIENT_ID || "").trim();
  const clientSecret = (env.FUELCHECK_CLIENT_SECRET || "").trim();
  if (!clientId || !clientSecret) {
    console.warn(
      "[syncFuelCheck] Missing FUELCHECK_CLIENT_ID / FUELCHECK_CLIENT_SECRET, skipping sync."
    );
    return;
  }

  const token = await getFuelCheckAccessToken(clientId, clientSecret);
  const endpoint = "https://api.onegov.nsw.gov.au/FuelPriceCheck/v2/fuel/prices";

  const nowUtcFormatted = formatOneGovTimestamp(new Date());
  const res = await fetch(endpoint, {
    method: "GET",
    headers: {
      Authorization: `Bearer ${token}`,
      apikey: clientId,
      transactionid: crypto.randomUUID(),
      requesttimestamp: nowUtcFormatted,
      "Content-Type": "application/json; charset=utf-8",
    },
  });

  if (!res.ok) {
    throw new Error(
      `[syncFuelCheck] FuelPriceCheck v2 returned HTTP ${res.status}`
    );
  }

  const payload = (await res.json()) as FuelCheckPayload;
  const rawStations = extractArray(payload.stations);
  const rawPrices = extractArray(payload.prices);
  const nowMs = Date.now();
  const freshCutoffMs = nowMs - MAX_FUEL_PRICE_AGE_MS;

  // 0. 读取已知油站集合，仅对新增油站（或每 7 天一次站点元数据刷新）执行 INSERT，节省 99% 油站表写入
  const [existingStationRows, lastStationRefreshRow] = await Promise.all([
    env.DB.prepare(`SELECT station_code FROM fuel_stations`)
      .all<{ station_code: string }>()
      .catch(() => null),
    env.DB.prepare(`SELECT meta_value FROM sync_metadata WHERE meta_key = ?`)
      .bind("fuelcheck_last_station_meta_sync")
      .first<{ meta_value: string }>()
      .catch(() => null),
  ]);

  const knownCodes = new Set<string>(
    (existingStationRows?.results ?? []).map((r) => r.station_code)
  );
  const lastMetaMs = Number(lastStationRefreshRow?.meta_value ?? "0") || 0;
  const forceStationMetaRefresh =
    knownCodes.size < 500 || nowMs - lastMetaMs > 7 * 24 * 60 * 60 * 1000;

  // 1. 按主键 station_code 去重油站，构建多值参数化批量 INSERT
  const stationMap = new Map<
    string,
    {
      code: string;
      state: string;
      brand: string;
      name: string;
      address: string | null;
      lat: number;
      lng: number;
    }
  >();

  for (const st of rawStations) {
    const lat = st.location?.latitude;
    const lng = st.location?.longitude;
    if (
      typeof lat !== "number" ||
      typeof lng !== "number" ||
      st.code === undefined ||
      st.code === null
    ) {
      continue;
    }
    const code = String(st.code).trim();
    if (!code) continue;
    if (!forceStationMetaRefresh && knownCodes.has(code)) {
      continue;
    }
    stationMap.set(code, {
      code,
      state: st.state || "NSW",
      brand: st.brand || "Independent",
      name: st.name || `Station ${code}`,
      address: st.address || null,
      lat,
      lng,
    });
    knownCodes.add(code);
  }

  const uniqueStations = Array.from(stationMap.values());
  const stationStatements: D1PreparedStatement[] = [];
  const STATION_ROWS_PER_STMT = 10; // 10 * 8 = 80 bindings
  for (let i = 0; i < uniqueStations.length; i += STATION_ROWS_PER_STMT) {
    const group = uniqueStations.slice(i, i + STATION_ROWS_PER_STMT);
    const placeholders = group.map(() => "(?, ?, ?, ?, ?, ?, ?, ?)").join(", ");
    const binds: Array<string | number | null> = [];
    for (const s of group) {
      binds.push(s.code, s.state, s.brand, s.name, s.address, s.lat, s.lng, nowMs);
    }
    stationStatements.push(
      env.DB.prepare(
        `INSERT INTO fuel_stations (station_code, state, brand, name, address, lat, lng, updated_at)
         VALUES ${placeholders}
         ON CONFLICT(station_code) DO UPDATE SET
           state = excluded.state,
           brand = excluded.brand,
           name = excluded.name,
           address = excluded.address,
           lat = excluded.lat,
           lng = excluded.lng,
           updated_at = excluded.updated_at`
      ).bind(...binds)
    );
  }
  if (stationStatements.length > 0) {
    await executeInChunks(env.DB, stationStatements, 40);
  }
  if (forceStationMetaRefresh && uniqueStations.length > 0) {
    await env.DB.prepare(
      `INSERT OR REPLACE INTO sync_metadata (meta_key, meta_value, updated_at) VALUES (?, ?, ?)`
    )
      .bind("fuelcheck_last_station_meta_sync", String(nowMs), nowMs)
      .run();
  }

  // 2. 读取 D1 现有 NSW 油价并执行差异比对 + 14 天保鲜与异常值过滤
  const existingPrices = await env.DB.prepare(
    `SELECT station_code, fuel_type, price_cents, last_updated
     FROM fuel_prices
     WHERE station_code NOT LIKE 'SA_%' AND station_code NOT LIKE 'QLD_%'`
  )
    .all<{
      station_code: string;
      fuel_type: string;
      price_cents: number;
      last_updated: number;
    }>()
    .catch(() => null);

  const existingPriceMap = new Map<string, { price: number; ts: number }>();
  for (const ep of existingPrices?.results ?? []) {
    existingPriceMap.set(`${ep.station_code}__${ep.fuel_type}`, {
      price: ep.price_cents,
      ts: ep.last_updated,
    });
  }

  const priceMap = new Map<
    string,
    { code: string; fuelType: string; price: number; updatedTs: number }
  >();
  let filteredStaleOrOutlier = 0;

  for (const pr of rawPrices) {
    if (
      pr.stationcode === undefined ||
      pr.stationcode === null ||
      !pr.fueltype ||
      typeof pr.price !== "number"
    ) {
      continue;
    }
    const code = String(pr.stationcode).trim();
    if (!knownCodes.has(code)) continue;
    const fuelType = pr.fueltype.trim().toUpperCase();
    if (!isPlausibleLiquidFuelPriceCents(fuelType, pr.price)) {
      filteredStaleOrOutlier++;
      continue;
    }
    const updatedTs = parseAustralianDateTime(pr.lastupdated, nowMs);
    if (updatedTs < freshCutoffMs) {
      filteredStaleOrOutlier++;
      continue;
    }

    const key = `${code}__${fuelType}`;
    const prev = existingPriceMap.get(key);
    if (
      prev !== undefined &&
      Math.abs(prev.price - pr.price) < 0.05 &&
      Math.abs(prev.ts - updatedTs) < 60_000
    ) {
      continue;
    }
    priceMap.set(key, {
      code,
      fuelType,
      price: pr.price,
      updatedTs,
    });
  }

  const uniquePrices = Array.from(priceMap.values());
  const priceStatements: D1PreparedStatement[] = [];
  const PRICE_ROWS_PER_STMT = 20; // 20 * 4 = 80 bindings
  for (let i = 0; i < uniquePrices.length; i += PRICE_ROWS_PER_STMT) {
    const group = uniquePrices.slice(i, i + PRICE_ROWS_PER_STMT);
    const placeholders = group.map(() => "(?, ?, ?, ?)").join(", ");
    const binds: Array<string | number> = [];
    for (const p of group) {
      binds.push(p.code, p.fuelType, p.price, p.updatedTs);
    }
    priceStatements.push(
      env.DB.prepare(
        `INSERT INTO fuel_prices (station_code, fuel_type, price_cents, last_updated)
         VALUES ${placeholders}
         ON CONFLICT(station_code, fuel_type) DO UPDATE SET
           price_cents = excluded.price_cents,
           last_updated = excluded.last_updated`
      ).bind(...binds)
    );
  }
  if (priceStatements.length > 0) {
    await executeInChunks(env.DB, priceStatements, 40);
  }

  // 3. 清理历史遗留的超过 14 天的歇业僵尸低价、EV 混杂项与异常录入值
  await env.DB.prepare(
    `DELETE FROM fuel_prices
     WHERE station_code NOT LIKE '%SEED%'
       AND station_code NOT LIKE 'SA_%'
       AND station_code NOT LIKE 'QLD_%'
       AND (last_updated < ? OR fuel_type = 'EV' OR price_cents < 55 OR price_cents > 350)`
  )
    .bind(freshCutoffMs)
    .run()
    .catch((err) => console.warn("[syncFuelCheck] Stale cleanup warning:", err));

  console.log(
    `[syncFuelCheck] NSW snapshot processed: stationDelta=${uniqueStations.length}, priceDelta=${uniquePrices.length}, filteredStaleOrOutlier=${filteredStaleOrOutlier}.`
  );
}

/**
 * 解析澳洲 FuelCheck 日期格式 `"DD/MM/YYYY HH:mm:ss"`（避免 JS Date.parse 将日月颠倒或返回 NaN）。
 */
export function parseAustralianDateTime(
  raw?: string | null,
  fallbackMs: number = Date.now()
): number {
  if (!raw || typeof raw !== "string") return fallbackMs;
  const trimmed = raw.trim();
  const auMatch = trimmed.match(
    /^(\d{1,2})\/(\d{1,2})\/(\d{4})(?:\s+(\d{1,2}):(\d{2})(?::(\d{2}))?(?:\s*(AM|PM))?)?$/i
  );
  if (auMatch) {
    const day = Number(auMatch[1]);
    const month = Number(auMatch[2]);
    const year = Number(auMatch[3]);
    let hour = Number(auMatch[4] ?? "0");
    const minute = Number(auMatch[5] ?? "0");
    const second = Number(auMatch[6] ?? "0");
    const meridiem = auMatch[7]?.toUpperCase();

    if (meridiem === "PM" && hour < 12) hour += 12;
    if (meridiem === "AM" && hour === 12) hour = 0;

    if (month >= 1 && month <= 12 && day >= 1 && day <= 31) {
      return Date.UTC(year, month - 1, day, hour, minute, second);
    }
  }

  const isoParsed = Date.parse(trimmed);
  return Number.isNaN(isoParsed) ? fallbackMs : isoParsed;
}

async function getFuelCheckAccessToken(
  clientId: string,
  clientSecret: string
): Promise<string> {
  const nowMs = Date.now();
  if (tokenCache && tokenCache.expiresAtMs - 60_000 > nowMs) {
    return tokenCache.accessToken;
  }

  const basicCreds = btoa(`${clientId}:${clientSecret}`);
  const res = await fetch(
    "https://api.onegov.nsw.gov.au/oauth/client_credential/accesstoken?grant_type=client_credentials",
    {
      method: "GET",
      headers: {
        Authorization: `Basic ${basicCreds}`,
      },
    }
  );

  if (!res.ok) {
    throw new Error(`[syncFuelCheck] OAuth token exchange HTTP ${res.status}`);
  }
  const data = (await res.json()) as {
    access_token?: string;
    expires_in?: string | number;
  };
  if (!data.access_token) {
    throw new Error("[syncFuelCheck] Missing access_token in OAuth response");
  }

  const ttlSec = Number(data.expires_in) || 3600;
  tokenCache = {
    accessToken: data.access_token,
    expiresAtMs: nowMs + ttlSec * 1000,
  };
  return data.access_token;
}

function extractArray<T>(input?: { items?: T[] } | T[]): T[] {
  if (!input) return [];
  if (Array.isArray(input)) return input;
  return Array.isArray(input.items) ? input.items : [];
}

function formatOneGovTimestamp(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, "0");
  const d = pad(date.getUTCDate());
  const m = pad(date.getUTCMonth() + 1);
  const y = date.getUTCFullYear();
  let hr = date.getUTCHours();
  const ampm = hr >= 12 ? "PM" : "AM";
  hr = hr % 12 || 12;
  const min = pad(date.getUTCMinutes());
  const sec = pad(date.getUTCSeconds());
  return `${d}/${m}/${y} ${pad(hr)}:${min}:${sec} ${ampm}`;
}

export async function executeInChunks(
  db: D1Database,
  statements: D1PreparedStatement[],
  chunkSize = 50
): Promise<void> {
  for (let i = 0; i < statements.length; i += chunkSize) {
    const slice = statements.slice(i, i + chunkSize);
    if (slice.length > 0) {
      await db.batch(slice);
    }
  }
}
