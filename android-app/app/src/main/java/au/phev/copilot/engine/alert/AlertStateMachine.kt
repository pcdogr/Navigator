package au.phev.copilot.engine.alert

import au.phev.copilot.core.calendar.NswRuleCalendar
import au.phev.copilot.core.geo.GeoPoint
import au.phev.copilot.core.geo.SpatialCorridorMatcher
import au.phev.copilot.core.i18n.AppLanguage
import java.time.ZonedDateTime
import kotlin.math.max
import kotlin.math.roundToInt

data class RoadAlertPoint(
    val id: String,
    val type: AlertPointType,
    val pos: GeoPoint,
    val speedLimitKmh: Int?,
    val headingDeg: Double?,
    val roadName: String,
    val state: String = "NSW"
)

data class VehicleTelemetry(
    val pos: GeoPoint,
    val speedKmh: Double,
    val bearingDeg: Double,
    val timestampMs: Long
)

/**
 * Milestone 4.3: 区间测速 (Point-to-Point) 实时平均车速追踪快照。
 */
data class ActiveP2pStatus(
    val startPointId: String,
    val roadName: String,
    val speedLimitKmh: Int,
    val distanceTravelledKm: Double,
    val elapsedSeconds: Double,
    val averageSpeedKmh: Double,
    val isOverspeed: Boolean
)

data class NearestAheadSummary(
    val point: RoadAlertPoint,
    val distanceMeters: Int,
    val isOverspeed: Boolean
)

private enum class AlertStage { NONE, FAR_WARNED, MID_WARNED, CLOSE_WARNED, PASSED }

private data class TrackedState(
    var stage: AlertStage = AlertStage.NONE,
    var lastOverspeedAlertMs: Long = 0L,
    var minDistSeenM: Double = Double.MAX_VALUE,
    var passedAtMs: Long = 0L
)

private data class P2pSession(
    val startId: String,
    val state: String,
    val roadName: String,
    val speedLimitKmh: Int,
    val startedAtMs: Long,
    var lastPos: GeoPoint,
    var accumulatedMeters: Double = 0.0,
    var lastOverspeedAlertMs: Long = 0L
)

/**
 * P0 罚款三段式重复预警 + 超速死磕循环 + 区间测速均速追踪状态机（支持 NSW / SA 多州交规自动切换）。
 * 纯 Kotlin 实现，无 Android SDK 依赖，支持中英双语实时切换，可完整跑 JVM 单元测试。
 */
