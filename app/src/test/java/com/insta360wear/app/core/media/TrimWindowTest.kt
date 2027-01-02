package com.insta360wear.app.core.media

import org.junit.Assert.*
import org.junit.Test

class TrimWindowTest {
    @Test fun zoomStaysCenteredWhenPossibleAndNeverCrossesEitherEdge() {
        val original = TrimWindow(60_000)
        val zoom = original.zoom(12_000, true)
        assertEquals(4_500L, zoom.start)
        assertEquals(19_500L, zoom.end)
        assertEquals(12_000L, zoom.time(.5f))
        assertEquals(.5f, zoom.fraction(12_000), .0001f)
        assertEquals(0L, original.zoom(400, true).start)
        assertEquals(60_000L, original.zoom(59_800, true).end)
        assertEquals(original, zoom.zoom(6_000, false))
        assertFalse(original.canZoomOut)
        assertEquals(0L, zoom.page(false).start)
        assertEquals(15_750L, zoom.page(true).start)
        assertEquals(60_000L, original.zoom(45_000, true).page(true).end)
    }

    @Test fun thumbnailsAndScrubbingNeverRequestFramesPastTheClip() {
        val window = TrimWindow(20_000, 10_000, 4000)
        assertEquals(listOf(10500L, 11500L, 12500L, 13500L), window.thumbnails(4))
        assertEquals(10_000L, window.time(-.1f))
        assertEquals(14_000L, window.time(1.2f))
        assertEquals(0f, window.fraction(0), 0f)
        assertEquals(1f, window.fraction(16_000), 0f)
        assertEquals(List(8) { 0L }, TrimWindow(1).thumbnails(8))
        assertEquals(TrimWindow(500), TrimWindow(500).zoom(0L, true))
    }

    @Test fun longClipsCanBeInspectedAtMillisecondResolution() {
        val original = TrimWindow(86_400_000L)
        var window = original
        val head = 63_123_456L
        repeat(15) { window = window.zoom(head, true) }
        assertFalse(window.canZoomIn)
        assertEquals(1000L, window.span)
        assertEquals(head, window.time(.5f))
        for (ms in window.start..window.end) assertEquals(ms, window.time(window.fraction(ms)))
        repeat(15) { window = window.zoom(head, false) }
        assertEquals(original, window)
    }
}
