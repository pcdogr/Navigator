import { Env } from "../types";
import { executeInChunks } from "./syncFuelCheck";
import { OverlayEvStationItem, readLiveOverlay, updateLiveOverlay } from "../services/saOverlayStore";

interface OcmPoi {
  ID: number;
  OperatorInfo?: { Title?: string };
  UsageCost?: string | null;
  AddressInfo?: {
    Title?: string;
    Latitude?: number;
    Longitude?: number;
    StateOrProvince?: string;
  };
  Connections?: Array<{
    PowerKW?: number;
    CurrentTypeID?: number; // 30 = DC, 10/20 = AC
    ConnectionType?: { Title?: string };
  }>;
}

const AU_CORRIDOR_OCM_ANCHORS = [
  { region: "east", label: "Sydney / Hunter / Canberra (NSW/ACT)", lat: -33.8, lng: 150.9, distanceKm: 300, maxResults: 160 },
  { region: "east", label: "NSW Mid-North Coast (Taree / Port Macquarie / Coffs)", lat: -30.9, lng: 152.8, distanceKm: 240, maxResults: 120 },
  { region: "east", label: "Northern Rivers / Gold Coast / Brisbane (NSW/QLD)", lat: -28.1, lng: 153.3, distanceKm: 180, maxResults: 140 },
  { region: "sa", label: "Adelaide Metro / Barossa / Fleurieu (SA)", lat: -34.93, lng: 138.6, distanceKm: 165, maxResults: 200 },
  { region: "sa", label: "SA South-East Dukes Hwy / Limestone Coast (SA)", lat: -36.3, lng: 140.35, distanceKm: 220, maxResults: 120 },
  { region: "sa", label: "SA North / Port Wakefield / Port Augusta (SA)", lat: -33.15, lng: 138.0, distanceKm: 200, maxResults: 120 },
];

/**
 * 每周定时任务：同步澳洲多州（NSW / ACT / QLD 东海岸 + SA 南澳全境走廊）Open Charge Map 充电桩站点并自动映射运营商阶梯费率键。
 * 控制单次 JSON 解析体量以严格保持在 Cloudflare Worker 免费版 10ms CPU 预算内。
 */
