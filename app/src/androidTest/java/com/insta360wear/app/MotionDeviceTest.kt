package com.insta360wear.app

import android.graphics.Color
import android.media.MediaMetadataRetriever
import androidx.test.platform.app.InstrumentationRegistry
import com.insta360wear.app.core.media.*
import com.insta360wear.app.core.preview.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.PI

class MotionDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun followsMovingTargetAcrossSeamThenReframesTheActualMovie() {
        val dir = File(context.cacheDir, "motion-${System.nanoTime()}").apply { check(mkdir()) }
        val source = File(dir, "sample.mp4")
        try {
            // The centre moves through longitude +180/-180. The frame contains no personal footage.
            SampleVideo.make(source) { yuv, i ->
                yuv.fill(56, 0, 640 * 320)
                val cx = 586 + 2 * i
                val cy = 160 - i / 2
                for (y in -11..11) for (x in -11..11) {
                    if (x * x + y * y > 120) continue
                    val value = if (x in -7..-3 && y in -7..-1) 96 else 226
                    yuv[(cy + y) * 640 + (cx + x) % 640] = value.toByte()
                }
            }
            val view = Viewport(yaw = ((586 - 320) * PI / 320).toFloat(), zoom = 1.65f)
            val plan = Reframe(Layout360.SPHERE, view = view)
            val clip = VideoClip(source, 0L, 2900L)
            val fractions = mutableListOf<Int>()
            val movement = runBlocking { VideoTracker.track(clip, plan) { fractions.add(it) } }
            assertFalse("Lost at ${movement.end} ms", movement.lost)
            assertEquals(100, fractions.last())
            val tracked = movement.addTo(plan)
            for (i in 0..55 step 5) {
                val current = tracked.at(i * 50L)
                assertEquals(0f, wrapAngle(current.yaw - view.yaw - (2 * i * PI / 320).toFloat()), .07f)
                assertEquals((i / 2 * PI / 320).toFloat(), current.pitch, .05f)
            }
            val output = runBlocking { VideoReframer.export(clip, tracked, dir, true, 1f) }
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(output.path)
                for (ms in listOf(200L, 1300L, 2100L, 2700L)) {
                    val frame = requireNotNull(reader.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST))
                    try {
                        assertTrue("Centre at $ms", Color.red(frame.getPixel(frame.width / 2, frame.height / 2)) > 155)
                        assertTrue(Color.red(frame.getPixel(frame.width / 4, frame.height / 2)) < 90)
                    } finally { frame.recycle() }
                }
            } finally { reader.release() }
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }
}
