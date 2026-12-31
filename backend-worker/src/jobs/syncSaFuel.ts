import { Env } from "../types";
import { executeInChunks } from "./syncFuelCheck";
import { OverlayFuelStationItem, updateLiveOverlay } from "../services/saOverlayStore";

/**
 * 南澳 SAFPIS (Informed Sources 聚合协议) 官方燃料 ID -> 本系统标准标号映射表
 */
export const SAFPIS_FUEL_ID_MAP: Record<number, string> = {
  2: "U91",  // Unleaded 91
  12: "E10", // Ethanol 94 (e10)
  5: "P95",  // PULP 95
  13: "P95", // Premium e5 (95 octane)
  8: "P98",  // PULP 98
  3: "DL",   // Diesel
  6: "DL",   // ULSD (Ultra-Low Sulphur Diesel, widely used by SA retailers)
  14: "PDL", // Premium Diesel
  4: "LPG",  // LPG
};

const SA_FALLBACK_BRANDS: Record<number, string> = {
  2: "Ampol",
  5: "BP",
  6: "Caltex",
  20: "Shell",
  23: "United",
  24: "7-Eleven",
  34: "Liberty",
  112: "Costco",
  113: "Metro",
  165: "OTR",
  169: "X Convenience",
  172: "Mobil",
};

interface SafpisBrandRow {
  BrandId: number;
  Name: string;
}

interface SafpisSiteRow {
  S: number;   // SiteId
  B?: number;  // BrandId
  N?: string;  // Site Name
  A?: string;  // Street Address
  P?: string;  // Postcode
  Lat?: number;
  Lng?: number;
}

interface SafpisPriceRow {
  SiteId: number;
  FuelId: number;
  Price: number;             // 1/10 cent (e.g. 1859 = 185.9 c/L, 9999 = unavailable)
  TransactionDateUtc?: string;
}

/**
 * 将 SAFPIS 返回的“十分之一澳分”转换为标准澳分/升 (¢/L)，并剔除 9999 缺货占位值与录入异常值。
 */
export function normalizeSafpisTenthsOfCent(
  rawTenths: unknown,
  fuelType = "U91"
): number | null {
  if (typeof rawTenths !== "number" || !Number.isFinite(rawTenths)) return null;
  if (rawTenths >= 9900) return null;
  const cents = Number((rawTenths / 10.0).toFixed(1));
  if (fuelType === "LPG") {
    return cents >= 55 && cents <= 250 ? cents : null;
  }
  return cents >= 110 && cents <= 350 ? cents : null;
}

export function mapSafpisFuelId(fuelId: number): string | null {
  return SAFPIS_FUEL_ID_MAP[fuelId] ?? null;
}

/**
 * 定时任务（每 30 分钟与 NSW FuelCheck 并行）：
 * 对接南澳政府 SAFPIS Direct API (safppdirectapi-prod.safuelpricinginformation.com.au)。
 * 若尚未配置 SA_FUEL_SUBSCRIBER_TOKEN，则安静跳过并保留 D1 中的南澳基准油站样本。
 */
