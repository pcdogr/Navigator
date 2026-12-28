package au.phev.copilot.core.geo

import kotlin.math.*

data class GeoPoint(val lat: Double, val lng: Double)

/**
 * 空间网格分桶与高精度防误报几何计算工具。
 * 保证无 Android SDK 依赖，可直接跑纯 JVM 单元测试。
 */
object SpatialCorridorMatcher {
    private const val EARTH_RADIUS_M = 6_371_000.0

    /**
     * 将经纬度映射到 0.02° (~2.2km) 网格键，用于 Room 本地 O(1) 周边检索。
     */
    fun toGridKey(lat: Double, lng: Double): Long {
        val latBucket = floor(lat * 50.0).toLong() + 10_000L
        val lngBucket = floor(lng * 50.0).toLong() + 20_000L
        return (latBucket shl 20) or (lngBucket and 0xFFFFFL)
    }

    fun surroundingGridKeys(lat: Double, lng: Double): List<Long> {
        val step = 0.02
        val keys = ArrayList<Long>(9)
        for (dLat in -1..1) {
            for (dLng in -1..1) {
                keys.add(toGridKey(lat + dLat * step, lng + dLng * step))
            }
        }
        return keys
    }

    fun haversineMeters(a: GeoPoint, b: GeoPoint): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val h = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLng / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(h)))
    }

    fun bearingDegrees(from: GeoPoint, to: GeoPoint): Double {
        val lat1 = Math.toRadians(from.lat)
        val lat2 = Math.toRadians(to.lat)
        val dLng = Math.toRadians(to.lng - from.lng)
        val y = sin(dLng) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun smallestAngleDiffDeg(a: Double, b: Double): Double {
        val diff = abs(a - b) % 360.0
        return if (diff > 180.0) 360.0 - diff else diff
    }

    /**
     * 自由巡航防误报：计算目标点相对于车辆当前位置和航向的前向距离与横向偏移（米）。
     * forwardMeters > 0 表示在前方；lateralMeters 表示偏离行驶中线的垂直距离。
     */
    data class RelativeProjection(val forwardMeters: Double, val lateralMeters: Double, val directMeters: Double)

    fun projectRelativeToHeading(
        vehiclePos: GeoPoint,
        vehicleBearingDeg: Double,
        targetPos: GeoPoint
    ): RelativeProjection {
        val dist = haversineMeters(vehiclePos, targetPos)
        val targetBearing = bearingDegrees(vehiclePos, targetPos)
        val angleRad = Math.toRadians(smallestAngleDiffDeg(vehicleBearingDeg, targetBearing))
        val forward = dist * cos(angleRad)
        val lateral = dist * sin(angleRad)
        return RelativeProjection(forward, lateral, dist)
    }

    /**
     * 航向一致性校验：判断车辆是否与测速摄像头抓拍方向一致（默认容差 45°）。
     */
    fun isHeadingCompatible(
        vehicleBearingDeg: Double,
        cameraHeadingDeg: Double?,
        maxAngleDiffDeg: Double = 45.0
    ): Boolean {
        if (cameraHeadingDeg == null) return true
        return smallestAngleDiffDeg(vehicleBearingDeg, cameraHeadingDeg) <= maxAngleDiffDeg
    }
}
