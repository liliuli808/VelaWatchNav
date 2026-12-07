package com.jichi.velanav.nav

import com.jichi.velanav.model.RouteWindowPayload
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class GeoPoint(val lat: Double, val lng: Double)

/**
 * 轨迹抽稀与局部东北天（ENU）米制滑动窗口投影器
 * - 以当前吸附位置为原点 (0, 0)
 * - 截取后方 60m 至前方 500m 窗口
 * - Douglas-Peucker (默认阈值 3m) 抽稀至 <= 45 点，单包严格 < 1KB
 * - 每前进 >= 150m 触发重新切片，平时仅输出整数相对偏移 (ox, oy)
 */
class RouteProjector(
    private val behindMeters: Double = 60.0,
    private val aheadMeters: Double = 500.0,
    private val refreshDistanceMeters: Double = 150.0,
    private val simplifyEpsilonMeters: Double = 3.0,
    private val maxWindowPoints: Int = 45
) {
    private var fullRoute: List<GeoPoint> = emptyList()
    private var cumulativeDist: DoubleArray = DoubleArray(0)

    private var windowOrigin: GeoPoint? = null
    private var lastWindowPayload: RouteWindowPayload? = null

    fun setRoute(coords: List<GeoPoint>) {
        fullRoute = coords
        windowOrigin = null
        lastWindowPayload = null
        if (coords.isEmpty()) {
            cumulativeDist = DoubleArray(0)
            return
        }
        cumulativeDist = DoubleArray(coords.size)
        var acc = 0.0
        for (i in 1 until coords.size) {
            acc += approxDistanceMeters(coords[i - 1], coords[i])
            cumulativeDist[i] = acc
        }
    }

    fun clear() {
        fullRoute = emptyList()
        cumulativeDist = DoubleArray(0)
        windowOrigin = null
        lastWindowPayload = null
    }

    fun getLastWindow(): RouteWindowPayload? = lastWindowPayload

    /**
     * 判断是否需要重新下发 ROUTE_WIN（首次算路、偏航重算或距离上次窗口原点 >= 150m）
     */
    fun updatePosition(current: GeoPoint, forceRefresh: Boolean = false): RouteWindowPayload? {
        if (fullRoute.size < 2) return null

        val origin = windowOrigin
        val movedFromOrigin = if (origin == null) Double.MAX_VALUE else approxDistanceMeters(origin, current)
        if (!forceRefresh && origin != null && movedFromOrigin < refreshDistanceMeters) {
            return null
        }

        val nearestIdx = findNearestIndex(current)
        val curArc = cumulativeDist[nearestIdx]
        val minArc = (curArc - behindMeters).coerceAtLeast(0.0)
        val maxArc = (curArc + aheadMeters).coerceAtMost(cumulativeDist.last())

        val slice = ArrayList<GeoPoint>()
        for (i in fullRoute.indices) {
            val d = cumulativeDist[i]
            if (d in minArc..maxArc) {
                slice.add(fullRoute[i])
            }
        }
        if (slice.size < 2) {
            val start = (nearestIdx - 1).coerceAtLeast(0)
            val end = (nearestIdx + 1).coerceAtMost(fullRoute.lastIndex)
            slice.clear()
            for (i in start..end) slice.add(fullRoute[i])
        }

        // 投影到以 current 为原点的局部 ENU 米制坐标
        val projected = slice.map { pt -> projectToEnuDouble(current, pt) }

        // Douglas-Peucker 抽稀；若超过 maxWindowPoints 则自适应增大阈值确保 <= 45 点
        var eps = simplifyEpsilonMeters
        var simplified = douglasPeucker(projected, eps)
        while (simplified.size > maxWindowPoints && eps < 40.0) {
            eps *= 1.35
            simplified = douglasPeucker(projected, eps)
        }
        if (simplified.size > maxWindowPoints) {
            val step = (simplified.size - 1).toDouble() / (maxWindowPoints - 1)
            simplified = List(maxWindowPoints) { idx ->
                simplified[(idx * step).roundToInt().coerceIn(0, simplified.lastIndex)]
            }
        }

        val intPts = simplified.map { (x, y) -> x.roundToInt() to y.roundToInt() }
        windowOrigin = current
        val payload = RouteWindowPayload(intPts)
        lastWindowPayload = payload
        return payload
    }

    /**
     * 计算当前位置相对于最近一次 ROUTE_WIN 原点的整数位移 (ox, oy)
     */
    fun computeOffset(current: GeoPoint): Pair<Int, Int> {
        val origin = windowOrigin ?: return 0 to 0
        val (dx, dy) = projectToEnuDouble(origin, current)
        return dx.roundToInt() to dy.roundToInt()
    }

    private fun findNearestIndex(target: GeoPoint): Int {
        var bestIdx = 0
        var bestDist = Double.MAX_VALUE
        for (i in fullRoute.indices) {
            val d = approxDistanceMeters(target, fullRoute[i])
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return bestIdx
    }

    companion object {
        private const val EARTH_RADIUS_M = 6378137.0

        /**
         * 局部东北天（ENU）米制快速投影：
         * x = (lng - lng0) * pi/180 * R * cos(lat0 * pi/180)
         * y = (lat - lat0) * pi/180 * R
         */
        fun projectToEnuDouble(origin: GeoPoint, target: GeoPoint): Pair<Double, Double> {
            val radLat0 = Math.toRadians(origin.lat)
            val dx = Math.toRadians(target.lng - origin.lng) * EARTH_RADIUS_M * cos(radLat0)
            val dy = Math.toRadians(target.lat - origin.lat) * EARTH_RADIUS_M
            return dx to dy
        }

        fun approxDistanceMeters(a: GeoPoint, b: GeoPoint): Double {
            val (dx, dy) = projectToEnuDouble(a, b)
            return hypot(dx, dy)
        }

        fun douglasPeucker(
            points: List<Pair<Double, Double>>,
            epsilon: Double
        ): List<Pair<Double, Double>> {
            if (points.size <= 2) return points

            var maxDist = 0.0
            var index = 0
            val first = points.first()
            val last = points.last()

            for (i in 1 until points.lastIndex) {
                val d = perpendicularDistance(points[i], first, last)
                if (d > maxDist) {
                    maxDist = d
                    index = i
                }
            }

            return if (maxDist > epsilon) {
                val left = douglasPeucker(points.subList(0, index + 1), epsilon)
                val right = douglasPeucker(points.subList(index, points.size), epsilon)
                left.dropLast(1) + right
            } else {
                listOf(first, last)
            }
        }

        private fun perpendicularDistance(
            pt: Pair<Double, Double>,
            lineStart: Pair<Double, Double>,
            lineEnd: Pair<Double, Double>
        ): Double {
            val dx = lineEnd.first - lineStart.first
            val dy = lineEnd.second - lineStart.second
            if (dx == 0.0 && dy == 0.0) {
                return hypot(pt.first - lineStart.first, pt.second - lineStart.second)
            }
            val num = kotlin.math.abs(
                dy * pt.first - dx * pt.second + lineEnd.first * lineStart.second - lineEnd.second * lineStart.first
            )
            val den = sqrt(dx * dx + dy * dy)
            return num / den
        }
    }
}
