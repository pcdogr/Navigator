import { Hono } from "hono";
import {
  CorridorFuelStatsDto,
  EnergyCandidateDto,
  Env,
  RoutePlanRequest,
  TrafficHazardDto,
} from "../types";
import {
  ComputedRoute,
  createRoutingProvider,
  estimateGeometricDetour,
  MockRoutingProvider,
  OsrmRoutingProvider,
} from "../services/routingProvider";
import {
  computeEvPriceCeilingAudPerKwh,
  computeMedian,
  computeRouteBoundingBox,
  computeSegmentedRouteBoundingBoxes,
  extractLocalAnchors,
  projectPointOntoRoute,
  resolveTariffAudPerKwh,
} from "../utils/geo";
import {
  readLiveOverlay,
  SA_BUILTIN_FUEL_STATIONS,
  SA_BUILTIN_TARIFFS,
} from "../services/saOverlayStore";
import { inferAustralianState } from "../jobs/syncSafetyCameras";

export const planRoute = new Hono<{ Bindings: Env }>();

interface FuelDbRow {
  id: string;
  name: string;
  brand: string;
  address: string | null;
  lat: number;
  lng: number;
  fuelType: string;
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
 * 解析请求油品标号对应的 SQL 过滤列表：
 * - 汽油标号 (E10 / U91 / P95 / P98) 严格精确匹配，绝不混推其他标号；
 * - 柴油 (DL / DIESEL) 在澳洲官方 FuelCheck 中大量品牌站（BP / Shell / Ampol）仅上报 PDL (高级柴油)，
 *   因此兼容 ['DL', 'PDL'] 并取该站最低可用柴油单价，防止漏掉高速主力柴油站。
 */
export function resolveRequestedFuelGrades(rawGrade?: string): {
  canonicalGrade: string;
  dbGrades: string[];
} {
  const cleaned = (rawGrade || "U91").trim().toUpperCase();
  if (cleaned === "DL" || cleaned === "DIESEL") {
    return { canonicalGrade: "DL", dbGrades: ["DL", "PDL"] };
  }
  return { canonicalGrade: cleaned, dbGrades: [cleaned] };
}

/**
 * POST /v1/route/plan
 * 四层漏斗选站流程（支持 800+ km 跨州长途分段走廊检索、指定油品沿线行情雷达与补能里程窗口）：
 * 1. RoutingProvider 获取基础路线 Polyline、总里程与总耗时（外部接口异常时自动平滑降级到几何算路）
 * 2. 将长途走廊按 ~140 km 切分为紧凑子包围盒，通过 D1.batch 在每段独立抽取指定油品最低价油站与充电桩
 * 3. 统计走廊指定油品行情雷达（最低价/中位价/最高价/顺路基准价），计算物理电价红线 p_elec_max 剪枝贵价超充，
 *    同时保底纳入“挂牌单价绝对最低站”、“高速零绕路基准站”与“各分段综合最划算站”
 * 4. 对紧贴主路 (perpKm <= 0.25 km) 的站点使用毫秒级几何估算，仅对偏离主路的高潜力站点调用外部局部算路。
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
  const requestedMaxPerType = Math.max(
    1,
    Math.min(body.maxCandidatesPerType ?? 10, 24)
  );
  const hevLPer100km = body.hevLPer100km > 0 ? body.hevLPer100km : 6.0;
  const evKwhPer100km = body.evKwhPer100km > 0 ? body.evKwhPer100km : 17.5;
  const chargingEfficiency =
    body.chargingEfficiency > 0 && body.chargingEfficiency <= 1.0
      ? body.chargingEfficiency
      : 0.9;

  const { canonicalGrade, dbGrades } = resolveRequestedFuelGrades(body.fuelGrade);
  const wantedConnectors = new Set(
    (body.connectors ?? ["Type2", "CCS2"]).map((s) => s.trim().toLowerCase())
  );

  // Step 1: 获取基础路线（30分钟边缘缓存避免切换油品重复耗费配额 + 三级算路容灾：Google/TomTom -> OSRM真实路网 -> Mock几何兜底）
  let routingProvider = createRoutingProvider(c.env);
  let activeProviderName = routingProvider.name;
  let baseRoute: ComputedRoute | null = null;

  const routeCacheUrl = new URL("https://route-cache.au-phev.internal/v2/base-route");
  routeCacheUrl.searchParams.set("o", `${body.origin.lat.toFixed(4)},${body.origin.lng.toFixed(4)}`);
  routeCacheUrl.searchParams.set("d", `${body.destination.lat.toFixed(4)},${body.destination.lng.toFixed(4)}`);
  const routeCacheKey = new Request(routeCacheUrl.toString(), { method: "GET" });
  const edgeCache =
    typeof caches !== "undefined" && "default" in caches
      ? (caches as unknown as { default: Cache }).default
      : null;

  if (edgeCache) {
    const cachedResp = await edgeCache.match(routeCacheKey).catch(() => null);
    if (cachedResp) {
      const cachedJson = (await cachedResp.json().catch(() => null)) as {
        providerName: string;
        route: ComputedRoute;
      } | null;
      if (cachedJson?.route?.points?.length) {
        baseRoute = cachedJson.route;
        activeProviderName = cachedJson.providerName;
      }
    }
  }

  if (!baseRoute) {
    try {
      baseRoute = await routingProvider.computeBaseRoute(
        body.origin,
        body.destination
      );
      activeProviderName = routingProvider.name;
    } catch (err) {
      console.warn(
        `[planRoute] ${routingProvider.name} base route failed, falling back to OSRM real road network:`,
        err
      );
      try {
        const osrm = new OsrmRoutingProvider();
        baseRoute = await osrm.computeBaseRoute(body.origin, body.destination);
        routingProvider = osrm;
        activeProviderName = osrm.name;
      } catch (osrmErr) {
        console.warn("[planRoute] OSRM fallback failed, falling back to MOCK:", osrmErr);
        routingProvider = new MockRoutingProvider();
        baseRoute = await routingProvider.computeBaseRoute(
          body.origin,
          body.destination
        );
        activeProviderName = routingProvider.name;
      }
    }

    if (edgeCache && baseRoute && activeProviderName !== "MOCK") {
      try {
        const cacheResp = new Response(
          JSON.stringify({ providerName: activeProviderName, route: baseRoute }),
          {
            headers: {
              "Content-Type": "application/json",
              "Cache-Control": "public, max-age=1800",
            },
          }
        );
        c.executionCtx.waitUntil(edgeCache.put(routeCacheKey, cacheResp));
      } catch {
        // Node 测试环境下忽略
      }
    }
  }

  const reqMinKm =
    typeof body.minProgressKm === "number" && Number.isFinite(body.minProgressKm)
      ? Math.max(0, body.minProgressKm)
      : 0;
  const reqMaxKm =
    typeof body.maxProgressKm === "number" &&
    Number.isFinite(body.maxProgressKm) &&
    body.maxProgressKm > reqMinKm
      ? body.maxProgressKm
      : Infinity;

  const segmentBoxes = computeSegmentedRouteBoundingBoxes(
    baseRoute.points,
    corridorKm,
    140.0,
    reqMinKm,
    Number.isFinite(reqMaxKm) ? reqMaxKm : null,
    8
  );
  const fullBbox = computeRouteBoundingBox(baseRoute.points, Math.min(corridorKm, 4.0));
  const nowMs = Date.now();
  const freshFuelCutoffMs = nowMs - 14 * 24 * 60 * 60 * 1000;

  const fuelPerSegmentLimit = segmentBoxes.length <= 1 ? 400 : 110;
  const evPerSegmentLimit = segmentBoxes.length <= 1 ? 250 : 75;
  const gradePlaceholders = dbGrades.map(() => "?").join(", ");

  // Step 2: 分段并行查询走廊子包围盒内的指定油品油站（强制要求 14 天内新鲜报价并剔除异常录入值）、充电桩与全线实时路况
  const fuelStmts = segmentBoxes.map((box) =>
    c.env.DB.prepare(
      `SELECT s.station_code AS id, s.name, s.brand, s.address, s.lat, s.lng,
              p.fuel_type AS fuelType, p.price_cents AS priceCents, p.last_updated AS priceUpdatedAt
       FROM fuel_stations s
       JOIN fuel_prices p ON s.station_code = p.station_code
       WHERE p.fuel_type IN (${gradePlaceholders})
         AND s.lat BETWEEN ? AND ?
         AND s.lng BETWEEN ? AND ?
         AND p.price_cents BETWEEN 95 AND 350
         AND (s.station_code LIKE '%SEED%' OR p.last_updated >= ?)
       ORDER BY p.price_cents ASC
       LIMIT ?`
    ).bind(
      ...dbGrades,
      box.minLat,
      box.maxLat,
      box.minLng,
      box.maxLng,
      freshFuelCutoffMs,
      fuelPerSegmentLimit
    )
  );

  const evStmts = segmentBoxes.map((box) =>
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
       LIMIT ?`
    ).bind(box.minLat, box.maxLat, box.minLng, box.maxLng, evPerSegmentLimit)
  );

  const [fuelBatchRes, evBatchRes, hazardRes, tariffDbRes, overlay] = await Promise.all([
    fuelStmts.length > 0 ? c.env.DB.batch<FuelDbRow>(fuelStmts) : Promise.resolve([]),
    evStmts.length > 0 ? c.env.DB.batch<EvDbRow>(evStmts) : Promise.resolve([]),
    c.env.DB.prepare(
      `SELECT id, hazard_type AS type, severity, lat, lng, headline, advice, updated_at AS updatedAt
       FROM traffic_hazards
       WHERE lat BETWEEN ? AND ?
         AND lng BETWEEN ? AND ?
         AND (expires_at IS NULL OR expires_at > ?)
       ORDER BY updated_at DESC
       LIMIT 150`
    )
      .bind(fullBbox.minLat, fullBbox.maxLat, fullBbox.minLng, fullBbox.maxLng, nowMs)
      .all<HazardDbRow>(),
    c.env.DB.prepare(
      `SELECT operator_key AS operatorKey, operator_name AS operatorName,
              off_peak_aud_per_kwh AS offPeakAudPerKwh, peak_aud_per_kwh AS peakAudPerKwh,
              peak_hours_local AS peakHoursLocal
       FROM ev_operator_tariffs`
    ).all<{
      operatorKey: string;
      operatorName: string;
      offPeakAudPerKwh: number;
      peakAudPerKwh: number;
      peakHoursLocal: string | null;
    }>(),
    readLiveOverlay(c.env),
  ]);

  const tariffLookup = new Map<
    string,
    {
      operatorName: string;
      offPeakAudPerKwh: number;
      peakAudPerKwh: number;
      peakHoursLocal: string | null;
    }
  >();
  for (const t of SA_BUILTIN_TARIFFS) {
    tariffLookup.set(t.operatorKey, t);
  }
  for (const t of tariffDbRes.results ?? []) {
    tariffLookup.set(t.operatorKey, t);
  }

  // 按站点 ID 去重（当查询柴油 DL+PDL 时保留该站单价更低的一条）
  const fuelMap = new Map<string, FuelDbRow>();
  for (const seg of fuelBatchRes) {
    for (const row of seg.results ?? []) {
      const prev = fuelMap.get(row.id);
      if (
        !prev ||
        row.priceCents < prev.priceCents ||
        (row.priceCents === prev.priceCents && row.fuelType === canonicalGrade)
      ) {
        fuelMap.set(row.id, row);
      }
    }
  }

  // 合并南澳油站数据（优先使用已同步的实时 SAFPIS 数据，尚未填 Token 时自动回退内置南澳走廊基准站）
  const hasLiveSaInD1 = Array.from(fuelMap.keys()).some(
    (k) => k.startsWith("SA_") && !k.startsWith("SA_SEED_")
  );
  const saSourceStations =
    overlay.saFuelStations.length > 0
      ? overlay.saFuelStations
      : hasLiveSaInD1
        ? []
        : SA_BUILTIN_FUEL_STATIONS;

  for (const st of saSourceStations) {
    const inAnySegment = segmentBoxes.some(
      (b) =>
        st.lat >= b.minLat &&
        st.lat <= b.maxLat &&
        st.lng >= b.minLng &&
        st.lng <= b.maxLng
    );
    if (!inAnySegment) continue;

    for (const g of dbGrades) {
      const priceCents = st.prices[g];
      if (typeof priceCents !== "number" || priceCents <= 0) continue;
      const prev = fuelMap.get(st.id);
      if (
        !prev ||
        priceCents < prev.priceCents ||
        (priceCents === prev.priceCents && g === canonicalGrade)
      ) {
        fuelMap.set(st.id, {
          id: st.id,
          name: st.name,
          brand: st.brand,
          address: st.address,
          lat: st.lat,
          lng: st.lng,
          fuelType: g,
          priceCents,
          priceUpdatedAt: st.updatedAt,
        });
      }
    }
  }

  const evMap = new Map<string, EvDbRow>();
  for (const seg of evBatchRes) {
    for (const row of seg.results ?? []) {
      if (!evMap.has(row.id)) {
        evMap.set(row.id, row);
      }
    }
  }
  for (const ovEv of overlay.evStations) {
    const inAnySegment = segmentBoxes.some(
      (b) =>
        ovEv.lat >= b.minLat &&
        ovEv.lat <= b.maxLat &&
        ovEv.lng >= b.minLng &&
        ovEv.lng <= b.maxLng
    );
    if (!inAnySegment) continue;
    const t = tariffLookup.get(ovEv.operatorKey);
    evMap.set(ovEv.id, {
      id: ovEv.id,
      operatorKey: ovEv.operatorKey,
      operatorName: t?.operatorName ?? null,
      name: ovEv.name,
      lat: ovEv.lat,
      lng: ovEv.lng,
      maxKw: ovEv.maxKw,
      isDc: ovEv.isDc,
      connectorsCsv: ovEv.connectorsCsv,
      overridePriceAud: ovEv.overridePriceAud,
      updatedAt: ovEv.updatedAt,
      offPeakAudPerKwh: t?.offPeakAudPerKwh ?? null,
      peakAudPerKwh: t?.peakAudPerKwh ?? null,
      peakHoursLocal: t?.peakHoursLocal ?? null,
    });
  }

  // 投影到路线折线并过滤垂直走廊宽度
  const allCorridorFuels = Array.from(fuelMap.values())
    .map((row) => {
      const proj = projectPointOntoRoute(
        { lat: row.lat, lng: row.lng },
        baseRoute.points
      );
      return { row, proj };
    })
    .filter((item) => item.proj.perpKm <= corridorKm);

  // 应用用户指定的补能里程窗口；若窗口内无站点（如在短途上误选了 450km+ 档），自动平滑放宽至全线
  const windowMatchedFuels = allCorridorFuels.filter(
    (item) =>
      item.proj.routeProgressKm >= reqMinKm &&
      item.proj.routeProgressKm <= reqMaxKm
  );
  const enforceProgressWindow =
    (reqMinKm > 0 || Number.isFinite(reqMaxKm)) &&
    reqMinKm < Math.max(5.0, baseRoute.distanceKm - 2.0) &&
    windowMatchedFuels.length > 0;

  const projectedFuels = enforceProgressWindow
    ? windowMatchedFuels
    : allCorridorFuels;

  const maxPerType =
    baseRoute.distanceKm > 280 && !enforceProgressWindow
      ? Math.max(requestedMaxPerType, 14)
      : requestedMaxPerType;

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

  // 顺路基准站（最贴近高速主路的油站）与绝对最低牌价站
  const onRouteBaselineFuel = [...projectedFuels].sort(
    (a, b) => a.proj.perpKm - b.proj.perpKm
  )[0];
  const cheapestRawFuel = [...projectedFuels].sort(
    (a, b) =>
      a.row.priceCents - b.row.priceCents || a.proj.perpKm - b.proj.perpKm
  )[0];

  const corridorFuelStats: CorridorFuelStatsDto | null =
    projectedFuels.length > 0 && cheapestRawFuel
      ? {
          fuelGrade: canonicalGrade,
          stationCount: projectedFuels.length,
          minPriceCents: Number(cheapestRawFuel.row.priceCents.toFixed(1)),
          minStationName: cheapestRawFuel.row.name,
          minStationProgressKm: cheapestRawFuel.proj.routeProgressKm,
          medianPriceCents: Number((refFuelPriceAud * 100.0).toFixed(1)),
          maxPriceCents: Number(
            Math.max(...projectedFuels.map((f) => f.row.priceCents)).toFixed(1)
          ),
          onRouteBaselinePriceCents: Number(
            (
              onRouteBaselineFuel?.row.priceCents ?? refFuelPriceAud * 100.0
            ).toFixed(1)
          ),
        }
      : null;

  const sortedByOptimistic = projectedFuels
    .map(({ row, proj }) => {
      const unitPriceAud = row.priceCents / 100.0;
      const optimisticDetourKm = proj.perpKm * 2.0 * 1.25;
      const optimisticScore = unitPriceAud + optimisticDetourKm * 0.015;
      return { row, proj, unitPriceAud, optimisticScore };
    })
    .sort((a, b) => a.optimisticScore - b.optimisticScore);

  // 构建初筛集：长途多段路线先从每个 ~140km 里程段各取 1 家综合最优站保证沿线分布均匀，再按全局最优补齐
  const selectedFuelMap = new Map<string, (typeof sortedByOptimistic)[number]>();
  if (baseRoute.distanceKm > 240 && !enforceProgressWindow) {
    const bandKm = 140.0;
    const seenBands = new Set<number>();
    for (const cand of sortedByOptimistic) {
      const bandIdx = Math.floor(cand.proj.routeProgressKm / bandKm);
      if (!seenBands.has(bandIdx)) {
        seenBands.add(bandIdx);
        selectedFuelMap.set(cand.row.id, cand);
        if (selectedFuelMap.size >= Math.min(6, maxPerType)) break;
      }
    }
  }
  for (const cand of sortedByOptimistic) {
    if (selectedFuelMap.size >= maxPerType) break;
    selectedFuelMap.set(cand.row.id, cand);
  }

  const topFuelPrelim = Array.from(selectedFuelMap.values());

  // 强制保底 1：全走廊挂牌单价绝对最低的油站必须入围，方便用户看清最低价与绕路账单
  if (
    cheapestRawFuel &&
    !topFuelPrelim.some((f) => f.row.id === cheapestRawFuel.row.id)
  ) {
    const entry = {
      row: cheapestRawFuel.row,
      proj: cheapestRawFuel.proj,
      unitPriceAud: cheapestRawFuel.row.priceCents / 100.0,
      optimisticScore: cheapestRawFuel.row.priceCents / 100.0,
    };
    if (topFuelPrelim.length < maxPerType) {
      topFuelPrelim.push(entry);
    } else {
      topFuelPrelim[topFuelPrelim.length - 1] = entry;
    }
  }

  // 强制保底 2：高速零绕路顺路基准站必须入围，确保客户端净省对比准确
  if (
    onRouteBaselineFuel &&
    !topFuelPrelim.some((f) => f.row.id === onRouteBaselineFuel.row.id)
  ) {
    const entry = {
      row: onRouteBaselineFuel.row,
      proj: onRouteBaselineFuel.proj,
      unitPriceAud: onRouteBaselineFuel.row.priceCents / 100.0,
      optimisticScore: onRouteBaselineFuel.row.priceCents / 100.0,
    };
    if (topFuelPrelim.length < maxPerType + 1) {
      topFuelPrelim.push(entry);
    } else {
      topFuelPrelim[topFuelPrelim.length - 1] = entry;
    }
  }

  const nowDate = new Date();
  const allProjectedEvs = Array.from(evMap.values())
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
    .filter(
      (item) =>
        item.connectorMatched &&
        item.proj.perpKm <= corridorKm &&
        item.unitPriceAud <= evPriceCeilingAudPerKwh * 1.2
    );

  const windowedEvs = enforceProgressWindow
    ? allProjectedEvs.filter(
        (item) =>
          item.proj.routeProgressKm >= reqMinKm &&
          item.proj.routeProgressKm <= reqMaxKm
      )
    : allProjectedEvs;

  const topEvPrelim = (windowedEvs.length > 0 ? windowedEvs : allProjectedEvs)
    .sort((a, b) => {
      const scoreA = a.unitPriceAud + a.proj.perpKm * 0.04;
      const scoreB = b.unitPriceAud + b.proj.perpKm * 0.04;
      return scoreA - scoreB;
    })
    .slice(0, maxPerType);

  // Step 4: 局部前后 ~8 km 锚点绕路计算（仅对偏离主路 > 0.25 km 的前 3 名高潜力站点调用外部算路 API 节省配额）
  let fuelExternalDetourCalls = 0;
  const fuelCandidatesPromise = Promise.all(
    topFuelPrelim.map(async ({ row, proj, unitPriceAud }) => {
      const anchors = extractLocalAnchors(
        baseRoute.points,
        proj.routeProgressKm,
        8.0
      );
      const useExternalApi =
        routingProvider.name !== "MOCK" &&
        routingProvider.name !== "OSRM" &&
        proj.perpKm > 0.25 &&
        fuelExternalDetourCalls < 3;
      if (useExternalApi) fuelExternalDetourCalls++;

      const detour = useExternalApi
        ? await routingProvider.computeDetour(
            anchors.before,
            { lat: row.lat, lng: row.lng },
            anchors.after,
            anchors.baseSegmentKm
          )
        : estimateGeometricDetour(
            anchors.before,
            { lat: row.lat, lng: row.lng },
            anchors.after,
            anchors.baseSegmentKm
          );

      const rightTurnPenalty =
        proj.isRightHandSideOfTravel && proj.perpKm >= 0.05 && proj.perpKm <= 1.2;

      return {
        id: `fuel_${row.id}`,
        mode: "FUEL" as const,
        name: row.name,
        brand: row.brand,
        address: row.address,
        fuelGrade: row.fuelType || canonicalGrade,
        lat: row.lat,
        lng: row.lng,
        unitPriceAud: Number(unitPriceAud.toFixed(3)),
        priceSource: "LIVE_FUELCHECK" as const,
        priceUpdatedAt: row.priceUpdatedAt,
        routeProgressKm: proj.routeProgressKm,
        deltaKm: detour.deltaKm,
        deltaDetourMin: detour.deltaDetourMin,
        rightTurnPenalty,
      };
    })
  );

  let evExternalDetourCalls = 0;
  const evCandidatesPromise = Promise.all(
    topEvPrelim.map(async ({ row, proj, unitPriceAud, priceSource }) => {
      const anchors = extractLocalAnchors(
        baseRoute.points,
        proj.routeProgressKm,
        8.0
      );
      const useExternalApi =
        routingProvider.name !== "MOCK" &&
        routingProvider.name !== "OSRM" &&
        proj.perpKm > 0.25 &&
        evExternalDetourCalls < 3;
      if (useExternalApi) evExternalDetourCalls++;

      const detour = useExternalApi
        ? await routingProvider.computeDetour(
            anchors.before,
            { lat: row.lat, lng: row.lng },
            anchors.after,
            anchors.baseSegmentKm
          )
        : estimateGeometricDetour(
            anchors.before,
            { lat: row.lat, lng: row.lng },
            anchors.after,
            anchors.baseSegmentKm
          );

      const rightTurnPenalty =
        proj.isRightHandSideOfTravel && proj.perpKm >= 0.05 && proj.perpKm <= 1.2;

      return {
        id: `ev_${row.id}`,
        mode: "CHARGE" as const,
        name: row.name,
        brand: row.operatorName || row.operatorKey,
        address: null,
        fuelGrade: null,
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
    })
  );

  const [fuelCandidates, evCandidates] = await Promise.all([
    fuelCandidatesPromise,
    evCandidatesPromise,
  ]);

  const hazardPool = new Map<string, HazardDbRow>();
  for (const h of hazardRes.results ?? []) {
    hazardPool.set(h.id, h);
  }
  for (const ovH of [...overlay.saHazards, ...overlay.nswHazards]) {
    if (
      ovH.lat >= fullBbox.minLat &&
      ovH.lat <= fullBbox.maxLat &&
      ovH.lng >= fullBbox.minLng &&
      ovH.lng <= fullBbox.maxLng &&
      (ovH.expiresAt === null || ovH.expiresAt > nowMs)
    ) {
      hazardPool.set(ovH.id, {
        id: ovH.id,
        type: ovH.type,
        severity: ovH.severity,
        lat: ovH.lat,
        lng: ovH.lng,
        headline: ovH.headline,
        advice: ovH.advice,
        updatedAt: ovH.updatedAt,
      });
    }
  }

  const hazards: TrafficHazardDto[] = Array.from(hazardPool.values())
    .sort((a, b) => b.updatedAt - a.updatedAt)
    .filter(
      (h) =>
        projectPointOntoRoute({ lat: h.lat, lng: h.lng }, baseRoute.points)
          .perpKm <= Math.min(corridorKm, 2.5)
    )
    .slice(0, 20)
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

  // 检测路线途经但尚未配置官方油价 Token 的州（例如跨越新州进入昆士兰境内时，向前端透明提示）
  const traversedStates = new Set<string>();
  const sampleIndices = [
    0,
    Math.floor(baseRoute.points.length * 0.33),
    Math.floor(baseRoute.points.length * 0.66),
    baseRoute.points.length - 1,
  ];
  for (const idx of sampleIndices) {
    const pt = baseRoute.points[Math.max(0, Math.min(idx, baseRoute.points.length - 1))];
    if (pt) traversedStates.add(inferAustralianState(pt.lat, pt.lng));
  }
  const unconfiguredFuelStates: string[] = [];
  if (traversedStates.has("QLD") && !(c.env.QLD_FUEL_SUBSCRIBER_TOKEN || "").trim()) {
    unconfiguredFuelStates.push("QLD");
  }
  if (traversedStates.has("VIC")) {
    unconfiguredFuelStates.push("VIC");
  }

  return c.json({
    route: {
      polyline: baseRoute.polyline,
      distanceKm: baseRoute.distanceKm,
      durationMin: baseRoute.durationMin,
      provider: activeProviderName,
    },
    selectedFuelGrade: canonicalGrade,
    unconfiguredFuelStates,
    corridorFuelStats,
    refFuelPriceAud: Number(refFuelPriceAud.toFixed(3)),
    evPriceCeilingAudPerKwh: Number(evPriceCeilingAudPerKwh.toFixed(3)),
    candidates: [...fuelCandidates, ...evCandidates],
    hazards,
  });
});
