package au.phev.copilot.engine.simulation

import au.phev.copilot.core.geo.GeoPoint
import au.phev.copilot.core.geo.SpatialCorridorMatcher
import au.phev.copilot.engine.alert.VehicleTelemetry
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Milestone 2.4: 内置 NSW M1 (Pacific Hwy Berowra 北向) 1Hz 模拟驾驶回放器。
 * 无需出门即可在真机/模拟器完整验证：
 * 1. 接近 `nsw_cam_1002` (Berowra 北向 90 km/h 固定测速) 远距预警
 * 2. 超速 (104 km/h) 触发三连急促警报与每 3.5 秒死磕循环
 * 3. 中途减速回 86 km/h 后立即解除超速报警，仅保留近距确认播报
 * 4. 同时经过对向车道 `nsw_cam_1003` (南向 190°) 验证三重门零误报
 */
object MockRouteSimulator {

    fun berowraNorthboundFlow(intervalMs: Long = 1_000L): Flow<VehicleTelemetry> = flow {
        // 摄像头坐标: (-33.6215, 151.1505), heading = 10° (北偏东), 限速 90 km/h
        // 从摄像头正南方 ~880m 处出发向北偏东行驶
        var current = GeoPoint(-33.6293, 151.1488)
        val targetAfterCamera = GeoPoint(-33.6195, 151.1510)
        val bearing = SpatialCorridorMatcher.bearingDegrees(current, targetAfterCamera)

        for (tick in 0 until 36) {
            // 前 18 秒模拟超速 104 km/h（验证远距触发 + 3.5s 超速循环），第 19 秒起踩刹车降回 85 km/h（验证立即止警）
            val speedKmh = when {
                tick < 18 -> 104.0
                else -> 85.0
            }
            val metersPerSec = speedKmh / 3.6
            emit(
                VehicleTelemetry(
                    pos = current,
                    speedKmh = speedKmh,
                    bearingDeg = bearing,
                    timestampMs = System.currentTimeMillis()
                )
            )
            delay(intervalMs)
            current = stepForward(current, bearing, metersPerSec * (intervalMs / 1000.0))
        }
    }

    private fun stepForward(from: GeoPoint, bearingDeg: Double, distanceM: Double): GeoPoint {
        val rad = Math.toRadians(bearingDeg)
        val dLat = (distanceM * kotlin.math.cos(rad)) / 111_320.0
        val dLng = (distanceM * kotlin.math.sin(rad)) /
            (111_320.0 * kotlin.math.cos(Math.toRadians(from.lat)))
        return GeoPoint(from.lat + dLat, from.lng + dLng)
    }
}