export async function syncStaticDataJob(
  env: Env,
  scope: "all" | "sa" | "east" = "all"
): Promise<void> {
  console.log(`[syncStaticData] Multi-state EV station refresh triggered (scope=${scope}).`);

  const ocmKey = (env.OCM_API_KEY || "").trim();
  if (!ocmKey) {
    console.warn("[syncStaticData] Missing OCM_API_KEY, skipping Open Charge Map sync.");
    return;
  }

  const selectedAnchors = AU_CORRIDOR_OCM_ANCHORS.filter(
    (a) => scope === "all" || a.region === scope
  );

  const anchorResponses = await Promise.allSettled(
    selectedAnchors.map(async (anchor) => {
      const url =
        `https://api.openchargemap.io/v3/poi/?output=json&countrycode=AU` +
        `&latitude=${anchor.lat}&longitude=${anchor.lng}` +
        `&distance=${anchor.distanceKm}&distanceunit=KM&maxresults=${anchor.maxResults}` +
        `&compact=false&verbose=false`;

      const res = await fetch(url, {
        headers: {
          "X-API-Key": ocmKey,
          Accept: "application/json",
        },
      });
      if (!res.ok) {
        throw new Error(
          `[syncStaticData] OpenChargeMap (${anchor.label}) returned HTTP ${res.status}`
        );
      }
      return (await res.json()) as OcmPoi[];
    })
  );

  const pois: OcmPoi[] = [];
  for (const r of anchorResponses) {
    if (r.status === "fulfilled" && Array.isArray(r.value)) {
      pois.push(...r.value);
    } else if (r.status === "rejected") {
      console.warn("[syncStaticData] Partial OCM anchor fetch failed:", r.reason);
    }
  }
  if (pois.length === 0) {
    throw new Error("[syncStaticData] All OpenChargeMap corridor fetches returned 0 POIs.");
  }
  const nowMs = Date.now();
  const evMap = new Map<
    string,
    {
      id: string;
      operatorKey: string;
      name: string;
      lat: number;
      lng: number;
      maxKw: number;
      isDc: number;
      connectorsCsv: string;
      overridePriceAud: number | null;
    }
  >();

  for (const poi of pois) {
    const lat = poi.AddressInfo?.Latitude;
    const lng = poi.AddressInfo?.Longitude;
    if (typeof lat !== "number" || typeof lng !== "number" || !poi.ID) continue;

    const conns = poi.Connections ?? [];
    let maxKw = 7.0;
    let isDc = 0;
    const connectorSet = new Set<string>();

    for (const c of conns) {
      if (typeof c.PowerKW === "number" && c.PowerKW > maxKw) {
        maxKw = c.PowerKW;
      }
      if (c.CurrentTypeID === 30 || (c.PowerKW && c.PowerKW >= 25)) {
        isDc = 1;
      }
      const title = (c.ConnectionType?.Title || "").toLowerCase();
      if (title.includes("ccs")) connectorSet.add("CCS2");
      else if (title.includes("type 2") || title.includes("mennekes"))
        connectorSet.add("Type2");
      else if (title.includes("chademo")) connectorSet.add("CHAdeMO");
    }

    if (connectorSet.size === 0) {
      connectorSet.add(isDc ? "CCS2" : "Type2");
    }

    const operatorTitle = poi.OperatorInfo?.Title || "";
    const usageCost = poi.UsageCost || "";
    const { operatorKey, overridePriceAud } = classifyAustralianEvOperator(
      operatorTitle,
      usageCost,
      Boolean(isDc)
    );
    const id = `ocm_${poi.ID}`;

    evMap.set(id, {
      id,
      operatorKey,
      name: poi.AddressInfo?.Title || `EV Charger #${poi.ID}`,
      lat,
      lng,
      maxKw,
      isDc,
      connectorsCsv: Array.from(connectorSet).join(","),
      overridePriceAud,
    });
  }

  const rows = Array.from(evMap.values());

  // 1. 增量融合写入 R2 运行时快照（保留其他区域已同步的充电桩，零 D1 行写入配额消耗）
  const prevOverlay = await readLiveOverlay(env, true);
  const mergedOverlayEvMap = new Map<string, OverlayEvStationItem>();
  for (const prev of prevOverlay.evStations) {
    mergedOverlayEvMap.set(prev.id, prev);
  }
  for (const r of rows) {
    mergedOverlayEvMap.set(r.id, { ...r, updatedAt: nowMs });
  }
  await updateLiveOverlay(env, {
    evStations: Array.from(mergedOverlayEvMap.values()),
  }).catch((err) => console.warn("[syncStaticData] R2 overlay write warning:", err));

  // 2. 差异化写入 D1：先读取已有充电站，仅对新增或功率/价格变更的站点执行写入，节省 95%+ D1 免费行配额
  try {
    const existingRes = await env.DB.prepare(
      `SELECT id, operator_key AS operatorKey, max_kw AS maxKw, override_price_aud AS overridePriceAud FROM ev_stations`
    ).all<{ id: string; operatorKey: string; maxKw: number; overridePriceAud: number | null }>();
    const existingMap = new Map(
      (existingRes.results ?? []).map((e) => [e.id, e])
    );

    const changedRows = rows.filter((r) => {
      const prev = existingMap.get(r.id);
      if (!prev) return true;
      return (
        prev.operatorKey !== r.operatorKey ||
        Math.abs(prev.maxKw - r.maxKw) > 0.1 ||
        prev.overridePriceAud !== r.overridePriceAud
      );
    });

    const statements: D1PreparedStatement[] = [];
    const ROWS_PER_STMT = 9; // 9 * 10 = 90 bindings <= 100
    for (let i = 0; i < changedRows.length; i += ROWS_PER_STMT) {
      const group = changedRows.slice(i, i + ROWS_PER_STMT);
      const placeholders = group
        .map(() => "(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
        .join(", ");
      const binds: Array<string | number | null> = [];
      for (const r of group) {
        binds.push(
          r.id,
          r.operatorKey,
          r.name,
          r.lat,
          r.lng,
          r.maxKw,
          r.isDc,
          r.connectorsCsv,
          r.overridePriceAud,
          nowMs
        );
      }
      statements.push(
        env.DB.prepare(
          `INSERT INTO ev_stations (id, operator_key, name, lat, lng, max_kw, is_dc, connectors_csv, override_price_aud, updated_at)
           VALUES ${placeholders}
           ON CONFLICT(id) DO UPDATE SET
             operator_key = excluded.operator_key,
             name = excluded.name,
             lat = excluded.lat,
             lng = excluded.lng,
             max_kw = excluded.max_kw,
             is_dc = excluded.is_dc,
             connectors_csv = excluded.connectors_csv,
             override_price_aud = excluded.override_price_aud,
             updated_at = excluded.updated_at`
        ).bind(...binds)
      );
    }

    await executeInChunks(env.DB, statements, 40);
    console.log(
      `[syncStaticData] Fetched ${rows.length} AU EV stations (D1 delta writes=${changedRows.length}).`
    );
  } catch (err) {
    console.warn(
      `[syncStaticData] D1 write skipped (${rows.length} stations served via R2 overlay):`,
      err
    );
  }
}

export function classifyAustralianEvOperator(
  operatorTitle: string,
  usageCost: string,
  isDc: boolean
): { operatorKey: string; overridePriceAud: number | null } {
  const op = operatorTitle.toLowerCase();
  const costText = usageCost.toLowerCase();

  const priceMatch = costText.match(/\$?\s*(0\.\d{1,3})\s*(?:\/\s*kwh|per\s*kwh|aud)/i);
  let overridePriceAud: number | null = priceMatch ? Number(priceMatch[1]) : null;
  if (
    overridePriceAud === null &&
    (costText.includes("free") || costText.includes("$0.00"))
  ) {
    overridePriceAud = 0.0;
  }

  if (op.includes("raa"))
    return {
      operatorKey: isDc ? "raa_dc" : "raa_ac",
      overridePriceAud,
    };
  if (op.includes("evie")) return { operatorKey: "evie_dc", overridePriceAud };
  if (op.includes("chargefox"))
    return { operatorKey: "chargefox_dc_50", overridePriceAud };
  if (op.includes("nrma")) return { operatorKey: "nrma_dc", overridePriceAud };
  if (op.includes("ampol") || op.includes("ampcharge"))
    return { operatorKey: "ampcharge_dc", overridePriceAud };
  if (op.includes("bp")) return { operatorKey: "bp_pulse_dc", overridePriceAud };
  if (op.includes("tesla"))
    return { operatorKey: "tesla_supercharger_open", overridePriceAud };
  if (overridePriceAud === 0.0 && !isDc)
    return { operatorKey: "council_free_ac", overridePriceAud };

  return {
    operatorKey: isDc ? "chargefox_dc_50" : "paid_dest_ac",
    overridePriceAud,
  };
}
