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

/**
 * 定时任务（每 30 分钟，控制在 API.NSW 2,500 次/月免费配额内）：
 * 对接 API.NSW FuelPriceCheck v2 同步实时油站与油价，采用多值参数化批量 INSERT（每语句 <= 80 参数），
 * 支持数秒内将全州 3,300+ 座油站与 10,600+ 条实时油价安全写入 D1。
 */
export async function syncFuelCheckJob(env: Env): Promise<void> {
  if (!env.FUELCHECK_CLIENT_ID || !env.FUELCHECK_CLIENT_SECRET) {
    console.warn(
      "[syncFuelCheck] Missing FUELCHECK_CLIENT_ID / FUELCHECK_CLIENT_SECRET, skipping sync."
    );
    return;
  }

  const token = await getFuelCheckAccessToken(
    env.FUELCHECK_CLIENT_ID,
    env.FUELCHECK_CLIENT_SECRET
  );

  const lastFullSync = await env.DB.prepare(
    `SELECT meta_value FROM sync_metadata WHERE meta_key = ?`
  )
    .bind("fuelcheck_last_full_sync")
    .first<{ meta_value: string }>()
    .catch(() => null);

  const isColdStart = !lastFullSync?.meta_value;
  const endpoint = isColdStart
    ? "https://api.onegov.nsw.gov.au/FuelPriceCheck/v2/fuel/prices"
    : "https://api.onegov.nsw.gov.au/FuelPriceCheck/v2/fuel/prices/new";

  const nowUtcFormatted = formatOneGovTimestamp(new Date());
  const res = await fetch(endpoint, {
    method: "GET",
    headers: {
      Authorization: `Bearer ${token}`,
      apikey: env.FUELCHECK_CLIENT_ID,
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

  // 1. 按主键 station_code 去重油站，构建多值参数化批量 INSERT (10 行 x 8 列 = 80 参数 <= D1 100 上限)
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
    stationMap.set(code, {
      code,
      state: st.state || "NSW",
      brand: st.brand || "Independent",
      name: st.name || `Station ${code}`,
      address: st.address || null,
      lat,
      lng,
    });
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
  await executeInChunks(env.DB, stationStatements, 40);

  // 2. 加载已知油站代码集合，确保增量油价不会触发外键约束错误
  const knownCodes = new Set<string>(stationMap.keys());
  if (!isColdStart || knownCodes.size === 0) {
    const existingRows = await env.DB.prepare(
      `SELECT station_code FROM fuel_stations`
    ).all<{ station_code: string }>();
    for (const r of existingRows.results ?? []) {
      knownCodes.add(r.station_code);
    }
  }

  // 3. 按复合主键 (station_code, fuel_type) 去重油价，多值参数化批量 INSERT (20 行 x 4 列 = 80 参数)
  const priceMap = new Map<
    string,
    { code: string; fuelType: string; price: number; updatedTs: number }
  >();
  for (const pr of rawPrices) {
    if (
      pr.stationcode === undefined ||
      pr.stationcode === null ||
      !pr.fueltype ||
      typeof pr.price !== "number" ||
      pr.price <= 0
    ) {
      continue;
    }
    const code = String(pr.stationcode).trim();
    if (!knownCodes.has(code)) continue;
    const fuelType = pr.fueltype.trim().toUpperCase();
    const updatedTs = parseAustralianDateTime(pr.lastupdated, nowMs);
    priceMap.set(`${code}__${fuelType}`, {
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
  await executeInChunks(env.DB, priceStatements, 40);

  if (isColdStart && uniqueStations.length > 0) {
    await env.DB.prepare(
      `INSERT OR REPLACE INTO sync_metadata (meta_key, meta_value, updated_at) VALUES (?, ?, ?)`
    )
      .bind("fuelcheck_last_full_sync", String(nowMs), nowMs)
      .run();
  }

  console.log(
    `[syncFuelCheck] Synced ${uniqueStations.length} stations and ${uniquePrices.length} fuel prices (coldStart=${isColdStart}).`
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
