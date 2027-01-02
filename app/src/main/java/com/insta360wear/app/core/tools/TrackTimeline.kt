package com.insta360wear.app.core.tools

import java.io.Serializable

/** Coordinates and wall-clock times never reach the video renderer. */
internal data class TrackReading(val speedKmh: Double, val distanceM: Double, val altitudeM: Double? = null)
internal data class TrackSample(val timeMs: Long, val reading: TrackReading, val firstInSegment: Boolean)

internal class TrackTimeline(private val samples: List<TrackSample>) {
    val startMs = samples.first().timeMs
    val durationMs = samples.last().timeMs - startMs
    val hasAltitude = samples.any { it.reading.altitudeM != null }

    init {
        require(startMs > 0L)
        for (i in 1 until samples.size) require(samples[i].timeMs > samples[i - 1].timeMs)
    }

    /** Interpolate in source time. A paused activity produces no reading in the gap. */
    fun at(offsetMs: Long): TrackReading? {
        if (offsetMs !in 0L..durationMs) return null
        val time = startMs + offsetMs
        val found = samples.binarySearchBy(time) { it.timeMs }
        if (found >= 0) return samples[found].reading
        val next = -found - 1
        val a = samples[next - 1]
        val b = samples[next]
        val interval = b.timeMs - a.timeMs
        if (b.firstInSegment || interval > 60000L) return null
        val factor = (time - a.timeMs).toDouble() / interval
        val lo = a.reading.altitudeM
        val hi = b.reading.altitudeM
        return TrackReading(
            a.reading.speedKmh + factor * (b.reading.speedKmh - a.reading.speedKmh),
            a.reading.distanceM + factor * (b.reading.distanceM - a.reading.distanceM),
            if (lo != null && hi != null) lo + factor * (hi - lo) else null,
        )
    }

    fun intersects(offsetMs: Long, lengthMs: Long): Boolean {
        if (offsetMs > durationMs || lengthMs <= 0) return false
        if (offsetMs < 0L) return offsetMs > -lengthMs
        if (at(offsetMs) != null) return true
        val index = -samples.binarySearchBy(startMs + offsetMs) { it.timeMs } - 1
        return index in samples.indices && samples[index].timeMs - startMs - offsetMs < lengthMs
    }
}

internal data class TrackRef(val name: String, val bytes: Long, val modified: Long) : Serializable {
    init {
        require(pattern.matches(name) && bytes in 1..MAX_BYTES && modified >= 0)
    }
    companion object {
        const val MAX_BYTES = 16L * 1024 * 1024
        val pattern = Regex("""Track_[0-9]{1,19}(?: \([0-9]{1,3}\))?\.gpx""")
    }
}

/** Activity clock at the in point. Negative values mean the recording started before the activity. */
internal data class TrackLink(
    val ref: TrackRef, val offsetMs: Long, val style: DashboardStyle = DashboardStyle(),
) : Serializable {
    init { require(offsetMs in Long.MIN_VALUE / 1000..Long.MAX_VALUE / 1000) }

    fun retime(oldStart: Long, newStart: Long): TrackLink =
        copy(offsetMs = offsetMs + (newStart - oldStart))
}

internal data class StatsOverlay(
    val timeline: TrackTimeline, val offsetMs: Long, val trimStartMs: Long, val style: DashboardStyle = DashboardStyle(),
) {
    fun at(sourceMs: Long): TrackReading? = timeline.at(offsetMs + (sourceMs - trimStartMs))
}
