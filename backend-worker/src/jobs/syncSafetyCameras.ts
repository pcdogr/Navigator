import { Env, LatLng } from "../types";
import { haversineKm, toDeg, toRad } from "../utils/geo";
import { executeInChunks } from "./syncFuelCheck";
import {
  OverlayAlertPointItem,
  SA_BUILTIN_ALERT_POINTS,
  updateLiveOverlay,
} from "../services/saOverlayStore";

interface OverpassElement {
  type: "node" | "way" | "relation";
  id: number;
  lat?: number;
  lon?: number;
  center?: { lat: number; lon: number };
  tags?: Record<string, string>;
  members?: Array<{
    type: string;
    ref: number;
    role: string;
    lat?: number;
    lon?: number;
    geometry?: Array<{ lat: number; lon: number }>;
  }>;
}

interface OverpassResponse {
  elements?: OverpassElement[];
}

const OVERPASS_ENDPOINTS = [
  "https://overpass-api.de/api/interpreter",
  "https://overpass.kumi.systems/api/interpreter",
];

/**
 * 精选新州北岸至昆士兰黄金海岸/布里斯班 M1 Pacific Motorway 高罚款手机/安全带抓拍与区间测速核心门架，
 * 与 OpenStreetMap 全澳 2,000+ 真实测速/闯红灯摄像头融合互补。
 */
