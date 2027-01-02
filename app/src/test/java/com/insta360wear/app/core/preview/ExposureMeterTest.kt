package com.insta360wear.app.core.preview

import org.junit.Assert.*
import org.junit.Test

class ExposureMeterTest {
    private fun gray(level: Int) = -0x1000000 or (level * 0x010101)
    private val side = ExposureMeter.SIDE

    @Test fun histogramExcludesTheFittedBarsButCountsRealBlacksAndClippedWhites() {
        val image = IntArray(side * side) { i ->
            if (i / side !in 24..71) gray(0) else gray(listOf(0, 130, 242, 243)[i % 4])
        }
        val fitted = FlatCrop().rect(2f, fit = 1f)
        val result = ExposureMeter.read(image, fitted, true)
        assertEquals(side * side / 2, result.samples)
        assertEquals(result.samples, result.bins.sum())
        assertEquals(result.samples / 4, result.bins[0])
        assertEquals(result.samples / 4, result.bins[130 / 4])
        assertEquals(result.samples / 4, result.bright)
        assertTrue(result.stripes.isNotEmpty())
        assertTrue(result.stripes.asList().chunked(4).all { it[1] in 24f..72f && it[3] == it[1] })
        val full = ExposureMeter.read(image, null, false)
        assertEquals(side * side, full.samples)
        assertEquals(result.bright, full.bright)
        assertTrue(full.stripes.isEmpty())
    }

    @Test fun whitePeaksFillOneBinAndGreenContributesMoreThanBlue() {
        val white = ExposureMeter.read(IntArray(side * side) { gray(255) }, null, true)
        assertEquals(white.samples, white.bright)
        assertEquals(white.samples, white.bins.last())
        assertEquals(white.samples, white.stripes.size)
        assertTrue(white.stripes.all { it in 0f..side.toFloat() })
        val green = ExposureMeter.read(IntArray(side * side) { 0xff00 }, null, false)
        val blue = ExposureMeter.read(IntArray(side * side) { 0xff }, null, false)
        assertTrue(green.bins.indexOf(green.samples) > blue.bins.indexOf(blue.samples))
        assertEquals(0, green.bright)
    }

    @Test fun fittedPreviewOnlyPansWhereTheZoomedImageCoversTheScreen() {
        val original = FlatCrop().rect(2f, fit = 1f)
        assertEquals(.5f, original.visibleHeight, .00001f)
        val moved = FlatCrop().transform(2f, dx = -1f, dy = 1f, scale = 1.5f, fit = 1f)
        val frame = moved.rect(2f, fit = 1f)
        assertEquals(1f - frame.sx, frame.ox, .00001f)
        assertEquals(0f, frame.oy, 0f)
        assertEquals(.75f, frame.visibleHeight, .00001f)
        val both = moved.transform(2f, dx = 2f, dy = -1f, scale = 2f, fit = 1f).rect(2f, fit = 1f)
        assertEquals(-1f, both.ox - both.sx, .00001f)
        assertEquals(1f, both.oy + both.sy, .00001f)
        assertEquals(1f, both.visibleWidth, 0f)
        assertEquals(1f, both.visibleHeight, 0f)
        val portrait = FlatCrop().rect(.5f, fit = 2f)
        assertEquals(.25f, portrait.visibleWidth, 0f)
        assertEquals(1f, portrait.visibleHeight, 0f)
    }
}