class AlertStateMachine(
    @Volatile var calendar: NswRuleCalendar = NswRuleCalendar(),
    private val maxLateralOffsetM: Double = 35.0,
    @Volatile var normalToleranceKmh: Double = 3.0,
    @Volatile var doubleDemeritToleranceKmh: Double = 1.0,
    private val overspeedRepeatIntervalMs: Long = 3_500L,
    private val passedCooldownMs: Long = 300_000L,
    @Volatile var language: AppLanguage = AppLanguage.ZH
) {
    private val tracked = HashMap<String, TrackedState>()
    private var activeP2p: P2pSession? = null

    var latestAheadSummary: NearestAheadSummary? = null
        private set

    var latestP2pStatus: ActiveP2pStatus? = null
        private set

    fun reset() {
        tracked.clear()
        activeP2p = null
        latestAheadSummary = null
        latestP2pStatus = null
    }

    fun onLocationTick(
        telemetry: VehicleTelemetry,
        nearbyPoints: List<RoadAlertPoint>,
        now: ZonedDateTime = ZonedDateTime.now(NswRuleCalendar.SYDNEY_ZONE),
        activeRoutePolyline: List<GeoPoint> = emptyList()
    ): List<AlertEvent> {
        val events = ArrayList<AlertEvent>()
        val lang = language
        val isCalendarDoubleDemerit = calendar.isDoubleDemeritActive(now)

        val farDistM = max(350.0, telemetry.speedKmh * 9.0)
        val midDistM = max(150.0, telemetry.speedKmh * 4.5)
        val closeDistM = 100.0

        var closestAhead: NearestAheadSummary? = null

        // 更新正在进行的区间测速 (Point-to-Point) 里程与均速（按该区间所属州判定双倍扣分容差）
        updateActiveP2pSession(telemetry, isCalendarDoubleDemerit, lang, events)

        for (pt in nearbyPoints) {
            val isSaPoint = pt.state.equals("SA", ignoreCase = true)
            val isPointDoubleDemerit =
                isCalendarDoubleDemerit && stateUsesDoubleDemerits(pt.state)
            val tolerance =
                if (isPointDoubleDemerit) doubleDemeritToleranceKmh else normalToleranceKmh

            // 新州等定时段 School Zone 仅在上下学窗口激活；南澳 (SA) 25 km/h 学校区全天候“有儿童在场即生效”需温和提醒
            if (pt.type == AlertPointType.SCHOOL_ZONE && !isSaPoint && !calendar.isSchoolZoneActive(now)) {
                continue
            }

            val state = tracked.getOrPut(pt.id) { TrackedState() }

            // 冷却中的已通过点位直接跳过
            if (state.stage == AlertStage.PASSED) {
                if (telemetry.timestampMs - state.passedAtMs < passedCooldownMs) continue
                state.stage = AlertStage.NONE
                state.minDistSeenM = Double.MAX_VALUE
            }

            val eval = SpatialCorridorMatcher.evaluateTargetAhead(
                vehiclePos = telemetry.pos,
                vehicleBearingDeg = telemetry.bearingDeg,
                targetPos = pt.pos,
                activeRoutePolyline = activeRoutePolyline,
                maxLateralMeters = maxLateralOffsetM
            )

            // 防误报三重门校验 1：航向角夹角 <= 45°（若走曲线走廊匹配，则按摄像头所在路段的切线方向比对，防止弯前误拒）
            if (!SpatialCorridorMatcher.isHeadingCompatible(eval.referenceHeadingDeg, pt.headingDeg)) {
                continue
            }

            // 已驶过判定（并触发 P2P 区间起点/终点状态切换）
            if (eval.forwardMeters < -15.0 && state.minDistSeenM < 80.0) {
                state.stage = AlertStage.PASSED
                state.passedAtMs = telemetry.timestampMs
                handlePointPassed(pt, telemetry, tolerance, lang, events)
                continue
            }

            // 防误报三重门校验 2 & 3：位于正前方 + 横向偏移/路线垂直距离 <= 35m
            if (eval.forwardMeters <= 0.0 || eval.effectiveLateralMeters > maxLateralOffsetM) {
                continue
            }

            val distM = eval.forwardMeters
            val isConditionalSaSchoolZone = isSaPoint && pt.type == AlertPointType.SCHOOL_ZONE
            val isOverspeed = !isConditionalSaSchoolZone &&
                pt.speedLimitKmh != null &&
                telemetry.speedKmh > (pt.speedLimitKmh + tolerance)

            if (distM <= farDistM * 1.4) {
                if (closestAhead == null || distM < closestAhead.distanceMeters) {
                    closestAhead = NearestAheadSummary(pt, distM.roundToInt(), isOverspeed)
                }
            }

            if (distM > farDistM) continue
            if (distM < state.minDistSeenM) state.minDistSeenM = distM

            val label = labelFor(pt.type, pt.state, lang)
            val limitSuffix = formatLimitSuffix(pt.speedLimitKmh, isConditionalSaSchoolZone, lang)

            // 阶段跃迁（远 -> 中 -> 近三段必报）
            var stageTriggered = false
            when {
                distM <= closeDistM && state.stage.ordinal < AlertStage.CLOSE_WARNED.ordinal -> {
                    state.stage = AlertStage.CLOSE_WARNED
                    stageTriggered = true
                    val msg = if (lang.isZh) {
                        "$label 就在前方$limitSuffix"
                    } else {
                        "$label right ahead$limitSuffix"
                    }
                    events.add(buildEvent(pt, distM, isOverspeed, msg))
                }
                distM <= midDistM && state.stage.ordinal < AlertStage.MID_WARNED.ordinal -> {
                    state.stage = AlertStage.MID_WARNED
                    stageTriggered = true
                    val rounded = round50(distM)
                    val msg = if (lang.isZh) {
                        "前方 $rounded 米 $label$limitSuffix"
                    } else {
                        "$label in $rounded meters$limitSuffix"
                    }
                    events.add(buildEvent(pt, distM, isOverspeed, msg))
                }
                distM <= farDistM && state.stage == AlertStage.NONE -> {
                    state.stage = AlertStage.FAR_WARNED
                    stageTriggered = true
                    val rounded = round50(distM)
                    val msg = if (lang.isZh) {
                        val prefix = if (isPointDoubleDemerit) "双倍扣分日注意！" else ""
                        "${prefix}前方 $rounded 米 $label$limitSuffix"
                    } else {
                        val prefix = if (isPointDoubleDemerit) "Double demerits active! " else ""
                        "${prefix}$label in $rounded meters$limitSuffix"
                    }
                    events.add(buildEvent(pt, distM, isOverspeed, msg))
                }
            }

            if (stageTriggered && isOverspeed) {
                state.lastOverspeedAlertMs = telemetry.timestampMs
            } else if (!stageTriggered && isOverspeed) {
                // 超速死磕循环：未降速前每 3.5 秒重复紧急警报
                if (telemetry.timestampMs - state.lastOverspeedAlertMs >= overspeedRepeatIntervalMs) {
                    state.lastOverspeedAlertMs = telemetry.timestampMs
                    val msg = if (lang.isZh) {
                        "注意超速！请减速$limitSuffix"
                    } else {
                        "Overspeeding! Slow down$limitSuffix"
                    }
                    events.add(buildEvent(pt, distM, true, msg))
                }
            }
        }

        latestAheadSummary = closestAhead
        return events.sortedByDescending { it.priority.weight }
    }

    private fun handlePointPassed(
        pt: RoadAlertPoint,
        telemetry: VehicleTelemetry,
        tolerance: Double,
        lang: AppLanguage,
        events: MutableList<AlertEvent>
    ) {
        when (pt.type) {
            AlertPointType.P2P_START -> {
                val limit = pt.speedLimitKmh ?: 110
                activeP2p = P2pSession(
                    startId = pt.id,
                    state = pt.state,
                    roadName = pt.roadName,
                    speedLimitKmh = limit,
                    startedAtMs = telemetry.timestampMs,
                    lastPos = telemetry.pos
                )
                latestP2pStatus = ActiveP2pStatus(
                    startPointId = pt.id,
                    roadName = pt.roadName,
                    speedLimitKmh = limit,
                    distanceTravelledKm = 0.0,
                    elapsedSeconds = 0.0,
                    averageSpeedKmh = telemetry.speedKmh,
                    isOverspeed = telemetry.speedKmh > (limit + tolerance)
                )
            }
            AlertPointType.P2P_END -> {
                if (activeP2p != null) {
                    val status = latestP2pStatus
                    activeP2p = null
                    latestP2pStatus = null
                    val avgText = status?.averageSpeedKmh?.roundToInt() ?: pt.speedLimitKmh ?: 0
                    val doneMsg = if (lang.isZh) {
                        "已驶出区间测速，区间均速 $avgText"
                    } else {
                        "Exited average speed zone, average $avgText"
                    }
                    events.add(
                        AlertEvent(
                            id = "${pt.id}_p2p_exit",
                            priority = AlertPriority.P0_FINE,
                            cueType = AlertCueType.P0_NORMAL_DOUBLE,
                            spokenText = doneMsg,
                            speedLimitKmh = pt.speedLimitKmh,
                            distanceMeters = 0,
                            isOverspeed = false
                        )
                    )
                }
            }
            else -> Unit
        }
    }

    private fun updateActiveP2pSession(
        telemetry: VehicleTelemetry,
        isCalendarDoubleDemerit: Boolean,
        lang: AppLanguage,
        events: MutableList<AlertEvent>
    ) {
        val session = activeP2p ?: run {
            latestP2pStatus = null
            return
        }
        val p2pTolerance =
            if (isCalendarDoubleDemerit && stateUsesDoubleDemerits(session.state)) {
                doubleDemeritToleranceKmh
            } else {
                normalToleranceKmh
            }

        val stepMeters = SpatialCorridorMatcher.haversineMeters(session.lastPos, telemetry.pos)
        if (stepMeters in 0.1..500.0) {
            session.accumulatedMeters += stepMeters
        }
        session.lastPos = telemetry.pos

        val elapsedSec = max(1.0, (telemetry.timestampMs - session.startedAtMs) / 1000.0)
        val avgKmh = if (elapsedSec >= 3.0 && session.accumulatedMeters > 20.0) {
            (session.accumulatedMeters / elapsedSec) * 3.6
        } else {
            telemetry.speedKmh
        }
        val isAvgOverspeed = avgKmh > (session.speedLimitKmh + p2pTolerance)

        latestP2pStatus = ActiveP2pStatus(
            startPointId = session.startId,
            roadName = session.roadName,
            speedLimitKmh = session.speedLimitKmh,
            distanceTravelledKm = session.accumulatedMeters / 1000.0,
            elapsedSeconds = elapsedSec,
            averageSpeedKmh = avgKmh,
            isOverspeed = isAvgOverspeed
        )

        if (isAvgOverspeed &&
            elapsedSec >= 5.0 &&
            telemetry.timestampMs - session.lastOverspeedAlertMs >= overspeedRepeatIntervalMs
        ) {
            session.lastOverspeedAlertMs = telemetry.timestampMs
            val roundedAvg = avgKmh.roundToInt()
            val msg = if (lang.isZh) {
                "区间均速超标！当前均速 $roundedAvg，限速 ${session.speedLimitKmh}"
            } else {
                "Average speed too high! Current average $roundedAvg, limit ${session.speedLimitKmh}"
            }
            events.add(
                AlertEvent(
                    id = "${session.startId}_p2p_avg",
                    priority = AlertPriority.P0_FINE,
                    cueType = AlertCueType.P0_URGENT_TRIPLE,
                    spokenText = msg,
                    speedLimitKmh = session.speedLimitKmh,
                    distanceMeters = null,
                    isOverspeed = true
                )
            )
        }
    }

    private fun buildEvent(
        pt: RoadAlertPoint,
        distM: Double,
        isOverspeed: Boolean,
        text: String
    ): AlertEvent {
        val priority =
            if (pt.type == AlertPointType.HAZARD) AlertPriority.P1_HAZARD else AlertPriority.P0_FINE
        val cue = when {
            priority == AlertPriority.P1_HAZARD -> AlertCueType.P1_HAZARD_LOW
            isOverspeed -> AlertCueType.P0_URGENT_TRIPLE
            else -> AlertCueType.P0_NORMAL_DOUBLE
        }
        return AlertEvent(
            id = pt.id,
            priority = priority,
            cueType = cue,
            spokenText = text,
            speedLimitKmh = pt.speedLimitKmh,
            distanceMeters = distM.roundToInt(),
            isOverspeed = isOverspeed
        )
    }

    private fun round50(m: Double): Int = max(50, ((m / 50.0).roundToInt() * 50))

    private fun formatLimitSuffix(
        limit: Int?,
        isConditionalSaSchoolZone: Boolean,
        lang: AppLanguage
    ): String {
        if (isConditionalSaSchoolZone) {
            val lim = limit ?: 25
            return if (lang.isZh) "，有儿童在场限速 $lim" else ", $lim limit when children present"
        }
        if (limit == null) return ""
        return if (lang.isZh) "，限速 $limit" else ", limit $limit"
    }

    private fun labelFor(type: AlertPointType, stateCode: String, lang: AppLanguage): String {
        val isSa = stateCode.equals("SA", ignoreCase = true)
        return if (lang.isZh) {
            when (type) {
                AlertPointType.FIXED_SPEED -> "固定测速"
                AlertPointType.RED_LIGHT_SPEED -> "闯红灯测速"
                AlertPointType.MOBILE_ZONE -> "流动测速高发区"
                AlertPointType.PHONE_SEATBELT -> "手机安全带抓拍"
                AlertPointType.P2P_START -> "区间测速起点"
                AlertPointType.P2P_END -> "区间测速终点"
                AlertPointType.SCHOOL_ZONE -> if (isSa) "南澳学校区" else "学校限速区"
                AlertPointType.HAZARD -> "前方道路异常"
            }
        } else {
            when (type) {
                AlertPointType.FIXED_SPEED -> "Fixed speed camera"
                AlertPointType.RED_LIGHT_SPEED -> "Red light speed camera"
                AlertPointType.MOBILE_ZONE -> "Mobile speed camera zone"
                AlertPointType.PHONE_SEATBELT -> "Mobile phone and seatbelt camera"
                AlertPointType.P2P_START -> "Average speed zone start"
                AlertPointType.P2P_END -> "Average speed zone end"
                AlertPointType.SCHOOL_ZONE -> if (isSa) "SA School zone" else "School zone"
                AlertPointType.HAZARD -> "Road hazard"
            }
        }
    }

    companion object {
        /**
         * 澳洲仅 NSW、ACT 与 WA 实行节假日双倍扣分制度；南澳 (SA)、维州 (VIC)、昆州 (QLD) 全年无双倍扣分。
         */
        fun stateUsesDoubleDemerits(stateCode: String): Boolean {
            return when (stateCode.trim().uppercase()) {
                "NSW", "ACT", "WA" -> true
                else -> false
            }
        }
    }
}
