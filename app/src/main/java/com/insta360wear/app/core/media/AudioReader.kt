package com.insta360wear.app.core.media

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt

/** One decoded PCM block at a time, indexed by source timestamps. Silence preserves gaps in recorded audio. */
internal class AudioReader(private val job: CoroutineContext) : Closeable {
    private val extractor = MediaExtractor()
    private var codec: MediaCodec? = null
    private var inputDone = false
    private var outputDone = false
    private var rate = 0
    private var channels = 0
    private val info = MediaCodec.BufferInfo()
    private var data = ShortArray(4096)
    private var frames = 0
    private var startUs = 0L
    private var lastQuery = -1L
    private var decodedUntilUs = -1L
    private var raw: ByteBuffer? = null
    var received = false
        private set

    companion object {
        private const val EOS = MediaCodec.BUFFER_FLAG_END_OF_STREAM
        private const val UNSUPPORTED = "Unsupported audio on this watch"

        private fun track(input: MediaExtractor): Int = (0 until input.trackCount).firstOrNull {
            input.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: error(UNSUPPORTED)

        fun duration(file: File): Long {
            val input = MediaExtractor()
            return try {
                input.setDataSource(file.absolutePath)
                val format = input.getTrackFormat(track(input))
                check(format.containsKey(MediaFormat.KEY_DURATION)) { UNSUPPORTED }
                format.getLong(MediaFormat.KEY_DURATION) / 1000L
            } finally { input.release() }
        }

        suspend fun verify(file: File) {
            AudioReader(currentCoroutineContext()).use { reader ->
                reader.open(file, 0L)
                check(reader.next()) { UNSUPPORTED }
            }
        }
    }

    fun open(file: File, atUs: Long) {
        extractor.setDataSource(file.absolutePath)
        val index = track(extractor)
        val format = extractor.getTrackFormat(index)
        extractor.selectTrack(index)
        if (atUs > 0) extractor.seekTo(atUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
        if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
            formatChanged(format)
            raw = ByteBuffer.allocateDirect(256 * 1024)
        } else {
            val reader = MediaCodec.createDecoderByType(mime)
            codec = reader
            reader.configure(format, null, null, 0)
            reader.start()
        }
    }

    private fun formatChanged(format: MediaFormat) {
        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        require(channels in 1..2 && rate in 8000..192000) { UNSUPPORTED }
        if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            require(format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT) { UNSUPPORTED }
        }
    }

    private fun rewind(atUs: Long) {
        extractor.seekTo(atUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        codec?.flush()
        frames = 0
        decodedUntilUs = -1L
        inputDone = false
        outputDone = false
    }

    private fun store(bytes: ByteBuffer, length: Int, atUs: Long) {
        check(channels > 0 && length in 1..1024 * 1024 && length % (channels * 2) == 0) { UNSUPPORTED }
        if (data.size < length / 2) data = ShortArray(length / 2)
        bytes.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(data, 0, length / 2)
        startUs = atUs
        frames = length / (channels * 2)
        decodedUntilUs = startUs + frames * 1_000_000L / rate
        received = true
    }

    private fun next(): Boolean {
        job.ensureActive()
        frames = 0
        raw?.let { bytes ->
            if (extractor.sampleTrackIndex < 0) return false
            bytes.clear()
            val n = extractor.readSampleData(bytes, 0)
            check(n in 1..bytes.capacity()) { UNSUPPORTED }
            bytes.position(0)
            store(bytes, n, extractor.sampleTime)
            extractor.advance()
            return true
        }
        val reader = requireNotNull(codec)
        val deadline = SystemClock.elapsedRealtime() + 8000L
        while (!outputDone) {
            job.ensureActive()
            check(SystemClock.elapsedRealtime() < deadline) { "Audio processing timed out" }
            if (!inputDone) {
                val slot = reader.dequeueInputBuffer(1000)
                if (slot >= 0) {
                    val bytes = requireNotNull(reader.getInputBuffer(slot))
                    bytes.clear()
                    if (extractor.sampleTrackIndex < 0) {
                        reader.queueInputBuffer(slot, 0, 0, 0L, EOS)
                        inputDone = true
                    } else {
                        val n = extractor.readSampleData(bytes, 0)
                        check(n in 1..bytes.capacity()) { "Incomplete audio sample" }
                        reader.queueInputBuffer(slot, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val index = reader.dequeueOutputBuffer(info, if (inputDone) 5000L else 1000L)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) formatChanged(reader.outputFormat)
            if (index < 0) continue
            outputDone = info.flags and EOS != 0
            try {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    if (channels == 0) formatChanged(reader.outputFormat)
                    val bytes = requireNotNull(reader.getOutputBuffer(index))
                    bytes.position(info.offset)
                    bytes.limit(info.offset + info.size)
                    store(bytes, info.size, info.presentationTimeUs)
                    return true
                }
            } finally { reader.releaseOutputBuffer(index, false) }
        }
        return false
    }

    /** Linear resampling, mono duplication and forward-only reads except at a music loop boundary. */
    fun fill(out: ShortArray, count: Int, atUs: Long, sampleRate: Int, music: Boolean = false) {
        if (atUs < lastQuery) rewind(atUs)
        lastQuery = atUs
        var empty = false
        for (i in 0 until count) {
            val time = atUs + i * 1_000_000L / sampleRate
            while (!empty && (frames == 0 || (time - startUs) * rate >= frames * 1_000_000L)) {
                if (!next()) empty = true
            }
            val location = (time - startUs) * rate
            if (empty || location < 0) {
                out[i * 2] = 0
                out[i * 2 + 1] = 0
            } else {
                val index = (location / 1_000_000L).toInt()
                val weight = (location % 1_000_000L).toFloat() / 1_000_000f
                val a = index * channels
                val b = if (index + 1 < frames) a + channels else a
                for (c in 0..1) {
                    val side = if (channels == 1) 0 else c
                    val left = data[a + side].toInt()
                    out[i * 2 + c] = (left + (data[b + side] - left) * weight).roundToInt().toShort()
                }
            }
        }
        // The camera track may legitimately end early. A chosen backing track must cover the
        // requested interval, allowing for encoder priming, padding and rounded file durations.
        if (music && empty) check(decodedUntilUs >= 0L &&
            atUs + count * 1_000_000L / sampleRate - decodedUntilUs <= 250_000L) { "Incomplete audio sample" }
    }

    override fun close() {
        runCatching { codec?.release() }
        extractor.release()
    }
}