export async function syncSaFuelJob(env: Env): Promise<void> {
  const token = (env.SA_FUEL_SUBSCRIBER_TOKEN || "").trim();
  if (!token) {
    console.log(
      "[syncSaFuel] SA_FUEL_SUBSCRIBER_TOKEN not configured yet; retaining SA reference seed stations."
    );
    return;
  }

  const baseUrl = (
    env.SA_FUEL_API_BASE_URL ||
    "https://fppdirectapi-prod.safuelpricinginformation.com.au"
  )
    .trim()
    .replace(/\/+$/, "");

  const headers = {
    Authorization: `FPDAPI SubscriberToken=${token}`,
    "Content-Type": "application/json",
    Accept: "application/json",
  };

  const nowMs = Date.now();
  const lastSiteSyncRow = await env.DB.prepare(
    `SELECT meta_value FROM sync_metadata WHERE meta_key = ?`
  )
    .bind("safpis_last_sites_sync")
    .first<{ meta_value: string }>()
    .catch(() => null);

  const lastSiteSyncMs = Number(lastSiteSyncRow?.meta_value ?? "0") || 0;
  const shouldRefreshSites = nowMs - lastSiteSyncMs > 24 * 60 * 60 * 1000;

  // 1. 冷启动或每 24 小时同步全南澳油站主数据与品牌字典
  if (shouldRefreshSites) {
    const brandMap = new Map<number, string>(
      Object.entries(SA_FALLBACK_BRANDS).map(([k, v]) => [Number(k), v])
    );

    try {
      const brandRes = await fetch(
        `${baseUrl}/Subscriber/getCountryBrands?countryId=21`,
        { headers }
      );
      if (brandRes.ok) {
        const brandJson = (await brandRes.json()) as { Brands?: SafpisBrandRow[] };
        for (const b of brandJson.Brands ?? []) {
          if (typeof b.BrandId === "number" && b.Name) {
            brandMap.set(b.BrandId, b.Name.trim());
          }
        }
      }
    } catch (err) {
      console.warn("[syncSaFuel] Optional brand lookup warning:", err);
    }

    const siteRes = await fetch(
      `${baseUrl}/Subscriber/getFullSiteDetails?countryId=21&geoRegionLevel=3&geoRegionId=4`,
      { headers }
    );
    if (!siteRes.ok) {
      throw new Error(`[syncSaFuel] getFullSiteDetails HTTP ${siteRes.status}`);
    }

    const siteJson = (await siteRes.json()) as { S?: SafpisSiteRow[] };
    const sites = siteJson.S ?? [];
    const stationMap = new Map<
      string,
      {
        code: string;
        brand: string;
        name: string;
        address: string | null;
        lat: number;
        lng: number;
      }
    >();

    for (const s of sites) {
      if (
        typeof s.S !== "number" ||
        typeof s.Lat !== "number" ||
        typeof s.Lng !== "number" ||
        s.Lat < -39.0 ||
        s.Lat > -25.0 ||
        s.Lng < 128.0 ||
        s.Lng > 142.0
      ) {
        continue;
      }
      const code = `SA_${s.S}`;
      const brand = (s.B ? brandMap.get(s.B) : null) || "Independent";
      const addr = [s.A?.trim(), s.P ? `SA ${s.P.trim()}` : "SA"]
        .filter(Boolean)
        .join(", ");
      stationMap.set(code, {
        code,
        brand,
        name: (s.N || `${brand} #${s.S}`).trim(),
        address: addr || null,
        lat: s.Lat,
        lng: s.Lng,
      });
    }

    const uniqueStations = Array.from(stationMap.values());
    const stationStmts: D1PreparedStatement[] = [];
    const ROWS_PER_STMT = 10; // 10 * 8 = 80 bindings <= 100
    for (let i = 0; i < uniqueStations.length; i += ROWS_PER_STMT) {
      const group = uniqueStations.slice(i, i + ROWS_PER_STMT);
      const placeholders = group.map(() => "(?, 'SA', ?, ?, ?, ?, ?, ?)").join(", ");
      const binds: Array<string | number | null> = [];
      for (const st of group) {
        binds.push(st.code, st.brand, st.name, st.address, st.lat, st.lng, nowMs);
      }
      stationStmts.push(
        env.DB.prepare(
          `INSERT INTO fuel_stations (station_code, state, brand, name, address, lat, lng, updated_at)
           VALUES ${placeholders}
           ON CONFLICT(station_code) DO UPDATE SET
             state = 'SA',
             brand = excluded.brand,
             name = excluded.name,
             address = excluded.address,
             lat = excluded.lat,
             lng = excluded.lng,
             updated_at = excluded.updated_at`
        ).bind(...binds)
      );
    }

    try {
      await executeInChunks(env.DB, stationStmts, 40);

      if (uniqueStations.length >= 20) {
        // 当真实南澳油站成功入库后，自动退役 SA_SEED_* 占位样本以免重复显示
        await env.DB.batch([
          env.DB.prepare(`DELETE FROM fuel_prices WHERE station_code LIKE 'SA_SEED_%'`),
          env.DB.prepare(`DELETE FROM fuel_stations WHERE station_code LIKE 'SA_SEED_%'`),
          env.DB.prepare(
            `INSERT OR REPLACE INTO sync_metadata (meta_key, meta_value, updated_at) VALUES (?, ?, ?)`
          ).bind("safpis_last_sites_sync", String(nowMs), nowMs),
        ]);
      }
    } catch (err) {
      console.warn("[syncSaFuel] D1 station upsert deferred to R2 overlay:", err);
    }
  }

  // 2. 拉取全南澳实时挂牌价
  const priceRes = await fetch(
    `${baseUrl}/Price/getSitesPrices?countryId=21&geoRegionLevel=3&geoRegionId=4`,
    { headers }
  );
  if (!priceRes.ok) {
    throw new Error(`[syncSaFuel] getSitesPrices HTTP ${priceRes.status}`);
  }

  const [knownRows, existingSaPricesRes] = await Promise.all([
    env.DB.prepare(
      `SELECT station_code FROM fuel_stations WHERE state = 'SA'`
    ).all<{ station_code: string }>(),
    env.DB.prepare(
      `SELECT station_code, fuel_type, price_cents FROM fuel_prices WHERE station_code LIKE 'SA_%'`
    )
      .all<{ station_code: string; fuel_type: string; price_cents: number }>()
      .catch(() => null),
  ]);
  const knownCodes = new Set((knownRows.results ?? []).map((r) => r.station_code));
  const existingSaPriceMap = new Map<string, number>();
  for (const ep of existingSaPricesRes?.results ?? []) {
    existingSaPriceMap.set(`${ep.station_code}__${ep.fuel_type}`, ep.price_cents);
  }

  const priceJson = (await priceRes.json()) as { SitePrices?: SafpisPriceRow[] };
  const allValidPriceMap = new Map<
    string,
    { code: string; fuelType: string; priceCents: number; updatedTs: number }
  >();

  const freshCutoffMs = nowMs - 14 * 24 * 60 * 60 * 1000;
  for (const p of priceJson.SitePrices ?? []) {
    const fuelType = mapSafpisFuelId(p.FuelId);
    if (!fuelType) continue;
    const priceCents = normalizeSafpisTenthsOfCent(p.Price, fuelType);
    if (priceCents === null) continue;

    const code = `SA_${p.SiteId}`;
    if (!knownCodes.has(code)) continue;

    const parsedTs = p.TransactionDateUtc ? Date.parse(p.TransactionDateUtc) : NaN;
    const updatedTs = Number.isNaN(parsedTs) ? nowMs : parsedTs;
    if (updatedTs < freshCutoffMs) continue;
    const key = `${code}__${fuelType}`;
    const prev = allValidPriceMap.get(key);
    if (!prev || priceCents < prev.priceCents) {
      allValidPriceMap.set(key, {
        code,
        fuelType,
        priceCents,
        updatedTs,
      });
    }
  }

  const uniquePrices = Array.from(allValidPriceMap.values());
  const changedPrices = uniquePrices.filter((pr) => {
    const oldPrice = existingSaPriceMap.get(`${pr.code}__${pr.fuelType}`);
    return oldPrice === undefined || Math.abs(oldPrice - pr.priceCents) >= 0.05;
  });

  const priceStmts: D1PreparedStatement[] = [];
  const PRICE_ROWS_PER_STMT = 20; // 20 * 4 = 80 bindings <= 100
  for (let i = 0; i < changedPrices.length; i += PRICE_ROWS_PER_STMT) {
    const group = changedPrices.slice(i, i + PRICE_ROWS_PER_STMT);
    const placeholders = group.map(() => "(?, ?, ?, ?)").join(", ");
    const binds: Array<string | number> = [];
    for (const pr of group) {
      binds.push(pr.code, pr.fuelType, pr.priceCents, pr.updatedTs);
    }
    priceStmts.push(
      env.DB.prepare(
        `INSERT INTO fuel_prices (station_code, fuel_type, price_cents, last_updated)
         VALUES ${placeholders}
         ON CONFLICT(station_code, fuel_type) DO UPDATE SET
           price_cents = excluded.price_cents,
           last_updated = excluded.last_updated`
      ).bind(...binds)
    );
  }

  try {
    await executeInChunks(env.DB, priceStmts, 40);
  } catch (err) {
    console.warn("[syncSaFuel] D1 price upsert deferred:", err);
  }

  // 同步刷新 R2 南澳实时油站快照兜底
  try {
    const stationsDb = await env.DB.prepare(
      `SELECT station_code AS id, state, brand, name, address, lat, lng FROM fuel_stations WHERE state = 'SA' AND station_code NOT LIKE 'SA_SEED_%'`
    ).all<{
      id: string;
      state: string;
      brand: string;
      name: string;
      address: string | null;
      lat: number;
      lng: number;
    }>();
    if ((stationsDb.results?.length ?? 0) > 0) {
      const overlayStations: OverlayFuelStationItem[] = [];
      const pricesByStation = new Map<string, Record<string, number>>();
      for (const pr of uniquePrices) {
        const obj = pricesByStation.get(pr.code) ?? {};
        obj[pr.fuelType] = pr.priceCents;
        pricesByStation.set(pr.code, obj);
      }
      for (const st of stationsDb.results ?? []) {
        const prices = pricesByStation.get(st.id);
        if (prices && Object.keys(prices).length > 0) {
          overlayStations.push({
            ...st,
            prices,
            updatedAt: nowMs,
          });
        }
      }
      if (overlayStations.length > 0) {
        await updateLiveOverlay(env, { saFuelStations: overlayStations });
      }
    }
  } catch (err) {
    console.warn("[syncSaFuel] R2 overlay refresh warning:", err);
  }

  console.log(
    `[syncSaFuel] Synced ${uniquePrices.length} live South Australia fuel prices (delta=${changedPrices.length}).`
  );

  // 若后续同时配置了昆士兰官方 QLD_FUEL_SUBSCRIBER_TOKEN (Informed Sources 同源协议 geoRegionId=1)，一并自动同步昆州实时油价
  const qldToken = (env.QLD_FUEL_SUBSCRIBER_TOKEN || "").trim();
  if (qldToken) {
    await syncQldInformedSourcesFuel(env, qldToken);
  }
}

