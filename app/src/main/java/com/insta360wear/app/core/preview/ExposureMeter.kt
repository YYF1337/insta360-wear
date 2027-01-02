package com.insta360wear.app.core.preview

import kotlin.math.roundToInt

/** An estimate from the displayed preview, not a sensor reading. No pixels are retained. */
internal class ExposureMeter private constructor(
    val bins: IntArray, val samples: Int, val bright: Int, val stripes: FloatArray,
) {
    companion object {
        const val SIDE = 96
        const val BINS = 64
        private const val LIMIT = 243 // 95% of the 8-bit range, rounded up.

        /** The buffer spans the whole surface. Exclude fitted borders before measuring luminance. */
        fun read(pixels: IntArray, frame: CropRect?, zebra: Boolean): ExposureMeter {
            require(pixels.size == SIDE * SIDE)
            val bins = IntArray(BINS)
            fun gap(span: Float) = ((1f - span) * SIDE / 2).roundToInt().coerceIn(0, SIDE / 2 - 1)
            val left = gap(frame?.visibleWidth ?: 1f)
            val top = gap(frame?.visibleHeight ?: 1f)
            val lines = if (zebra) FloatArray(SIDE * SIDE) else FloatArray(0)
            var n = 0
            var bright = 0
            for (y in top until SIDE - top) for (x in left until SIDE - left) {
                val rgb = pixels[y * SIDE + x]
                val r = rgb ushr 16 and 255
                val g = rgb ushr 8 and 255
                val b = rgb and 255
                val level = (54 * r + 183 * g + 19 * b + 128) shr 8
                bins[level ushr 2]++
                if (level >= LIMIT) {
                    bright++
                    if (zebra && (x + y) % 4 == 0) {
                        lines[n++] = x.toFloat()
                        lines[n++] = y + .5f
                        lines[n++] = minOf(x + 2, SIDE - left).toFloat()
                        lines[n++] = y + .5f
                    }
                }
            }
            return ExposureMeter(bins, (SIDE - 2 * left) * (SIDE - 2 * top), bright,
                if (n == lines.size) lines else lines.copyOf(n))
        }
    }
}
