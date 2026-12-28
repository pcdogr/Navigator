import { Hono } from "hono";
import {
  EnergyCandidateDto,
  Env,
  RoutePlanRequest,
  TrafficHazardDto,
} from "../types";
import { createRoutingProvider } from "../services/routingProvider";
import {
  computeEvPriceCeilingAudPerKwh,
  computeMedian,
  computeRouteBoundingBox,
  extractLocalAnchors,
  projectPointOntoRoute,
  resolveTariffAudPerKwh,
} from "../utils/geo";

export const planRoute = new Hono<{ Bindings: Env }>();

interface FuelDbRow {
  id: string;
  name: string;
  brand: string;
  lat: number;
  lng: number;
  priceCents: number;
  priceUpdatedAt: number;
}

interface EvDbRow {
  id: string;
  operatorKey: string;
  operatorName: string | null;
  name: string;
  lat: number;
  lng: number;
  maxKw: number;
  isDc: number;
  connectorsCsv: string;
  overridePriceAud: number | null;
  updatedAt: number;
  offPeakAudPerKwh: number | null;
  peakAudPerKwh: number | null;
  peakHoursLocal: string | null;
}

interface HazardDbRow {
  id: string;
  type: string;
  severity: string;
  lat: number;
  lng: number;
  headline: string;
  advice: string | null;
  updatedAt: number;
}

/**
 * POST /v1/route/plan
 * 三层漏斗选站流程：
 * 1. RoutingProvider 获取基础路线 Polyline、总里程与总耗时
 * 2. 沿路线走廊包围盒查询 D1 油站、充电桩与有效路况事件，并以走廊垂直距离 <= corridorKm 精确过滤
 * 3. 取沿途油站中位价为 refFuelPriceAud，计算物理电价红线 p_elec_max 剪枝明显亏本的高价充电桩，
 *    按乐观绕路成本取每类 Top N 候选站，再做局部前后 ~8 km 锚点真实绕路 (deltaKm, deltaDetourMin) 计算
 */
