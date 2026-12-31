import { Env } from "../types";
import { executeInChunks } from "./syncFuelCheck";
import { updateLiveOverlay } from "../services/saOverlayStore";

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
  const tfnswKey = (env.TFNSW_API_KEY || "").trim();
  if (!tfnswKey) {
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
            Authorization: `apikey ${tfnswKey}`,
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
  await updateLiveOverlay(env, { nswHazards: rows }).catch((err) =>
    console.warn("[syncTrafficHazards] R2 overlay write warning:", err)
  );

  // 差异化写入 D1：仅对新增、内容变更或已解除消失的事件执行写入，节省 99% D1 免费行写入配额
  try {
    const existingRes = await env.DB.prepare(
      `SELECT id, headline, severity, advice FROM traffic_hazards WHERE id LIKE 'tfnsw_%'`
    ).all<{ id: string; headline: string; severity: string; advice: string | null }>();
    const existingMap = new Map((existingRes.results ?? []).map((e) => [e.id, e]));

    const changedRows = rows.filter((r) => {
      const prev = existingMap.get(r.id);
      if (!prev) return true;
      return (
        prev.headline !== r.headline ||
        prev.severity !== r.severity ||
        prev.advice !== r.advice
      );
    });

    const activeIds = new Set(rows.map((r) => r.id));
    const removedIds = Array.from(existingMap.keys()).filter((id) => !activeIds.has(id));

    const statements: D1PreparedStatement[] = [];
    const ROWS_PER_STMT = 10; // 10 * 9 = 90 bindings <= 100
    for (let i = 0; i < changedRows.length; i += ROWS_PER_STMT) {
      const group = changedRows.slice(i, i + ROWS_PER_STMT);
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

    if (rows.length > 0) {
      for (const oldId of removedIds) {
        statements.push(
          env.DB.prepare(`DELETE FROM traffic_hazards WHERE id = ?`).bind(oldId)
        );
      }
    }

    await executeInChunks(env.DB, statements, 40);
    console.log(
      `[syncTrafficHazards] Active NSW hazards=${rows.length} (D1 delta writes=${changedRows.length}, removed=${removedIds.length}).`
    );
  } catch (err) {
    console.warn(
      `[syncTrafficHazards] D1 write skipped (${rows.length} NSW hazards served via R2 overlay):`,
      err
    );
  }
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
