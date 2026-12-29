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
    ended?: boolean;
    end?: number | string;
    lastUpdated?: number | string;
    roads?: Array<{ mainStreet?: string; suburb?: string }>;
  };
}

interface GeoJsonCollection {
  features?: GeoJsonFeature[];
}

const HAZARD_ENDPOINTS: Array<{ path: string; defaultType: string }> = [
  { path: "incident/open", defaultType: "ACCIDENT" },
  { path: "roadwork/open", defaultType: "ROADWORK" },
  { path: "majorevent/open", defaultType: "CLOSURE" },
  { path: "fire/open", defaultType: "FIRE" },
  { path: "flood/open", defaultType: "FLOOD" },
  { path: "alpine/open", defaultType: "CLOSURE" },
];

/**
 * 定时任务（每 2 分钟）：拉取 TfNSW Live Traffic Hazards 多源 GeoJSON，
 * 过滤 `ended === true` 已解除事件，采用多值参数化批量写入 `traffic_hazards` 并清理过期记录。
 */
export async function syncTrafficHazardsJob(env: Env): Promise<void> {
  if (!env.TFNSW_API_KEY) {
    console.warn("[syncTrafficHazards] Missing TFNSW_API_KEY, skipping sync.");
    return;
  }

  const nowMs = Date.now();
  const hazardMap = new Map<
    string,
    {
      id: string;
      type: string;
      severity: string;
      lat: number;
      lng: number;
      headline: string;
      advice: string | null;
      expiresAt: number | null;
      updatedAt: number;
    }
  >();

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
        const props = feat.properties ?? {};
        if (props.ended === true) continue;

        const coords = extractFirstLngLat(feat.geometry?.coordinates);
        if (!coords) continue;
        const [lng, lat] = coords;
        const id = `tfnsw_${feat.id ?? `${feed.defaultType}_${lat}_${lng}`}`;

        const baseTitle =
          props.displayName ||
          props.headline ||
          `${feed.defaultType} reported on NSW road network`;
        const primaryRoad = props.roads?.[0];
        const locLabel = [primaryRoad?.mainStreet, primaryRoad?.suburb]
          .filter(Boolean)
          .join(", ");
        const headline =
          locLabel && !baseTitle.toLowerCase().includes(locLabel.toLowerCase())
            ? `${baseTitle} — ${locLabel}`
            : baseTitle;
        const advice =
          [props.adviceA, props.adviceB]
            .map((s) => s?.trim())
            .filter(Boolean)
            .join(". ") || null;
        const severity =
          props.isMajor || props.impactingNetwork ? "HIGH" : "MEDIUM";
        const expiresAt = parseOptionalTimestamp(props.end);
        if (expiresAt !== null && expiresAt < nowMs) continue;
        // 记录本次仍在 /open 活跃列表中的刷新时间，当事件从 /open 消失超过 30 分钟后自动清理
        const updatedAt = nowMs;

        hazardMap.set(id, {
          id,
          type: feed.defaultType,
          severity,
          lat,
          lng,
          headline,
          advice,
          expiresAt,
          updatedAt,
        });
      }
    } catch (err) {
      console.error(`[syncTrafficHazards] Failed feed ${feed.path}:`, err);
    }
  }

  const rows = Array.from(hazardMap.values());
  const statements: D1PreparedStatement[] = [];
  const ROWS_PER_STMT = 10; // 10 * 9 = 90 bindings <= 100
  for (let i = 0; i < rows.length; i += ROWS_PER_STMT) {
    const group = rows.slice(i, i + ROWS_PER_STMT);
    const placeholders = group
      .map(() => "(?, ?, ?, ?, ?, ?, ?, ?, ?)")
      .join(", ");
    const binds: Array<string | number | null> = [];
    for (const r of group) {
      binds.push(
        r.id,
        r.type,
        r.severity,
        r.lat,
        r.lng,
        r.headline,
        r.advice,
        r.expiresAt,
        r.updatedAt
      );
    }
    statements.push(
      env.DB.prepare(
        `INSERT INTO traffic_hazards (id, hazard_type, severity, lat, lng, headline, advice, expires_at, updated_at)
         VALUES ${placeholders}
         ON CONFLICT(id) DO UPDATE SET
           hazard_type = excluded.hazard_type,
           severity = excluded.severity,
           lat = excluded.lat,
           lng = excluded.lng,
           headline = excluded.headline,
           advice = excluded.advice,
           expires_at = excluded.expires_at,
           updated_at = excluded.updated_at`
      ).bind(...binds)
    );
  }

  await executeInChunks(env.DB, statements, 40);

  if (rows.length > 0) {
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
    `[syncTrafficHazards] Upserted ${rows.length} active NSW traffic hazards.`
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
  if (val === undefined || val === null || val === "") return null;
  if (typeof val === "number") return val > 1e11 ? val : val * 1000;
  const parsed = Date.parse(val);
  return Number.isNaN(parsed) ? null : parsed;
}
