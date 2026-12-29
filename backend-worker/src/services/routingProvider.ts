import { Env, LatLng } from "../types";
import { decodePolyline, encodePolyline, haversineKm } from "../utils/geo";

export interface ComputedRoute {
  polyline: string;
  points: LatLng[];
  distanceKm: number;
  durationMin: number;
}

export interface DetourMetrics {
  deltaKm: number;
  deltaDetourMin: number;
}

export interface RoutingProvider {
  readonly name: string;
  computeBaseRoute(origin: LatLng, destination: LatLng): Promise<ComputedRoute>;
  computeDetour(
    before: LatLng,
    stop: LatLng,
    after: LatLng,
    baseSegmentKm: number
  ): Promise<DetourMetrics>;
}

/**
 * 几何兜底与本地无 Key 模拟算路器：
 * 对悉尼北岸 <-> 中央海岸 <-> 猎人谷 (M1 Pacific Motorway) 走廊内置真实高速折线锚点，
 * 其他任意起终点自动生成平滑插值折线与路网绕行系数 (x1.22)。
 */
export class MockRoutingProvider implements RoutingProvider {
  readonly name = "MOCK";

  async computeBaseRoute(
    origin: LatLng,
    destination: LatLng
  ): Promise<ComputedRoute> {
    const points = buildMockRouteWaypoints(origin, destination);
    let polyDistKm = 0;
    for (let i = 1; i < points.length; i++) {
      polyDistKm += haversineKm(points[i - 1], points[i]);
    }
    // 乘以路网曲率修正系数 1.15（多锚点折线已吸收主干弯曲）
    const distanceKm = Number(Math.max(0.5, polyDistKm * 1.15).toFixed(1));
    const avgSpeedKmh = distanceKm > 45 ? 76.0 : 48.0;
    const durationMin = Number(((distanceKm / avgSpeedKmh) * 60.0).toFixed(1));

    return {
      polyline: encodePolyline(points),
      points,
      distanceKm,
      durationMin,
    };
  }

  async computeDetour(
    before: LatLng,
    stop: LatLng,
    after: LatLng,
    baseSegmentKm: number
  ): Promise<DetourMetrics> {
    return estimateGeometricDetour(before, stop, after, baseSegmentKm);
  }
}

/**
 * TomTom Calculate Route API v1（支持实时路况，免信用卡免费额度 2,500 次/天）
 */
export class TomTomRoutingProvider implements RoutingProvider {
  readonly name = "TOMTOM";
  constructor(private readonly apiKey: string) {}

  async computeBaseRoute(
    origin: LatLng,
    destination: LatLng
  ): Promise<ComputedRoute> {
    const locs = `${origin.lat},${origin.lng}:${destination.lat},${destination.lng}`;
    const url = `https://api.tomtom.com/routing/1/calculateRoute/${encodeURIComponent(
      locs
    )}/json?key=${encodeURIComponent(
      this.apiKey
    )}&traffic=true&travelMode=car&routeType=fastest`;

    const res = await fetch(url);
    if (!res.ok) {
      throw new Error(`TomTom routing HTTP ${res.status}`);
    }
    const data = (await res.json()) as {
      routes?: Array<{
        summary: { lengthInMeters: number; travelTimeInSeconds: number };
        legs: Array<{ points: Array<{ latitude: number; longitude: number }> }>;
      }>;
    };
    const route = data.routes?.[0];
    if (!route) {
      throw new Error("TomTom returned no routes");
    }

    const points: LatLng[] = [];
    for (const leg of route.legs) {
      for (const p of leg.points) {
        points.push({ lat: p.latitude, lng: p.longitude });
      }
    }

    return {
      polyline: encodePolyline(points),
      points,
      distanceKm: Number((route.summary.lengthInMeters / 1000.0).toFixed(2)),
      durationMin: Number(
        (route.summary.travelTimeInSeconds / 60.0).toFixed(1)
      ),
    };
  }

  async computeDetour(
    before: LatLng,
    stop: LatLng,
    after: LatLng,
    baseSegmentKm: number
  ): Promise<DetourMetrics> {
    try {
      const baseRes = await this.querySummary([before, after]);
      const viaRes = await this.querySummary([before, stop, after]);
      return {
        deltaKm: Number(
          Math.max(0, viaRes.distanceKm - baseRes.distanceKm).toFixed(2)
        ),
        deltaDetourMin: Number(
          Math.max(0, viaRes.durationMin - baseRes.durationMin).toFixed(1)
        ),
      };
    } catch {
      return estimateGeometricDetour(before, stop, after, baseSegmentKm);
    }
  }

