package com.insta360wear.app

import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.test.platform.app.InstrumentationRegistry
import com.insta360wear.app.core.media.*
import com.insta360wear.app.core.preview.FrameSize
import com.insta360wear.app.core.preview.Layout360
import com.insta360wear.app.core.preview.Reframe
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ExportQualityTest {
    @Test fun encodesLandscapePortraitAndSquareAtRequestedFrameCapsWithAudio() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val dir = File(inst.targetContext.cacheDir, "quality-${System.nanoTime()}").apply { check(mkdirs()) }
        val file = File(dir, "sound.mp4")
        try {
            inst.context.assets.open("sound.mp4").use { input -> file.outputStream().use { input.copyTo(it) } }
            val clip = VideoClip(file, 0, 1200)
            fun verify(level: VideoQuality, shape: FrameSize, fps: Int, dimensions: Pair<Int, Int>) {
                val output = runBlocking {
                    VideoReframer.export(clip, Reframe(Layout360.SPHERE, shape), dir, false, 1f,
                        encoding = VideoEncoding(level, fps))
                }
                val info = VideoEditor.info(output)
                assertEquals(dimensions, info.width to info.height)
                assertTrue(info.canTranscode && info.hasAudio && info.durationMs in 1100..1300)
                val reader = MediaExtractor()
                try {
                    reader.setDataSource(output.path)
                    val track = (0 until reader.trackCount).single {
                        reader.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
                    }
                    reader.selectTrack(track)
                    var last = -1L
                    var count = 0
                    while (reader.sampleTime >= 0) {
                        assertTrue(reader.sampleTime > last)
                        count++
                        last = reader.sampleTime
                        if (!reader.advance()) break
                    }
                    val expected = (fps * 1.2).toInt()
                    assertTrue("$level gives $count frames at $fps fps", count in expected - 1..expected + 1)
                    assertTrue(last in 1_100_000L until 1_200_000L)
                } finally { reader.release() }
            }
            verify(VideoQuality.COMPACT, FrameSize.LANDSCAPE, 24, 854 to 480)
            verify(VideoQuality.COMPACT, FrameSize.PORTRAIT, 25, 480 to 854)
            verify(VideoQuality.HIGH, FrameSize.LANDSCAPE, 30, 1920 to 1080)
            verify(VideoQuality.HIGH, FrameSize.PORTRAIT, 24, 1080 to 1920)
            verify(VideoQuality.HIGH, FrameSize.SQUARE, 25, 1080 to 1080)
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }
}
