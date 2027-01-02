package com.insta360wear.app.core.media

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteOrder
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt

/** Build the soundtrack before starting AVC. This keeps simultaneous hardware decoder use low. */
internal object AudioMixer {
    private const val RATE = 48000
    private const val BLOCK = 1024
    private const val EOS = MediaCodec.BUFFER_FLAG_END_OF_STREAM
    private const val ERROR = "Cannot mix this audio"

    suspend fun render(
        output: File, clip: VideoClip, source: MusicInput, speed: Float, keepOriginal: Boolean,
        preview: Boolean = false, progress: (Int) -> Unit = {},
    ) {
        val job = currentCoroutineContext()
        job.ensureActive()
        require(speed in listOf(.5f, 1f, 2f, 4f) && clip.startMs >= 0 && clip.endMs > clip.startMs)
        val song = SoundLibrary.file(source.directory, source.mix.song)
        val length = ((clip.endMs - clip.startMs) / speed.toDouble()).toLong()
        require(length in 1..86_400_000) { "Invalid video duration" }
        val duration = if (preview) minOf(8000L, length) else length
        MediaFiles.ensureSpace(requireNotNull(output.parentFile), duration * 20)
        val mix = source.mix
        val original = if (keepOriginal && speed == 1f && mix.original > 0) AudioReader(job) else null
        original.use { ambient ->
            ambient?.open(clip.file, clip.startMs * 1000L)
            AudioReader(job).use { music ->
                music.open(song, mix.offsetMs * 1000L)
                val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                try {
                    val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2)
                    format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    format.setInteger(MediaFormat.KEY_BIT_RATE, 128000)
                    encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    encoder.start()
                    val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    try {
                        encode(job, mix, clip.startMs, length, duration, music, ambient, encoder, muxer, progress)
                    } finally { muxer.release() }
                } finally { encoder.release() }
            }
        }
        SoundLibrary.file(source.directory, source.mix.song)
        job.ensureActive()
    }

    private fun encode(
        job: CoroutineContext, mix: Soundtrack, startMs: Long, durationMs: Long, limitMs: Long,
        music: AudioReader, original: AudioReader?, encoder: MediaCodec, muxer: MediaMuxer, progress: (Int) -> Unit,
    ) {
        val backing = ShortArray(BLOCK * 2)
        val camera = ShortArray(BLOCK * 2)
        val totalFrames = limitMs * RATE / 1000
        val loopFrames = mix.lengthMs * RATE / 1000
        val level = mix.original / 100f
        val info = MediaCodec.BufferInfo()
        var submitted = 0L
        var queuedEnd = false
        var track = -1
        var written = 0
        var lastProgress = -1
        var firstUs = -1L
        var activeAt = SystemClock.elapsedRealtime()
        while (true) {
            job.ensureActive()
            check(SystemClock.elapsedRealtime() - activeAt < 12000L) { "Audio processing timed out" }
            if (!queuedEnd) {
                val index = encoder.dequeueInputBuffer(2000)
                if (index >= 0) {
                    val pts = submitted * 1_000_000 / RATE
                    if (submitted >= totalFrames) {
                        encoder.queueInputBuffer(index, 0, 0, pts, EOS)
                        queuedEnd = true
                    } else {
                        val bytes = requireNotNull(encoder.getInputBuffer(index)).order(ByteOrder.LITTLE_ENDIAN)
                        bytes.clear()
                        val playing = mix.loop || submitted < loopFrames
                        val cursor = submitted % loopFrames
                        val count = minOf(BLOCK.toLong(), bytes.remaining() / 4L, totalFrames - submitted,
                            if (playing) loopFrames - cursor else BLOCK.toLong()).toInt()
                        check(count > 0) { ERROR }
                        if (playing) music.fill(backing, count, mix.offsetMs * 1000 + cursor * 1_000_000 / RATE, RATE, music = true)
                        original?.fill(camera, count, startMs * 1000 + pts, RATE)
                        val samples = bytes.asShortBuffer()
                        for (frame in 0 until count) {
                            val time = (submitted + frame) * 1000 / RATE
                            var gain = if (playing) mix.gain(time, durationMs) else 0f
                            if (mix.fade && mix.loop) {
                                // A short ramp at the wrap point avoids clicks even when the song starts mid-note.
                                val delta = minOf(cursor + frame, loopFrames - cursor - frame)
                                if (delta < 240) gain *= delta / 240f
                            }
                            for (channel in 0..1) {
                                val i = frame * 2 + channel
                                val value = backing[i] * gain + camera[i] * level
                                samples.put(value.roundToInt().coerceIn(-32768, 32767).toShort())
                            }
                        }
                        encoder.queueInputBuffer(index, 0, count * 4, pts, 0)
                        submitted += count
                        val percent = (submitted * 100 / totalFrames).toInt()
                        if (percent != lastProgress) { progress(percent); lastProgress = percent }
                    }
                    activeAt = SystemClock.elapsedRealtime()
                }
            }
            val slot = encoder.dequeueOutputBuffer(info, if (queuedEnd) 5000L else 1000L)
            if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                check(track < 0)
                track = muxer.addTrack(encoder.outputFormat)
                muxer.start()
            }
            if (slot < 0) continue
            try {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    check(track >= 0)
                    if (written == 0) firstUs = info.presentationTimeUs
                    info.presentationTimeUs -= firstUs
                    if (info.presentationTimeUs < limitMs * 1000) {
                        muxer.writeSampleData(track, requireNotNull(encoder.getOutputBuffer(slot)), info)
                        written++
                    }
                }
            } finally { encoder.releaseOutputBuffer(slot, false) }
            activeAt = SystemClock.elapsedRealtime()
            if (info.flags and EOS != 0) break
        }
        check(music.received && written > 0) { ERROR }
        muxer.stop()
    }
}
