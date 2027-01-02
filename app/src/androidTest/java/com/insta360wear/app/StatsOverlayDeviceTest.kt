package com.insta360wear.app

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import androidx.test.platform.app.InstrumentationRegistry
import com.insta360wear.app.core.media.*
import com.insta360wear.app.core.preview.*
import com.insta360wear.app.core.tools.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class StatsOverlayDeviceTest {
    private val cache get() = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    private fun fixture(dir: File): TrackRef {
        val track = GpxTrack()
        val first = Fix(0.0, 0.0, 22.0, 2f, 1770010000000L, 1000, 10f)
        assertTrue(track.add(first))
        assertTrue(track.add(first.copy(lat = .0001, timeMs = first.timeMs + 1000, elapsedMs = 2000, speed = 12f)))
        track.newSegment()
        assertTrue(track.add(first.copy(lat = .002, timeMs = first.timeMs + 2000, elapsedMs = 3000)))
        assertTrue(track.add(first.copy(lat = .0021, timeMs = first.timeMs + 3000, elapsedMs = 4000)))
        val file = File(dir, "Track_1770010003000.gpx")
        file.bufferedWriter().use { track.writeGpx(it) }
        return TrackArchive.list(dir).single()
    }

    @Test fun importsTimedSegmentsAndSavesOnlyNormalizedTrackPoints() {
        val dir = File(cache, "import-${System.nanoTime()}").apply { check(mkdirs()) }
        val input = """<gpx xmlns="http://www.topografix.com/GPX/1/1" xmlns:t="urn:sport" version="1.1" creator="Other">
            <metadata><name>Private &amp; personal</name><time>2020-01-01T00:00:00Z</time></metadata>
            <trk><trkseg>
              <trkpt lat="0" lon="0"><ele>42</ele><time>2026-08-16T12:00:00+08:00</time>
                 <extensions><t:TrackPointExtension><t:speed>5</t:speed></t:TrackPointExtension></extensions></trkpt>
              <trkpt lat="0.0001" lon="0"><time>2026-08-16T04:00:01Z</time></trkpt>
            </trkseg><trkseg>
              <trkpt lat="2" lon="3"><time>2026-08-16T04:00:05Z</time></trkpt>
              <trkpt lat="2.0001" lon="3"><time>2026-08-16T04:00:06Z</time></trkpt>
            </trkseg></trk></gpx>"""
        fun load(xml: String) = xml.byteInputStream().use { TrackArchive.importGpx(dir, it) }
        try {
            val ref = load(input)
            assertEquals(ref, load(input))
            val result = TrackArchive.read(dir, ref)
            assertEquals(4, result.stats.samples)
            assertEquals(18.0, result.timeline.at(0)!!.speedKmh, .001)
            assertEquals(22.24, result.stats.distanceM, .05)
            assertNull(result.timeline.at(4000))
            assertFalse(TrackArchive.file(dir, ref).readText().contains("Private"))
            for ((case, invalid) in listOf("waypoints" to input.replace("trkpt", "wpt"), "untimed" to input.replace("time>", "label>"),
                "latitude" to input.replace("lat=\"2\"", "lat=\"200\""), "doctype" to ("<!DOCTYPE gpx>" + input),
                "truncated" to input.dropLast(6))) {
                assertTrue(case, runCatching { load(invalid) }.isFailure)
            }
            assertEquals(listOf(ref), TrackArchive.list(dir))
            assertEquals(1, dir.listFiles()!!.size)
        } finally { dir.listFiles()?.forEach { it.delete() }; dir.delete() }
    }

    @Test fun restoreAndValidateActivityWithoutSharingOrTouchingTheRealTrackDirectory() {
        val dir = File(cache, "history-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val ref = fixture(dir)
            val data = TrackArchive.read(dir, ref)
            assertEquals(4, data.stats.samples)
            assertEquals(22.24, data.stats.distanceM, .05)
            assertEquals(2000L, data.stats.elapsedMs)
            assertEquals(2, data.route?.paths?.size)
            assertEquals(39.6, data.timeline.at(500)!!.speedKmh, .01)
            assertNull(data.timeline.at(1500))
            val file = TrackArchive.file(dir, ref)
            file.appendText("\n")
            assertTrue(runCatching { TrackArchive.read(dir, ref) }.isFailure)
            assertTrue(runCatching { TrackArchive.delete(dir, ref) }.isFailure)
            assertTrue(TrackArchive.delete(dir, TrackArchive.list(dir).single()))
        } finally { dir.listFiles()?.forEach { it.delete() }; dir.delete() }
    }

    @Test fun watermarkIsStableAboveDashboardAndPhotographsRemainUnmodified() {
        val dir = File(cache, "label-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val mark = com.insta360wear.app.core.preview.Watermark("骑行 2027", DashboardCorner.TOP_LEFT, large = true)
            val badge = com.insta360wear.app.core.preview.WatermarkBadge(mark)
            fun countWhite(frame: Bitmap, style: DashboardStyle?): Int {
                val bounds = badge.bounds(frame.width.toFloat(), frame.height.toFloat(), style)
                var count = 0
                for (x in bounds.x.toInt() until (bounds.x + bounds.width).toInt()) {
                    for (y in bounds.y.toInt() until (bounds.y + bounds.height).toInt()) {
                        val p = frame.getPixel(x, y)
                        if (Color.red(p) > 170 && Color.green(p) > 170 && Color.blue(p) > 170) count++
                    }
                }
                return count
            }
            val source = File(dir, "ink.png")
            val image = Bitmap.createBitmap(640, 320, Bitmap.Config.ARGB_8888)
            image.eraseColor(Color.BLACK)
            source.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val original = source.readBytes()
            for (layout in listOf(com.insta360wear.app.core.preview.Layout360.FLAT, com.insta360wear.app.core.preview.Layout360.SPHERE)) {
                val saved = runBlocking {
                    com.insta360wear.app.core.media.PhotoEditor.export(source, com.insta360wear.app.core.media.PhotoEdit(),
                        dir, Reframe(layout), mark)
                }
                val jpeg = android.graphics.BitmapFactory.decodeFile(saved.path)
                val count = countWhite(jpeg, null)
                assertTrue("Watermark on $layout has $count light pixels", count > 100)
                assertArrayEquals(original, source.readBytes())
            }
            val file = File(dir, "video.mp4")
            SampleVideo.make(file)
            val activity = TrackArchive.read(dir, fixture(dir))
            val overlay = StatsOverlay(activity.timeline, 100L, 100L)
            val rendered = runBlocking {
                VideoReframer.export(VideoClip(file, 100, 2900), Reframe(), dir, true, 1f,
                    overlay = overlay, grade = com.insta360wear.app.core.preview.ColorGrade(brightness = -30), watermark = mark)
            }
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(rendered.path)
                for (ms in listOf(400, 1400, 2400)) {
                    val frame = requireNotNull(reader.getFrameAtTime(ms * 1000L, MediaMetadataRetriever.OPTION_CLOSEST))
                    assertTrue("Missing mark at $ms", countWhite(frame, overlay.style) > 100)
                    val watch = overlay.style.bounds(640f, 320f)
                    val crop = Bitmap.createBitmap(frame, watch.x.toInt(), watch.y.toInt(), watch.width.toInt(), watch.height.toInt())
                    val ink = (0 until crop.width).count { x -> (0 until crop.height).any { y -> Color.red(crop.getPixel(x, y)) > 150 } }
                    if (ms == 1400) assertEquals(0, ink) else assertTrue(ink > 18)
                    if (ms == 400 && InstrumentationRegistry.getArguments().getString("screenshots") == "true") {
                        File(cache, "check-label.png").outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }
                }
            } finally { reader.release() }
        } finally { dir.listFiles()?.forEach { it.delete() }; dir.delete() }
    }

    @Test fun rotatedVideoKeepsBothOverlaysUprightInTheirChosenCorners() {
        val dir = File(cache, "rotated-stats-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val activity = TrackArchive.read(dir, fixture(dir))
            val input = File(dir, "blocks.mp4")
            SampleVideo.make(input) { pixels, _ ->
                for (y in 0 until 320) {
                    pixels.fill(34, y * 640, y * 640 + 320)
                    pixels.fill(106, y * 640 + 320, y * 640 + 640)
                }
            }
            val overlay = StatsOverlay(activity.timeline, 100L, 100L)
            val mark = Watermark("WATCH", DashboardCorner.BOTTOM_RIGHT, large = true)
            val tagged = runBlocking { VideoEditor.export(listOf(VideoClip(input, 0, 1800)), dir, true, rotate = 90) }
            for ((source, angle) in listOf(input to 90, tagged to 0)) {
                val result = runBlocking {
                    VideoReframer.export(VideoClip(source, 100, 850), Reframe(), dir, true, 1f, rotate = angle,
                        overlay = overlay, watermark = mark)
                }
                val info = VideoEditor.info(result)
                assertEquals(320 to 640, info.width to info.height)
                assertEquals(0, info.rotation)
                val reader = MediaMetadataRetriever()
                try {
                    reader.setDataSource(result.path)
                    val frame = requireNotNull(reader.getFrameAtTime(300000, MediaMetadataRetriever.OPTION_CLOSEST))
                    assertTrue(Color.red(frame.getPixel(160, 220)) < 50)
                    assertTrue(Color.red(frame.getPixel(160, 450)) in 75..130)
                    fun ink(x: IntRange, y: IntRange) = x.sumOf { col ->
                        y.count { row -> Color.red(frame.getPixel(col, row)) > 158 }
                    }
                    assertTrue("No stats on top left", ink(0..159, 0..100) > 30)
                    assertTrue("No label on bottom right", ink(160..319, 530..639) > 30)
                    assertEquals(0, ink(0..110, 530..639))
                    if (InstrumentationRegistry.getArguments().getString("screenshots") == "true") {
                        File(cache, "check-portrait.png").outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }
                    frame.recycle()
                } finally { reader.release() }
            }
        } finally { dir.listFiles()?.forEach { it.delete() }; dir.delete() }
    }

    @Test fun encodedDashboardAppearsOnActiveFramesOnly() {
        val dir = File(cache, "stats-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val activity = TrackArchive.read(dir, fixture(dir))
            val input = File(dir, "test.mp4")
            SampleVideo.make(input)
            val clip = VideoClip(input, 100, 2900)
            val overlay = StatsOverlay(activity.timeline, 100L, clip.startMs)
            val output = runBlocking { VideoReframer.export(clip, Reframe(), dir, true, 1f, overlay = overlay) }
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(output.path)
                fun read(ms: Long) = requireNotNull(retriever.getFrameAtTime(ms * 1000L, MediaMetadataRetriever.OPTION_CLOSEST))
                val first = read(400)
                val pause = read(1400)
                val resumed = read(2400)
                fun yellowPixels(bitmap: Bitmap): Int {
                    var count = 0
                    for (x in 14..34) for (y in 15..minOf(61, bitmap.height - 1)) {
                        val argb = bitmap.getPixel(x, y)
                        if (Color.red(argb) > 130 && Color.green(argb) > 110 && Color.blue(argb) < 85) count++
                    }
                    return count
                }
                if (InstrumentationRegistry.getArguments().getString("screenshots") == "true") {
                    File(cache, "check-stats.png").outputStream().use { first.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
                assertTrue(yellowPixels(first) > 25)
                assertEquals(0, yellowPixels(pause))
                assertTrue(yellowPixels(resumed) > 25)
                val style = DashboardStyle(DashboardCorner.BOTTOM_RIGHT, miles = true, altitude = true)
                val custom = runBlocking {
                    VideoReframer.export(clip, Reframe(), dir, true, 1f, overlay = overlay.copy(offsetMs = -600, style = style))
                }
                retriever.setDataSource(custom.path)
                fun bottom(bitmap: Bitmap): Int {
                    val box = style.bounds(bitmap.width.toFloat(), bitmap.height.toFloat())
                    val origin = Bitmap.createBitmap(bitmap, box.x.toInt() - 13, box.y.toInt() - 13, 80, 70.coerceAtMost(
                        bitmap.height - box.y.toInt() + 13))
                    return yellowPixels(origin)
                }
                assertEquals(0, bottom(read(300)))
                val later = read(1100)
                assertEquals(0, yellowPixels(later))
                assertTrue(bottom(later) > 25)
            } finally { retriever.release() }
            assertTrue(runCatching { runBlocking {
                VideoReframer.export(VideoClip(input, 100, 400), Reframe(), dir, true, 1f,
                    overlay = overlay.copy(offsetMs = 1250))
            } }.isFailure)
        } finally { dir.listFiles()?.forEach { it.delete() }; dir.delete() }
    }
}
