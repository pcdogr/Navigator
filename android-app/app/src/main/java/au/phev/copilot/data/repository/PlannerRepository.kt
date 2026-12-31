package au.phev.copilot.data.repository

import au.phev.copilot.core.geo.GeoPoint
import au.phev.copilot.core.geo.PolylineDecoder
import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.data.remote.CoPilotApi
import au.phev.copilot.data.remote.LatLngDto
import au.phev.copilot.data.remote.PlaceSuggestionDto
import au.phev.copilot.data.remote.RoutePlanRequestDto
import au.phev.copilot.data.remote.TrafficHazardDto
import au.phev.copilot.domain.algorithm.PhevEnergyScorer
import au.phev.copilot.domain.model.*
import javax.inject.Inject
import javax.inject.Singleton

data class PlannedTripResult(
    val routePoints: List<GeoPoint>,
    val distanceKm: Double,
    val durationMin: Double,
    val selectedFuelGrade: String,
    val unconfiguredFuelStates: List<String> = emptyList(),
    val corridorFuelStats: CorridorFuelStats?,
    val refFuelPriceAud: Double,
    val evPriceCeilingAudPerKwh: Double,
    val rankedStops: List<ScoredEnergyStop>,
    val hazards: List<TrafficHazardDto>,
    val isOfflineFallback: Boolean
)