  private async querySummary(
    waypoints: LatLng[]
  ): Promise<{ distanceKm: number; durationMin: number }> {
    const locs = waypoints.map((p) => `${p.lat},${p.lng}`).join(":");
    const url = `https://api.tomtom.com/routing/1/calculateRoute/${encodeURIComponent(
      locs
    )}/json?key=${encodeURIComponent(
      this.apiKey
    )}&traffic=true&travelMode=car&routeRepresentation=summaryOnly`;
    const res = await fetch(url);
    if (!res.ok) throw new Error(`TomTom summary HTTP ${res.status}`);
    const data = (await res.json()) as {
      routes?: Array<{
        summary: { lengthInMeters: number; travelTimeInSeconds: number };
      }>;
    };
    const summary = data.routes?.[0]?.summary;
    if (!summary) throw new Error("Missing TomTom summary");
    return {
      distanceKm: summary.lengthInMeters / 1000.0,
      durationMin: summary.travelTimeInSeconds / 60.0,
    };
  }
}

/**
 * Google Routes API v2 (computeRoutes, TRAFFIC_AWARE)
 */
export class GoogleRoutesProvider implements RoutingProvider {
  readonly name = "GOOGLE";
  constructor(private readonly apiKey: string) {}

  async computeBaseRoute(
    origin: LatLng,
    destination: LatLng
  ): Promise<ComputedRoute> {
    const res = await fetch(
      "https://routes.googleapis.com/directions/v2:computeRoutes",
      {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "X-Goog-Api-Key": this.apiKey,
          "X-Goog-FieldMask":
            "routes.duration,routes.distanceMeters,routes.polyline.encodedPolyline",
        },
        body: JSON.stringify({
          origin: {
            location: { latLng: { latitude: origin.lat, longitude: origin.lng } },
          },
          destination: {
            location: {
              latLng: { latitude: destination.lat, longitude: destination.lng },
            },
          },
          travelMode: "DRIVE",
          routingPreference: "TRAFFIC_AWARE",
        }),
      }
    );

    if (!res.ok) {
      throw new Error(`Google Routes HTTP ${res.status}`);
    }
    const data = (await res.json()) as {
      routes?: Array<{
        distanceMeters: number;
        duration: string;
        polyline: { encodedPolyline: string };
      }>;
    };
    const route = data.routes?.[0];
    if (!route?.polyline?.encodedPolyline) {
      throw new Error("Google Routes returned empty route");
    }

    const durationSec = Number(route.duration.replace("s", "")) || 0;
    const points = decodePolyline(route.polyline.encodedPolyline);
    return {
      polyline: route.polyline.encodedPolyline,
      points,
      distanceKm: Number((route.distanceMeters / 1000.0).toFixed(2)),
      durationMin: Number((durationSec / 60.0).toFixed(1)),
    };
  }

  async computeDetour(
    before: LatLng,
    stop: LatLng,
    after: LatLng,
    baseSegmentKm: number
  ): Promise<DetourMetrics> {
    try {
      const [base, via] = await Promise.all([
        this.computeLegSummary(before, after),
        this.computeLegSummary(before, after, stop),
      ]);
      return {
        deltaKm: Number(Math.max(0, via.distanceKm - base.distanceKm).toFixed(2)),
        deltaDetourMin: Number(
          Math.max(0, via.durationMin - base.durationMin).toFixed(1)
        ),
      };
    } catch {
      return estimateGeometricDetour(before, stop, after, baseSegmentKm);
    }
  }

  private async computeLegSummary(
    origin: LatLng,
    destination: LatLng,
    via?: LatLng
  ): Promise<{ distanceKm: number; durationMin: number }> {
    const body: Record<string, unknown> = {
      origin: {
        location: { latLng: { latitude: origin.lat, longitude: origin.lng } },
      },
      destination: {
        location: {
          latLng: { latitude: destination.lat, longitude: destination.lng },
        },
      },
      travelMode: "DRIVE",
      routingPreference: "TRAFFIC_AWARE",
    };
    if (via) {
      body.intermediates = [
        { location: { latLng: { latitude: via.lat, longitude: via.lng } } },
      ];
    }

    const res = await fetch(
      "https://routes.googleapis.com/directions/v2:computeRoutes",
      {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "X-Goog-Api-Key": this.apiKey,
          "X-Goog-FieldMask": "routes.duration,routes.distanceMeters",
        },
        body: JSON.stringify(body),
      }
    );
    if (!res.ok) throw new Error(`Google detour HTTP ${res.status}`);
    const data = (await res.json()) as {
      routes?: Array<{ distanceMeters: number; duration: string }>;
    };
    const r = data.routes?.[0];
    if (!r) throw new Error("Empty Google detour response");
    const durationSec = Number(r.duration.replace("s", "")) || 0;
    return {
      distanceKm: r.distanceMeters / 1000.0,
      durationMin: durationSec / 60.0,
    };
  }
}