export const CURATED_NSW_QLD_M1_ALERTS: OverlayAlertPointItem[] = [
  // NSW M1 North Coast Corridor (Newcastle -> Taree -> Port Macquarie -> Coffs -> Ballina -> Tweed Heads)
  { id: "nsw_m1_hexham", type: "RED_LIGHT_SPEED", state: "NSW", lat: -32.8286, lng: 151.6819, speedLimitKmh: 80, headingDeg: null, roadName: "Maitland Rd / Pacific Hwy, Hexham", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_karuah_mpdc", type: "PHONE_SEATBELT", state: "NSW", lat: -32.6532, lng: 151.9648, speedLimitKmh: 110, headingDeg: null, roadName: "M1 Pacific Hwy, Karuah Bypass (MPDC)", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_bulahdelah", type: "FIXED_SPEED", state: "NSW", lat: -32.4065, lng: 152.2102, speedLimitKmh: 100, headingDeg: null, roadName: "M1 Pacific Hwy, Bulahdelah", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_taree_p2p_s", type: "P2P_START", state: "NSW", lat: -31.9684, lng: 152.4639, speedLimitKmh: 110, headingDeg: 22.0, roadName: "M1 Pacific Hwy P2P Start, Purfleet (Taree)", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_taree_p2p_e", type: "P2P_END", state: "NSW", lat: -31.8325, lng: 152.5480, speedLimitKmh: 110, headingDeg: 25.0, roadName: "M1 Pacific Hwy P2P End, Coopernook", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_kew_p2p_s", type: "P2P_START", state: "NSW", lat: -31.6390, lng: 152.7365, speedLimitKmh: 110, headingDeg: 20.0, roadName: "M1 Pacific Hwy P2P Start, Kew", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_portmac_p2p_e", type: "P2P_END", state: "NSW", lat: -31.5156, lng: 152.7947, speedLimitKmh: 110, headingDeg: 18.0, roadName: "M1 Pacific Hwy P2P End, Herons Creek (Port Macquarie)", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_portmac_mpdc", type: "PHONE_SEATBELT", state: "NSW", lat: -31.4465, lng: 152.8342, speedLimitKmh: 110, headingDeg: null, roadName: "M1 Pacific Hwy & Oxley Hwy, Port Macquarie (MPDC)", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_kempsey_bypass", type: "PHONE_SEATBELT", state: "NSW", lat: -31.0765, lng: 152.8590, speedLimitKmh: 110, headingDeg: null, roadName: "M1 Pacific Hwy, Kempsey Macleay Bridge (MPDC)", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_macksville", type: "FIXED_SPEED", state: "NSW", lat: -30.7068, lng: 152.9218, speedLimitKmh: 110, headingDeg: null, roadName: "M1 Pacific Hwy, Macksville Bypass", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_coffs_s", type: "FIXED_SPEED", state: "NSW", lat: -30.3342, lng: 153.0955, speedLimitKmh: 80, headingDeg: null, roadName: "Pacific Hwy, Boambee / Coffs Harbour South", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_coffs_cbd", type: "RED_LIGHT_SPEED", state: "NSW", lat: -30.2962, lng: 153.1142, speedLimitKmh: 60, headingDeg: null, roadName: "Pacific Hwy & Bray St, Coffs Harbour", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_coffs_korora", type: "FIXED_SPEED", state: "NSW", lat: -30.2580, lng: 153.1385, speedLimitKmh: 80, headingDeg: null, roadName: "Pacific Hwy, Korora (Big Banana North)", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_woolgoolga", type: "PHONE_SEATBELT", state: "NSW", lat: -29.9545, lng: 153.1995, speedLimitKmh: 110, headingDeg: null, roadName: "M1 Pacific Hwy, Halfway Creek / Woolgoolga (MPDC)", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_harwood", type: "FIXED_SPEED", state: "NSW", lat: -29.4265, lng: 153.2435, speedLimitKmh: 100, headingDeg: null, roadName: "M1 Pacific Mwy, Harwood Clarence River Bridge", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_woodburn", type: "MOBILE_ZONE", state: "NSW", lat: -29.0715, lng: 153.3412, speedLimitKmh: 110, headingDeg: null, roadName: "M1 Pacific Mwy, Woodburn / Broadwater", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_ballina_mpdc", type: "PHONE_SEATBELT", state: "NSW", lat: -28.8385, lng: 153.5290, speedLimitKmh: 110, headingDeg: null, roadName: "M1 Pacific Mwy, Ballina Bypass (MPDC)", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_knockrow", type: "FIXED_SPEED", state: "NSW", lat: -28.7425, lng: 153.5322, speedLimitKmh: 110, headingDeg: null, roadName: "M1 Pacific Mwy, Knockrow / Macadamia Castle", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_ewingsdale", type: "PHONE_SEATBELT", state: "NSW", lat: -28.6345, lng: 153.5485, speedLimitKmh: 110, headingDeg: null, roadName: "M1 Pacific Mwy, Ewingsdale Byron Bay Exit (MPDC)", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_cudgera", type: "FIXED_SPEED", state: "NSW", lat: -28.3740, lng: 153.5210, speedLimitKmh: 110, headingDeg: null, roadName: "M1 Pacific Mwy, Cudgera Creek / Sleepy Hollow", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_sexton_hill", type: "FIXED_SPEED", state: "NSW", lat: -28.2215, lng: 153.5355, speedLimitKmh: 90, headingDeg: null, roadName: "M1 Pacific Mwy, Sexton Hill / Banora Point", sourceUpdatedAt: 1798760000000 },
  { id: "nsw_m1_tweed_tunnel", type: "FIXED_SPEED", state: "NSW", lat: -28.1725, lng: 153.5190, speedLimitKmh: 90, headingDeg: null, roadName: "M1 Tugun Bypass Tunnel Approach, Tweed Heads West", sourceUpdatedAt: 1798760000000 },

  // Queensland (QLD) M1 Pacific Motorway (Tugun -> Gold Coast -> Coomera -> Logan -> Brisbane -> Sunshine Coast)
  // Note: QLD mobile phone & seatbelt cameras carry >$1,200 fine + 4 demerits!
  { id: "qld_m1_tugun_tunnel", type: "FIXED_SPEED", state: "QLD", lat: -28.1520, lng: 153.5035, speedLimitKmh: 90, headingDeg: null, roadName: "M1 Pacific Mwy, Tugun Bypass Tunnel (QLD)", sourceUpdatedAt: 1798760000000 },
  { id: "qld_m1_currumbin_mpdc", type: "PHONE_SEATBELT", state: "QLD", lat: -28.1365, lng: 153.4715, speedLimitKmh: 100, headingDeg: null, roadName: "M1 Pacific Mwy, Currumbin Creek Gantry (QLD Phone/Seatbelt)", sourceUpdatedAt: 1798760000000 },
  { id: "qld_m1_varsity_lakes", type: "FIXED_SPEED", state: "QLD", lat: -28.0885, lng: 153.4055, speedLimitKmh: 100, headingDeg: null, roadName: "M1 Pacific Mwy, Varsity Lakes / Robina", sourceUpdatedAt: 1798760000000 },
  { id: "qld_m1_mudgeeraba_mpdc", type: "PHONE_SEATBELT", state: "QLD", lat: -28.0680, lng: 153.3812, speedLimitKmh: 100, headingDeg: null, roadName: "M1 Pacific Mwy, Mudgeeraba / Merrimac (QLD Phone/Seatbelt)", sourceUpdatedAt: 1798760000000 },
  { id: "qld_m1_nerang", type: "FIXED_SPEED", state: "QLD", lat: -27.9942, lng: 153.3448, speedLimitKmh: 110, headingDeg: null, roadName: "M1 Pacific Mwy, Nerang", sourceUpdatedAt: 1798760000000 },
  { id: "qld_gc_hwy_broadbeach", type: "RED_LIGHT_SPEED", state: "QLD", lat: -28.0305, lng: 153.4310, speedLimitKmh: 60, headingDeg: null, roadName: "Gold Coast Hwy & Hooker Blvd, Broadbeach", sourceUpdatedAt: 1798760000000 },
  { id: "qld_gc_hwy_southport", type: "FIXED_SPEED", state: "QLD", lat: -27.9685, lng: 153.4125, speedLimitKmh: 60, headingDeg: null, roadName: "Gold Coast Hwy, Southport", sourceUpdatedAt: 1798760000000 },
  { id: "qld_m1_helensvale", type: "FIXED_SPEED", state: "QLD", lat: -27.9168, lng: 153.3325, speedLimitKmh: 110, headingDeg: null, roadName: "M1 Pacific Mwy, Helensvale / Oxenford", sourceUpdatedAt: 1798760000000 },
  { id: "qld_m1_coomera_mpdc", type: "PHONE_SEATBELT", state: "QLD", lat: -27.8555, lng: 153.3142, speedLimitKmh: 110, headingDeg: null, roadName: "M1 Pacific Mwy, Coomera Overpass (QLD Phone/Seatbelt)", sourceUpdatedAt: 1798760000000 },
  { id: "qld_m1_ormeau", type: "MOBILE_ZONE", state: "QLD", lat: -27.7815, lng: 153.2580, speedLimitKmh: 110, headingDeg: null, roadName: "M1 Pacific Mwy, Ormeau / Yatala Enforcement Zone", sourceUpdatedAt: 1798760000000 },
  { id: "qld_m1_loganholme_fixed", type: "FIXED_SPEED", state: "QLD", lat: -27.6845, lng: 153.1912, speedLimitKmh: 100, headingDeg: null, roadName: "M1 Pacific Mwy, Loganholme / Beenleigh", sourceUpdatedAt: 1798760000000 },
  { id: "qld_m1_daisy_hill_mpdc", type: "PHONE_SEATBELT", state: "QLD", lat: -27.6322, lng: 153.1538, speedLimitKmh: 100, headingDeg: null, roadName: "M1 Pacific Mwy, Daisy Hill / Springwood (QLD Phone/Seatbelt)", sourceUpdatedAt: 1798760000000 },
  { id: "qld_m1_eight_mile_plains", type: "FIXED_SPEED", state: "QLD", lat: -27.5785, lng: 153.1055, speedLimitKmh: 100, headingDeg: null, roadName: "M1 Pacific Mwy, Eight Mile Plains", sourceUpdatedAt: 1798760000000 },
  { id: "qld_m1_tarragindi", type: "FIXED_SPEED", state: "QLD", lat: -27.5235, lng: 153.0585, speedLimitKmh: 100, headingDeg: null, roadName: "M3 Pacific Mwy, Tarragindi / Greenslopes", sourceUpdatedAt: 1798760000000 },
];