@Singleton
class PlannerRepository @Inject constructor(
    private val api: CoPilotApi,
    private val scorer: PhevEnergyScorer
) {
    private data class OfflinePlaceEntry(
        val id: String,
        val titleZh: String,
        val titleEn: String,
        val subtitle: String,
        val keywords: List<String>,
        val lat: Double,
        val lng: Double
    )

    private val localAuPlaces = listOf(
        OfflinePlaceEntry("au_qld_gold_coast", "黄金海岸 (Gold Coast)", "Gold Coast", "Gold Coast QLD, Australia", listOf("黄金海岸", "gold coast", "gc"), -28.0167, 153.4000),
        OfflinePlaceEntry("au_qld_surfers_paradise", "冲浪者天堂 (Surfers Paradise)", "Surfers Paradise", "Surfers Paradise QLD 4217", listOf("冲浪者天堂", "surfers paradise"), -28.0023, 153.4145),
        OfflinePlaceEntry("au_qld_brisbane", "布里斯班 (Brisbane CBD)", "Brisbane CBD", "Brisbane QLD 4000", listOf("布里斯班", "brisbane"), -27.4705, 153.0260),
        OfflinePlaceEntry("au_nsw_tweed_heads", "特威德黑兹 (Tweed Heads 州界)", "Tweed Heads", "Tweed Heads NSW 2485", listOf("tweed heads", "特威德", "州界"), -28.1787, 153.5370),
        OfflinePlaceEntry("au_nsw_byron_bay", "拜伦湾 (Byron Bay)", "Byron Bay", "Byron Bay NSW 2481", listOf("拜伦湾", "byron bay"), -28.6474, 153.6020),
        OfflinePlaceEntry("au_nsw_coffs_harbour", "科夫斯港 (Coffs Harbour)", "Coffs Harbour", "Coffs Harbour NSW 2450", listOf("科夫斯港", "考夫斯港", "coffs harbour", "coffs"), -30.2963, 153.1157),
        OfflinePlaceEntry("au_nsw_port_macquarie", "麦考瑞港 (Port Macquarie)", "Port Macquarie", "Port Macquarie NSW 2444", listOf("麦考瑞港", "port macquarie"), -31.4333, 152.9000),
        OfflinePlaceEntry("au_nsw_newcastle", "纽卡斯尔 (Newcastle)", "Newcastle", "Newcastle NSW 2300", listOf("纽卡斯尔", "newcastle"), -32.9283, 151.7817),
        OfflinePlaceEntry("au_nsw_hunter_valley", "猎人谷 (Hunter Valley)", "Hunter Valley", "Pokolbin NSW 2320", listOf("猎人谷", "hunter valley", "pokolbin", "cessnock"), -32.7850, 151.3120),
        OfflinePlaceEntry("au_nsw_gosford", "中央海岸 (Gosford Central Coast)", "Gosford (Central Coast)", "Gosford NSW 2250", listOf("中央海岸", "戈斯福德", "gosford", "central coast"), -33.4269, 151.3420),
        OfflinePlaceEntry("au_nsw_sydney_cbd", "悉尼市中心 (Sydney CBD)", "Sydney CBD", "Sydney NSW 2000", listOf("悉尼", "sydney", "sydney cbd"), -33.8688, 151.2093),
        OfflinePlaceEntry("au_nsw_sydney_airport", "悉尼机场 (Sydney Airport)", "Sydney Airport", "Mascot NSW 2020", listOf("悉尼机场", "机场", "sydney airport", "mascot"), -33.9399, 151.1753),
        OfflinePlaceEntry("au_nsw_chatswood", "车士活 (Chatswood)", "Chatswood", "Chatswood NSW 2067", listOf("车士活", "chatswood"), -33.7969, 151.1803),
        OfflinePlaceEntry("au_nsw_parramatta", "帕拉马塔 (Parramatta)", "Parramatta", "Parramatta NSW 2150", listOf("帕拉马塔", "parramatta"), -33.8151, 151.0011),
        OfflinePlaceEntry("au_nsw_hurstville", "好市围 (Hurstville)", "Hurstville", "Hurstville NSW 2220", listOf("好市围", "hurstville"), -33.9667, 151.1000),
        OfflinePlaceEntry("au_nsw_hornsby", "霍恩斯比 (Hornsby)", "Hornsby", "Hornsby NSW 2077", listOf("霍恩斯比", "hornsby"), -33.7025, 151.0990),
        OfflinePlaceEntry("au_nsw_belrose", "贝尔罗斯 (Belrose)", "Belrose", "Belrose NSW 2085", listOf("belrose", "贝尔罗斯"), -33.7275, 151.2130),
        OfflinePlaceEntry("au_nsw_blue_mountains", "蓝山 (Blue Mountains)", "Blue Mountains (Katoomba)", "Katoomba NSW 2780", listOf("蓝山", "blue mountains", "katoomba"), -33.7123, 150.3119),
        OfflinePlaceEntry("au_nsw_wollongong", "卧龙岗 (Wollongong)", "Wollongong", "Wollongong NSW 2500", listOf("卧龙岗", "wollongong"), -34.4278, 150.8931),
        OfflinePlaceEntry("au_act_canberra", "堪培拉 (Canberra)", "Canberra", "Canberra ACT 2601", listOf("堪培拉", "canberra"), -35.2809, 149.1300),
        OfflinePlaceEntry("au_sa_adelaide_cbd", "阿德莱德市中心 (Adelaide CBD)", "Adelaide CBD", "Adelaide SA 5000", listOf("阿德莱德", "阿德", "adelaide", "adelaide cbd"), -34.9285, 138.6007),
        OfflinePlaceEntry("au_sa_adelaide_airport", "阿德莱德机场 (Adelaide Airport)", "Adelaide Airport", "Adelaide Airport SA 5950", listOf("阿德莱德机场", "adelaide airport", "adl"), -34.9450, 138.5306),
        OfflinePlaceEntry("au_sa_barossa_valley", "巴罗萨谷 (Barossa Valley)", "Barossa Valley", "Tanunda SA 5352", listOf("巴罗萨", "巴罗莎", "barossa", "tanunda", "nuriootpa"), -34.5256, 138.9602),
        OfflinePlaceEntry("au_sa_mclaren_vale", "麦拿伦谷 (McLaren Vale)", "McLaren Vale", "McLaren Vale SA 5171", listOf("麦拿伦谷", "mclaren vale"), -35.2194, 138.5436),
        OfflinePlaceEntry("au_sa_hahndorf", "汉多夫德国村 (Hahndorf)", "Hahndorf", "Hahndorf SA 5245", listOf("汉多夫", "德国村", "hahndorf"), -35.0289, 138.8096),
        OfflinePlaceEntry("au_sa_victor_harbor", "维克多港 (Victor Harbor)", "Victor Harbor", "Victor Harbor SA 5211", listOf("维克多港", "victor harbor"), -35.5528, 138.6214),
        OfflinePlaceEntry("au_sa_murray_bridge", "穆雷桥 (Murray Bridge)", "Murray Bridge", "Murray Bridge SA 5253", listOf("穆雷桥", "墨累桥", "murray bridge"), -35.1199, 139.2747),
        OfflinePlaceEntry("au_sa_mount_gambier", "甘比尔山蓝湖 (Mount Gambier)", "Mount Gambier", "Mount Gambier SA 5290", listOf("甘比尔山", "蓝湖", "mount gambier"), -37.8284, 140.7804),
        OfflinePlaceEntry("au_sa_port_augusta", "奥古斯塔港 (Port Augusta)", "Port Augusta", "Port Augusta SA 5700", listOf("奥古斯塔港", "port augusta"), -32.4936, 137.7628)
    )

    suspend fun searchPlaces(
        query: String,
        language: AppLanguage,
        bias: GeoPoint? = null
    ): List<PlaceSuggestionDto> {
        val trimmed = query.trim()
        if (trimmed.length < 2) return emptyList()

        return runCatching {
            val remote = api.searchPlaces(
                query = trimmed,
                lang = if (language.isZh) "zh" else "en",
                lat = bias?.lat,
                lng = bias?.lng
            )
            if (remote.results.isNotEmpty()) remote.results else searchLocalFallback(trimmed, language)
        }.getOrElse {
            searchLocalFallback(trimmed, language)
        }
    }

    private fun searchLocalFallback(query: String, language: AppLanguage): List<PlaceSuggestionDto> {
        val q = query.lowercase()
        return localAuPlaces
            .filter { p ->
                p.titleZh.lowercase().contains(q) ||
                    p.titleEn.lowercase().contains(q) ||
                    p.subtitle.lowercase().contains(q) ||
                    p.keywords.any { it.contains(q) || q.contains(it) }
            }
            .take(6)
            .map { p ->
                PlaceSuggestionDto(
                    id = p.id,
                    title = if (language.isZh) p.titleZh else p.titleEn,
                    subtitle = p.subtitle,
                    lat = p.lat,
                    lng = p.lng
                )
            }
    }

    suspend fun planAndRank(
        origin: GeoPoint,
        destination: GeoPoint,
        profile: VehicleProfile,
        selectedFuelGrade: String,
        personalFuelDiscountAud: Double,
        minProgressKm: Double?,
        maxProgressKm: Double?,
        preset: RoutePreferencePreset,
        litresToAdd: Double,
        kwhNeeded: Double,
        plannedBreakMin: Double,
        language: AppLanguage
    ): PlannedTripResult {
        val effectiveGrade = selectedFuelGrade.ifBlank { profile.fuelGrade }.uppercase()
        val req = RoutePlanRequestDto(
            origin = LatLngDto(origin.lat, origin.lng),
            destination = LatLngDto(destination.lat, destination.lng),
            fuelGrade = effectiveGrade,
            connectors = profile.connectors.toList(),
            hevLPer100km = profile.hevLPer100km,
            evKwhPer100km = profile.evKwhPer100km,
            chargingEfficiency = profile.chargingEfficiency,
            minProgressKm = minProgressKm,
            maxProgressKm = maxProgressKm
        )

        return runCatching {
            val res = api.planRoute(req)
            val ctx = TripScoringContext(
                refFuelPriceAud = res.refFuelPriceAud,
                litresToAdd = litresToAdd,
                kwhNeededInBattery = kwhNeeded,
                timeValueAudHr = preset.timeValueAudHr,
                plannedBreakMin = plannedBreakMin,
                truncateChargeToBreak = true,
                minNetSaveAud = preset.minNetSaveAud,
                maxDetourMin = preset.maxDetourMin,
                personalFuelDiscountAud = personalFuelDiscountAud,
                isHighwayTrip = res.route.distanceKm >= 40.0
            )
            val domainCandidates = res.candidates.map { dto ->
                EnergyStopCandidate(
                    id = dto.id,
                    mode = if (dto.mode.equals("CHARGE", ignoreCase = true)) EnergyMode.CHARGE else EnergyMode.FUEL,
                    name = dto.name,
                    brand = dto.brand,
                    lat = dto.lat,
                    lng = dto.lng,
                    unitPriceAud = dto.unitPriceAud,
                    deltaKm = dto.deltaKm,
                    deltaDetourMin = dto.deltaDetourMin,
                    stationPowerKw = dto.stationPowerKw ?: 0.0,
                    isDc = dto.isDc ?: true,
                    frictionAud = if (dto.rightTurnPenalty) 0.85 else 0.0,
                    routeProgressKm = dto.routeProgressKm,
                    fuelGrade = dto.fuelGrade ?: effectiveGrade,
                    address = dto.address,
                    priceUpdatedAtMs = dto.priceUpdatedAt
                )
            }
            val decoded = runCatching { PolylineDecoder.decode(res.route.polyline) }
                .getOrDefault(listOf(origin, destination))
                .ifEmpty { listOf(origin, destination) }

            val stats = res.corridorFuelStats?.takeIf { it.stationCount > 0 }?.let { s ->
                CorridorFuelStats(
                    fuelGrade = s.fuelGrade,
                    stationCount = s.stationCount,
                    minPriceCents = s.minPriceCents,
                    minStationName = s.minStationName,
                    minStationProgressKm = s.minStationProgressKm,
                    medianPriceCents = s.medianPriceCents,
                    maxPriceCents = s.maxPriceCents,
                    onRouteBaselinePriceCents = s.onRouteBaselinePriceCents
                )
            }

            PlannedTripResult(
                routePoints = decoded,
                distanceKm = res.route.distanceKm,
                durationMin = res.route.durationMin,
                selectedFuelGrade = res.selectedFuelGrade.ifBlank { effectiveGrade },
                unconfiguredFuelStates = res.unconfiguredFuelStates,
                corridorFuelStats = stats,
                refFuelPriceAud = res.refFuelPriceAud,
                evPriceCeilingAudPerKwh = scorer.computeEvPriceCeilingAudPerKwh(profile, ctx),
                rankedStops = scorer.rankCandidates(domainCandidates, profile, ctx, language),
                hazards = res.hazards,
                isOfflineFallback = false
            )
        }.getOrElse {
            buildOfflineFallbackPlan(
                origin = origin,
                destination = destination,
                profile = profile,
                selectedFuelGrade = effectiveGrade,
                personalFuelDiscountAud = personalFuelDiscountAud,
                preset = preset,
                litresToAdd = litresToAdd,
                kwhNeeded = kwhNeeded,
                plannedBreakMin = plannedBreakMin,
                language = language
            )
        }
    }

    private fun buildOfflineFallbackPlan(
        origin: GeoPoint,
        destination: GeoPoint,
        profile: VehicleProfile,
        selectedFuelGrade: String,
        personalFuelDiscountAud: Double,
        preset: RoutePreferencePreset,
        litresToAdd: Double,
        kwhNeeded: Double,
        plannedBreakMin: Double,
        language: AppLanguage
    ): PlannedTripResult {
        val gradeDeltaAud = when (selectedFuelGrade) {
            "E10" -> -0.04
            "P95" -> +0.14
            "P98" -> +0.22
            "DL", "PDL" -> +0.06
            else -> 0.0
        }
        val refFuel = 1.889 + gradeDeltaAud
        val ctx = TripScoringContext(
            refFuelPriceAud = refFuel,
            litresToAdd = litresToAdd,
            kwhNeededInBattery = kwhNeeded,
            timeValueAudHr = preset.timeValueAudHr,
            plannedBreakMin = plannedBreakMin,
            truncateChargeToBreak = true,
            minNetSaveAud = preset.minNetSaveAud,
            maxDetourMin = preset.maxDetourMin,
            personalFuelDiscountAud = personalFuelDiscountAud,
            isHighwayTrip = true
        )
        val nowMs = System.currentTimeMillis() - 18 * 60 * 1000L
        val offlineStops = listOf(
            EnergyStopCandidate(
                id = "fuel_NSW_4102",
                mode = EnergyMode.FUEL,
                name = "BP Hornsby Highway (On-Route)",
                brand = "BP",
                lat = -33.7012,
                lng = 151.0994,
                unitPriceAud = 1.959 + gradeDeltaAud,
                deltaKm = 0.2,
                deltaDetourMin = 0.5,
                routeProgressKm = 12.0,
                fuelGrade = selectedFuelGrade,
                address = "197 Pacific Hwy, Hornsby NSW 2077",
                priceUpdatedAtMs = nowMs
            ),
            EnergyStopCandidate(
                id = "fuel_NSW_4321",
                mode = EnergyMode.FUEL,
                name = "Metro Petroleum Berowra",
                brand = "Metro",
                lat = -33.6231,
                lng = 151.1492,
                unitPriceAud = 1.779 + gradeDeltaAud,
                deltaKm = 0.8,
                deltaDetourMin = 2.1,
                routeProgressKm = 24.5,
                fuelGrade = selectedFuelGrade,
                address = "975 Pacific Hwy, Berowra NSW 2081",
                priceUpdatedAtMs = nowMs
            ),
            EnergyStopCandidate(
                id = "ev_ocm_9901",
                mode = EnergyMode.CHARGE,
                name = "Cessnock Visitor Centre Free AC",
                brand = "Council Free AC",
                lat = -32.8362,
                lng = 151.3534,
                unitPriceAud = 0.00,
                deltaKm = 0.9,
                deltaDetourMin = 2.2,
                stationPowerKw = 11.0,
                isDc = false,
                routeProgressKm = 138.0
            ),
            EnergyStopCandidate(
                id = "ev_ocm_9902",
                mode = EnergyMode.CHARGE,
                name = "Gosford Town Centre Paid AC",
                brand = "Jolt / Council",
                lat = -33.4265,
                lng = 151.3418,
                unitPriceAud = 0.25,
                deltaKm = 1.5,
                deltaDetourMin = 3.4,
                stationPowerKw = 22.0,
                isDc = false,
                routeProgressKm = 55.0
            ),
            EnergyStopCandidate(
                id = "ev_ocm_9905",
                mode = EnergyMode.CHARGE,
                name = "Evie Wyong M1 350kW Ultra-Fast",
                brand = "Evie Networks",
                lat = -33.2412,
                lng = 151.3965,
                unitPriceAud = 0.68,
                deltaKm = 0.3,
                deltaDetourMin = 0.8,
                stationPowerKw = 350.0,
                isDc = true,
                routeProgressKm = 82.0
            )
        )
        val spine = listOf(
            origin,
            GeoPoint(-33.7012, 151.0994),
            GeoPoint(-33.6231, 151.1492),
            GeoPoint(-33.4382, 151.2945),
            GeoPoint(-33.2415, 151.3962),
            GeoPoint(-32.8350, 151.3560),
            destination
        )
        val minCents = (1.779 + gradeDeltaAud) * 100.0
        val maxCents = (1.959 + gradeDeltaAud) * 100.0
        val stats = CorridorFuelStats(
            fuelGrade = selectedFuelGrade,
            stationCount = 2,
            minPriceCents = minCents,
            minStationName = "Metro Petroleum Berowra",
            minStationProgressKm = 24.5,
            medianPriceCents = refFuel * 100.0,
            maxPriceCents = maxCents,
            onRouteBaselinePriceCents = maxCents
        )
        return PlannedTripResult(
            routePoints = spine,
            distanceKm = 158.4,
            durationMin = 124.0,
            selectedFuelGrade = selectedFuelGrade,
            corridorFuelStats = stats,
            refFuelPriceAud = refFuel,
            evPriceCeilingAudPerKwh = scorer.computeEvPriceCeilingAudPerKwh(profile, ctx),
            rankedStops = scorer.rankCandidates(offlineStops, profile, ctx, language),
            hazards = listOf(
                TrafficHazardDto(
                    id = "hz_offline_1",
                    type = "ROADWORK",
                    severity = "MEDIUM",
                    lat = -33.4810,
                    lng = 151.2010,
                    headline = "M1 Northbound lane closure near Hawkesbury River"
                )
            ),
            isOfflineFallback = true
        )
    }
}