planRoute.post("/plan", async (c) => {
  let body: RoutePlanRequest;
  try {
    body = (await c.req.json()) as RoutePlanRequest;
  } catch {
    return c.json({ error: "Invalid JSON request body" }, 400);
  }

  if (
    !body?.origin ||
    !body?.destination ||
    typeof body.origin.lat !== "number" ||
    typeof body.origin.lng !== "number" ||
    typeof body.destination.lat !== "number" ||
    typeof body.destination.lng !== "number"
  ) {
    return c.json({ error: "origin and destination lat/lng are required" }, 400);
  }

  const corridorKm = Math.max(1.0, Math.min(body.corridorKm ?? 6.0, 25.0));
  const maxPerType = Math.max(1, Math.min(body.maxCandidatesPerType ?? 8, 20));
  const hevLPer100km = body.hevLPer100km > 0 ? body.hevLPer100km : 6.0;
  const evKwhPer100km = body.evKwhPer100km > 0 ? body.evKwhPer100km : 17.5;
  const chargingEfficiency =
    body.chargingEfficiency > 0 && body.chargingEfficiency <= 1.0
      ? body.chargingEfficiency
      : 0.9;
  const fuelGrade = (body.fuelGrade || "U91").toUpperCase();
  const wantedConnectors = new Set(
    (body.connectors ?? ["Type2", "CCS2"]).map((s) => s.trim().toLowerCase())
  );

  // Step 1: 获取基础路线
  const routingProvider = createRoutingProvider(c.env);
  const baseRoute = await routingProvider.computeBaseRoute(
    body.origin,
    body.destination
  );
  const bbox = computeRouteBoundingBox(baseRoute.points, corridorKm);
  const nowMs = Date.now();

  // Step 2: 并行查询走廊包围盒内的油站、充电站与实时路况
  const [fuelRes, evRes, hazardRes] = await Promise.all([
    c.env.DB.prepare(
      `SELECT s.station_code AS id, s.name, s.brand, s.lat, s.lng,
              p.price_cents AS priceCents, p.last_updated AS priceUpdatedAt
       FROM fuel_stations s
       JOIN fuel_prices p ON s.station_code = p.station_code
       WHERE p.fuel_type = ?
         AND s.lat BETWEEN ? AND ?
         AND s.lng BETWEEN ? AND ?
       ORDER BY p.price_cents ASC
       LIMIT 80`
    )
      .bind(fuelGrade, bbox.minLat, bbox.maxLat, bbox.minLng, bbox.maxLng)
      .all<FuelDbRow>(),
    c.env.DB.prepare(
      `SELECT e.id, e.operator_key AS operatorKey, t.operator_name AS operatorName,
              e.name, e.lat, e.lng, e.max_kw AS maxKw, e.is_dc AS isDc,
              e.connectors_csv AS connectorsCsv, e.override_price_aud AS overridePriceAud,
              e.updated_at AS updatedAt, t.off_peak_aud_per_kwh AS offPeakAudPerKwh,
              t.peak_aud_per_kwh AS peakAudPerKwh, t.peak_hours_local AS peakHoursLocal
       FROM ev_stations e
       LEFT JOIN ev_operator_tariffs t ON e.operator_key = t.operator_key
       WHERE e.lat BETWEEN ? AND ?
         AND e.lng BETWEEN ? AND ?
       LIMIT 80`
    )
      .bind(bbox.minLat, bbox.maxLat, bbox.minLng, bbox.maxLng)
      .all<EvDbRow>(),
    c.env.DB.prepare(
      `SELECT id, hazard_type AS type, severity, lat, lng, headline, advice, updated_at AS updatedAt
       FROM traffic_hazards
       WHERE lat BETWEEN ? AND ?
         AND lng BETWEEN ? AND ?
         AND (expires_at IS NULL OR expires_at > ?)`
    )
      .bind(bbox.minLat, bbox.maxLat, bbox.minLng, bbox.maxLng, nowMs)
      .all<HazardDbRow>(),
  ]);

  // 走廊精确几何投影过滤 (perpKm <= corridorKm)
  const projectedFuels = (fuelRes.results ?? [])
    .map((row) => {
      const proj = projectPointOntoRoute(
        { lat: row.lat, lng: row.lng },
        baseRoute.points
      );
      return { row, proj };
    })
    .filter((item) => item.proj.perpKm <= corridorKm);

  const refFuelPriceAud =
    projectedFuels.length > 0
      ? computeMedian(projectedFuels.map((f) => f.row.priceCents / 100.0))
      : 1.9;

  const evPriceCeilingAudPerKwh = computeEvPriceCeilingAudPerKwh(
    hevLPer100km,
    refFuelPriceAud,
    chargingEfficiency,
    evKwhPer100km
  );

  // Step 3A: 下界乐观成本排序筛选 Top N 油站
  const topFuelPrelim = projectedFuels
    .map(({ row, proj }) => {
      const unitPriceAud = row.priceCents / 100.0;
      const optimisticDetourKm = proj.perpKm * 2.0 * 1.25;
      // 乐观评分（单价 + 绕路每升分摊近似）
      const optimisticScore = unitPriceAud + optimisticDetourKm * 0.015;
      return { row, proj, unitPriceAud, optimisticScore };
    })
    .sort((a, b) => a.optimisticScore - b.optimisticScore)
    .slice(0, maxPerType);

  // Step 3B: 接口匹配 + 物理电价红线剪枝筛选 Top N 充电桩
  const nowDate = new Date();
  const topEvPrelim = (evRes.results ?? [])
    .map((row) => {
      const stationConnectors = (row.connectorsCsv || "")
        .split(",")
        .map((s) => s.trim().toLowerCase())
        .filter(Boolean);
      const connectorMatched =
        wantedConnectors.size === 0 ||
        stationConnectors.some((sc) => wantedConnectors.has(sc));
      const proj = projectPointOntoRoute(
        { lat: row.lat, lng: row.lng },
        baseRoute.points
      );

      let unitPriceAud = 0.55;
      let priceSource: EnergyCandidateDto["priceSource"] =
        "OPERATOR_TARIFF_ESTIMATE";
      if (row.overridePriceAud !== null && row.overridePriceAud !== undefined) {
        unitPriceAud = Number(row.overridePriceAud);
        priceSource = "STATION_OVERRIDE";
      } else if (
        row.offPeakAudPerKwh !== null &&
        row.peakAudPerKwh !== null
      ) {
        unitPriceAud = resolveTariffAudPerKwh(
          {
            offPeakAudPerKwh: Number(row.offPeakAudPerKwh),
            peakAudPerKwh: Number(row.peakAudPerKwh),
            peakHoursLocal: row.peakHoursLocal,
          },
          nowDate
        ).priceAud;
      }

      return { row, proj, connectorMatched, unitPriceAud, priceSource };
    })
    // 保留 <= 电价红线（预留 12% 浮动供客户端展示“高于红线被拒”对比解释，同时剪除极端离谱或远距离桩）
    .filter(
      (item) =>
        item.connectorMatched &&
        item.proj.perpKm <= corridorKm &&
        item.unitPriceAud <= evPriceCeilingAudPerKwh * 1.2
    )
    .sort((a, b) => {
      const scoreA = a.unitPriceAud + a.proj.perpKm * 0.04;
      const scoreB = b.unitPriceAud + b.proj.perpKm * 0.04;
      return scoreA - scoreB;
    })
    .slice(0, maxPerType);

  // Step 4: 对入围 Top 候选站执行局部前后 ~8 km 锚点绕路计算
  const fuelCandidatesPromise = Promise.all(
    topFuelPrelim.map(async ({ row, proj, unitPriceAud }) => {
      const anchors = extractLocalAnchors(
        baseRoute.points,
        proj.routeProgressKm,
        8.0
      );
      const detour = await routingProvider.computeDetour(
        anchors.before,
        { lat: row.lat, lng: row.lng },
        anchors.after,
        anchors.baseSegmentKm
      );
      const rightTurnPenalty =
        proj.isRightHandSideOfTravel && proj.perpKm >= 0.05 && proj.perpKm <= 1.2;

      const dto: EnergyCandidateDto = {
        id: `fuel_${row.id}`,
        mode: "FUEL",
        name: row.name,
        brand: row.brand,
        lat: row.lat,
        lng: row.lng,
        unitPriceAud: Number(unitPriceAud.toFixed(3)),
        priceSource: "LIVE_FUELCHECK",
        priceUpdatedAt: row.priceUpdatedAt,
        routeProgressKm: proj.routeProgressKm,
        deltaKm: detour.deltaKm,
        deltaDetourMin: detour.deltaDetourMin,
        rightTurnPenalty,
      };
      return dto;
    })
  );

  const evCandidatesPromise = Promise.all(
    topEvPrelim.map(async ({ row, proj, unitPriceAud, priceSource }) => {
      const anchors = extractLocalAnchors(
        baseRoute.points,
        proj.routeProgressKm,
        8.0
      );
      const detour = await routingProvider.computeDetour(
        anchors.before,
        { lat: row.lat, lng: row.lng },
        anchors.after,
        anchors.baseSegmentKm
      );
      const rightTurnPenalty =
        proj.isRightHandSideOfTravel && proj.perpKm >= 0.05 && proj.perpKm <= 1.2;

      const dto: EnergyCandidateDto = {
        id: `ev_${row.id}`,
        mode: "CHARGE",
        name: row.name,
        brand: row.operatorName || row.operatorKey,
        lat: row.lat,
        lng: row.lng,
        unitPriceAud: Number(unitPriceAud.toFixed(3)),
        priceSource,
        priceUpdatedAt: row.updatedAt,
        routeProgressKm: proj.routeProgressKm,
        deltaKm: detour.deltaKm,
        deltaDetourMin: detour.deltaDetourMin,
        stationPowerKw: Number(row.maxKw),
        isDc: Boolean(row.isDc),
        rightTurnPenalty,
      };
      return dto;
    })
  );

  const [fuelCandidates, evCandidates] = await Promise.all([
    fuelCandidatesPromise,
    evCandidatesPromise,
  ]);

  // 过滤走廊内 <= corridorKm 的实时突发事件
  const hazards: TrafficHazardDto[] = (hazardRes.results ?? [])
    .filter(
      (h) =>
        projectPointOntoRoute({ lat: h.lat, lng: h.lng }, baseRoute.points)
          .perpKm <= Math.max(corridorKm, 3.0)
    )
    .map((h) => ({
      id: h.id,
      type: h.type,
      severity: h.severity,
      lat: h.lat,
      lng: h.lng,
      headline: h.headline,
      advice: h.advice,
      updatedAt: h.updatedAt,
    }));

  return c.json({
    route: {
      polyline: baseRoute.polyline,
      distanceKm: baseRoute.distanceKm,
      durationMin: baseRoute.durationMin,
      provider: routingProvider.name,
    },
    refFuelPriceAud: Number(refFuelPriceAud.toFixed(3)),
    evPriceCeilingAudPerKwh: Number(evPriceCeilingAudPerKwh.toFixed(3)),
    candidates: [...fuelCandidates, ...evCandidates],
    hazards,
  });
});
