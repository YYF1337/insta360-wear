package com.insta360wear.app.core.preview

import com.insta360wear.app.core.media.PhotoEdit
import com.insta360wear.app.core.media.VideoInfo
import com.insta360wear.app.core.media.VideoReframer
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class FlatCropTest {
    @Test fun panAndZoomStayInsideTheSourceAndPreserveTheChosenRatio() {
        for (source in listOf(.5f, .75f, 1f, 4f / 3, 1.77778f, 2f)) {
            for (aspect in FlatCrop.labels.indices) for (zoom in listOf(.1f, 1f, 1.7f, 8f)) {
                for (dx in listOf(-2f, -.03f, 0f, .04f, 3f)) {
                    val crop = FlatCrop(aspect).transform(source, dx, -dx, zoom)
                    val rect = crop.rect(source)
                    assertTrue(rect.sx > 0f && rect.sy > 0f)
                    assertTrue(abs(rect.ox) + rect.sx <= 1.000001f)
                    assertTrue(abs(rect.oy) + rect.sy <= 1.000001f)
                    assertEquals(rect.ratio, source * rect.sx / rect.sy, .000001f)
                    assertEquals(zoom.coerceIn(1f, 4f), crop.zoom, 0f)
                    assertTrue(dx * rect.ox <= 0 && dx * rect.oy >= 0)
                }
            }
        }
    }

    @Test fun zoomPreservesPinchAnchorAndAspectChangesKeepTheSubjectWhenPossible() {
        val initial = FlatCrop().transform(1.6f, scale = 2f, pivotX = .6f, pivotY = -.4f)
        val a = initial.rect(1.6f)
        assertEquals(.6f, a.ox + .6f * a.sx, .00001f)
        assertEquals(-.4f, a.oy - .4f * a.sy, .00001f)
        val b = initial.transform(1.6f, newAspect = 3).rect(1.6f)
        assertEquals(a.ox, b.ox, .00001f)
        assertEquals(a.oy, b.oy, .00001f)
        assertEquals(FlatCrop(), initial.transform(1.6f, scale = .25f))
        assertEquals(initial, initial.transform(1.6f, dx = Float.NaN))
        assertThrows(IllegalArgumentException::class.java) { FlatCrop(6) }
        assertThrows(IllegalArgumentException::class.java) { FlatCrop(y = Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { FlatCrop(zoom = Float.POSITIVE_INFINITY) }
    }

    @Test fun quarterTurnsAndMirrorPreserveFraming() {
        val original = PhotoEdit(aspect = 2, zoom = 1.5f, x = -.4f, y = .8f)
        assertEquals(FlatCrop(3, 1.5f, -.8f, -.4f), original.rotate().crop)
        assertEquals(original, original.flip().flip())
        assertEquals(original.rotate().flip(), original.flip().rotate())
        assertEquals(original, original.rotate().rotate().rotate().rotate())
        assertEquals(PhotoEdit(), PhotoEdit().rotate().rotate().rotate().rotate())
        assertEquals(180 to 320, FlatCrop(3, 4f).size(640, 320))
        assertEquals(240 to 320, FlatCrop(5).size(640, 320))
    }

    @Test fun portraitAndLandscapeLimitsAreSymmetricAndOverlaysFollowScreenOrientation() {
        val meta = VideoInfo(3000, 1920, 1080, true)
        for ((w, h) in listOf(1920 to 1088, 1280 to 720, 960 to 960, 1080 to 1920, 720 to 1280)) {
            assertTrue(meta.copy(width = w, height = h).canTranscode)
        }
        for ((w, h) in listOf(1920 to 1090, 1088 to 1922, 15 to 1280, 1440 to 1440, 0 to 0)) {
            assertFalse(meta.copy(width = w, height = h).canTranscode)
        }
        assertEquals(1280 to 720, VideoReframer.outputSize(meta, Reframe(), rotate = 90))
        assertEquals(720 to 1280, VideoReframer.outputSize(meta, Reframe(), rotate = 90, overlays = true))
        assertEquals(1280 to 720, VideoReframer.outputSize(meta.copy(rotation = 90), Reframe(), rotate = 270, overlays = true))
    }

    @Test fun videoUsesTheOrientedSourceButPanoramasRetainTheirOwnCanvas() {
        val source = VideoInfo(3000, 1920, 1080, false)
        fun output(info: VideoInfo, turn: Int, aspect: Int, frame: Reframe = Reframe()) =
            VideoReframer.outputSize(info, frame, FlatCrop(aspect, 2f), turn)
        assertEquals(1280 to 720, output(source, 0, 0))
        assertEquals(720 to 1280, output(source, 90, 0))
        assertEquals(720 to 1280, output(source.copy(rotation = 270), 0, 0))
        assertEquals(1280 to 720, output(source.copy(rotation = 270), 90, 0))
        assertEquals(960 to 960, output(source, 0, 1))
        assertEquals(608 to 1080, output(source, 0, 3))
        assertEquals(1280 to 720, output(source, 0, 3, Reframe(Layout360.FISHEYE)))
    }
}
