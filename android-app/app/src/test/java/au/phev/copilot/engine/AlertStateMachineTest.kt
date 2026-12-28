package au.phev.copilot.engine

import au.phev.copilot.core.calendar.NswRuleCalendar
import au.phev.copilot.core.geo.GeoPoint
import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.engine.alert.*
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class AlertStateMachineTest {

    private val camera = RoadAlertPoint(
        id = "cam_northbound",
        type = AlertPointType.FIXED_SPEED,
        pos = GeoPoint(-33.7500, 151.2600),
        speedLimitKmh = 80,
        headingDeg = 0.0, // 正北方向抓拍
        roadName = "Test Hwy"
    )

    @Test
    fun `opposite direction camera does not trigger false alert`() {
        val sm = AlertStateMachine(NswRuleCalendar())
        val vehicleSouthbound = VehicleTelemetry(
            pos = GeoPoint(-33.7540, 151.2600), // 在摄像头南边 ~445m
            speedKmh = 95.0,
            bearingDeg = 180.0, // 朝南开（反方向）
            timestampMs = 1_000L
        )
        val events = sm.onLocationTick(vehicleSouthbound, listOf(camera))
        assertTrue(events.isEmpty())
    }

    @Test
    fun `overspeed triggers urgent triple cue and repeats every 3_5 seconds`() {
        val sm = AlertStateMachine(NswRuleCalendar())
        val nonDoubleDemeritDay = ZonedDateTime.of(2027, 5, 12, 10, 0, 0, 0, NswRuleCalendar.SYDNEY_ZONE)

        // 距离约 445m，超速 92 km/h (限速 80)
        val t1 = VehicleTelemetry(GeoPoint(-33.7540, 151.2600), 92.0, 0.0, 10_000L)
        val e1 = sm.onLocationTick(t1, listOf(camera), nonDoubleDemeritDay)
        assertEquals(1, e1.size)
        assertEquals(AlertCueType.P0_URGENT_TRIPLE, e1.first().cueType)

        // 2 秒后仍在超速，未满 3.5 秒不应重复
        val t2 = VehicleTelemetry(GeoPoint(-33.7538, 151.2600), 92.0, 0.0, 12_000L)
        assertTrue(sm.onLocationTick(t2, listOf(camera), nonDoubleDemeritDay).isEmpty())

        // 4 秒后仍在超速，必须再次急促提醒
        val t3 = VehicleTelemetry(GeoPoint(-33.7536, 151.2600), 92.0, 0.0, 14_000L)
        val e3 = sm.onLocationTick(t3, listOf(camera), nonDoubleDemeritDay)
        assertEquals(1, e3.size)
        assertEquals(AlertCueType.P0_URGENT_TRIPLE, e3.first().cueType)
    }

    @Test
    fun `english language switch emits English spoken announcements and double demerit prefix`() {
        val sm = AlertStateMachine(NswRuleCalendar(), language = AppLanguage.EN)
        val doubleDemeritDay = ZonedDateTime.of(2026, 12, 29, 10, 0, 0, 0, NswRuleCalendar.SYDNEY_ZONE)
        val t1 = VehicleTelemetry(GeoPoint(-33.7535, 151.2600), 78.0, 0.0, 10_000L)

        val events = sm.onLocationTick(t1, listOf(camera), doubleDemeritDay)
        assertEquals(1, events.size)
        assertTrue(events.first().spokenText.contains("Double demerits active!"))
        assertTrue(events.first().spokenText.contains("Fixed speed camera"))
    }

    @Test
    fun `point to point zone tracks average speed and fires P0 alarm when average exceeds limit`() {
        val sm = AlertStateMachine(NswRuleCalendar(), language = AppLanguage.EN)
        val normalDay = ZonedDateTime.of(2027, 5, 12, 10, 0, 0, 0, NswRuleCalendar.SYDNEY_ZONE)
        val p2pStart = RoadAlertPoint(
            id = "p2p_start",
            type = AlertPointType.P2P_START,
            pos = GeoPoint(-33.2550, 151.4000),
            speedLimitKmh = 100,
            headingDeg = 0.0,
            roadName = "M1 P2P"
        )
        val p2pEnd = RoadAlertPoint(
            id = "p2p_end",
            type = AlertPointType.P2P_END,
            pos = GeoPoint(-33.2450, 151.4000),
            speedLimitKmh = 100,
            headingDeg = 0.0,
            roadName = "M1 P2P"
        )
        val points = listOf(p2pStart, p2pEnd)

        // 1. 先进入 P2P_START 近距 (< 80m)
        sm.onLocationTick(VehicleTelemetry(GeoPoint(-33.2554, 151.4000), 100.0, 0.0, 1_000L), points, normalDay)
        // 2. 驶过 P2P_START (> 15m past) -> 激活区间测速会话
        sm.onLocationTick(VehicleTelemetry(GeoPoint(-33.2547, 151.4000), 115.0, 0.0, 3_000L), points, normalDay)
        assertNotNull(sm.latestP2pStatus)

        // 3. 6 秒后以 ~125 km/h 均速向北推进约 208m (0.00187 deg lat)
        val overspeedEvents = sm.onLocationTick(
            VehicleTelemetry(GeoPoint(-33.2528, 151.4000), 125.0, 0.0, 9_000L),
            points,
            normalDay
        )
        assertTrue(sm.latestP2pStatus!!.isOverspeed)
        assertTrue(overspeedEvents.any { it.cueType == AlertCueType.P0_URGENT_TRIPLE })
    }
}
