package com.insta360wear.app.core.tools

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max

data class RoutePoint(val x: Float, val y: Float)
data class TrackGeometry(val paths: List<List<RoutePoint>>, val width: Float, val height: Float) {
    companion object {
        /** Produce an offline north-up route, keeping separate pause segments and crossing ±180° safely. */
        fun from(segments: List<List<Fix>>): TrackGeometry? {
            val origin = segments.firstOrNull { it.isNotEmpty() }?.first() ?: return null
            val factor = cos(Math.toRadians(origin.lat)).coerceAtLeast(.000001)
            val east = ArrayList<List<RoutePoint>>()
            var left = 0f
            var right = 0f
            var top = 0f
            var bottom = 0f
            for (segment in segments) {
                if (segment.isEmpty()) continue
                val path = ArrayList<RoutePoint>()
                for (fix in segment) {
                    val lon = fix.lon - origin.lon
                    val delta = if (abs(lon) > 180) lon - Math.copySign(360.0, lon) else lon
                    val x = (delta * factor * 111195.0).toFloat()
                    val y = ((origin.lat - fix.lat) * 111195.0).toFloat()
                    left = minOf(left, x)
                    right = maxOf(right, x)
                    top = minOf(top, y)
                    bottom = maxOf(bottom, y)
                    path.add(RoutePoint(x, y))
                }
                east.add(path)
            }
            val cx = (left + right) / 2
            val cy = (top + bottom) / 2
            return TrackGeometry(east.map { line -> line.map { p -> RoutePoint(p.x - cx, p.y - cy) } },
                max(1f, right - left), max(1f, bottom - top))
        }
    }
}