/**
 * 按澳洲各州边界（精确刻画新昆州界 Tweed Heads / Coolangatta / Macintyre River -28.168° ~ -29.0°）推断点位所属州码。
 */
export function inferAustralianState(lat: number, lng: number): string {
  if (lng < 129.0) return "WA";
  if (lat < -39.5) return "TAS";
  if (lng >= 129.0 && lng < 141.0) {
    return lat > -26.0 ? "NT" : "SA";
  }
  // ACT enclave inside NSW
  if (lat >= -35.92 && lat <= -35.12 && lng >= 148.76 && lng <= 149.4) {
    return "ACT";
  }
  // QLD / NSW border (~-29.0° west of 149°E, stepping north to -28.168° at Point Danger / Gold Coast Airport)
  if (lng >= 138.0) {
    const qldBorderLat =
      lng >= 153.35
        ? -28.168 // Tweed Heads (-28.175 NSW) vs Coolangatta (-28.165 QLD)
        : lng >= 152.3
          ? -28.35
          : lng >= 149.0
            ? -28.9
            : -29.0;
    if (lat > qldBorderLat) {
      return "QLD";
    }
  }
  // VIC / NSW approximate Murray River boundary
  if (lng >= 141.0 && lng < 150.0) {
    const vicBorderLat =
      lng < 143.5
        ? -34.8
        : lng < 146.5
          ? -36.0
          : -36.6;
    if (lat < vicBorderLat) {
      return "VIC";
    }
  }
  return "NSW";
}

