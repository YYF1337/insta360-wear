package com.insta360wear.app.core.preview

import org.junit.Assert.*
import org.junit.Test

class ColorGradeTest {
    @Test fun cpuAndGlesMatricesUseSameColorTransform() {
        val rgb = floatArrayOf(209f, 56f, 92f)
        for (filter in ColorGrade.filters.indices) for (value in listOf(-60, 0, 60)) {
            val grade = ColorGrade(filter, value, value, -value, value)
            val cpu = grade.matrix()
            val gpu = grade.glMatrix()
            for (i in 0..2) {
                var color = cpu[i * 5 + 4]
                var normalized = gpu[12 + i]
                for (j in rgb.indices) {
                    color += cpu[i * 5 + j] * rgb[j]
                    normalized += gpu[j * 4 + i] * rgb[j] / 255f
                }
                assertEquals(color, normalized * 255, .0002f)
            }
            assertEquals(1f, cpu[18])
            assertEquals(1f, gpu[15])
        }
    }

    @Test fun neutralGradeDoesNotChangePixelsAndMonochromeHasEqualChannels() {
        assertFalse(ColorGrade.NONE.active)
        val identity = FloatArray(20).apply { for (i in 0..3) this[i * 6] = 1f }
        assertArrayEquals(identity, ColorGrade().matrix(), 0f)
        val gray = ColorGrade(saturation = -100).matrix()
        for (c in 0..2) {
            assertEquals(gray[c], gray[5 + c])
            assertEquals(gray[c], gray[10 + c])
        }
        assertArrayEquals(gray, ColorGrade(filter = 2).matrix(), 0f)
        assertThrows(IllegalArgumentException::class.java) { ColorGrade(contrast = 81) }
        assertThrows(IllegalArgumentException::class.java) { ColorGrade(saturation = -101) }
        assertThrows(IllegalArgumentException::class.java) { ColorGrade(filter = ColorGrade.filters.size) }
    }
}
