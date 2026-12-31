import { Env } from "../types";
import { executeInChunks } from "./syncFuelCheck";
import { updateLiveOverlay } from "../services/saOverlayStore";

interface SaArcGisFeature {
  id?: string | number;
  geometry?: {
    type?: string;
    coordinates?: unknown;
  };
  properties?: Record<string, unknown>;
}

interface SaArcGisCollection {
  features?: SaArcGisFeature[];
}

const TRAFFIC_SA_LAYERS: Array<{ url: string; defaultType: string }> = [
  {
    // Layer 0: Live Traffic SA Incidents & Hazards
    url: "https://dit-cms-prod.geohub.sa.gov.au/arcgis/rest/services/TrafficSATime_OpenData/TrafficSATime_OpenData/MapServer/0/query?where=1%3D1&outFields=*&outSR=4326&f=geojson",
    defaultType: "ACCIDENT",
  },
  {
    // Layer 2: Live Traffic SA Road Closures & Detours
    url: "https://dit-cms-prod.geohub.sa.gov.au/arcgis/rest/services/TrafficSATime_OpenData/TrafficSATime_OpenData/MapServer/2/query?where=1%3D1&outFields=*&outSR=4326&f=geojson",
    defaultType: "CLOSURE",
  },
];

function stripHtmlTags(raw: string): string {
  return raw
    .replace(/<[^>]+>/g, " ")
    .replace(/\s+/g, " ")
    .trim();
}

function pickProp(props: Record<string, unknown>, keys: string[]): string {
  for (const k of keys) {
    const v = props[k] ?? props[k.toLowerCase()] ?? props[k.toUpperCase()];
    if (v !== undefined && v !== null) {
      const s = stripHtmlTags(String(v));
      if (s) return s;
    }
  }
  return "";
}

export function classifyTrafficSaFeature(
  props: Record<string, unknown>,
  fallbackType: string
): { type: string; severity: string; headline: string; advice: string | null } {
  const recType = pickProp(props, ["rec_type", "plot_type", "category", "event_type", "type"]);
  const desc = pickProp(props, ["description", "plot_details", "public_message", "comments", "headline"]);
  const road = pickProp(props, ["local_road", "local_road_name", "road_name", "road"]);
  const sideStreet = pickProp(props, ["side_street", "start_side_street_name1"]);
  const suburb = pickProp(props, ["suburb", "start_suburb", "locality"]);
  const impact = pickProp(props, ["traffic_impact", "restrictions", "advice", "no_lanes_closed"]);

  const combinedLower = `${recType} ${desc}`.toLowerCase();
  const type =
    combinedLower.includes("crash") ||
    combinedLower.includes("accident") ||
    combinedLower.includes("breakdown") ||
    combinedLower.includes("incident") ||
    combinedLower.includes("hazard")
      ? "ACCIDENT"
      : combinedLower.includes("flood") || combinedLower.includes("water")
        ? "FLOOD"
        : combinedLower.includes("fire") || combinedLower.includes("smoke")
          ? "FIRE"
          : combinedLower.includes("clos") || fallbackType === "CLOSURE"
            ? "CLOSURE"
            : "ROADWORK";

  const severity =
    type === "ACCIDENT" ||
    type === "CLOSURE" ||
    type === "FIRE" ||
    type === "FLOOD" ||
    combinedLower.includes("major")
      ? "HIGH"
      : "MEDIUM";

  const roadLabel = sideStreet && road ? `${road} (${sideStreet})` : road;
  const locPrefix = [roadLabel, suburb].filter(Boolean).join(", ");
  const coreTitle = desc || recType || `Traffic SA ${type.toLowerCase()} alert`;
  const headline =
    locPrefix && !coreTitle.toLowerCase().includes((road || "__").toLowerCase())
      ? `[SA] ${locPrefix}: ${coreTitle}`
      : `[SA] ${coreTitle}`;

  return {
    type,
    severity,
    headline: headline.slice(0, 220),
    advice: impact && impact !== "[]" ? impact.slice(0, 240) : null,
  };
}

