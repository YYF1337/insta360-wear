package com.insta360wear.app.core.media

import org.junit.Assert.*
import org.junit.Test

class CameraClipsTest {
    @Test fun pairOnlyTwoUnambiguousInsvLensesFromTheSameCameraDirectory() {
        val a = "/DCIM/100/VID_20260503_160218_00_432.insv"
        val b = "/DCIM/100/VID_20260503_160218_10_432.insv"
        val paired = CameraClips.links(listOf(a, b, a.replace("VID_", "LRV_"))).lenses
        assertEquals(mapOf(a to b, b to a), paired)
        for (other in listOf(b.replace("/100/", "/101/"), b.replace("_432", "_433"), b.replace("160218", "160219"),
            b.replace("10_432", "20_432"), b.replace(".insv", ".mp4"), b.replace("20260503", "20260230"))) {
            assertTrue(CameraClips.links(listOf(a, other)).lenses.isEmpty())
        }
        assertTrue(CameraClips.links(listOf(a, b, "$b?copy=1")).lenses.isEmpty())
    }

    private val original = "/DCIM/Camera01/VID_20250326_184618_00_001.insv"
    private val secondLens = original.replace("_00_", "_10_")
    private val lrv = "/DCIM/Camera01/LRV_20250326_184618_01_001.lrv"

    @Test fun bothLensesCanUseSingleProxyWithoutReplacingOriginal() {
        val links = CameraClips.links(listOf(original, lrv, secondLens))
        val matches = links.proxies
        assertEquals(setOf(lrv), links.grouped)
        assertEquals(secondLens, links.lenses[original])
        assertEquals(mapOf(original to lrv, secondLens to lrv), matches)
        assertTrue(CameraClips.isProxy(lrv))
        assertFalse(CameraClips.isProxy(original))
    }

    @Test fun neverPairAmbiguousOrDifferentRecordings() {
        for (other in listOf(lrv.replace("Camera01", "Camera02"), lrv.replace("_001", "_002"),
            lrv.replace("184618", "184619"), lrv.replace("_01_", "_"), lrv.replace("LRV_", "IMG_").replace("lrv", "jpg"))) {
            assertTrue(CameraClips.links(listOf(original, other)).proxies.isEmpty())
        }
        assertTrue(CameraClips.links(listOf(original, lrv, lrv.replace("_01_", "_11_"))).proxies.isEmpty())
    }

    @Test fun timelineUsesCameraDateAndKeepsUndatedFilesAccessible() {
        val photo = "IMG_20240229_235959_00_015.jpg"
        val later = "VID_20250326_222222_00_003.mp4"
        val items = listOf("edited.jpg", photo, "movie.mov", original, later)
        assertNull(CameraClips.captureTime("IMG_20230229_131115_00_001.jpg"))
        assertNull(CameraClips.captureTime("VID_20240429_256060_00_001.mp4"))
        assertNull(CameraClips.captureTime("tmp_IMG_20240229_195959_00_001.jpg"))
        val grouped = AlbumIndex(items, { it }, { it }, { null }).timeline(true)
        assertEquals(listOf("2025-03-26", "2024-02-29", null), grouped.keys.toList())
        assertEquals(listOf(later, original), grouped["2025-03-26"])
        assertEquals(listOf("edited.jpg", "movie.mov"), grouped[null])
        val ascending = AlbumIndex(items, { it }, { it }, { 1609459200000 }).timeline(false)
        assertEquals(3, ascending.size)
        assertEquals(listOf("edited.jpg", "movie.mov", photo, original, later), ascending.values.flatten())
    }
}
