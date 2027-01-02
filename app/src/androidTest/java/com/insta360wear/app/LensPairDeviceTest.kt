package com.insta360wear.app

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import androidx.test.platform.app.InstrumentationRegistry
import com.insta360wear.app.core.media.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

/** Standard ISO media fixtures with INSV filenames. No proprietary metadata or proprietary camera processing. */
class LensPairDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun frame(file: File): Bitmap {
        val read = MediaMetadataRetriever()
        try {
            read.setDataSource(file.absolutePath)
            return requireNotNull(read.getFrameAtTime(500000L, MediaMetadataRetriever.OPTION_CLOSEST))
        } finally { read.release() }
    }

    @Test fun twoFilesAndTwoTracksProduceAlignedDualProxyAndExtractTheSelectedLens() {
        val dir = File(instrumentation.targetContext.cacheDir, "lenses-${System.nanoTime()}").apply { check(mkdir()) }
        try {
            fun make(side: String, gray: Int) = File(dir, "VID_20261203_101112_${side}_001.insv").also { file ->
                SampleVideo.make(file, 320, 320) { yuv, i ->
                    yuv.fill(gray.toByte(), 0, 320 * 320)
                    for (y in 0 until 320) {
                        val start = 320 * y + (i * 5) % 300
                        yuv.fill(222.toByte(), start, start + 16)
                    }
                }
            }
            val a = make("00", 48)
            val b = make("10", 168)
            fun clip(file: File) = VideoEditor.streams(file).single().clip(file)
            fun checkPair(result: File, reversed: Boolean) {
                val meta = VideoEditor.info(result)
                assertEquals(640, meta.width)
                assertEquals(320, meta.height)
                val image = frame(result)
                val left = Color.red(image.getPixel(160, 160))
                val right = Color.red(image.getPixel(480, 160))
                assertTrue("Lens order: $left, $right", (if (reversed) left - right else right - left) > 60)
                val stripes = listOf(0, 320).map { offset ->
                    (0 until 315).first { x -> Color.red(image.getPixel(x + offset, 80)) > 210 }
                }
                assertTrue("Strip offsets $stripes", kotlin.math.abs(stripes.first() - stripes.last()) <= 2)
                if (!reversed && InstrumentationRegistry.getArguments().getString("screenshots") == "true") {
                    File(dir.parentFile, "check-pair.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
            val progress = mutableListOf<Int>()
            val joined = runBlocking { VideoReframer.pair(clip(a), clip(b), dir) { progress += it } }
            assertEquals(100, progress.last())
            assertTrue(progress.zipWithNext().all { it.first <= it.second })
            checkPair(joined, false)
            val container = File(dir, "both.insv")
            packageTracks(container, a, b)
            val tracks = VideoEditor.streams(container)
            assertEquals(2, tracks.size)
            assertTrue(tracks[0].compatible(tracks[1]))
            assertTrue(tracks.all { it.aac })
            val selected = runBlocking { VideoEditor.export(listOf(tracks.last().clip(container)), dir, false) }
            assertEquals(1, VideoEditor.streams(selected).size)
            assertTrue(VideoEditor.info(selected).hasAudio)
            assertTrue(Color.red(frame(selected).getPixel(160, 160)) > 120)
            val reversed = runBlocking {
                VideoReframer.pair(tracks[0].clip(container), tracks[1].clip(container), dir, swap = true)
            }
            assertTrue(VideoEditor.info(reversed).hasAudio)
            checkPair(reversed, true)
            val broken = File(dir, "offset.insv")
            packageTracks(broken, a, b, 25000L)
            val shifted = VideoEditor.streams(broken)
            val before = dir.listFiles()!!.toSet()
            assertTrue(runCatching { runBlocking {
                VideoReframer.pair(shifted[0].clip(broken), shifted[1].clip(broken), dir)
            } }.isFailure)
            assertEquals(before, dir.listFiles()!!.toSet())
        } finally { dir.listFiles()?.forEach { it.delete() }; dir.delete() }
    }

    private fun packageTracks(output: File, a: File, b: File, skew: Long = 0) {
        val audio = File(output.parentFile, "tone.mp4")
        instrumentation.context.assets.open("sound.mp4").use { input -> audio.outputStream().use { input.copyTo(it) } }
        val muxer = MediaMuxer(output.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val readers = List(3) { MediaExtractor() }
        try {
            val tracks = listOf(a, b, audio).mapIndexed { i, file ->
                val reader = readers[i]
                reader.setDataSource(file.path)
                val index = if (i == 2) 1 else 0
                reader.selectTrack(index)
                muxer.addTrack(reader.getTrackFormat(index))
            }
            muxer.start()
            val data = ByteBuffer.allocateDirect(512 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val i = readers.indices.filter { readers[it].sampleTime in 0 until 2000000L }.minByOrNull { readers[it].sampleTime } ?: break
                val r = readers[i]
                data.clear()
                val n = r.readSampleData(data, 0)
                val shift = if (i == 1 && r.sampleTime >= 500000L) skew else 0L
                info.set(0, n, r.sampleTime + shift, r.sampleFlags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
                muxer.writeSampleData(tracks[i], data, info)
                r.advance()
            }
            muxer.stop()
        } finally { readers.forEach { it.release() }; muxer.release() }
    }
}
