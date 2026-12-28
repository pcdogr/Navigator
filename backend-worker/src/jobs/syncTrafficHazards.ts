import { Env } from "../types";
import { executeInChunks } from "./syncFuelCheck";

interface GeoJsonFeature {
  id?: string | number;
  geometry?: {
    type?: string;
    coordinates?: unknown;
  };
  properties?: {
    headline?: string;
    displayName?: string;
    adviceA?: string;
    adviceB?: string;
    otherAdvice?: string;
    mainCategory?: string;
    impactingNetwork?: boolean;
    isMajor?: boolean;
    end?: number | string;
    lastUpdated?: number | string;
  };
}

interface GeoJsonCollection {
  features?: GeoJsonFeature[];
}

const HAZARD_ENDPOINTS: Array<{ path: string; defaultType: string }> = [
  { path: "incident/open", defaultType: "ACCIDENT" },
  { path: "roadwork/open", defaultType: "ROADWORK" },
  { path: "fire/open", defaultType: "FIRE" },
  { path: "flood/open", defaultType: "FLOOD" },
  { path: "alpine/open", defaultType: "CLOSURE" },
];

/**
 * 定时任务（每 2 分钟）：拉取 TfNSW Live Traffic Hazards GeoJSON，参数化刷新 traffic_hazards 并清理过期记录。
 */
export async function syncTrafficHazardsJob(env: Env): Promise<void> {
  if (!env.TFNSW_API_KEY) {
    console.warn("[syncTrafficHazards] Missing TFNSW_API_KEY, skipping sync.");
    return;
  }

  const nowMs = Date.now();
  const statements: D1PreparedStatement[] = [];

  for (const feed of HAZARD_ENDPOINTS) {
    try {
      const res = await fetch(
        `https://api.transport.nsw.gov.au/v1/live/hazards/${feed.path}`,
        {
          headers: {
            Authorization: `apikey ${env.TFNSW_API_KEY}`,
            Accept: "application/json",
          },
        }
      );
      if (!res.ok) {
        console.warn(
          `[syncTrafficHazards] Feed ${feed.path} returned HTTP ${res.status}`
        );
        continue;
      }

      const geojson = (await res.json()) as GeoJsonCollection;
      for (const feat of geojson.features ?? []) {
        const coords = extractFirstLngLat(feat.geometry?.coordinates);
        if (!coords) continue;
        const [lng, lat] = coords;
        const id = `tfnsw_${feat.id ?? `${feed.defaultType}_${lat}_${lng}`}`;
        const props = feat.properties ?? {};

        const headline =
          props.headline ||
          props.displayName ||
          `${feed.defaultType} reported on NSW road network`;
        const advice =
          [props.adviceA, props.adviceB].filter(Boolean).join(". ") || null;
        const severity =
          props.isMajor || props.impactingNetwork ? "HIGH" : "MEDIUM";
        const expiresAt = parseOptionalTimestamp(props.end);
        const updatedAt = parseOptionalTimestamp(props.lastUpdated) ?? nowMs;

        statements.push(
          env.DB.prepare(
            `INSERT INTO traffic_hazards (id, hazard_type, severity, lat, lng, headline, advice, expires_at, updated_at)
             VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
             ON CONFLICT(id) DO UPDATE SET
               hazard_type = excluded.hazard_type,
               severity = excluded.severity,
               lat = excluded.lat,
               lng = excluded.lng,
               headline = excluded.headline,
               advice = excluded.advice,
               expires_at = excluded.expires_at,
               updated_at = excluded.updated_at`
          ).bind(
            id,
            feed.defaultType,
            severity,
            lat,
            lng,
            headline,
            advice,
            expiresAt,
            updatedAt
          )
        );
      }
    } catch (err) {
      console.error(`[syncTrafficHazards] Failed feed ${feed.path}:`, err);
    }
  }

  await executeInChunks(env.DB, statements, 60);

  // 清理已过期或超过 30 分钟未刷新的实时突发事件（保留无过期时间的开发种子仅当没有线上数据同步时）
  if (statements.length > 0) {
    const staleCutoffMs = nowMs - 30 * 60 * 1000;
    await env.DB.prepare(
      `DELETE FROM traffic_hazards
       WHERE (expires_at IS NOT NULL AND expires_at < ?)
          OR (id LIKE 'tfnsw_%' AND updated_at < ?)`
    )
      .bind(nowMs, staleCutoffMs)
      .run();
  }

  console.log(
    `[syncTrafficHazards] Upserted ${statements.length} active NSW traffic hazards.`
  );
}

function extractFirstLngLat(coords: unknown): [number, number] | null {
  if (!Array.isArray(coords) || coords.length === 0) return null;
  if (typeof coords[0] === "number" && typeof coords[1] === "number") {
    return [coords[0], coords[1]];
  }
  return extractFirstLngLat(coords[0]);
}

function parseOptionalTimestamp(val?: number | string): number | null {
  if (val === undefined || val === null) return null;
  if (typeof val === "number") return val > 1e11 ? val : val * 1000;
  const parsed = Date.parse(val);
  return Number.isNaN(parsed) ? null : parsed;
}
