import { LatLng } from "../types";

const EARTH_RADIUS_KM = 6371.0;

export function toRad(deg: number): number {
  return (deg * Math.PI) / 180.0;
}

export function toDeg(rad: number): number {
  return (rad * 180.0) / Math.PI;
}

export function haversineKm(a: LatLng, b: LatLng): number {
  const dLat = toRad(b.lat - a.lat);
  const dLng = toRad(b.lng - a.lng);
  const lat1 = toRad(a.lat);
  const lat2 = toRad(b.lat);
  const h =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLng / 2) ** 2;
  return 2 * EARTH_RADIUS_KM * Math.asin(Math.min(1.0, Math.sqrt(h)));
}

/**
 * Google Encoded Polyline 编码
 */
export function encodePolyline(points: LatLng[]): string {
  let prevLat = 0;
  let prevLng = 0;
  let result = "";

  for (const pt of points) {
    const lat = Math.round(pt.lat * 1e5);
    const lng = Math.round(pt.lng * 1e5);
    result += encodeSignedNumber(lat - prevLat);
    result += encodeSignedNumber(lng - prevLng);
    prevLat = lat;
    prevLng = lng;
  }
  return result;
}

function encodeSignedNumber(num: number): string {
  let sgnNum = num << 1;
  if (num < 0) {
    sgnNum = ~sgnNum;
  }
  let encoded = "";
  while (sgnNum >= 0x20) {
    encoded += String.fromCharCode((0x20 | (sgnNum & 0x1f)) + 63);
    sgnNum >>>= 5;
  }
  encoded += String.fromCharCode(sgnNum + 63);
  return encoded;
}

/**
 * Google Encoded Polyline 解码
 */
export function decodePolyline(encoded: string): LatLng[] {
  const points: LatLng[] = [];
  let index = 0;
  const len = encoded.length;
  let lat = 0;
  let lng = 0;

  while (index < len) {
    let b = 0;
    let shift = 0;
    let result = 0;
    do {
      b = encoded.charCodeAt(index++) - 63;
      result |= (b & 0x1f) << shift;
      shift += 5;
    } while (b >= 0x20 && index <= len);
    const dLat = (result & 1) !== 0 ? ~(result >> 1) : result >> 1;
    lat += dLat;

    shift = 0;
    result = 0;
    do {
      b = encoded.charCodeAt(index++) - 63;
      result |= (b & 0x1f) << shift;
      shift += 5;
    } while (b >= 0x20 && index <= len);
    const dLng = (result & 1) !== 0 ? ~(result >> 1) : result >> 1;
    lng += dLng;

    points.push({ lat: lat / 1e5, lng: lng / 1e5 });
  }
  return points;
}

export interface RouteProjection {
  perpKm: number;
  routeProgressKm: number;
  nearestPoint: LatLng;
  /**
   * 澳洲靠左行驶：若站点位于前进方向的右侧且距离主路较近（需跨对向车道右转进出），返回 true。
   */
  isRightHandSideOfTravel: boolean;
}

/**
 * 将候选站点投影到路线折线上，返回距路线最短垂直距离（km）、路线行进里程（km）与左右侧方位。
 */
export function projectPointOntoRoute(
  point: LatLng,
  routePoints: LatLng[]
): RouteProjection {
  if (routePoints.length === 0) {
    return {
      perpKm: Infinity,
      routeProgressKm: 0,
      nearestPoint: point,
      isRightHandSideOfTravel: false,
    };
  }
  if (routePoints.length === 1) {
    return {
      perpKm: haversineKm(point, routePoints[0]),
      routeProgressKm: 0,
      nearestPoint: routePoints[0],
      isRightHandSideOfTravel: false,
    };
  }

  let cumulativeKm = 0;
  let bestPerpKm = Infinity;
  let bestProgressKm = 0;
  let bestPoint: LatLng = routePoints[0];
  let bestIsRightSide = false;

  for (let i = 0; i < routePoints.length - 1; i++) {
    const a = routePoints[i];
    const b = routePoints[i + 1];
    const segLenKm = haversineKm(a, b);

    const midLatRad = toRad((a.lat + b.lat) / 2);
    const cosLat = Math.cos(midLatRad);

    // 局部平面近似（单位：度转千米比例一致）
    const vx = (b.lng - a.lng) * cosLat;
    const vy = b.lat - a.lat;
    const px = (point.lng - a.lng) * cosLat;
    const py = point.lat - a.lat;

    const segLenSq = vx * vx + vy * vy;
    const t =
      segLenSq > 1e-12
        ? Math.max(0, Math.min(1, (px * vx + py * vy) / segLenSq))
        : 0;

    const proj: LatLng = {
      lat: a.lat + t * (b.lat - a.lat),
      lng: a.lng + t * (b.lng - a.lng),
    };
    const distKm = haversineKm(point, proj);

    if (distKm < bestPerpKm) {
      bestPerpKm = distKm;
      bestProgressKm = cumulativeKm + t * segLenKm;
      bestPoint = proj;
      // 2D 叉乘 v x p: 向北行驶 (vx=0, vy>0) 时，东侧 (px>0) 为右侧 => vx*py - vy*px < 0
      const cross = vx * py - vy * px;
      bestIsRightSide = cross < -1e-7;
    }

    cumulativeKm += segLenKm;
  }

  return {
    perpKm: bestPerpKm,
    routeProgressKm: Number(bestProgressKm.toFixed(2)),
    nearestPoint: bestPoint,
    isRightHandSideOfTravel: bestIsRightSide,
  };
}

