package com.insta360wear.app.core.preview

import java.io.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** The same viewing angles drive live video, playback and exported images. Values are radians. */
data class Viewport(
    val dual: Boolean = false,
    val project: Boolean = true,
    val yaw: Float = 0f,
    val pitch: Float = 0f,
    val zoom: Float = 1f,
    val back: Boolean = false,
    val ratio: Float = 16f / 9f,
    val fullFrame: Boolean = false,
    val spherical: Boolean = false,
    val planet: Boolean = false,
    val singleFisheye: Boolean = false,
    /** Clockwise rotation added in the flat video editor. The file's own rotation is handled by MediaPlayer. */
    val turn: Int = 0,
    /** Window on the oriented image, used only by the flat editor. */
    val crop: CropRect? = null,
) : Serializable {
    fun move(dx: Float, dy: Float, scale: Float, width: Int): Viewport {
        val sensitivity = 2.7f / width.coerceAtLeast(1) / zoom
        return copy(
            yaw = wrapAngle(yaw - dx * sensitivity),
            pitch = (pitch + dy * sensitivity).coerceIn(-PI.toFloat() / 2, PI.toFloat() / 2),
            zoom = (zoom * scale).coerceIn(if (planet) .4f else .65f, 4f),
        )
    }

    /** A round source has no second lens behind it. Keep every output corner inside its image circle. */
    fun fitCircle(aspect: Float): Viewport {
        val corner = atan(hypot(aspect, 1f) / zoom)
        val travel = (1.62f - corner).coerceAtLeast(0f)
        val scale = (travel / hypot(yaw, pitch).coerceAtLeast(.0001f)).coerceAtMost(1f)
        return copy(yaw = yaw * scale, pitch = pitch * scale, planet = false, back = false)
    }
}

internal fun wrapAngle(value: Float): Float = atan2(sin(value), cos(value))

enum class Layout360(val label: String) {
    FLAT("Flat"), SPHERE("Panorama"), FISHEYE("Dual fisheye"), SINGLE("Single fisheye");
    val projected get() = this != FLAT
    fun supports(ratio: Float) = when (this) {
        FLAT -> true
        SINGLE -> isSquareSource(ratio)
        else -> canProject(ratio)
    }
}

enum class FrameSize(val width: Int, val height: Int, val label: String) {
    LANDSCAPE(1280, 720, "16:9"), SQUARE(960, 960, "1:1"), PORTRAIT(720, 1280, "9:16");
    val ratio get() = width.toFloat() / height
}

data class ViewKey(val timeMs: Long, val view: Viewport) : Serializable

/** Always interpolate the short arc, including a pan across the 180° seam. */
data class Reframe(
    val layout: Layout360 = Layout360.FLAT,
    val size: FrameSize = FrameSize.LANDSCAPE,
    val view: Viewport = Viewport(),
    val keys: List<ViewKey> = emptyList(),
) : Serializable {
    val active get() = layout.projected
    fun display(value: Viewport = view, aspect: Float = size.ratio): Viewport {
        val single = layout == Layout360.SINGLE
        val next = value.copy(dual = layout == Layout360.FISHEYE, spherical = layout == Layout360.SPHERE,
            project = true, fullFrame = !active, ratio = if (single) 1f else 2f, planet = view.planet,
            singleFisheye = single, crop = null, turn = 0)
        return if (single) next.fitCircle(aspect) else next
    }

    fun move(dx: Float, dy: Float, scale: Float, width: Int): Reframe {
        val moved = view.move(dx, dy, scale, width)
        return copy(view = if (layout == Layout360.SINGLE) moved.fitCircle(size.ratio) else moved)
    }

    fun keyNear(timeMs: Long): ViewKey? {
        val index = keys.binarySearchBy(timeMs) { it.timeMs }
        if (index >= 0) return keys[index]
        val left = keys.getOrNull(-index - 2)
        val right = keys.getOrNull(-index - 1)
        val nearest = if (right == null || left != null && timeMs - left.timeMs <= right.timeMs - timeMs) left else right
        return nearest?.takeIf { abs(it.timeMs - timeMs) <= 100 }
    }

    fun withKey(timeMs: Long): Reframe {
        val other = keyNear(timeMs)
        if (other == null && keys.size >= 4096) return this
        val key = ViewKey(other?.timeMs ?: timeMs.coerceAtLeast(0), view)
        return copy(keys = (keys.filterNot { it == other } + key).sortedBy { it.timeMs })
    }

    fun at(timeMs: Long): Viewport {
        if (keys.isEmpty()) return display()
        val found = keys.binarySearchBy(timeMs) { it.timeMs }
        if (found >= 0) return display(keys[found].view)
        val next = -found - 1
        if (next == 0) return display(keys.first().view)
        if (next >= keys.size) return display(keys.last().view)
        val a = keys[next - 1]
        val b = keys[next]
        val duration = (b.timeMs - a.timeMs).toFloat()
        val t = (timeMs - a.timeMs) / duration
        val ease = t * t * (3f - 2f * t)
        // A monotone cubic passes through intermediate keys without stopping at every sample.
        // Zero slopes at reversals and endpoints keep the path within the chosen limits.
        val prev = keys.getOrNull(next - 2)
        val after = keys.getOrNull(next + 1)
        fun tangent(left: Float, right: Float) =
            if (left * right > 0f) 2f * left * right / (left + right) else 0f
        fun blend(angular: Boolean, value: (Viewport) -> Float): Float {
            fun diff(x: ViewKey, y: ViewKey): Float {
                val delta = value(y.view) - value(x.view)
                return if (angular) wrapAngle(delta) else delta
            }
            val delta = diff(a, b)
            val left = if (prev == null) 0f else tangent(diff(prev, a) / (a.timeMs - prev.timeMs), delta / duration)
            val right = if (after == null) 0f else tangent(delta / duration, diff(b, after) / (after.timeMs - b.timeMs))
            return value(a.view) + delta * ease + duration * t * (1 - t) * ((1 - t) * left - t * right)
        }
        return display(a.view.copy(
            yaw = wrapAngle(blend(true) { it.yaw }),
            pitch = blend(false) { it.pitch },
            zoom = blend(false) { it.zoom },
        ))
    }
}

fun canProject(ratio: Float) = ratio in 1.95f..2.05f
fun isSquareSource(ratio: Float) = ratio in .97f..1.03f