async function syncQldInformedSourcesFuel(env: Env, token: string): Promise<void> {
  const baseUrl = "https://fppdirectapi-prod.fuelpricesqld.com.au";
  const headers = {
    Authorization: `FPDAPI SubscriberToken=${token}`,
    "Content-Type": "application/json",
    Accept: "application/json",
  };
  const nowMs = Date.now();
  const freshCutoffMs = nowMs - 14 * 24 * 60 * 60 * 1000;

  const lastQldSiteSync = await env.DB.prepare(
    `SELECT meta_value FROM sync_metadata WHERE meta_key = ?`
  )
    .bind("fpqld_last_sites_sync")
    .first<{ meta_value: string }>()
    .catch(() => null);

  if (nowMs - (Number(lastQldSiteSync?.meta_value ?? "0") || 0) > 24 * 60 * 60 * 1000) {
    const brandMap = new Map<number, string>(
      Object.entries(SA_FALLBACK_BRANDS).map(([k, v]) => [Number(k), v])
    );
    const brandRes = await fetch(`${baseUrl}/Subscriber/getCountryBrands?countryId=21`, { headers }).catch(() => null);
    if (brandRes?.ok) {
      const bj = (await brandRes.json()) as { Brands?: SafpisBrandRow[] };
      for (const b of bj.Brands ?? []) {
        if (typeof b.BrandId === "number" && b.Name) brandMap.set(b.BrandId, b.Name.trim());
      }
    }
    const siteRes = await fetch(
      `${baseUrl}/Subscriber/getFullSiteDetails?countryId=21&geoRegionLevel=3&geoRegionId=1`,
      { headers }
    );
    if (siteRes.ok) {
      const sj = (await siteRes.json()) as { S?: SafpisSiteRow[] };
      const stmts: D1PreparedStatement[] = [];
      const validSites = (sj.S ?? []).filter(
        (s) =>
          typeof s.S === "number" &&
          typeof s.Lat === "number" &&
          typeof s.Lng === "number" &&
          s.Lat >= -29.5 &&
          s.Lat <= -10.0 &&
          s.Lng >= 138.0 &&
          s.Lng <= 154.0
      );
      for (let i = 0; i < validSites.length; i += 10) {
        const grp = validSites.slice(i, i + 10);
        const ph = grp.map(() => "(?, 'QLD', ?, ?, ?, ?, ?, ?)").join(", ");
        const binds: Array<string | number | null> = [];
        for (const st of grp) {
          const brand = (st.B ? brandMap.get(st.B) : null) || "Independent";
          const addr = [st.A?.trim(), st.P ? `QLD ${st.P.trim()}` : "QLD"].filter(Boolean).join(", ");
          binds.push(`QLD_${st.S}`, brand, (st.N || `${brand} #${st.S}`).trim(), addr || null, st.Lat!, st.Lng!, nowMs);
        }
        stmts.push(
          env.DB.prepare(
            `INSERT INTO fuel_stations (station_code, state, brand, name, address, lat, lng, updated_at)
             VALUES ${ph}
             ON CONFLICT(station_code) DO UPDATE SET
               state = 'QLD', brand = excluded.brand, name = excluded.name, address = excluded.address,
               lat = excluded.lat, lng = excluded.lng, updated_at = excluded.updated_at`
          ).bind(...binds)
        );
      }
      await executeInChunks(env.DB, stmts, 40);
      await env.DB.prepare(
        `INSERT OR REPLACE INTO sync_metadata (meta_key, meta_value, updated_at) VALUES (?, ?, ?)`
      )
        .bind("fpqld_last_sites_sync", String(nowMs), nowMs)
        .run();
    }
  }

  const [knownRes, existingRes, priceRes] = await Promise.all([
    env.DB.prepare(`SELECT station_code FROM fuel_stations WHERE state = 'QLD'`).all<{ station_code: string }>(),
    env.DB.prepare(`SELECT station_code, fuel_type, price_cents FROM fuel_prices WHERE station_code LIKE 'QLD_%'`).all<{ station_code: string; fuel_type: string; price_cents: number }>().catch(() => null),
    fetch(`${baseUrl}/Price/getSitesPrices?countryId=21&geoRegionLevel=3&geoRegionId=1`, { headers }),
  ]);
  if (!priceRes.ok) return;
  const knownCodes = new Set((knownRes.results ?? []).map((r) => r.station_code));
  const existingMap = new Map((existingRes?.results ?? []).map((e) => [`${e.station_code}__${e.fuel_type}`, e.price_cents]));
  const pj = (await priceRes.json()) as { SitePrices?: SafpisPriceRow[] };
  const validMap = new Map<string, { code: string; fuelType: string; priceCents: number; updatedTs: number }>();
  for (const p of pj.SitePrices ?? []) {
    const ft = mapSafpisFuelId(p.FuelId);
    if (!ft) continue;
    const cents = normalizeSafpisTenthsOfCent(p.Price, ft);
    const code = `QLD_${p.SiteId}`;
    if (cents === null || !knownCodes.has(code)) continue;
    const ts = p.TransactionDateUtc ? Date.parse(p.TransactionDateUtc) : nowMs;
    const updatedTs = Number.isNaN(ts) ? nowMs : ts;
    if (updatedTs < freshCutoffMs) continue;
    const key = `${code}__${ft}`;
    const prev = validMap.get(key);
    if (!prev || cents < prev.priceCents) validMap.set(key, { code, fuelType: ft, priceCents: cents, updatedTs });
  }
  const changed = Array.from(validMap.values()).filter((pr) => {
    const old = existingMap.get(`${pr.code}__${pr.fuelType}`);
    return old === undefined || Math.abs(old - pr.priceCents) >= 0.05;
  });
  const stmts: D1PreparedStatement[] = [];
  for (let i = 0; i < changed.length; i += 20) {
    const grp = changed.slice(i, i + 20);
    const ph = grp.map(() => "(?, ?, ?, ?)").join(", ");
    const binds: Array<string | number> = [];
    for (const pr of grp) binds.push(pr.code, pr.fuelType, pr.priceCents, pr.updatedTs);
    stmts.push(
      env.DB.prepare(
        `INSERT INTO fuel_prices (station_code, fuel_type, price_cents, last_updated)
         VALUES ${ph}
         ON CONFLICT(station_code, fuel_type) DO UPDATE SET
           price_cents = excluded.price_cents, last_updated = excluded.last_updated`
      ).bind(...binds)
    );
  }
  await executeInChunks(env.DB, stmts, 40);
  console.log(`[syncSaFuel] Synced QLD live fuel prices (delta=${changed.length}).`);
}
