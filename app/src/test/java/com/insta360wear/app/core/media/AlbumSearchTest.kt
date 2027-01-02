package com.insta360wear.app.core.media

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

class AlbumSearchTest {
    private val clip = "VID_20260809_173513_00_418.MP4"

    @Test fun indexingReadsEachNameOnceAndDatesCountTheSameMatchesAsTheGrid() {
        val works = List(4096) { "VID_2026080${it % 3 + 1}_120500_00_${it.toString().padStart(4, '0')}.MP4" } + "holiday.jpg"
        var reads = 0
        val index = AlbumIndex(works, { it }, { reads++; it }, { null })
        val saved = works.filterIndexed { i, _ -> i % 2 == 0 }.toSet()
        for (mark in DownloadMark.entries) for (term in listOf("vid 12:05", "", "008", "08-03", "holiday", "absent")) {
            val query = AlbumSearch(term, mark = mark)
            val counts = index.counts(query, saved)
            assertEquals(counts.values.sum(), index.matches(query, saved).size)
            assertEquals(counts.keys.sortedDescending(), counts.keys.toList())
            for ((day, count) in counts) assertEquals(count, index.matches(query.copy(day = day), saved).size)
        }
        assertEquals(listOf("holiday.jpg"), index.matches(AlbumSearch(day = ""), emptySet()))
        assertEquals(works.size, reads)
    }

    @Test fun thousandsOfLensPairsShareTheSameSearchDatesAndStaySeparateWhenFiltered() {
        val paths = (1000..2499).flatMap { n ->
            val stamp = "2026060${n % 4 + 1}_172300"
            listOf("/DCIM/VID_${stamp}_00_$n.insv", "/DCIM/VID_${stamp}_10_$n.insv", "/DCIM/LRV_${stamp}_01_$n.lrv")
        } + "/DCIM/unknown.jpg"
        val links = CameraClips.links(paths)
        assertEquals(3000, links.proxies.size)
        assertEquals(3000, links.lenses.size)
        assertEquals(1500, links.grouped.size)
        var reads = 0
        val index = AlbumIndex(paths, { it }, { reads++; it.substringAfterLast('/') }, { null })
        val saved = links.grouped
        for (newest in listOf(true, false)) {
            val shown = index.timeline(newest, hidden = { it in links.grouped })
            assertEquals(3001, shown.values.sumOf { it.size })
            assertEquals(listOf(paths.last()), shown[null])
            assertEquals(if (newest) "2026-06-04" else "2026-06-01", shown.keys.first())
            for (day in shown.keys) {
                val query = AlbumSearch("lrv", day ?: AlbumSearch.UNKNOWN, DownloadMark.SAVED)
                val matches = index.timeline(newest, query, saved)
                assertEquals(index.matches(query, saved), matches.values.flatten())
                assertEquals(if (day == null) 0 else 375, matches[day].orEmpty().size)
            }
        }
        assertEquals(paths.size, reads)
        assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            CameraClips.links(paths) { throw kotlinx.coroutines.CancellationException() }
        }
    }

    @Test fun termsIgnoreCaseAndCameraPunctuationAndMatchInAnyOrder() {
        assertTrue(AlbumSearch("mp4 08-09 vid 17:35").matches(clip, false))
        assertTrue(AlbumSearch("  2026-08-09    418  ").matches(clip, true))
        assertTrue(AlbumSearch("假日 20").matches("20-假日旅行.jpg", false))
        assertFalse(AlbumSearch("mp4 17:36").matches(clip, true))
        assertFalse(AlbumSearch(".*").matches(clip, false))
        assertFalse(AlbumSearch("---").matches(clip, true))
        assertFalse(AlbumSearch("  ").active)
    }

    @Test fun downloadConditionsAreIndependentOfNameAndDate() {
        val marked = AlbumSearch("mp4", mark = DownloadMark.SAVED)
        val unmarked = AlbumSearch(mark = DownloadMark.UNMARKED)
        assertTrue(marked.matches(clip, true))
        assertFalse(marked.matches(clip, false))
        assertFalse(marked.matches("photo.jpg", true))
        assertTrue(unmarked.matches("photo.jpg", false))
        assertFalse(unmarked.matches(clip, true))
        assertTrue(AlbumSearch(day = AlbumSearch.UNKNOWN).active)
        assertTrue(AlbumSearch(day = "2026-08-09").active)
    }

    @Test fun dayFiltersHonorTheCameraClockAndUseLocalFileDatesOnlyAsFallback() {
        val zone = ZoneId.of("America/Los_Angeles")
        assertEquals("2026-08-09", CameraClips.day(clip, 1, zone))
        assertEquals("1969-12-31", CameraClips.day("crop.jpg", 1, zone))
        assertEquals(AlbumSearch.UNKNOWN, CameraClips.day("IMG_20260230_115959_01.jpg", null, zone))
        assertEquals(AlbumSearch.UNKNOWN, CameraClips.day("no-date.jpg", 0, zone))
    }
}
