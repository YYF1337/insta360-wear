package com.insta360wear.app.core.media

import kotlin.math.roundToLong

/** A viewport onto the source timeline. All displayed bounds and seeks are in source milliseconds. */
internal data class TrimWindow(val duration: Long, val start: Long = 0, val span: Long = duration) {
    init {
        require(duration in 1..Long.MAX_VALUE / 1000)
        require(span in minOf(1000L, duration)..duration && start in 0..duration - span)
    }

    val end get() = start + span
    val canZoomIn get() = span > 1000
    val canZoomOut get() = span < duration

    fun time(fraction: Float) = start + (fraction.coerceIn(0f, 1f) * span.toDouble()).roundToLong().coerceIn(0, span)
    fun fraction(time: Long) = (time.coerceIn(start, end) - start).toFloat() / span
    fun thumbnails(count: Int): List<Long> {
        require(count in 1..12)
        return List(count) { time((it + .5f) / count).coerceAtMost(duration - 1) }
    }

    fun zoom(at: Long, closer: Boolean): TrimWindow {
        val width = (if (closer) span / 4 else span * 4).coerceIn(minOf(1000L, duration), duration)
        return copy(start = (at.coerceIn(0, duration) - width / 2).coerceIn(0, duration - width), span = width)
    }

    fun page(forward: Boolean): TrimWindow {
        val step = span * 3 / 4
        return copy(start = (if (forward) start + step else start - step).coerceIn(0, duration - span))
    }
}
