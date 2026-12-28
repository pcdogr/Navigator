import { Env } from "../types";
import { executeInChunks } from "./syncFuelCheck";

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

/**
 * 每周定时任务：同步澳洲 Open Charge Map (NSW) 充电桩站点并自动映射运营商阶梯费率键。
 */
export async function syncStaticDataJob(env: Env): Promise<void> {
  console.log("[syncStaticData] Weekly static alert & EV station refresh triggered.");

  if (!env.OCM_API_KEY) {
    console.warn("[syncStaticData] Missing OCM_API_KEY, skipping Open Charge Map sync.");
    return;
  }

  // 拉取悉尼及新州核心走廊周边充电站点
  const url =
    "https://api.openchargemap.io/v3/poi/?output=json&countrycode=AU&latitude=-33.4&longitude=151.3&distance=260&distanceunit=KM&maxresults=500&compact=false&verbose=false";

  const res = await fetch(url, {
    headers: {
      "X-API-Key": env.OCM_API_KEY,
      Accept: "application/json",
    },
  });

  if (!res.ok) {
    throw new Error(`[syncStaticData] OpenChargeMap returned HTTP ${res.status}`);
  }

  const pois = (await res.json()) as OcmPoi[];
  const nowMs = Date.now();
  const statements: D1PreparedStatement[] = [];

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

    statements.push(
      env.DB.prepare(
        `INSERT INTO ev_stations (id, operator_key, name, lat, lng, max_kw, is_dc, connectors_csv, override_price_aud, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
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
      ).bind(
        `ocm_${poi.ID}`,
        operatorKey,
        poi.AddressInfo?.Title || `EV Charger #${poi.ID}`,
        lat,
        lng,
        maxKw,
        isDc,
        Array.from(connectorSet).join(","),
        overridePriceAud,
        nowMs
      )
    );
  }

  await executeInChunks(env.DB, statements, 60);
  console.log(`[syncStaticData] Upserted ${statements.length} NSW EV stations from OCM.`);
}

export function classifyAustralianEvOperator(
  operatorTitle: string,
  usageCost: string,
  isDc: boolean
): { operatorKey: string; overridePriceAud: number | null } {
  const op = operatorTitle.toLowerCase();
  const costText = usageCost.toLowerCase();

  // 解析明确的 $/kWh 单价（如 "$0.45/kWh" 或 "0.55 per kWh"）
  const priceMatch = costText.match(/\$?\s*(0\.\d{1,3})\s*(?:\/\s*kwh|per\s*kwh|aud)/i);
  let overridePriceAud: number | null = priceMatch ? Number(priceMatch[1]) : null;
  if (
    overridePriceAud === null &&
    (costText.includes("free") || costText.includes("$0.00"))
  ) {
    overridePriceAud = 0.0;
  }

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