/**
 * 定时任务：免 Key 同步南澳交通局 (DIT Traffic SA) 官方开放 ArcGIS GeoJSON 实时事故、危险与封路图层。
 */
export async function syncSaTrafficHazardsJob(env: Env): Promise<void> {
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

  for (const layer of TRAFFIC_SA_LAYERS) {
    try {
      const res = await fetch(layer.url, {
        headers: {
          Accept: "application/geo+json, application/json",
          "User-Agent":
            "AU-PHEV-CoPilot-Worker/0.3 (+https://au-phev-copilot-worker.pcdogr.workers.dev)",
        },
      });
      if (!res.ok) {
        console.warn(`[syncSaTrafficHazards] Layer HTTP ${res.status}: ${layer.url}`);
        continue;
      }

      const geojson = (await res.json()) as SaArcGisCollection;
      for (const feat of geojson.features ?? []) {
        const props = feat.properties ?? {};
        let coords = extractFirstLngLat(feat.geometry?.coordinates);
        if (!coords) {
          const propLat = Number(props.latitude ?? props.LATITUDE);
          const propLng = Number(props.longitude ?? props.LONGITUDE);
          if (Number.isFinite(propLat) && Number.isFinite(propLng)) {
            coords = [propLng, propLat];
          }
        }
        if (!coords) continue;
        const [lng, lat] = coords;
        if (lat < -39.0 || lat > -25.0 || lng < 128.0 || lng > 142.0) continue;

        const rawId =
          props.incident_id ??
          props.INCIDENT_ID ??
          props.ESRI_OID ??
          props.OBJECTID ??
          props.roadworks_and_incidents_id ??
          feat.id ??
          `${lat.toFixed(4)}_${lng.toFixed(4)}`;

        const endRaw = props.end_date ?? props.END_DATE ?? null;
        const expiresAt = parseArcGisTimestamp(endRaw);
        if (expiresAt !== null && expiresAt < nowMs) continue;

        const classified = classifyTrafficSaFeature(props, layer.defaultType);
        const id = `sa_dit_${layer.defaultType.toLowerCase()}_${String(rawId).slice(0, 48)}`;

        hazardMap.set(id, {
          id,
          type: classified.type,
          severity: classified.severity,
          lat,
          lng,
          headline: classified.headline,
          advice: classified.advice,
          expiresAt,
          updatedAt: nowMs,
        });
      }
    } catch (err) {
      console.warn("[syncSaTrafficHazards] Failed layer fetch:", err);
    }
  }

  const rows = Array.from(hazardMap.values());
  await updateLiveOverlay(env, { saHazards: rows }).catch((err) =>
    console.warn("[syncSaTrafficHazards] R2 overlay write warning:", err)
  );

  try {
    const existingRes = await env.DB.prepare(
      `SELECT id, headline, severity, advice FROM traffic_hazards WHERE id LIKE 'sa_dit_%'`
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
    const ROWS_PER_STMT = 10;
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

    for (const oldId of removedIds) {
      statements.push(
        env.DB.prepare(`DELETE FROM traffic_hazards WHERE id = ?`).bind(oldId)
      );
    }

    await executeInChunks(env.DB, statements, 40);
    console.log(
      `[syncSaTrafficHazards] Active SA hazards=${rows.length} (D1 delta writes=${changedRows.length}, removed=${removedIds.length}).`
    );
  } catch (err) {
    console.warn(
      `[syncSaTrafficHazards] D1 write skipped (${rows.length} SA hazards served via R2 overlay):`,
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

function parseArcGisTimestamp(val: unknown): number | null {
  if (val === undefined || val === null || val === "") return null;
  if (typeof val === "number" && Number.isFinite(val)) {
    return val > 1e11 ? val : val * 1000;
  }
  if (typeof val === "string") {
    const parsed = Date.parse(val);
    return Number.isNaN(parsed) ? null : parsed;
  }
  return null;
}
