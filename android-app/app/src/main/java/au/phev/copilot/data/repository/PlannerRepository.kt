package au.phev.copilot.data.repository

import au.phev.copilot.core.geo.GeoPoint
import au.phev.copilot.core.geo.PolylineDecoder
import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.data.remote.CoPilotApi
import au.phev.copilot.data.remote.LatLngDto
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
    suspend fun planAndRank(
        origin: GeoPoint,
        destination: GeoPoint,
        profile: VehicleProfile,
        preset: RoutePreferencePreset,
        litresToAdd: Double,
        kwhNeeded: Double,
        plannedBreakMin: Double,
        language: AppLanguage
    ): PlannedTripResult {
        val req = RoutePlanRequestDto(
            origin = LatLngDto(origin.lat, origin.lng),
            destination = LatLngDto(destination.lat, destination.lng),
            fuelGrade = profile.fuelGrade,
            connectors = profile.connectors.toList(),
            hevLPer100km = profile.hevLPer100km,
            evKwhPer100km = profile.evKwhPer100km,
            chargingEfficiency = profile.chargingEfficiency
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
                    routeProgressKm = dto.routeProgressKm
                )
            }
            val decoded = runCatching { PolylineDecoder.decode(res.route.polyline) }
                .getOrDefault(listOf(origin, destination))
                .ifEmpty { listOf(origin, destination) }

            PlannedTripResult(
                routePoints = decoded,
                distanceKm = res.route.distanceKm,
                durationMin = res.route.durationMin,
                refFuelPriceAud = res.refFuelPriceAud,
                evPriceCeilingAudPerKwh = scorer.computeEvPriceCeilingAudPerKwh(profile, ctx),
                rankedStops = scorer.rankCandidates(domainCandidates, profile, ctx, language),
                hazards = res.hazards,
                isOfflineFallback = false
            )
        }.getOrElse {
            // Milestone 4.4: 弱网/无网优雅降级（使用本地缓存走廊参考数据演示油电算分，不白屏）
            buildOfflineFallbackPlan(origin, destination, profile, preset, litresToAdd, kwhNeeded, plannedBreakMin, language)
        }
    }

    private fun buildOfflineFallbackPlan(
        origin: GeoPoint,
        destination: GeoPoint,
        profile: VehicleProfile,
        preset: RoutePreferencePreset,
        litresToAdd: Double,
        kwhNeeded: Double,
        plannedBreakMin: Double,
        language: AppLanguage
    ): PlannedTripResult {
        val refFuel = 1.919
        val ctx = TripScoringContext(
            refFuelPriceAud = refFuel,
            litresToAdd = litresToAdd,
            kwhNeededInBattery = kwhNeeded,
            timeValueAudHr = preset.timeValueAudHr,
            plannedBreakMin = plannedBreakMin,
            truncateChargeToBreak = true,
            minNetSaveAud = preset.minNetSaveAud,
            maxDetourMin = preset.maxDetourMin,
            isHighwayTrip = true
        )
        val offlineStops = listOf(
            EnergyStopCandidate(
                id = "fuel_NSW_4102",
                mode = EnergyMode.FUEL,
                name = "BP Hornsby Highway (On-Route)",
                brand = "BP",
                lat = -33.7012,
                lng = 151.0994,
                unitPriceAud = 1.959,
                deltaKm = 0.2,
                deltaDetourMin = 0.5,
                routeProgressKm = 12.0
            ),
            EnergyStopCandidate(
                id = "fuel_NSW_4321",
                mode = EnergyMode.FUEL,
                name = "Metro Petroleum Berowra",
                brand = "Metro",
                lat = -33.6231,
                lng = 151.1492,
                unitPriceAud = 1.779,
                deltaKm = 0.8,
                deltaDetourMin = 2.1,
                routeProgressKm = 24.5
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
        return PlannedTripResult(
            routePoints = spine,
            distanceKm = 158.4,
            durationMin = 124.0,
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
