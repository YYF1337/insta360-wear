package com.insta360wear.app.core.tools

import org.junit.Assert.*
import org.junit.Test

class TrackTimelineTest {
    private val track = TrackTimeline(listOf(
        TrackSample(1000, TrackReading(0.0, 0.0), true),
        TrackSample(3000, TrackReading(36.0, 10.0), false),
        TrackSample(12000, TrackReading(20.0, 10.0), true),
        TrackSample(13000, TrackReading(30.0, 17.0), false),
    ))

    @Test fun sourceTimeAndTrimOffsetAlignWithoutFillingPauseGaps() {
        assertEquals(12000L, track.durationMs)
        val stats = StatsOverlay(track, 1000L, 3400L)
        assertEquals(TrackReading(18.0, 5.0), stats.at(3400))
        assertEquals(TrackReading(36.0, 10.0), stats.at(4400))
        assertNull(stats.at(1300))
        assertNull(stats.at(5000))
        assertEquals(TrackReading(25.0, 13.5), stats.at(13900))
        assertNull(stats.at(14401))
        assertFalse(track.intersects(3000, 5000))
        assertTrue(track.intersects(3000, 8500))
        assertTrue(track.intersects(1500, 300))
    }

    @Test fun videoCanStartBeforeActivityAndTrimmingKeepsSourceAlignment() {
        val link = TrackLink(TrackRef("Track_1770000000000.gpx", 555, 123), -1200)
        val before = StatsOverlay(track, link.offsetMs, 100)
        assertFalse(track.intersects(link.offsetMs, 1200))
        assertTrue(track.intersects(link.offsetMs, 1201))
        assertNull(before.at(1299))
        assertEquals(TrackReading(0.0, 0.0), before.at(1300))
        val changed = link.retime(100, 1800)
        assertEquals(500L, changed.offsetMs)
        val after = StatsOverlay(track, changed.offsetMs, 1800)
        for (ms in 1800L..14000L step 100) assertEquals(before.at(ms), after.at(ms))
        assertEquals(link, changed.retime(1800, 100))
    }

    @Test fun dashboardMatchesAllFourCornersAndSkipsMissingAltitude() {
        val timeline = TrackTimeline(listOf(TrackSample(1000, TrackReading(16.09344, 1609.344, 30.48), true),
            TrackSample(2000, TrackReading(20.0, 1615.0, 40.48), false), TrackSample(3000, TrackReading(21.0, 1620.0), false)))
        assertTrue(timeline.hasAltitude)
        assertEquals(35.48, timeline.at(500)!!.altitudeM!!, .0001)
        assertNull(timeline.at(1500)!!.altitudeM)
        val imperial = DashboardStyle.from(15)
        assertEquals("10.0", imperial.speed(timeline.at(0)!!))
        assertEquals("100", imperial.second(timeline.at(0)!!))
        assertEquals("—", imperial.second(timeline.at(1500)!!))
        assertEquals("1.00", imperial.copy(altitude = false).second(timeline.at(0)!!))
        for (n in 0..15) {
            val style = DashboardStyle.from(n)
            assertEquals(n, style.code)
            val placement = style.bounds(720f, 1280f)
            assertTrue(placement.x > 0 && placement.y > 0 && placement.x + placement.width < 720 && placement.y + placement.height < 1280)
            assertEquals(style.corner.right, placement.x > 100f)
            assertEquals(style.corner.bottom, placement.y > 640f)
        }
    }

    @Test fun rejectsExternalOrChangedTrackNames() {
        val ref = TrackRef("Track_1790044859123 (2).gpx", 123, 445)
        for (name in listOf("../Track_123.gpx", "secret.gpx", "Track_../media", "/Track_123.gpx")) {
            assertThrows(IllegalArgumentException::class.java) { ref.copy(name = name) }
        }
        assertThrows(IllegalArgumentException::class.java) { ref.copy(bytes = TrackRef.MAX_BYTES + 1) }
        assertThrows(IllegalArgumentException::class.java) { TrackLink(ref, Long.MIN_VALUE) }
    }
}
