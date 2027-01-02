package com.insta360wear.app.core.preview

import java.io.Serializable

/** Row-major, 0–255 for ColorMatrix. The very same transform is transposed and normalized for GLES. */
data class ColorGrade(
    val filter: Int = 0, val brightness: Int = 0, val contrast: Int = 0,
    val saturation: Int = 0, val warmth: Int = 0,
) : Serializable {
    init {
        require(filter in filters.indices && brightness in -60..60 && contrast in -80..80)
        require(saturation in -100..100 && warmth in -60..60)
    }

    val active get() = this != NONE

    fun matrix(): FloatArray {
        val vivid = when (filter) { 1 -> 1.45f; 2 -> 0f; else -> 1f }
        val sat = vivid * (1f + saturation / 100f)
        val scale = 1f + contrast / 100f
        val offset = brightness + 127.5f * (1 - scale)
        val factors = when (filter) {
            3 -> floatArrayOf(1.1f, 1f, .86f)
            4 -> floatArrayOf(.9f, 1f, 1.12f)
            else -> floatArrayOf(1f, 1f, 1f)
        }
        factors[0] *= 1f + warmth / 300f
        factors[2] *= 1f - warmth / 300f
        val luma = floatArrayOf(.213f, .715f, .072f)
        return FloatArray(20).apply {
            for (i in 0..2) {
                for (j in 0..2) {
                    val component = luma[j] * (1 - sat) + if (i == j) sat else 0f
                    this[i * 5 + j] = component * scale * factors[i]
                }
                this[i * 5 + 4] = offset
            }
            this[18] = 1f
        }
    }

    fun glMatrix(): FloatArray {
        val m = matrix()
        return FloatArray(16).apply {
            for (row in 0..2) {
                for (col in 0..2) this[col * 4 + row] = m[row * 5 + col]
                this[12 + row] = m[row * 5 + 4] / 255f
            }
            this[15] = 1f
        }
    }

    companion object {
        val filters = listOf("Original", "Vivid", "B&W", "Warm", "Cool")
        val NONE = ColorGrade()
    }
}
