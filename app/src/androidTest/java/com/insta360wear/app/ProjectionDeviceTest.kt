package com.insta360wear.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.platform.app.InstrumentationRegistry
import com.insta360wear.app.core.media.*
import com.insta360wear.app.core.preview.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ProjectionDeviceTest {
    private val cache get() = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    @Test fun gradeMatchesOnCanvasProjectedJpegAndEncodedVideo() {
        val dir = File(cache, "grade-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val colors = ColorGrade(filter = 3, brightness = 13, contrast = -12, saturation = 25, warmth = 40)
            val edit = PhotoEdit().withGrade(colors)
            val image = Bitmap.createBitmap(320, 160, Bitmap.Config.ARGB_8888)
            image.eraseColor(Color.rgb(129, 100, 90))
            val original = File(dir, "colors.png")
            original.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val cpu = PhotoEditor.render(image, edit).getPixel(20, 20)
            val plan = Reframe(Layout360.SPHERE, FrameSize.SQUARE)
            val gl = RenderTarget(64, 64, grade = colors).use { it.photo(image, plan.display()).getPixel(32, 32) }
            val jpg = runBlocking { PhotoEditor.export(original, edit.copy(rotation = 90, aspect = 2), dir, plan) }
            val exported = requireNotNull(MediaPreview.decode(jpg, 960))
            assertEquals(960, exported.height)
            assertEquals(960, exported.width)
            for (sample in listOf(gl, exported.getPixel(480, 480))) {
                assertTrue(Color.red(sample) > 165 && Color.blue(sample) < 90)
                for (shift in listOf(0, 8, 16)) {
                    assertEquals((cpu shr shift and 255).toDouble(), (sample shr shift and 255).toDouble(), 4.0)
                }
            }
            val file = File(dir, "sound.mp4")
            InstrumentationRegistry.getInstrumentation().context.assets.open("sound.mp4").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            val withAudio = runBlocking {
                VideoReframer.export(VideoClip(file, 100, 1100), Reframe(), dir, false, 1f, grade = colors)
            }
            assertTrue(VideoEditor.info(withAudio).hasAudio)
            // The audio fixture is deliberately gray. Add chroma to every U/V plane on the second one.
            val colorful = File(dir, "colorful.mp4")
            SampleVideo.make(colorful, 320, 160) { yuv, _ -> yuv.fill(82, 320 * 160) }
            val movie = runBlocking {
                VideoReframer.export(VideoClip(colorful, 100, 1100), plan, dir, true, 1f, grade = ColorGrade(2, 15))
            }
            fun chroma(source: File): Int {
                val reader = android.media.MediaMetadataRetriever()
                try {
                    reader.setDataSource(source.path)
                    val frame = requireNotNull(reader.getScaledFrameAtTime(300000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST, 80, 40))
                    return (0 until frame.width step 4).maxOf { x ->
                        val pixel = frame.getPixel(x, 14)
                        val rgb = listOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel))
                        rgb.max() - rgb.min()
                    }
                } finally { reader.release() }
            }
            assertTrue("Fixture must be colorful", chroma(colorful) > 60)
            assertTrue("Flat clip should now be warm", chroma(withAudio) > 40)
            assertTrue("Expected a monochrome export", chroma(movie) < 12)
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun roundLensPhotoAndVideoExportsStayInsideTheImage() {
        val dir = File(cache, "single-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val source = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(source)
            canvas.drawColor(Color.BLACK)
            canvas.drawCircle(256f, 256f, 252f, Paint().apply { color = Color.YELLOW })
            val photo = File(dir, "circle.png")
            photo.outputStream().use { check(source.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val plan = Reframe(Layout360.SINGLE).move(100f, 300f, .65f, 280)
            val projected = runBlocking { PhotoEditor.export(photo, PhotoEdit(), dir, plan) }
            val image = MediaPreview.decode(projected, 1280)!!
            assertEquals(1280, image.width)
            for (x in listOf(0, 640, 1279)) for (y in listOf(0, 360, 719)) {
                assertTrue(Color.green(image.getPixel(x, y)) > 220)
            }
            val square = File(dir, "square.mp4")
            SampleVideo.make(square, 320, 320)
            val movie = runBlocking {
                VideoReframer.export(VideoClip(square, 300, 1300), plan, dir, true, 1f)
            }
            val result = VideoEditor.info(movie)
            assertEquals(1280, result.width)
            assertEquals(720, result.height)
            assertTrue(result.durationMs in 900..1100)
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun videoAudioSyncMuteAndPortraitReframe() {
        val dir = File(cache, "aac-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val file = File(dir, "sound.mp4")
            InstrumentationRegistry.getInstrumentation().context.assets.open("sound.mp4").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            val trimmed = VideoClip(file, 300, 1700)
            val exactCopy = runBlocking { VideoReframer.export(trimmed, Reframe(), dir, false, 1f, 90) }
            val exact = VideoEditor.info(exactCopy)
            val input = VideoEditor.info(file)
            assertEquals(input.width, exact.width)
            assertEquals(input.height, exact.height)
            assertTrue(exact.hasAudio)
            assertEquals(90, exact.rotation)
            assertTrue("Unexpected cut duration ${exact.durationMs}", exact.durationMs in 1320..1480)
            val plan = Reframe(Layout360.SPHERE, FrameSize.PORTRAIT)
            val output = runBlocking { VideoReframer.export(trimmed, plan, dir, false, 1f) }
            val info = VideoEditor.info(output)
            assertTrue(info.hasAudio)
            assertEquals(720, info.width)
            assertEquals(1280, info.height)
            val tracks = android.media.MediaExtractor()
            try {
                tracks.setDataSource(output.path)
                val durations = (0 until tracks.trackCount).map { tracks.getTrackFormat(it).getLong("durationUs") }
                assertEquals(2, durations.size)
                assertTrue("Audio / video durations $durations", kotlin.math.abs(durations[0] - durations[1]) < 90000)
            } finally { tracks.release() }
            val joined = runBlocking { VideoEditor.export(listOf(trimmed, trimmed), dir, false) }
            assertTrue(VideoEditor.info(joined).hasAudio)
            val fast = runBlocking { VideoReframer.export(trimmed, plan.copy(size = FrameSize.SQUARE), dir, false, 2f) }
            val faster = VideoEditor.info(fast)
            assertFalse(faster.hasAudio)
            assertEquals(960, faster.height)
            assertTrue(faster.durationMs in 630..770)
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun animatedReframeProducesPlayableMovieWithDistinctViews() {
        val dir = File(cache, "movie-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val file = File(dir, "input.mp4")
            SampleVideo.make(file)
            val start = Reframe(Layout360.FISHEYE).withKey(400)
            val motion = start.copy(view = Viewport(yaw = Math.PI.toFloat())).withKey(2100)
            val progress = mutableListOf<Int>()
            val rendered = runBlocking {
                VideoReframer.export(VideoClip(file, 250, 2650), motion, dir, true, 1f) { progress.add(it) }
            }
            assertEquals(100, progress.last())
            val meta = VideoEditor.info(rendered)
            assertEquals(1280, meta.width)
            assertEquals(720, meta.height)
            assertTrue("Duration was ${meta.durationMs}", meta.durationMs in 2250..2500)
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(rendered.absolutePath)
                fun pixel(time: Long): Int {
                    val frame = requireNotNull(retriever.getScaledFrameAtTime(time, android.media.MediaMetadataRetriever.OPTION_CLOSEST, 128, 72))
                    return Color.red(frame.getPixel(64, 36))
                }
                val a = pixel(50000)
                val b = pixel(2100000)
                assertTrue("First / last pixel were $a / $b", b > a + 50)
            } finally { retriever.release() }
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun jpegProjectionHasCorrectPolesAndLensOrder() {
        val dir = File(cache, "sphere-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val file = File(dir, "input.png")
            val image = Bitmap.createBitmap(1024, 512, Bitmap.Config.ARGB_8888)
            val paint = Paint()
            Canvas(image).apply {
                drawColor(Color.MAGENTA)
                drawRect(256f, 0f, 768f, 256f, paint.apply { color = Color.RED })
                drawRect(256f, 256f, 768f, 512f, paint.apply { color = Color.BLUE })
            }
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            fun render(view: Viewport, layout: Layout360 = Layout360.SPHERE): Bitmap {
                val frame = Reframe(layout, FrameSize.SQUARE, view)
                val result = runBlocking { PhotoEditor.export(file, PhotoEdit(), dir, frame) }
                return requireNotNull(MediaPreview.decode(result, 960))
            }
            val front = render(Viewport())
            assertEquals(960, front.width)
            assertEquals(960, front.height)
            val top = front.getPixel(480, 240)
            val bottom = front.getPixel(480, 720)
            assertTrue("Top was ${Color.red(top)}", Color.red(top) > 235 && Color.blue(top) < 20)
            assertTrue(Color.blue(bottom) > 235 && Color.red(bottom) < 20)
            val rear = render(Viewport(yaw = Math.PI.toFloat())).getPixel(480, 200)
            assertTrue(Color.red(rear) > 235 && Color.blue(rear) > 235)
            val nadir = render(Viewport(planet = true)).getPixel(480, 440)
            assertTrue(Color.blue(nadir) > 235 && Color.red(nadir) < 20)

            Canvas(image).apply {
                drawColor(Color.GREEN)
                drawRect(512f, 0f, 1024f, 512f, paint.apply { color = Color.BLUE })
            }
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val a = render(Viewport(), Layout360.FISHEYE).getPixel(480, 480)
            val b = render(Viewport(yaw = Math.PI.toFloat()), Layout360.FISHEYE).getPixel(480, 480)
            assertTrue(Color.green(a) > 235 && Color.blue(b) > 235)
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }
}