export function parseMaxspeedKmh(raw?: string | null): number | null {
  if (!raw) return null;
  const m = raw.trim().match(/^(\d{2,3})/);
  if (!m) return null;
  const v = Number(m[1]);
  return v >= 20 && v <= 130 ? v : null;
}

function computeBearingDeg(from: LatLng, to: LatLng): number {
  const lat1 = toRad(from.lat);
  const lat2 = toRad(to.lat);
  const dLng = toRad(to.lng - from.lng);
  const y = Math.sin(dLng) * Math.cos(lat2);
  const x =
    Math.cos(lat1) * Math.sin(lat2) -
    Math.sin(lat1) * Math.cos(lat2) * Math.cos(dLng);
  return Number(((toDeg(Math.atan2(y, x)) + 360.0) % 360.0).toFixed(1));
}

function extractMemberCoord(
  member?: {
    lat?: number;
    lon?: number;
    geometry?: Array<{ lat: number; lon: number }>;
  },
  pickEnd = false
): LatLng | null {
  if (!member) return null;
  if (typeof member.lat === "number" && typeof member.lon === "number") {
    return { lat: member.lat, lng: member.lon };
  }
  const geom = member.geometry;
  if (Array.isArray(geom) && geom.length > 0) {
    const pt = pickEnd ? geom[geom.length - 1] : geom[0];
    if (typeof pt?.lat === "number" && typeof pt?.lon === "number") {
      return { lat: pt.lat, lng: pt.lon };
    }
  }
  return null;
}

function classifyOsmCameraType(tags: Record<string, string>): string {
  const enf = (tags.enforcement || "").toLowerCase();
  const name = `${tags.name || ""} ${tags.description || ""} ${tags["camera:type"] || ""}`.toLowerCase();
  if (enf.includes("traffic_signals") || name.includes("red light") || name.includes("red-light")) {
    return "RED_LIGHT_SPEED";
  }
  if (name.includes("phone") || name.includes("seatbelt") || name.includes("mobile phone")) {
    return "PHONE_SEATBELT";
  }
  if (name.includes("school")) {
    return "SCHOOL_ZONE";
  }
  if (name.includes("mobile")) {
    return "MOBILE_ZONE";
  }
  return "FIXED_SPEED";
}

/**
 * 同步全澳 (NSW / QLD / SA / VIC / ACT / WA / TAS / NT) 2,000+ 真实测速与红灯执法摄像头 + 精选东海岸/南澳 MPDC 手机抓拍与区间测速。
 * 注意：仅从 OSM `type=enforcement` 关系的 `from -> device/to` 拓扑提取真实车辆行驶方向角，
 * 绝不盲信单节点 `direction`（镜头朝向往往与车流相反 180°），彻底杜绝方向反转导致的漏报！
 */
