package com.insta360wear.app.core.tools

import com.insta360wear.app.core.ble.CameraNames
import org.junit.Assert.*
import org.junit.Test
import java.io.StringWriter

class TrackTest {
    @Test fun handlesPausedTrackAndBadFixes() {
        val track = GpxTrack()
        val start = Fix(0.0, 0.0, 25.0, 3f, 1700000000000L, 1000L, 0f)
        assertTrue(track.add(start))
        assertFalse(track.add(start))
        assertFalse(track.add(start.copy(elapsedMs = 2000, accuracy = 60f)))
        assertFalse(track.add(start.copy(elapsedMs = 2000, lat = 40.0)))
        assertTrue(track.add(start.copy(lat = .0001, elapsedMs = 3000, speed = 5f)))
        track.newSegment()
        assertTrue(track.add(start.copy(lat = 1.0, elapsedMs = 22000)))
        assertEquals(11.12, track.stats.distanceM, .1)
        assertEquals(2000, track.stats.elapsedMs)
        assertEquals(18.0, track.stats.maxSpeedKmh, .01)
        val out = StringWriter()
        track.writeGpx(out)
        assertEquals(2, "<trkseg>".toRegex().findAll(out.toString()).count())
        assertEquals(3, "<trkpt".toRegex().findAll(out.toString()).count())
    }

    @Test fun recognizesCompactAndSeparatedNames() {
        for (name in listOf("X5 123AB", "ACE_PRO_2", "AcePro2", "Insta360 X3", "ONE X2", "ONERS-01", "GO3S_01", "GO Ultra", "EVO")) {
            assertTrue(name, CameraNames.matches(name))
        }
        for (name in listOf("GoPro", "Goggle", "Some One", "Apple Watch", "ONEPLUS", "")) {
            assertFalse(name, CameraNames.matches(name))
        }
    }
}
