package au.phev.copilot.engine.simulation

import au.phev.copilot.core.geo.GeoPoint
import au.phev.copilot.core.geo.SpatialCorridorMatcher
import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.engine.alert.AlertPointType
import au.phev.copilot.engine.alert.RoadAlertPoint
import au.phev.copilot.engine.alert.VehicleTelemetry
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

enum class VirtualSimScenario {
    NSW_TO_QLD_M1,
    SA_ADELAIDE,
    NSW_BEROWRA;

    fun label(lang: AppLanguage): String = when (this) {
        NSW_TO_QLD_M1 -> if (lang.isZh) "新州→昆州 M1 弯道跨州" else "NSW→QLD M1 Border Curve"
        SA_ADELAIDE -> if (lang.isZh) "南澳阿德 MPDC+25学校区" else "SA Adelaide MPDC+25 Zone"
        NSW_BEROWRA -> if (lang.isZh) "悉尼北岸 M1 超速回放" else "Sydney M1 Berowra"
    }
}

/**
 * 多州实景虚拟路测仿真器：
 * 支持在真机与纯 JVM 环境下复现：
 * 1. 新州->昆士兰 M1 跨州高速弯道（Tweed Heads 隧道 90 -> 跨越州界进入昆州 Tugun / Currumbin 手机安全带门架 100），
 *    验证弯道折线走廊 950m 远距不漏报、超速死磕报警、以及进入昆州后自动解除新州双倍扣分状态；
 * 2. 南澳阿德莱德（25 km/h 有儿童在场学校区温和提醒 + South Rd MPDC 手机抓拍 + 全年无双倍扣分）；
 * 3. 悉尼北岸 Berowra M1（正向超速三段循环 + 对向摄像头零误报）。
 */
object MockRouteSimulator {

    data class ScenarioBundle(
        val routePolyline: List<GeoPoint>,
        val guaranteedPoints: List<RoadAlertPoint>
    )

