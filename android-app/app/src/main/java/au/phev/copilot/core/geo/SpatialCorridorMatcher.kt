package au.phev.copilot.core.geo

import kotlin.math.*

data class GeoPoint(val lat: Double, val lng: Double)

/**
 * 空间网格分桶、路线折线走廊投影与高精度防误报几何计算工具。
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
     * 自由巡航直线射线投影：计算目标点相对于车辆当前位置和车头航向的前向距离与横向偏移（米）。
     */
    data class RelativeProjection(
        val forwardMeters: Double,
        val lateralMeters: Double,
        val directMeters: Double
    )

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
     * 将任意坐标点投影到规划路线折线上，输出距路线最短垂直距离（米）、沿线累计里程（米）以及所在折线段的道路切线方向角。
     */
    data class PolylineProjectionMeters(
        val perpMeters: Double,
        val alongMeters: Double,
        val segmentBearingDeg: Double
    )

    fun projectOntoPolylineMeters(
        point: GeoPoint,
        polyline: List<GeoPoint>
    ): PolylineProjectionMeters? {
        if (polyline.size < 2) return null

        var cumulativeMeters = 0.0
        var bestPerpMeters = Double.MAX_VALUE
        var bestAlongMeters = 0.0
        var bestSegBearing = 0.0

        for (i in 0 until polyline.size - 1) {
            val a = polyline[i]
            val b = polyline[i + 1]
            val segLenM = haversineMeters(a, b)
            if (segLenM < 0.5) continue

            val midLatRad = Math.toRadians((a.lat + b.lat) * 0.5)
            val cosLat = cos(midLatRad)
            val vx = (b.lng - a.lng) * cosLat
            val vy = b.lat - a.lat
            val px = (point.lng - a.lng) * cosLat
            val py = point.lat - a.lat

            val segLenSq = vx * vx + vy * vy
            val t = if (segLenSq > 1e-14) {
                ((px * vx + py * vy) / segLenSq).coerceIn(0.0, 1.0)
            } else {
                0.0
            }

            val projPt = GeoPoint(
                lat = a.lat + t * (b.lat - a.lat),
                lng = a.lng + t * (b.lng - a.lng)
            )
            val perpM = haversineMeters(point, projPt)
            if (perpM < bestPerpMeters) {
                bestPerpMeters = perpM
                bestAlongMeters = cumulativeMeters + t * segLenM
                bestSegBearing = bearingDegrees(a, b)
            }
            cumulativeMeters += segLenM
        }

        if (bestPerpMeters == Double.MAX_VALUE) return null
        return PolylineProjectionMeters(
            perpMeters = bestPerpMeters,
            alongMeters = bestAlongMeters,
            segmentBearingDeg = bestSegBearing
        )
    }

    /**
     * 综合路线折线走廊与车头射线的目标评估器（严格遵循 AGENTS.md 不变量 #4 “横向偏移/路线垂直距离 < 35m”）：
     * - 当存在激活规划路线且车辆正沿该路线顺向行驶（偏离路线 <= 60m 且航向夹角 <= 65°）时，
     *   使用目标点到路线折线的垂直距离 `perpMeters` 与沿线前向弧长 `alongMeters`，完美解决高速大弯道 900m 远距漏报；
     * - 无规划路线或车辆已驶离规划路线时，自动使用车头直线射线投影。
     */
    data class CorridorTargetEvaluation(
        val forwardMeters: Double,
        val effectiveLateralMeters: Double,
        val referenceHeadingDeg: Double,
        val matchedViaRoutePolyline: Boolean
    )

    fun evaluateTargetAhead(
        vehiclePos: GeoPoint,
        vehicleBearingDeg: Double,
        targetPos: GeoPoint,
        activeRoutePolyline: List<GeoPoint> = emptyList(),
        maxLateralMeters: Double = 35.0,
        maxVehicleOffRouteMeters: Double = 60.0
    ): CorridorTargetEvaluation {
        val ray = projectRelativeToHeading(vehiclePos, vehicleBearingDeg, targetPos)

        if (activeRoutePolyline.size >= 2 && ray.directMeters <= 1_800.0) {
            val vehProj = projectOntoPolylineMeters(vehiclePos, activeRoutePolyline)
            if (vehProj != null &&
                vehProj.perpMeters <= maxVehicleOffRouteMeters &&
                smallestAngleDiffDeg(vehicleBearingDeg, vehProj.segmentBearingDeg) <= 65.0
            ) {
                val tgtProj = projectOntoPolylineMeters(targetPos, activeRoutePolyline)
                if (tgtProj != null && tgtProj.perpMeters <= maxLateralMeters) {
                    val alongDelta = tgtProj.alongMeters - vehProj.alongMeters
                    if (alongDelta in -40.0..1_600.0) {
                        return CorridorTargetEvaluation(
                            forwardMeters = alongDelta,
                            effectiveLateralMeters = tgtProj.perpMeters,
                            referenceHeadingDeg = tgtProj.segmentBearingDeg,
                            matchedViaRoutePolyline = true
                        )
                    }
                }
            }
        }

        return CorridorTargetEvaluation(
            forwardMeters = ray.forwardMeters,
            effectiveLateralMeters = ray.lateralMeters,
            referenceHeadingDeg = vehicleBearingDeg,
            matchedViaRoutePolyline = false
        )
    }

    /**
     * 航向一致性校验：判断道路/车辆行驶方向是否与测速摄像头抓拍方向一致（默认容差 45°）。
     */
    fun isHeadingCompatible(
        vehicleOrRoadBearingDeg: Double,
        cameraHeadingDeg: Double?,
        maxAngleDiffDeg: Double = 45.0
    ): Boolean {
        if (cameraHeadingDeg == null) return true
        return smallestAngleDiffDeg(vehicleOrRoadBearingDeg, cameraHeadingDeg) <= maxAngleDiffDeg
    }
}
