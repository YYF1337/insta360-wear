package com.insta360wear.app.core.media

import com.insta360wear.app.core.protocol.ShootingMode
import org.junit.Assert.*
import org.junit.Test

class HighlightsTest {
    @Test fun duplicateTapsAndOutOfOrderClockCorrectionsAreHandled() {
        val marks = Highlights(1200000L).withPoint(2000)!!
        assertNull(marks.withPoint(1600))
        assertNull(marks.withPoint(2499))
        assertNull(marks.withPoint(-500))
        val next = marks.withPoint(1200)!!.withPoint(2500)!!
        assertEquals(listOf(1200L, 2000L, 2500L), next.points)
        assertEquals(next, Highlights.decode("1200000", "1200,2000,2500"))
        assertNull(Highlights.decode("1200000", "300,200,100"))
        assertNull(Highlights.decode("0", "1"))
        assertNull(Highlights.decode("invalid", "12"))
        assertNull(Highlights.decode("10", "12,"))
    }

    @Test fun centeredSelectionClampsToClipAndIgnoresNonRealTimeModes() {
        assertEquals(0L..10000L, Highlights.around(0, 20000))
        assertEquals(0L..5000L, Highlights.around(4999, 5000))
        assertEquals(10000L..20000L, Highlights.around(19999, 20000))
        assertEquals(6000L..16000L, Highlights.around(11000, 20000))
        assertThrows(IllegalArgumentException::class.java) { Highlights.around(20000, 20000) }
        assertTrue(Highlights.supports(ShootingMode.VIDEO))
        for (mode in ShootingMode.entries) {
            if (mode.kind != ShootingMode.Kind.RECORD || mode.mayOverwrite) assertFalse(Highlights.supports(mode))
        }
        assertFalse(Highlights.supports(ShootingMode.SLOW_MOTION))
        assertFalse(Highlights.supports(ShootingMode.TIME_SHIFT))
    }
}
