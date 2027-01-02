package com.insta360wear.app.core.preview

import java.io.Serializable
import kotlin.math.roundToInt

/** Fraction of the oriented source to show. A fitted preview can extend beyond it into letterboxing. */
data class CropRect(val ratio: Float, val sx: Float, val sy: Float, val ox: Float, val oy: Float) : Serializable {
    val visibleWidth get() = minOf(1f, 1f / sx)
    val visibleHeight get() = minOf(1f, 1f / sy)
}

/** Aspect indices are persisted in IWD1. x and y are fractions of the available travel on each axis. */
data class FlatCrop(val aspect: Int = 0, val zoom: Float = 1f, val x: Float = 0f, val y: Float = 0f) : Serializable {
    init {
        require(aspect in labels.indices && zoom in 1f..4f && x in -1f..1f && y in -1f..1f)
    }

    val active get() = aspect != 0 || zoom != 1f
    val label get() = labels[aspect]

    fun ratio(source: Float) = when (aspect) {
        1 -> 1f
        2 -> 16f / 9
        3 -> 9f / 16
        4 -> 4f / 3
        5 -> 3f / 4
        else -> source
    }

    fun rect(source: Float, fit: Float? = null): CropRect {
        require(source.isFinite() && source > 0f)
        require(fit == null || fit.isFinite() && fit > 0f)
        val target = fit ?: ratio(source)
        fun span(value: Float) = (if (fit == null) minOf(1f, value) else maxOf(1f, value)) / zoom
        val sx = span(target / source)
        val sy = span(source / target)
        return CropRect(target, sx, sy, x * (1 - sx).coerceAtLeast(0f), y * (1 - sy).coerceAtLeast(0f))
    }

    /** Resolution at 1×. Zoom samples a smaller area into the same output canvas. */
    fun size(width: Int, height: Int): Pair<Int, Int> {
        if (aspect == 0) return width to height
        val target = ratio(width.toFloat() / height)
        return (height * target).roundToInt().coerceIn(1, width) to (width / target).roundToInt().coerceIn(1, height)
    }

    /** Pan in units of one output width/height. Keep the source under the pinch centre stationary. */
    fun transform(
        source: Float, dx: Float = 0f, dy: Float = 0f, scale: Float = 1f,
        pivotX: Float = 0f, pivotY: Float = 0f, newAspect: Int = aspect, fit: Float? = null,
    ): FlatCrop {
        if (!scale.isFinite() || scale <= 0f || !dx.isFinite() || !dy.isFinite() ||
            !pivotX.isFinite() || !pivotY.isFinite()) return this
        val old = rect(source, fit)
        val next = FlatCrop(newAspect, (zoom * scale).coerceIn(1f, 4f))
        val window = next.rect(source, fit)
        fun travel(offset: Float, oldSize: Float, size: Float, pan: Float, pivot: Float): Float {
            if (size >= 1f) return 0f
            val centre = offset - 2 * pan * size + pivot.coerceIn(-1f, 1f) * (oldSize - size)
            return (centre / (1 - size)).coerceIn(-1f, 1f)
        }
        return next.copy(
            x = travel(old.ox, old.sx, window.sx, dx, pivotX),
            y = travel(old.oy, old.sy, window.sy, dy, pivotY),
        )
    }

    /** Rotate the crop with the photo or video, keeping the selected subject inside it. */
    fun quarterTurn(mirrored: Boolean = false) = copy(
        aspect = when (aspect) { 2 -> 3; 3 -> 2; 4 -> 5; 5 -> 4; else -> aspect },
        x = if (mirrored) y else 0f - y, y = if (mirrored) 0f - x else x,
    )

    companion object {
        val labels = listOf("Original", "1:1", "16:9", "9:16", "4:3", "3:4")
    }
}
