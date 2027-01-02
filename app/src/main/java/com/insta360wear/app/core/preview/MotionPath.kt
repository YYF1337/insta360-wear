package com.insta360wear.app.core.preview

import kotlin.math.*

/** Source times are absolute so a later trim cannot move the path relative to the picture. */
internal data class MotionPath(val keys: List<ViewKey>, val lost: Boolean = false) {
    init {
        require(keys.size >= 2 && keys.zipWithNext().all { (a, b) -> a.timeMs < b.timeMs })
    }
    val start get() = keys.first().timeMs
    val end get() = keys.last().timeMs

    fun addTo(original: Reframe): Reframe {
        val existing = original.keys.filter { it.timeMs !in start..end }
        val combined = (existing + keys).sortedBy { it.timeMs }
        require(combined.size <= 4096) { "Too many keyframes" }
        return original.copy(view = keys.first().view, keys = combined)
    }

    companion object {
        /** Reduce one-pixel jitter without averaging across the ±180° discontinuity. */
        fun tracked(samples: List<ViewKey>, lost: Boolean): MotionPath {
            require(samples.size >= 3) { "Subject lost. Try a clearer target." }
            val result = mutableListOf(samples.first())
            for (i in 1 until samples.lastIndex) {
                val (time, view) = samples[i]
                val prev = samples[i - 1].view
                val next = samples[i + 1].view
                val yaw = view.yaw + (wrapAngle(prev.yaw - view.yaw) + wrapAngle(next.yaw - view.yaw)) / 4
                val pitch = (2f * view.pitch + prev.pitch + next.pitch) / 4
                val last = result.last()
                val distance = hypot(wrapAngle(yaw - last.view.yaw), pitch - last.view.pitch) * view.zoom
                if ((distance > .015f && time - last.timeMs >= 250 || time - last.timeMs >= 1000) &&
                    samples.last().timeMs - time > 100) {
                    result.add(ViewKey(time, view.copy(yaw = wrapAngle(yaw), pitch = pitch)))
                }
            }
            result.add(samples.last())
            return MotionPath(result, lost)
        }
    }
}

internal enum class MotionPreset(val label: String) {
    PAN_LEFT("Pan left"), PAN_RIGHT("Pan right"), ORBIT("Full spin"), PUSH("Zoom in"), PULL("Zoom out");

    fun available(frame: Reframe) = when (this) {
        PUSH -> frame.view.zoom < 3.99f
        PULL -> frame.view.zoom > (if (frame.view.planet) .41f else .66f)
        else -> frame.layout != Layout360.SINGLE
    }

    fun path(frame: Reframe, start: Long, end: Long): MotionPath {
        require(frame.active && available(frame) && start >= 0 && end - start >= 500)
        val v = frame.display()
        val count = if (this == ORBIT) 4 else 1
        return MotionPath(List(count + 1) { i ->
            val f = i.toFloat() / count
            val next = when (this) {
                PAN_LEFT -> v.copy(yaw = wrapAngle(v.yaw - f * (PI / 2).toFloat()))
                PAN_RIGHT -> v.copy(yaw = wrapAngle(v.yaw + f * (PI / 2).toFloat()))
                ORBIT -> v.copy(yaw = wrapAngle(v.yaw + f * (2 * PI).toFloat()))
                PUSH -> v.copy(zoom = (v.zoom * (1f + f)).coerceAtMost(4f))
                PULL -> v.copy(zoom = (v.zoom / (1f + f)).coerceAtLeast(if (v.planet) .4f else .65f))
            }
            ViewKey(start + (end - start) * i / count, frame.display(next))
        })
    }
}