export function createRoutingProvider(env: Env): RoutingProvider {
  const provider = (env.ROUTING_PROVIDER || "MOCK").toUpperCase();
  if (provider === "GOOGLE" && env.ROUTING_API_KEY) {
    return new GoogleRoutesProvider(env.ROUTING_API_KEY);
  }
  if (provider === "TOMTOM" && env.ROUTING_API_KEY) {
    return new TomTomRoutingProvider(env.ROUTING_API_KEY);
  }
  return new MockRoutingProvider();
}

export function estimateGeometricDetour(
  before: LatLng,
  stop: LatLng,
  after: LatLng,
  baseSegmentKm: number
): DetourMetrics {
  const directAnchorKm = Math.max(baseSegmentKm, haversineKm(before, after));
  const viaAnchorKm = haversineKm(before, stop) + haversineKm(stop, after);
  const rawExtraKm = Math.max(0, viaAnchorKm - directAnchorKm);
  // 匝道出入与辅路绕行修正系数 1.28
  const deltaKm = Number((rawExtraKm * 1.28).toFixed(2));
  // 下高速匝道 + 红绿灯平均进出车速按 40 km/h 估算，外加固定进出匝道缓冲 0.6 分钟（若确有偏离）
  const rampPenaltyMin = deltaKm > 0.15 ? 0.6 : 0.1;
  const deltaDetourMin = Number(
    ((deltaKm / 40.0) * 60.0 + rampPenaltyMin).toFixed(1)
  );
  return { deltaKm, deltaDetourMin };
}

/**
 * 为悉尼 -> 中央海岸 / 纽卡斯尔 / 猎人谷 M1 走廊提供贴合真实高速走向的锚点，其余路线线性细分。
 */
function buildMockRouteWaypoints(origin: LatLng, destination: LatLng): LatLng[] {
  const isM1Northbound =
    origin.lat < -33.55 &&
    origin.lat > -34.05 &&
    destination.lat > -33.5 &&
    destination.lat < -32.5 &&
    origin.lng > 150.8 &&
    destination.lng > 151.0;

  if (isM1Northbound) {
    const m1Spine: LatLng[] = [
      origin,
      { lat: -33.714, lng: 151.117 }, // Wahroonga M1 Entry
      { lat: -33.701, lng: 151.099 }, // Hornsby
      { lat: -33.623, lng: 151.149 }, // Berowra
      { lat: -33.545, lng: 151.198 }, // Hawkesbury River Bridge
      { lat: -33.438, lng: 151.294 }, // Kariong / Gosford
      { lat: -33.241, lng: 151.396 }, // Wyong Twin Servos
      { lat: -33.112, lng: 151.441 }, // Morisset
      { lat: -32.988, lng: 151.482 }, // Freemans Waterhole
      { lat: -32.835, lng: 151.356 }, // Cessnock
      destination,
    ];
    return m1Spine.filter(
      (pt, idx) =>
        idx === 0 ||
        idx === m1Spine.length - 1 ||
        (pt.lat >= Math.min(origin.lat, destination.lat) - 0.05 &&
          pt.lat <= Math.max(origin.lat, destination.lat) + 0.05)
    );
  }

  const steps = 12;
  const pts: LatLng[] = [];
  for (let i = 0; i <= steps; i++) {
    const t = i / steps;
    pts.push({
      lat: Number((origin.lat + t * (destination.lat - origin.lat)).toFixed(5)),
      lng: Number((origin.lng + t * (destination.lng - origin.lng)).toFixed(5)),
    });
  }
  return pts;
}