    fun scenarioBundle(scenario: VirtualSimScenario): ScenarioBundle = when (scenario) {
        VirtualSimScenario.NSW_TO_QLD_M1 -> {
            // 真实 M1 新昆边境弯道折线：从 Tweed Heads West (NSW) 经 Tugun 隧道向西北弯折进入 Currumbin (QLD)
            val poly = listOf(
                GeoPoint(-28.1810, 153.5245), // NSW M1 South of Tweed Tunnel
                GeoPoint(-28.1760, 153.5215),
                GeoPoint(-28.1725, 153.5190), // Camera 1: NSW Tweed Tunnel Approach (90 km/h)
                GeoPoint(-28.1650, 153.5135), // NSW / QLD Border (-28.168)
                GeoPoint(-28.1520, 153.5035), // Camera 2: QLD Tugun Tunnel (90 km/h)
                GeoPoint(-28.1440, 153.4890), // Highway curves ~28 deg West-Northwest!
                GeoPoint(-28.1365, 153.4715), // Camera 3: QLD Currumbin MPDC Phone/Seatbelt (100 km/h)
                GeoPoint(-28.1310, 153.4610)
            )
            val pts = listOf(
                RoadAlertPoint(
                    id = "nsw_m1_tweed_tunnel",
                    type = AlertPointType.FIXED_SPEED,
                    pos = GeoPoint(-28.1725, 153.5190),
                    speedLimitKmh = 90,
                    headingDeg = 332.0,
                    roadName = "M1 Tugun Bypass Approach, Tweed Heads (NSW)",
                    state = "NSW"
                ),
                RoadAlertPoint(
                    id = "qld_m1_tugun_tunnel",
                    type = AlertPointType.FIXED_SPEED,
                    pos = GeoPoint(-28.1520, 153.5035),
                    speedLimitKmh = 90,
                    headingDeg = 325.0,
                    roadName = "M1 Tugun Bypass Tunnel (QLD)",
                    state = "QLD"
                ),
                RoadAlertPoint(
                    id = "qld_m1_currumbin_mpdc",
                    type = AlertPointType.PHONE_SEATBELT,
                    pos = GeoPoint(-28.1365, 153.4715),
                    speedLimitKmh = 100,
                    headingDeg = 298.0,
                    roadName = "M1 Currumbin Creek Gantry (QLD Phone/Seatbelt)",
                    state = "QLD"
                )
            )
            ScenarioBundle(poly, pts)
        }

        VirtualSimScenario.SA_ADELAIDE -> {
            val poly = listOf(
                GeoPoint(-34.9535, 138.6230),
                GeoPoint(-34.9465, 138.6230), // SA 25 km/h School Zone
                GeoPoint(-34.9350, 138.5950),
                GeoPoint(-34.9182, 138.5635), // SA South Rd Torrensville MPDC (60 km/h)
                GeoPoint(-34.9120, 138.5635)
            )
            val pts = listOf(
                RoadAlertPoint(
                    id = "sa_sch_401",
                    type = AlertPointType.SCHOOL_ZONE,
                    pos = GeoPoint(-34.9465, 138.6230),
                    speedLimitKmh = 25,
                    headingDeg = null,
                    roadName = "Glen Osmond Rd School Zone, Parkside",
                    state = "SA"
                ),
                RoadAlertPoint(
                    id = "sa_mpdc_101",
                    type = AlertPointType.PHONE_SEATBELT,
                    pos = GeoPoint(-34.9182, 138.5635),
                    speedLimitKmh = 60,
                    headingDeg = null,
                    roadName = "South Rd, Torrensville (SA MPDC)",
                    state = "SA"
                )
            )
            ScenarioBundle(poly, pts)
        }

        VirtualSimScenario.NSW_BEROWRA -> {
            val poly = listOf(
                GeoPoint(-33.6293, 151.1488),
                GeoPoint(-33.6215, 151.1505),
                GeoPoint(-33.6195, 151.1510)
            )
            val pts = listOf(
                RoadAlertPoint(
                    id = "nsw_cam_1002",
                    type = AlertPointType.FIXED_SPEED,
                    pos = GeoPoint(-33.6215, 151.1505),
                    speedLimitKmh = 90,
                    headingDeg = 10.0,
                    roadName = "Pacific Hwy, Berowra (Northbound)",
                    state = "NSW"
                ),
                RoadAlertPoint(
                    id = "nsw_cam_1003",
                    type = AlertPointType.FIXED_SPEED,
                    pos = GeoPoint(-33.6218, 151.1502),
                    speedLimitKmh = 90,
                    headingDeg = 190.0,
                    roadName = "Pacific Hwy, Berowra (Southbound)",
                    state = "NSW"
                )
            )
            ScenarioBundle(poly, pts)
        }
    }

    fun simulationFlow(
        scenario: VirtualSimScenario,
        intervalMs: Long = 1_000L
    ): Flow<VehicleTelemetry> = when (scenario) {
        VirtualSimScenario.NSW_BEROWRA -> berowraNorthboundFlow(intervalMs)
        VirtualSimScenario.NSW_TO_QLD_M1 -> polylineDriveFlow(
            polyline = scenarioBundle(scenario).routePolyline,
            speedProfileKmh = { progressRatio ->
                // 前半段在新州隧道口模拟超速 103 km/h (限速90)，随后降回 88 km/h，进入昆州 Currumbin 模拟 98 km/h (限速100)
                when {
                    progressRatio < 0.22 -> 103.0
                    progressRatio < 0.60 -> 88.0
                    else -> 98.0
                }
            },
            simStepSeconds = 3.2, // 约 48 个 tick 跑完 6.8 km 跨州路段
            intervalMs = intervalMs
        )
        VirtualSimScenario.SA_ADELAIDE -> polylineDriveFlow(
            polyline = scenarioBundle(scenario).routePolyline,
            speedProfileKmh = { progressRatio ->
                // 先以 55 km/h 经过 25km/h 南澳学校区（验证温和提醒不乱响急促死磕），进入 MPDC 远距预警区时超速至 68 km/h 随后踩刹车降回 56
                when {
                    progressRatio < 0.45 -> 55.0
                    progressRatio < 0.89 -> 68.0
                    else -> 56.0
                }
            },
            simStepSeconds = 2.5,
            intervalMs = intervalMs
        )
    }

