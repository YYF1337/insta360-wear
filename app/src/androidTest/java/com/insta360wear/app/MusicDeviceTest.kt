package com.insta360wear.app

import androidx.test.platform.app.InstrumentationRegistry
import com.insta360wear.app.core.media.*
import com.insta360wear.app.core.preview.Reframe
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/** Generated PCM and the bundled two-second AAC test movie only. Never play audio on the device. */
class MusicDeviceTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private fun test(block: suspend (File) -> Unit) = runBlocking {
        val dir = File(inst.targetContext.cacheDir, "score-${System.nanoTime()}").apply { check(mkdirs()) }
        try { block(dir) } finally {
            dir.listFiles().orEmpty().forEach { it.delete() }
            dir.delete()
        }
    }

    private fun video(dir: File) = File(dir, "sound.mp4").apply {
        inst.context.assets.open("sound.mp4").use { input -> outputStream().use { input.copyTo(it) } }
    }

    private suspend fun samples(file: File, start: Long, count: Int = 8000): ShortArray {
        return AudioReader(currentCoroutineContext()).use { decoder ->
            decoder.open(file, start * 1000L)
            val data = ShortArray(count * 2)
            decoder.fill(data, count, start * 1000L, 48000)
            ShortArray(count) { data[it * 2] }
        }
    }

    private fun power(data: ShortArray) = sqrt(data.map { it.toDouble().pow(2) }.average())
    private fun frequency(data: ShortArray) =
        (1 until data.size).count { data[it - 1] < 0 && data[it] >= 0 } * 48000.0 / data.size

    @Test fun importedWaveAndAacMixToStereoAndStayInSyncAtDifferentSpeeds() = test { dir ->
        val source = video(dir)
        val song = SoundLibrary.import(dir, "Tone.wav", testWave().inputStream())
        assertTrue(song.durationMs in 990..1010)
        assertEquals(song, SoundLibrary.list(dir).single())
        val mix = Soundtrack(song, offsetMs = 200, music = 70, original = 0, loop = true, fade = false)
        val input = MusicInput(dir, mix)
        val clip = VideoClip(source, 200, 1800)
        val progress = mutableListOf<Int>()
        val result = VideoReframer.export(clip, Reframe(), dir, false, 1f, music = input) { progress.add(it) }
        assertTrue(progress.zipWithNext().all { (a, b) -> a <= b })
        assertEquals(100, progress.last())
        assertTrue(VideoEditor.info(result).hasAudio)
        assertTrue(AudioReader.duration(result) in 1550..1660)
        for (at in listOf(180L, 1040L)) {
            val tone = samples(result, at)
            assertEquals("Tone at $at", 660.0, frequency(tone), 35.0)
            assertTrue("Power at $at: ${power(tone)}", power(tone) in 3500.0..7300.0)
        }
        val accelerated = VideoReframer.export(clip, Reframe(), dir, true, 2f, music = input)
        assertTrue(AudioReader.duration(accelerated) in 750..855)
        assertEquals(660.0, frequency(samples(accelerated, 270)), 35.0)
        val slowed = VideoReframer.export(clip, Reframe(), dir, false, .5f, music = input)
        assertTrue(AudioReader.duration(slowed) in 3150..3260)
        assertEquals(660.0, frequency(samples(slowed, 2750)), 35.0)
        assertTrue(dir.listFiles().orEmpty().none { it.name.startsWith(".music-") || it.name.endsWith(".part") })
        assertTrue(SoundLibrary.delete(dir, song))
        assertTrue(source.exists())
    }

    @Test fun previewMixIncludesOriginalAndRespectsFadesAndNonRepeatingTrack() = test { dir ->
        val clip = VideoClip(video(dir), 100L, 1900L)
        val song = SoundLibrary.import(dir, "Tone.wav", testWave().inputStream())
        val once = Soundtrack(song, music = 60, original = 80, loop = false, fade = true)
        val silent = File(dir, "fade.m4a")
        val mixed = File(dir, "mix.m4a")
        AudioMixer.render(silent, clip, MusicInput(dir, once), 1f, false, preview = true)
        AudioMixer.render(mixed, clip, MusicInput(dir, once), 1f, true, preview = true)
        val loud = power(samples(silent, 440, 4000))
        val quiet = power(samples(silent, 55, 2000))
        assertTrue("Fade $quiet to $loud", loud > 2400 && quiet < loud * .4)
        assertTrue(power(samples(silent, 1250)) < 80)
        assertTrue("Original track must remain audible", power(samples(mixed, 1250)) > 200)
        assertEquals(660.0, frequency(samples(silent, 360)), 40.0)
    }

    @Test fun compressedMusicLoopsAtTheChosenOffsetAndStopsOnIncompleteData() = test { dir ->
        val file = video(dir)
        val song = file.inputStream().use { SoundLibrary.import(dir, "Original.m4a", it) }
        val clip = VideoClip(file, 0L, 1800L)
        val mix = Soundtrack(song, offsetMs = 1300L, music = 100, fade = false)
        val target = File(dir, "repeat.m4a")
        AudioMixer.render(target, clip, MusicInput(dir, mix), 1f, false)
        val sample = samples(file, 1450)
        assertTrue(power(sample) > 250)
        for (start in listOf(150L, 150L + mix.lengthMs, 150L + 2 * mix.lengthMs)) {
            val tone = samples(target, start, 3600)
            assertTrue("AAC loop at $start ms", power(tone) > 200)
            assertEquals(frequency(sample), frequency(tone), 45.0)
        }
        val incomplete = MusicInput(dir, mix.copy(song = song.copy(durationMs = 4000)))
        val before = dir.listFiles().orEmpty().map { it.name }.toSet()
        val failed = runCatching { VideoReframer.export(clip, Reframe(), dir, false, 1f, music = incomplete) }
        assertEquals("Incomplete audio sample", failed.exceptionOrNull()?.message)
        assertEquals(before, dir.listFiles().orEmpty().map { it.name }.toSet())
    }

    @Test fun quickAndPreciseCutsOfReorderedVideoRetainTheAudioTail() = test { dir ->
        val source = File(dir, "reordered.mp4").apply {
            inst.context.assets.open("reordered.mp4").use { input -> outputStream().use { input.copyTo(it) } }
        }
        val clip = VideoClip(source, 1260L, 2450L)
        val quick = VideoEditor.export(listOf(clip), dir, false)
        val length = AudioReader.duration(quick)
        assertTrue("Audio length $length", length in 1400L..1500L)
        assertEquals(440.0, frequency(samples(quick, 1350L, 3000)), 50.0)
        val joined = VideoEditor.export(listOf(clip, clip), dir, false)
        assertTrue(AudioReader.duration(joined) in 2850L..2950L)
        assertEquals(440.0, frequency(samples(joined, 2800L, 3000)), 50.0)
        val accurate = VideoReframer.export(clip, Reframe(), dir, false, 1f)
        assertTrue(AudioReader.duration(accurate) in 1150L..1230L)
        val video = VideoEditor.info(accurate).durationMs
        assertTrue("Precise cut duration $video", video in 1110L..1260L)
        assertEquals(440.0, frequency(samples(accurate, 1080L, 3000)), 50.0)
    }

    @Test fun cancelledAndMissingMusicDoNotLeavePartialFiles() = test { dir ->
        val file = video(dir)
        val clip = VideoClip(file, 0L, 1500L)
        val song = SoundLibrary.import(dir, "test.wav", testWave().inputStream())
        val input = MusicInput(dir, Soundtrack(song))
        val before = dir.listFiles().orEmpty().map { it.name }.toSet()
        assertTrue(runCatching { SoundLibrary.import(dir, "wrong.mp3", byteArrayOf(1, 2, 3).inputStream()) }.isFailure)
        val result = runCatching {
            VideoReframer.export(clip, Reframe(), dir, false, 1f, music = input) { if (it >= 4) throw CancellationException() }
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(before, dir.listFiles().orEmpty().map { it.name }.toSet())
        SoundLibrary.file(dir, song).appendBytes(byteArrayOf(0))
        assertTrue(runCatching { VideoReframer.export(clip, Reframe(), dir, false, 1f, music = input) }.isFailure)
        assertEquals(before, dir.listFiles().orEmpty().map { it.name }.toSet())
    }
}

internal fun testWave(): ByteArray {
    val rate = 32000
    return ByteBuffer.allocate(44 + rate * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(rate * 2 + 36); put("WAVEfmt ".toByteArray())
        putInt(16); putShort(1); putShort(1); putInt(rate); putInt(rate * 2); putShort(2); putShort(16)
        put("data".toByteArray()); putInt(rate * 2)
        repeat(rate) { i -> putShort((11000 * sin(2.0 * PI * 660 * i / rate)).toInt().toShort()) }
    }.array()
}
