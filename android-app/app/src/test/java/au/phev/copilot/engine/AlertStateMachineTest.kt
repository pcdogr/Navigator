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

    @Test
    fun `P0 camera alert takes strict priority over simultaneous P1 corridor hazard`() {
        val sm = AlertStateMachine(NswRuleCalendar(), language = AppLanguage.EN)
        val normalDay = ZonedDateTime.of(2027, 5, 12, 10, 0, 0, 0, NswRuleCalendar.SYDNEY_ZONE)
        val hazard = RoadAlertPoint(
            id = "hz_live_1",
            type = AlertPointType.HAZARD,
            pos = GeoPoint(-33.7505, 151.2600),
            speedLimitKmh = null,
            headingDeg = null,
            roadName = "M1 lane closure"
        )
        val events = sm.onLocationTick(
            VehicleTelemetry(GeoPoint(-33.7535, 151.2600), 88.0, 0.0, 10_000L),
            listOf(hazard, camera),
            normalDay
        )
        assertEquals(2, events.size)
        assertEquals(AlertPriority.P0_FINE, events.first().priority)
        assertEquals(AlertPriority.P1_HAZARD, events.last().priority)
    }

    @Test
    fun `South Australia cameras do not announce double demerits or tighten tolerance on NSW holiday`() {
        val sm = AlertStateMachine(NswRuleCalendar(), language = AppLanguage.EN)
        val christmasDoubleDemeritDay =
            ZonedDateTime.of(2026, 12, 29, 10, 0, 0, 0, NswRuleCalendar.SYDNEY_ZONE)

        val saCamera = RoadAlertPoint(
            id = "sa_cam_1",
            type = AlertPointType.FIXED_SPEED,
            pos = GeoPoint(-34.9700, 138.6600),
            speedLimitKmh = 80,
            headingDeg = 0.0,
            roadName = "South Eastern Fwy",
            state = "SA"
        )

        // Driving 82 km/h in an 80 zone (within normal +3 km/h tolerance, above +1 km/h DD tolerance)
        val tick = VehicleTelemetry(GeoPoint(-34.9735, 138.6600), 82.0, 0.0, 10_000L)
        val saEvents = sm.onLocationTick(tick, listOf(saCamera), christmasDoubleDemeritDay)
        assertEquals(1, saEvents.size)
        assertFalse(saEvents.first().spokenText.contains("Double demerits"))
        assertFalse(saEvents.first().isOverspeed)
        assertEquals(AlertCueType.P0_NORMAL_DOUBLE, saEvents.first().cueType)
    }

    @Test
    fun `South Australia 25 kmh school zone warns gently outside NSW school windows without false overspeed loop`() {
        val sm = AlertStateMachine(NswRuleCalendar(), language = AppLanguage.ZH)
        // Saturday 13:00 (outside NSW school hours)
        val saturdayNoon = ZonedDateTime.of(2027, 2, 6, 13, 0, 0, 0, NswRuleCalendar.SYDNEY_ZONE)

        val nswSchool = RoadAlertPoint(
            id = "nsw_sch",
            type = AlertPointType.SCHOOL_ZONE,
            pos = GeoPoint(-33.7260, 151.2145),
            speedLimitKmh = 40,
            headingDeg = 0.0,
            roadName = "Forest Way",
            state = "NSW"
        )
        val saSchool = RoadAlertPoint(
            id = "sa_sch",
            type = AlertPointType.SCHOOL_ZONE,
            pos = GeoPoint(-34.9465, 138.6230),
            speedLimitKmh = 25,
            headingDeg = 0.0,
            roadName = "Glen Osmond Rd",
            state = "SA"
        )

        // NSW school zone is silent on Saturday
        val nswTick = VehicleTelemetry(GeoPoint(-33.7295, 151.2145), 55.0, 0.0, 10_000L)
        assertTrue(sm.onLocationTick(nswTick, listOf(nswSchool), saturdayNoon).isEmpty())

        // SA school zone emits 25 km/h child-presence reminder with normal double cue (not urgent overspeed loop)
        val saTick1 = VehicleTelemetry(GeoPoint(-34.9500, 138.6230), 55.0, 0.0, 20_000L)
        val saEvents1 = sm.onLocationTick(saTick1, listOf(saSchool), saturdayNoon)
        assertEquals(1, saEvents1.size)
        assertTrue(saEvents1.first().spokenText.contains("有儿童在场限速 25"))
        assertFalse(saEvents1.first().isOverspeed)
        assertEquals(AlertCueType.P0_NORMAL_DOUBLE, saEvents1.first().cueType)

        // 5 seconds later still at 55 km/h before reaching MID threshold -> no 3.5s overspeed nagging
        val saTick2 = VehicleTelemetry(GeoPoint(-34.9495, 138.6230), 55.0, 0.0, 25_000L)
        assertTrue(sm.onLocationTick(saTick2, listOf(saSchool), saturdayNoon).isEmpty())
    }
}