export async function syncSafetyCamerasJob(env: Env): Promise<number> {
  const query =
    '[out:json][timeout:30];(node["highway"="speed_camera"](-44.0,112.0,-10.0,154.5);relation["type"="enforcement"](-44.0,112.0,-10.0,154.5););out body geom;';

  let elements: OverpassElement[] = [];
  for (const endpoint of OVERPASS_ENDPOINTS) {
    try {
      const res = await fetch(endpoint, {
        method: "POST",
        headers: {
          "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
          Accept: "application/json",
          "User-Agent":
            "AU-PHEV-CoPilot-Worker/0.4 (+https://au-phev-copilot-worker.pcdogr.workers.dev)",
        },
        body: `data=${encodeURIComponent(query)}`,
      });
      if (res.ok) {
        const data = (await res.json()) as OverpassResponse;
        if (Array.isArray(data.elements) && data.elements.length > 100) {
          elements = data.elements;
          break;
        }
      }
    } catch (err) {
      console.warn(`[syncSafetyCameras] Overpass ${endpoint} warning:`, err);
    }
  }

  const nowMs = Date.now();
  const mergedPoints: OverlayAlertPointItem[] = [];

  // 1. 先放入高优先级精选点位（含配对 P2P_START / P2P_END 与 NSW/QLD/SA 手机安全带门架）
  for (const curated of [...SA_BUILTIN_ALERT_POINTS, ...CURATED_NSW_QLD_M1_ALERTS]) {
    mergedPoints.push({ ...curated, sourceUpdatedAt: nowMs });
  }

  // 2. 先解析 OSM `type=enforcement` 关系（具备精确的 `from -> device/to` 车流行驶航向角）
  const deviceNodeHandledByRelation = new Set<number>();
  for (const el of elements) {
    if (el.type !== "relation") continue;
    const tags = el.tags ?? {};
    const enf = (tags.enforcement || "").toLowerCase();
    if (
      enf &&
      !enf.includes("maxspeed") &&
      !enf.includes("traffic_signals") &&
      !enf.includes("average_speed") &&
      !enf.includes("mindistance")
    ) {
      continue;
    }

    const members = el.members ?? [];
    const deviceMember = members.find((m) => m.role === "device");
    const fromMember = members.find((m) => m.role === "from");
    const toMember = members.find((m) => m.role === "to");

    if (deviceMember?.type === "node" && typeof deviceMember.ref === "number") {
      deviceNodeHandledByRelation.add(deviceMember.ref);
    }

    const devPos =
      extractMemberCoord(deviceMember) ||
      extractMemberCoord(toMember) ||
      extractMemberCoord(fromMember, true);
    if (!devPos) continue;
    if (devPos.lat < -44.5 || devPos.lat > -9.5 || devPos.lng < 112.0 || devPos.lng > 154.5) {
      continue;
    }

    const fromPos = extractMemberCoord(fromMember);
    const toPos = extractMemberCoord(toMember, true);
    let headingDeg: number | null = null;
    if (fromPos && haversineKm(fromPos, devPos) >= 0.008) {
      headingDeg = computeBearingDeg(fromPos, devPos);
    } else if (fromPos && toPos && haversineKm(fromPos, toPos) >= 0.008) {
      headingDeg = computeBearingDeg(fromPos, toPos);
    }

    const state = inferAustralianState(devPos.lat, devPos.lng);
    const type = classifyOsmCameraType(tags);
    const speedLimitKmh = parseMaxspeedKmh(tags.maxspeed);
    const roadName =
      tags.name ||
      tags.description ||
      tags[" addr:street"] ||
      `${state} Safety Camera #${el.id}`;

    mergedPoints.push({
      id: `osm_rel_${el.id}`,
      type,
      state,
      lat: Number(devPos.lat.toFixed(6)),
      lng: Number(devPos.lng.toFixed(6)),
      speedLimitKmh,
      headingDeg,
      roadName: roadName.slice(0, 120),
      sourceUpdatedAt: nowMs,
    });
  }

  // 3. 解析独立 `highway=speed_camera` 节点（不采信可能有 180° 镜头反转歧义的裸 `direction` 字段）
  for (const el of elements) {
    if (el.type !== "node" || deviceNodeHandledByRelation.has(el.id)) continue;
    const lat = el.lat;
    const lng = el.lon;
    if (
      typeof lat !== "number" ||
      typeof lng !== "number" ||
      lat < -44.5 ||
      lat > -9.5 ||
      lng < 112.0 ||
      lng > 154.5
    ) {
      continue;
    }
    const tags = el.tags ?? {};
    const state = inferAustralianState(lat, lng);
    const type = classifyOsmCameraType(tags);
    const speedLimitKmh = parseMaxspeedKmh(tags.maxspeed);
    const roadName =
      tags.name ||
      tags.description ||
      tags.ref ||
      `${state} Speed Camera #${el.id}`;

    mergedPoints.push({
      id: `osm_node_${el.id}`,
      type,
      state,
      lat: Number(lat.toFixed(6)),
      lng: Number(lng.toFixed(6)),
      speedLimitKmh,
      headingDeg: null,
      roadName: roadName.slice(0, 120),
      sourceUpdatedAt: nowMs,
    });
  }

  // 4. 空间去重：若 30 米内已存在同类型且方向兼容的精选/关系点位，则跳过重复节点防止同一门架双报
  const deduped: OverlayAlertPointItem[] = [];
  for (const cand of mergedPoints) {
    const isDup = deduped.some((ex) => {
      if (Math.abs(ex.lat - cand.lat) > 0.00035 || Math.abs(ex.lng - cand.lng) > 0.00035) {
        return false;
      }
      const distMeters = haversineKm(ex, cand) * 1000.0;
      if (distMeters > 30.0) return false;
      if (ex.headingDeg !== null && cand.headingDeg !== null) {
        const diff = Math.abs(ex.headingDeg - cand.headingDeg) % 360.0;
        const angle = diff > 180.0 ? 360.0 - diff : diff;
        return angle <= 45.0;
      }
      return true;
    });
    if (!isDup) {
      deduped.push(cand);
    }
  }

  // 5. 同步保存至 R2 实时快照与 D1 差异化入库
  await updateLiveOverlay(env, { alertPoints: deduped }).catch((err) =>
    console.warn("[syncSafetyCameras] R2 overlay write warning:", err)
  );

  try {
    const existingRes = await env.DB.prepare(
      `SELECT id, alert_type AS type, state, speed_limit_kmh AS speedLimitKmh FROM static_alert_points`
    ).all<{ id: string; type: string; state: string; speedLimitKmh: number | null }>();
    const existingMap = new Map((existingRes.results ?? []).map((e) => [e.id, e]));

    const changed = deduped.filter((pt) => {
      const prev = existingMap.get(pt.id);
      if (!prev) return true;
      return (
        prev.type !== pt.type ||
        prev.state !== pt.state ||
        prev.speedLimitKmh !== pt.speedLimitKmh
      );
    });

    const stmts: D1PreparedStatement[] = [];
    const ROWS_PER_STMT = 10; // 10 * 9 = 90 bindings <= 100
    for (let i = 0; i < changed.length; i += ROWS_PER_STMT) {
      const group = changed.slice(i, i + ROWS_PER_STMT);
      const placeholders = group
        .map(() => "(?, ?, ?, ?, ?, ?, ?, ?, ?)")
        .join(", ");
      const binds: Array<string | number | null> = [];
      for (const r of group) {
        binds.push(
          r.id,
          r.type,
          r.state,
          r.lat,
          r.lng,
          r.speedLimitKmh,
          r.headingDeg,
          r.roadName,
          r.sourceUpdatedAt
        );
      }
      stmts.push(
        env.DB.prepare(
          `INSERT INTO static_alert_points (id, alert_type, state, lat, lng, speed_limit_kmh, heading_deg, road_name, updated_at)
           VALUES ${placeholders}
           ON CONFLICT(id) DO UPDATE SET
             alert_type = excluded.alert_type,
             state = excluded.state,
             lat = excluded.lat,
             lng = excluded.lng,
             speed_limit_kmh = excluded.speed_limit_kmh,
             heading_deg = excluded.heading_deg,
             road_name = excluded.road_name,
             updated_at = excluded.updated_at`
        ).bind(...binds)
      );
    }

    await executeInChunks(env.DB, stmts, 40);
    console.log(
      `[syncSafetyCameras] Total AU cameras=${deduped.length} (D1 delta writes=${changed.length}).`
    );
  } catch (err) {
    console.warn("[syncSafetyCameras] D1 write deferred (R2 overlay active):", err);
  }

  return deduped.length;
}
