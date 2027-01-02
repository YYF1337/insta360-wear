package com.insta360wear.app.core.tools

import java.io.Writer
import java.time.Instant
import kotlin.math.*

data class Fix(
    val lat: Double,
    val lon: Double,
    val elevation: Double?,
    val accuracy: Float,
    val timeMs: Long,
    val elapsedMs: Long,
    val speed: Float?,
)

data class TrackStats(
    val latest: Fix? = null,
    val samples: Int = 0,
    val distanceM: Double = 0.0,
    val speedKmh: Double = 0.0,
    val maxSpeedKmh: Double = 0.0,
    val elapsedMs: Long = 0,
)

/** Keep pauses as separate GPX segments and ignore stale or implausible fixes. */
class GpxTrack {
    private val segments = mutableListOf<MutableList<Fix>>()
    var stats = TrackStats()
        private set
    val full get() = stats.samples >= 36000

    fun newSegment() {
        if (segments.lastOrNull()?.isNotEmpty() != false) segments += mutableListOf<Fix>()
        stats = stats.copy(speedKmh = 0.0)
    }

    fun add(fix: Fix): Boolean {
        if (full || fix.lat !in -90.0..90.0 || fix.lon !in -180.0..180.0 || fix.accuracy !in 0.1f..50f ||
            fix.timeMs <= 0 || fix.elevation?.isFinite() == false) return false
        if (segments.isEmpty()) newSegment()
        val previous = segments.last().lastOrNull()
        val delta = if (previous == null) 0 else fix.elapsedMs - previous.elapsedMs
        if (previous != null && delta < 800L) return false
        var meters = if (previous == null) 0.0 else distance(previous, fix)
        if (delta > 60000L) {
            newSegment()
            meters = 0.0
        } else if (previous != null) {
            if (meters > 110.0 * delta / 1000 + fix.accuracy + previous.accuracy) return false
            if (meters < max(1f, min(fix.accuracy, previous.accuracy) * .45f)) {
                if (delta < 10000 && (fix.speed ?: 0f) < 0.5f) return false
                meters = 0.0
            }
        }
        val measured = fix.speed?.takeIf { it in 0f..110f }?.toDouble()
            ?: if (delta > 0) meters * 1000 / delta else 0.0
        segments.last().add(fix)
        stats = TrackStats(fix, stats.samples + 1, stats.distanceM + meters, measured * 3.6,
            max(stats.maxSpeedKmh, measured * 3.6), stats.elapsedMs + (if (delta in 1..60000) delta else 0L))
        return true
    }

    fun route(): TrackGeometry? {
        // Bound the number of points redrawn per GPS fix on small displays.
        val stride = (stats.samples / 900).coerceAtLeast(1)
        val sampled = segments.filter { it.isNotEmpty() }.map { points ->
            points.filterIndexed { i, _ -> i % stride == 0 || i == points.lastIndex }
        }
        return TrackGeometry.from(sampled)
    }

    fun snapshot(): GpxTrack = GpxTrack().also { saved ->
        saved.stats = stats
        segments.forEach { saved.segments.add(it.toMutableList()) }
    }

    fun writeGpx(out: Writer) {
        out.append("""<?xml version="1.0" encoding="UTF-8"?>""").appendLine()
        out.append("""<gpx version="1.1" creator="Insta360 Wear" xmlns="http://www.topografix.com/GPX/1/1" xmlns:wear="https://github.com/YYF1337/insta360-wear/gpx/1"><trk>""").appendLine()
        for (segment in segments) {
            if (segment.isEmpty()) continue
            out.appendLine("<trkseg>")
            for (p in segment) {
                out.append("<trkpt lat=\"${p.lat}\" lon=\"${p.lon}\">")
                p.elevation?.let { out.append("<ele>$it</ele>") }
                out.append("<time>${Instant.ofEpochMilli(p.timeMs)}</time>")
                out.append("<extensions><wear:accuracy>${p.accuracy}</wear:accuracy>")
                p.speed?.takeIf { it in 0f..110f }?.let { out.append("<wear:speed>$it</wear:speed>") }
                out.appendLine("</extensions></trkpt>")
            }
            out.appendLine("</trkseg>")
        }
        out.appendLine("</trk></gpx>")
    }

    companion object {
        fun distance(a: Fix, b: Fix): Double {
            val lat = Math.toRadians(b.lat - a.lat)
            val lon = Math.toRadians(b.lon - a.lon)
            val h = sin(lat / 2).pow(2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(lon / 2).pow(2)
            return 12742000.0 * asin(sqrt(h.coerceIn(0.0, 1.0)))
        }
    }
}
