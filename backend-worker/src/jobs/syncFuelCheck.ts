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
 * 定时任务（每 10 分钟）：对接 API.NSW FuelPriceCheck v2 同步实时油价并参数化写入 D1。
 * - 冷启动（数据库尚无同步标记）自动调用 `/FuelPriceCheck/v2/fuel/prices` 拉取全量站点与价格；
 * - 常规增量调用 `/FuelPriceCheck/v2/fuel/prices/new` 拉取最新变动。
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
  const stations = extractArray(payload.stations);
  const prices = extractArray(payload.prices);
  const nowMs = Date.now();

  const stationStatements: D1PreparedStatement[] = [];
  for (const st of stations) {
    const lat = st.location?.latitude;
    const lng = st.location?.longitude;
    if (typeof lat !== "number" || typeof lng !== "number" || !st.code) {
      continue;
    }
    stationStatements.push(
      env.DB.prepare(
        `INSERT INTO fuel_stations (station_code, state, brand, name, address, lat, lng, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?)
         ON CONFLICT(station_code) DO UPDATE SET
           brand = excluded.brand,
           name = excluded.name,
           address = excluded.address,
           lat = excluded.lat,
           lng = excluded.lng,
           updated_at = excluded.updated_at`
      ).bind(
        String(st.code),
        st.state || "NSW",
        st.brand || "Independent",
        st.name || `Station ${st.code}`,
        st.address || null,
        lat,
        lng,
        nowMs
      )
    );
  }

  const priceStatements: D1PreparedStatement[] = [];
  for (const pr of prices) {
    if (!pr.stationcode || !pr.fueltype || typeof pr.price !== "number") {
      continue;
    }
    const parsedTs = pr.lastupdated ? Date.parse(pr.lastupdated) : NaN;
    const updatedTs = Number.isNaN(parsedTs) ? nowMs : parsedTs;
    priceStatements.push(
      env.DB.prepare(
        `INSERT INTO fuel_prices (station_code, fuel_type, price_cents, last_updated)
         VALUES (?, ?, ?, ?)
         ON CONFLICT(station_code, fuel_type) DO UPDATE SET
           price_cents = excluded.price_cents,
           last_updated = excluded.last_updated`
      ).bind(
        String(pr.stationcode),
        pr.fueltype.toUpperCase(),
        pr.price,
        updatedTs
      )
    );
  }

  await executeInChunks(env.DB, stationStatements, 60);
  await executeInChunks(env.DB, priceStatements, 60);

  if (isColdStart && stationStatements.length > 0) {
    await env.DB.prepare(
      `INSERT OR REPLACE INTO sync_metadata (meta_key, meta_value, updated_at) VALUES (?, ?, ?)`
    )
      .bind("fuelcheck_last_full_sync", String(nowMs), nowMs)
      .run();
  }

  console.log(
    `[syncFuelCheck] Synced ${stationStatements.length} stations and ${priceStatements.length} fuel prices (coldStart=${isColdStart}).`
  );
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
  // DD/MM/YYYY HH:mm:ss A (UTC)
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
  chunkSize = 60
): Promise<void> {
  for (let i = 0; i < statements.length; i += chunkSize) {
    const slice = statements.slice(i, i + chunkSize);
    if (slice.length > 0) {
      await db.batch(slice);
    }
  }
}