/**
 * 提取候选站在原路线前后各 anchorWindowKm (~8 km) 的局部锚点，用于局部真实绕路计算。
 */
export function extractLocalAnchors(
  routePoints: LatLng[],
  targetProgressKm: number,
  anchorWindowKm = 8.0
): { before: LatLng; after: LatLng; baseSegmentKm: number } {
  if (routePoints.length === 0) {
    throw new Error("routePoints must not be empty");
  }
  if (routePoints.length === 1) {
    return {
      before: routePoints[0],
      after: routePoints[0],
      baseSegmentKm: 0,
    };
  }

  const cumKm: number[] = [0];
  for (let i = 1; i < routePoints.length; i++) {
    cumKm.push(cumKm[i - 1] + haversineKm(routePoints[i - 1], routePoints[i]));
  }
  const totalKm = cumKm[cumKm.length - 1];
  const beforeKm = Math.max(0, targetProgressKm - anchorWindowKm);
  const afterKm = Math.min(totalKm, targetProgressKm + anchorWindowKm);

  return {
    before: interpolateAtKm(routePoints, cumKm, beforeKm),
    after: interpolateAtKm(routePoints, cumKm, afterKm),
    baseSegmentKm: Math.max(0, afterKm - beforeKm),
  };
}

function interpolateAtKm(
  pts: LatLng[],
  cumKm: number[],
  targetKm: number
): LatLng {
  if (targetKm <= 0) return pts[0];
  const lastIdx = pts.length - 1;
  if (targetKm >= cumKm[lastIdx]) return pts[lastIdx];

  for (let i = 0; i < lastIdx; i++) {
    const startKm = cumKm[i];
    const endKm = cumKm[i + 1];
    if (targetKm >= startKm && targetKm <= endKm) {
      const span = endKm - startKm;
      const ratio = span > 1e-9 ? (targetKm - startKm) / span : 0;
      return {
        lat: pts[i].lat + ratio * (pts[i + 1].lat - pts[i].lat),
        lng: pts[i].lng + ratio * (pts[i + 1].lng - pts[i].lng),
      };
    }
  }
  return pts[lastIdx];
}

export interface GeoBoundingBox {
  minLat: number;
  maxLat: number;
  minLng: number;
  maxLng: number;
}

export function computeRouteBoundingBox(
  routePoints: LatLng[],
  padKm: number
): GeoBoundingBox {
  let minLat = Infinity;
  let maxLat = -Infinity;
  let minLng = Infinity;
  let maxLng = -Infinity;

  for (const p of routePoints) {
    if (p.lat < minLat) minLat = p.lat;
    if (p.lat > maxLat) maxLat = p.lat;
    if (p.lng < minLng) minLng = p.lng;
    if (p.lng > maxLng) maxLng = p.lng;
  }

  const latPad = padKm / 111.0;
  const midLatRad = toRad((minLat + maxLat) / 2);
  const lngPad = padKm / Math.max(20.0, 111.0 * Math.cos(midLatRad));

  return {
    minLat: minLat - latPad,
    maxLat: maxLat + latPad,
    minLng: minLng - lngPad,
    maxLng: maxLng + lngPad,
  };
}

/**
 * 将长途路线（如悉尼 -> 黄金海岸 ~840 km）按指定里程窗口与每段 ~140 km 切分为紧凑的走廊子包围盒，
 * 避免单一巨型矩形导致 D1 LIMIT 被起点大城市市区油站占满而遗漏高速中后段城镇站点。
 */