    fun berowraNorthboundFlow(intervalMs: Long = 1_000L): Flow<VehicleTelemetry> = flow {
        var current = GeoPoint(-33.6293, 151.1488)
        val targetAfterCamera = GeoPoint(-33.6195, 151.1510)
        val bearing = SpatialCorridorMatcher.bearingDegrees(current, targetAfterCamera)

        for (tick in 0 until 36) {
            val speedKmh = if (tick < 18) 104.0 else 85.0
            val metersPerSec = speedKmh / 3.6
            emit(
                VehicleTelemetry(
                    pos = current,
                    speedKmh = speedKmh,
                    bearingDeg = bearing,
                    timestampMs = System.currentTimeMillis()
                )
            )
            if (intervalMs > 0) delay(intervalMs)
            current = stepForward(current, bearing, metersPerSec * 1.0)
        }
    }

    private fun polylineDriveFlow(
        polyline: List<GeoPoint>,
        speedProfileKmh: (Double) -> Double,
        simStepSeconds: Double,
        intervalMs: Long
    ): Flow<VehicleTelemetry> = flow {
        if (polyline.size < 2) return@flow
        val cumMeters = DoubleArray(polyline.size)
        for (i in 1 until polyline.size) {
            cumMeters[i] = cumMeters[i - 1] + SpatialCorridorMatcher.haversineMeters(polyline[i - 1], polyline[i])
        }
        val totalMeters = cumMeters.last().coerceAtLeast(1.0)
        var travelledM = 0.0
        var virtualClockMs = System.currentTimeMillis()

        while (travelledM <= totalMeters) {
            val ratio = (travelledM / totalMeters).coerceIn(0.0, 1.0)
            val speedKmh = speedProfileKmh(ratio)
            val sample = interpolateAlongPolyline(polyline, cumMeters, travelledM)
            emit(
                VehicleTelemetry(
                    pos = sample.first,
                    speedKmh = speedKmh,
                    bearingDeg = sample.second,
                    timestampMs = virtualClockMs
                )
            )
            if (intervalMs > 0) delay(intervalMs)
            val stepM = (speedKmh / 3.6) * simStepSeconds
            travelledM += stepM
            virtualClockMs += (simStepSeconds * 1000.0).toLong()
        }
    }

    private fun interpolateAlongPolyline(
        pts: List<GeoPoint>,
        cumMeters: DoubleArray,
        targetM: Double
    ): Pair<GeoPoint, Double> {
        if (targetM <= 0.0) {
            return pts[0] to SpatialCorridorMatcher.bearingDegrees(pts[0], pts[1])
        }
        val last = pts.lastIndex
        if (targetM >= cumMeters[last]) {
            return pts[last] to SpatialCorridorMatcher.bearingDegrees(pts[last - 1], pts[last])
        }
        for (i in 0 until last) {
            val s = cumMeters[i]
            val e = cumMeters[i + 1]
            if (targetM in s..e) {
                val span = (e - s).coerceAtLeast(0.01)
                val t = ((targetM - s) / span).coerceIn(0.0, 1.0)
                val pos = GeoPoint(
                    lat = pts[i].lat + t * (pts[i + 1].lat - pts[i].lat),
                    lng = pts[i].lng + t * (pts[i + 1].lng - pts[i].lng)
                )
                return pos to SpatialCorridorMatcher.bearingDegrees(pts[i], pts[i + 1])
            }
        }
        return pts[last] to SpatialCorridorMatcher.bearingDegrees(pts[last - 1], pts[last])
    }

    private fun stepForward(from: GeoPoint, bearingDeg: Double, distanceM: Double): GeoPoint {
        val rad = Math.toRadians(bearingDeg)
        val dLat = (distanceM * cos(rad)) / 111_320.0
        val dLng = (distanceM * sin(rad)) /
            (111_320.0 * cos(Math.toRadians(from.lat)).coerceAtLeast(0.2))
        return GeoPoint(from.lat + dLat, from.lng + dLng)
    }
}
