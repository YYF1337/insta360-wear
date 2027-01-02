package com.insta360wear.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import androidx.test.platform.app.InstrumentationRegistry
import com.insta360wear.app.core.media.*
import com.insta360wear.app.core.preview.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CropDeviceTest {
    private val cache get() = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    private fun checkPixels(image: Bitmap, expected: Int, tolerance: Int) {
        for (x in listOf(0, image.width / 2, image.width - 1)) for (y in listOf(0, image.height / 2, image.height - 1)) {
            val pixel = Color.red(image.getPixel(x, y))
            assertEquals("pixel ($x, $y) in ${image.width}×${image.height}", expected.toDouble(), pixel.toDouble(), tolerance.toDouble())
        }
    }

    @Test fun cropFindsTheSameCornerOnCanvasGlAndJpegAfterRotateAndMirror() {
        val dir = File(cache, "crop-still-${System.nanoTime()}").apply { check(mkdirs()) }
        val source = Bitmap.createBitmap(640, 320, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(source)
            val paint = Paint()
            for (n in 0..3) {
                val shade = 45 + n * 55
                paint.color = Color.rgb(shade, shade, shade)
                val left = (n % 2) * 320f
                val top = (n / 2) * 160f
                canvas.drawRect(left, top, left + 320, top + 160, paint)
            }
            val file = File(dir, "blocks.png")
            file.outputStream().use { check(source.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val original = file.readBytes()
            for (n in 0..3) {
                val x = if (n % 2 == 1) 1f else -1f
                val y = if (n >= 2) 1f else -1f
                val edit = PhotoEdit(aspect = 3, zoom = 2.2f, x = x, y = y)
                val expected = 45 + n * 55
                val preview = PhotoEditor.render(source, edit)
                assertEquals(180 to 320, preview.width to preview.height)
                checkPixels(preview, expected, 1)
                preview.recycle()
                val turn = edit.rotate()
                val gl = RenderTarget(160, 90).use { target ->
                    target.photo(source, Viewport(turn = turn.rotation, crop = turn.crop.rect(.5f)))
                }
                checkPixels(gl, expected, 1)
                gl.recycle()
                val jpg = runBlocking { PhotoEditor.export(file, turn.flip(), dir) }
                val saved = requireNotNull(MediaPreview.decode(jpg, 720))
                assertEquals(320 to 180, saved.width to saved.height)
                checkPixels(saved, expected, 4)
                saved.recycle()
            }
            assertArrayEquals(original, file.readBytes())
        } finally {
            source.recycle()
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun fullHdPortraitAndItsExportCanBeEditedAgain() {
        val dir = File(cache, "portrait-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val file = File(dir, "portrait.mp4")
            InstrumentationRegistry.getInstrumentation().context.assets.open("portrait.mp4").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            val input = VideoEditor.info(file)
            assertEquals(1080 to 1920, input.width to input.height)
            val portrait = runBlocking {
                VideoReframer.export(VideoClip(file, 0, 880), Reframe(), dir, true, 1f, grade = ColorGrade(brightness = 4))
            }
            val middle = VideoEditor.info(portrait)
            assertEquals(720 to 1280, middle.width to middle.height)
            assertTrue(middle.canTranscode)
            val result = runBlocking {
                VideoReframer.export(VideoClip(portrait, 0, 650), Reframe(), dir, true, 1f, rotate = 90,
                    watermark = Watermark("RE-EDIT"))
            }
            val info = VideoEditor.info(result)
            assertEquals(1280 to 720, info.width to info.height)
            assertEquals(0, info.rotation)
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(result.path)
                val frame = requireNotNull(reader.getFrameAtTime(280000, MediaMetadataRetriever.OPTION_CLOSEST))
                assertTrue(Color.red(frame.getPixel(170, 360)) > 160)
                assertTrue(Color.red(frame.getPixel(1140, 360)) < 90)
                frame.recycle()
            } finally { reader.release() }
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun encodedCropKeepsEdgesAndBakesMetadataOrEditorRotationExactlyOnce() {
        val dir = File(cache, "crop-movie-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val source = File(dir, "blocks.mp4")
            SampleVideo.make(source) { data, _ ->
                for (row in 0 until 320) {
                    val left = if (row < 160) 45 else 145
                    data.fill(left.toByte(), row * 640, row * 640 + 320)
                    data.fill((left + 50).toByte(), row * 640 + 320, row * 640 + 640)
                }
            }
            val clip = VideoClip(source, 0, 1500)
            val rotated = runBlocking { VideoEditor.export(listOf(clip), dir, true, rotate = 90) }
            assertEquals(90, VideoEditor.info(rotated).rotation)
            val right = FlatCrop(3, 2.2f, 1f, 1f)
            fun verify(file: File, crop: FlatCrop, turn: Int, size: Pair<Int, Int>, expected: Int) {
                val result = runBlocking {
                    VideoReframer.export(VideoClip(file, 150, 850), Reframe(), dir, true, 1f, turn, crop = crop)
                }
                val info = VideoEditor.info(result)
                assertEquals(size, info.width to info.height)
                assertEquals(0, info.rotation)
                assertTrue(info.durationMs in 620..780)
                val reader = MediaMetadataRetriever()
                try {
                    reader.setDataSource(result.path)
                    val frame = requireNotNull(reader.getFrameAtTime(300000, MediaMetadataRetriever.OPTION_CLOSEST))
                    checkPixels(frame, expected, 18)
                    frame.recycle()
                } finally { reader.release() }
            }
            verify(source, right, 0, 180 to 320, 208)
            verify(source, right.quarterTurn(), 90, 320 to 180, 208)
            verify(rotated, right.quarterTurn(), 0, 320 to 180, 208)
            verify(rotated, right.copy(x = -1f, y = -1f), 270, 180 to 320, 34)
            val sound = File(dir, "sound.mp4")
            InstrumentationRegistry.getInstrumentation().context.assets.open("sound.mp4").use { stream ->
                sound.outputStream().use { stream.copyTo(it) }
            }
            val graded = runBlocking {
                VideoReframer.export(VideoClip(sound, 500, 1350), Reframe(), dir, false, 1f, grade = ColorGrade(3),
                    watermark = Watermark("Clip"), crop = FlatCrop(1, 1.35f))
            }
            val info = VideoEditor.info(graded)
            assertTrue(info.hasAudio && info.width == info.height && info.durationMs in 760..930)
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }
}