export function computeSegmentedRouteBoundingBoxes(
  routePoints: LatLng[],
  padKm: number,
  segmentSpanKm = 140.0,
  minProgressKm?: number | null,
  maxProgressKm?: number | null,
  maxSegments = 8
): GeoBoundingBox[] {
  if (routePoints.length === 0) return [];
  if (routePoints.length === 1) {
    return [computeRouteBoundingBox(routePoints, padKm)];
  }

  const cumKm: number[] = [0];
  for (let i = 1; i < routePoints.length; i++) {
    cumKm.push(cumKm[i - 1] + haversineKm(routePoints[i - 1], routePoints[i]));
  }
  const totalKm = cumKm[cumKm.length - 1];
  if (totalKm <= 1.0) {
    return [computeRouteBoundingBox(routePoints, padKm)];
  }

  let startKm =
    typeof minProgressKm === "number" && Number.isFinite(minProgressKm)
      ? Math.max(0, minProgressKm)
      : 0;
  let endKm =
    typeof maxProgressKm === "number" &&
    Number.isFinite(maxProgressKm) &&
    maxProgressKm > 0
      ? Math.min(totalKm, maxProgressKm)
      : totalKm;

  // 若用户选择的补能区间超出了本趟短途总里程，自动回退为全段路线以防空结果
  if (startKm >= totalKm - 2.0 || endKm <= startKm + 1.0) {
    startKm = 0;
    endKm = totalKm;
  }

  const activeSpanKm = Math.max(1.0, endKm - startKm);
  const numSegments = Math.max(
    1,
    Math.min(maxSegments, Math.ceil(activeSpanKm / Math.max(30.0, segmentSpanKm)))
  );
  const stepKm = activeSpanKm / numSegments;

  const boxes: GeoBoundingBox[] = [];
  for (let s = 0; s < numSegments; s++) {
    const segStart = startKm + s * stepKm;
    const segEnd = s === numSegments - 1 ? endKm : startKm + (s + 1) * stepKm;

    const segPoints: LatLng[] = [
      interpolateAtKm(routePoints, cumKm, segStart),
      interpolateAtKm(routePoints, cumKm, (segStart + segEnd) / 2.0),
      interpolateAtKm(routePoints, cumKm, segEnd),
    ];
    for (let i = 0; i < routePoints.length; i++) {
      if (cumKm[i] > segStart && cumKm[i] < segEnd) {
        segPoints.push(routePoints[i]);
      }
    }
    boxes.push(computeRouteBoundingBox(segPoints, padKm));
  }

  return boxes;
}

export function computeMedian(values: number[]): number {
  if (values.length === 0) return 0;
  const sorted = [...values].sort((a, b) => a - b);
  const mid = Math.floor(sorted.length / 2);
  return sorted.length % 2 !== 0
    ? sorted[mid]
    : (sorted[mid - 1] + sorted[mid]) / 2.0;
}

/**
 * 物理电价红线公式：p_elec_max = (f_HEV * p_fuel * eta_chg) / e_EV
 */
export function computeEvPriceCeilingAudPerKwh(
  hevLPer100km: number,
  refFuelPriceAud: number,
  chargingEfficiency: number,
  evKwhPer100km: number
): number {
  const safeEta = chargingEfficiency > 0 ? chargingEfficiency : 0.9;
  const safeEv = Math.max(1.0, evKwhPer100km);
  return (hevLPer100km * refFuelPriceAud * safeEta) / safeEv;
}

/**
 * 按 Australia/Sydney 当地时间解析峰谷电价（如 peak_hours_local = "16:00-20:00"）
 */
export function resolveTariffAudPerKwh(
  tariff: {
    offPeakAudPerKwh: number;
    peakAudPerKwh: number;
    peakHoursLocal?: string | null;
  },
  now: Date = new Date()
): { priceAud: number; isPeak: boolean } {
  if (!tariff.peakHoursLocal || !tariff.peakHoursLocal.includes("-")) {
    return { priceAud: tariff.offPeakAudPerKwh, isPeak: false };
  }

  const [startStr, endStr] = tariff.peakHoursLocal.split("-");
  const startMin = parseHhMmToMinutes(startStr);
  const endMin = parseHhMmToMinutes(endStr);
  if (startMin === null || endMin === null) {
    return { priceAud: tariff.offPeakAudPerKwh, isPeak: false };
  }

  const sydneyTimeParts = new Intl.DateTimeFormat("en-AU", {
    timeZone: "Australia/Sydney",
    hour: "2-digit",
    minute: "2-digit",
    hourCycle: "h23",
  }).formatToParts(now);

  const hour = Number(
    sydneyTimeParts.find((p) => p.type === "hour")?.value ?? "12"
  );
  const minute = Number(
    sydneyTimeParts.find((p) => p.type === "minute")?.value ?? "0"
  );
  const currentMin = hour * 60 + minute;

  const isPeak =
    startMin <= endMin
      ? currentMin >= startMin && currentMin < endMin
      : currentMin >= startMin || currentMin < endMin;

  return {
    priceAud: isPeak ? tariff.peakAudPerKwh : tariff.offPeakAudPerKwh,
    isPeak,
  };
}

function parseHhMmToMinutes(hhmm: string): number | null {
  const parts = hhmm.trim().split(":");
  if (parts.length !== 2) return null;
  const h = Number(parts[0]);
  const m = Number(parts[1]);
  if (Number.isNaN(h) || Number.isNaN(m)) return null;
  return h * 60 + m;
}
