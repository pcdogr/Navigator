package au.phev.copilot.engine

import au.phev.copilot.core.calendar.NswRuleCalendar
import au.phev.copilot.core.geo.GeoPoint
import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.engine.alert.*
import au.phev.copilot.engine.simulation.MockRouteSimulator
import au.phev.copilot.engine.simulation.VirtualSimScenario
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class VirtualRoadTripSimulationTest {

    @Test
    fun `NSW to QLD M1 curved border road-trip fires all 3 highway cameras and turns off double demerits in QLD`() = runBlocking {
        val sm = AlertStateMachine(NswRuleCalendar(), language = AppLanguage.EN)
        val christmasDoubleDemeritDay =
            ZonedDateTime.of(2026, 12, 29, 10, 30, 0, 0, NswRuleCalendar.SYDNEY_ZONE)

        val bundle = MockRouteSimulator.scenarioBundle(VirtualSimScenario.NSW_TO_QLD_M1)
        // 额外在昆州弯道旁放置一个反方向（南向 145°）摄像头，验证弯道走廊同样严格拦截对向误报
        val oppositeQldCamera = RoadAlertPoint(
            id = "qld_opposite_southbound",
            type = AlertPointType.FIXED_SPEED,
            pos = GeoPoint(-28.1518, 153.5033),
            speedLimitKmh = 90,
            headingDeg = 145.0,
            roadName = "M1 Tugun Southbound Opposite",
            state = "QLD"
        )
        val allPoints = bundle.guaranteedPoints + oppositeQldCamera

        val ticks = MockRouteSimulator.simulationFlow(
            scenario = VirtualSimScenario.NSW_TO_QLD_M1,
            intervalMs = 0L
        ).toList()
        assertTrue("Expected >= 30 virtual telemetry ticks", ticks.size >= 30)

        val firedEvents = mutableListOf<AlertEvent>()
        for (t in ticks) {
            firedEvents += sm.onLocationTick(
                telemetry = t,
                nearbyPoints = allPoints,
                now = christmasDoubleDemeritDay,
                activeRoutePolyline = bundle.routePolyline
            )
        }

        val firedIds = firedEvents.map { it.id }.toSet()
        assertTrue("NSW Tweed Tunnel camera must fire", "nsw_m1_tweed_tunnel" in firedIds)
        assertTrue("QLD Tugun Tunnel camera must fire", "qld_m1_tugun_tunnel" in firedIds)
        assertTrue("QLD Currumbin Phone/Seatbelt camera on 28-deg curve must fire", "qld_m1_currumbin_mpdc" in firedIds)
        assertFalse("Opposite carriageway camera must NEVER fire", "qld_opposite_southbound" in firedIds)

        // NSW 点位在圣诞双倍扣分期必须提示 Double demerits，而跨过州界后的 QLD 点位绝不能误报双倍扣分
        val nswSpoken = firedEvents.filter { it.id == "nsw_m1_tweed_tunnel" }.map { it.spokenText }
        val qldSpoken = firedEvents.filter { it.id.startsWith("qld_") }.map { it.spokenText }
        assertTrue(nswSpoken.any { it.contains("Double demerits active!") })
        assertTrue(qldSpoken.none { it.contains("Double demerits") })
    }

    @Test
    fun `South Australia Adelaide virtual road-trip handles 25kmh school zone gently and catches MPDC overspeed`() = runBlocking {
        val sm = AlertStateMachine(NswRuleCalendar(), language = AppLanguage.ZH)
        val saturdayAfternoon =
            ZonedDateTime.of(2027, 1, 2, 14, 0, 0, 0, NswRuleCalendar.SYDNEY_ZONE)

        val bundle = MockRouteSimulator.scenarioBundle(VirtualSimScenario.SA_ADELAIDE)
        val ticks = MockRouteSimulator.simulationFlow(
            scenario = VirtualSimScenario.SA_ADELAIDE,
            intervalMs = 0L
        ).toList()

        val firedEvents = mutableListOf<AlertEvent>()
        for (t in ticks) {
            firedEvents += sm.onLocationTick(
                telemetry = t,
                nearbyPoints = bundle.guaranteedPoints,
                now = saturdayAfternoon,
                activeRoutePolyline = bundle.routePolyline
            )
        }

        val schoolEvents = firedEvents.filter { it.id == "sa_sch_401" }
        assertTrue("SA 25km/h school zone must warn even on Saturday", schoolEvents.isNotEmpty())
        assertTrue(schoolEvents.all { !it.isOverspeed && it.cueType == AlertCueType.P0_NORMAL_DOUBLE })
        assertTrue(schoolEvents.first().spokenText.contains("有儿童在场限速 25"))

        val mpdcEvents = firedEvents.filter { it.id == "sa_mpdc_101" }
        assertTrue("SA South Rd MPDC must fire urgent overspeed alert at 68 km/h in 60 zone",
            mpdcEvents.any { it.isOverspeed && it.cueType == AlertCueType.P0_URGENT_TRIPLE })
    }

    @Test
    fun `curved motorway camera 850m ahead is caught at FAR stage when route polyline is active`() {
        val sm = AlertStateMachine(NswRuleCalendar(), language = AppLanguage.ZH)
        val normalDay = ZonedDateTime.of(2027, 5, 12, 10, 0, 0, 0, NswRuleCalendar.SYDNEY_ZONE)

        // 模拟一段向北行驶 450m 后向东北弯折 32° 再延伸 450m 的高速弯道（总弧长 ~900m）
        val curvedHighway = listOf(
            GeoPoint(-30.3000, 153.1100), // Vehicle here heading due North (0°) at 110 km/h
            GeoPoint(-30.2960, 153.1100), // Curve apex (~445m north)
            GeoPoint(-30.2926, 153.1126)  // Camera on curved NE segment (~895m along road, >240m off 0° straight ray!)
        )
        val curvedCamera = RoadAlertPoint(
            id = "coffs_curve_cam",
            type = AlertPointType.FIXED_SPEED,
            pos = GeoPoint(-30.2926, 153.1126),
            speedLimitKmh = 100,
            headingDeg = 34.0, // Matches road tangent AFTER the bend!
            roadName = "M1 Coffs Curve",
            state = "NSW"
        )
        val vehicleAtEntry = VehicleTelemetry(
            pos = GeoPoint(-30.3000, 153.1100),
            speedKmh = 110.0, // farDistM = 990m
            bearingDeg = 0.0,
            timestampMs = 1_000L
        )

        // 无路线折线时，直线射线横向偏移 ~245m > 35m 且车头 0° 与弯后摄像头 34° 偏离，远距无法确认
        val withoutPoly = sm.onLocationTick(vehicleAtEntry, listOf(curvedCamera), normalDay, emptyList())
        assertTrue(withoutPoly.isEmpty())

        // 有规划路线折线时，摄像头距路线折线垂直距离 0m <= 35m 且与弯后切线方向一致 -> 900m 远距精准触发！
        val withPoly = sm.onLocationTick(vehicleAtEntry, listOf(curvedCamera), normalDay, curvedHighway)
        assertEquals(1, withPoly.size)
        assertEquals("coffs_curve_cam", withPoly.first().id)
    }
}
