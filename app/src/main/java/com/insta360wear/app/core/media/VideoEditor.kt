package com.insta360wear.app.core.media

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteBuffer

data class VideoInfo(val durationMs: Long, val width: Int, val height: Int, val hasAudio: Boolean, val rotation: Int = 0) {
    // FrameSize.PORTRAIT is itself 720×1280. Apply the same pixel limits in both orientations.
    val canTranscode get() = minOf(width, height) in 16..1088 && maxOf(width, height) <= 1920
    fun orientedSize(turn: Int) = if ((rotation + turn) % 180 == 0) width to height else height to width
}
data class VideoClip(val file: File, val startMs: Long, val endMs: Long, val trackIndex: Int? = null)

internal data class VideoStream(val index: Int, val mime: String, val info: VideoInfo, val aac: Boolean) {
    fun clip(file: File) = VideoClip(file, 0, info.durationMs, index)
    val supported get() = mime == MediaFormat.MIMETYPE_VIDEO_AVC || mime == MediaFormat.MIMETYPE_VIDEO_HEVC
    val lens get() = supported && info.rotation == 0 && info.width == info.height &&
        info.width in 128..1024 && info.width % 2 == 0
    fun compatible(other: VideoStream) = lens && other.lens && info.width == other.info.width &&
        kotlin.math.abs(info.durationMs - other.info.durationMs) <= 100
}

/** Remux compatible MP4 tracks. The original media is never modified or re-encoded. */
object VideoEditor {
    private const val MAX_SAMPLE = 8 * 1024 * 1024
    private data class Tracks(
        val video: Int, val audio: Int?, val videoFormat: MediaFormat, val audioFormat: MediaFormat?,
        val durationUs: Long, val rotation: Int,
    )

    private inline fun <T> extract(file: File, action: (MediaExtractor) -> T): T {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            action(extractor)
        } finally {
            extractor.release()
        }
    }

    private fun tracks(file: File, index: Int? = null) = extract(file) { tracks(it, index) }

    private fun tracks(extractor: MediaExtractor, index: Int? = null): Tracks {
        fun track(prefix: String) = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(prefix) == true
        }
        val video = index ?: track("video/") ?: error("No video track")
        require(video in 0 until extractor.trackCount) { "No video track" }
        val audio = track("audio/")
        val format = extractor.getTrackFormat(video)
        require(format.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) { "No video track" }
        val duration = format.getLong(MediaFormat.KEY_DURATION)
        check(duration in 1..Long.MAX_VALUE - 1000) { "Invalid video duration" }
        val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
        return Tracks(video, audio, format, audio?.let { extractor.getTrackFormat(it) }, duration, rotation)
    }

    private fun describe(t: Tracks): VideoInfo {
        return VideoInfo((t.durationUs + 999) / 1000, t.videoFormat.getInteger(MediaFormat.KEY_WIDTH),
            t.videoFormat.getInteger(MediaFormat.KEY_HEIGHT), t.audio != null, t.rotation)
    }

    fun info(file: File, index: Int? = null): VideoInfo = describe(tracks(file, index))

    /** Read streams exposed by Android's container parser. Never assume a fixed INSV track order. */
    internal fun streams(file: File): List<VideoStream> = extract(file) { extractor ->
        require(extractor.trackCount in 1..64) { "No video track" }
        (0 until extractor.trackCount).mapNotNull { index ->
            val format = extractor.getTrackFormat(index)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return@mapNotNull null
            if (!mime.startsWith("video/") || !format.containsKey(MediaFormat.KEY_DURATION)) return@mapNotNull null
            val t = tracks(extractor, index)
            val meta = describe(t)
            if (meta.width < 1 || meta.height < 1) return@mapNotNull null
            VideoStream(index, mime, meta, t.audioFormat?.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC)
        }
    }

    private fun compatible(a: MediaFormat?, b: MediaFormat?): Boolean {
        if (a == null || b == null) return a == b
        if (a.getString(MediaFormat.KEY_MIME) != b.getString(MediaFormat.KEY_MIME)) return false
        for (key in listOf(MediaFormat.KEY_WIDTH, MediaFormat.KEY_HEIGHT, MediaFormat.KEY_CHANNEL_COUNT, MediaFormat.KEY_SAMPLE_RATE)) {
            if (a.containsKey(key) != b.containsKey(key) || (a.containsKey(key) && a.getInteger(key) != b.getInteger(key))) return false
        }
        for (key in listOf("csd-0", "csd-1", "csd-2")) {
            if (a.getByteBuffer(key) != b.getByteBuffer(key)) return false
        }
        return true
    }

    private class Input(
        val startMs: Long, val endMs: Long, val bytes: Long, val metadata: Tracks,
        val healthy: (() -> Boolean)? = null,
        val open: ((MediaExtractor) -> Unit) -> Unit,
    )

    suspend fun export(
        clips: List<VideoClip>, directory: File, mute: Boolean, speed: Float = 1f, rotate: Int = 0,
        progress: (Int) -> Unit = {},
    ): File {
        require(clips.isNotEmpty() && speed in listOf(.5f, 1f, 2f, 4f) && rotate % 90 == 0)
        val context = currentCoroutineContext()
        val inputs = clips.map { clip ->
            context.ensureActive()
            val t = tracks(clip.file, clip.trackIndex)
            if (clip.trackIndex != null) {
                require(t.videoFormat.getString(MediaFormat.KEY_MIME) in listOf(MediaFormat.MIMETYPE_VIDEO_AVC, MediaFormat.MIMETYPE_VIDEO_HEVC)) {
                    "Unsupported video track"
                }
            }
            require(clip.startMs >= 0 && clip.endMs in clip.startMs + 1..(t.durationUs + 999) / 1000) { "Invalid trim range" }
            Input(clip.startMs, clip.endMs, clip.file.length(), t) { use -> extract(clip.file, use) }
        }
        return remux(inputs, directory, if (clips.singleOrNull()?.trackIndex != null) "TRACK" else "EDIT",
            mute, speed, rotate, progress)
    }

    /** Save only the selected source track interval. Never mark this as a complete original download. */
    internal suspend fun cutRemote(
        source: CameraVideoSource, range: LongRange, directory: File, proxy: Boolean, progress: (Int) -> Unit = {},
    ): File {
        currentCoroutineContext().ensureActive()
        val size = source.size
        require(size > 0 && source.supportsRange) { "Camera does not support saving clips" }
        val input = MediaExtractor()
        try {
            input.setDataSource(source)
            val t = tracks(input)
            val durationMs = (t.durationUs + 999) / 1000
            val end = minOf(range.last, durationMs)
            require(range.first >= 0 && end - range.first >= 500) { "Invalid trim range" }
            val clip = Input(range.first, end, size, t, healthy = { !source.failed }) { use -> use(input) }
            return remux(listOf(clip), directory, if (proxy) "CLIP_LRV" else "CLIP", false, 1f, 0, progress)
        } finally { input.release() }
    }

    private suspend fun remux(
        clips: List<Input>, directory: File, prefix: String, mute: Boolean, speed: Float, rotate: Int,
        progress: (Int) -> Unit,
    ): File {
        val context = currentCoroutineContext()
        val first = clips.first().metadata
        val audio = !mute && speed == 1f
        for (clip in clips.drop(1)) {
            val t = clip.metadata
            check(t.rotation == first.rotation && compatible(t.videoFormat, first.videoFormat)) { "Clips must use matching video settings" }
            check(!audio || compatible(t.audioFormat, first.audioFormat)) { "Audio formats differ. Try muting the edit." }
        }
        val expected = clips.indices.sumOf { index ->
            val c = clips[index]
            ((c.endMs - c.startMs) * 1000.0 / c.metadata.durationUs * c.bytes).toLong()
        }
        val totalMs = clips.sumOf { it.endMs - it.startMs }
        return MediaFiles.create(directory, "${prefix}_${System.currentTimeMillis()}.mp4") { part ->
            MediaFiles.ensureSpace(directory, expected)
            val muxer = MediaMuxer(part.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val buffer = ByteBuffer.allocateDirect(MAX_SAMPLE)
            val sample = MediaCodec.BufferInfo()
            var baseUs = 0L
            var completedMs = 0L
            var lastPercent = -1
            try {
                val dstVideo = muxer.addTrack(first.videoFormat)
                val dstAudio = if (audio) first.audioFormat?.let { muxer.addTrack(it) } else null
                muxer.setOrientationHint((first.rotation + rotate + 360) % 360)
                muxer.start()
                for (clip in clips) {
                    context.ensureActive()
                    val t = clip.metadata
                    val endUs = minOf(clip.endMs * 1000L, t.durationUs)
                    clip.open { input ->
                        input.selectTrack(t.video)
                        input.seekTo(clip.startMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        val startUs = input.sampleTime
                        check(startUs in 0 until endUs && input.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                            "No usable keyframe"
                        }
                        if (dstAudio != null) {
                            input.selectTrack(requireNotNull(t.audio))
                            // A newly selected track can start at zero. Seek both to the actual keyframe
                            // so a cut near the end of a long recording doesn't read all preceding audio.
                            if (startUs > 0) input.seekTo(clip.startMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        }
                        var videoCount = 0
                        var lastVideoUs = -1L
                        var openTracks = if (dstAudio == null) 1 else 2
                        while (true) {
                            context.ensureActive()
                            val track = input.sampleTrackIndex
                            if (track < 0) break
                            val timestamp = input.sampleTime
                            val video = track == t.video
                            if (timestamp >= endUs) {
                                // An out-of-range reference frame can arrive before in-range audio.
                                // Stop this track, including dependent B frames, and drain the other.
                                if (--openTracks == 0) break
                                input.unselectTrack(track)
                                continue
                            }
                            if (timestamp >= startUs && (video || dstAudio != null)) {
                                if (video && videoCount == 0) check(timestamp == startUs &&
                                    input.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) { "No usable keyframe" }
                                if (Build.VERSION.SDK_INT >= 28) check(input.sampleSize <= MAX_SAMPLE) { "Video sample too large" }
                                buffer.clear()
                                val bytes = input.readSampleData(buffer, 0)
                                check(bytes in 1..MAX_SAMPLE) { "Incomplete video sample" }
                                val flags = if (input.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                                    MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                                val pts = baseUs + ((timestamp - startUs) / speed.toDouble()).toLong()
                                sample.set(0, bytes, pts, flags)
                                muxer.writeSampleData(if (video) dstVideo else requireNotNull(dstAudio), buffer, sample)
                                if (video) { videoCount++; lastVideoUs = maxOf(lastVideoUs, timestamp) }
                                val percent = ((completedMs + (timestamp / 1000 - clip.startMs).coerceAtLeast(0)) *
                                    100 / totalMs).toInt().coerceIn(0, 99)
                                if (percent > lastPercent) {
                                    MediaFiles.ensureSpace(directory, 0)
                                    progress(percent)
                                    lastPercent = percent
                                }
                            }
                            if (!input.advance()) break
                        }
                        check(videoCount > 0) { "No video track" }
                        // On some watch builds the extractor reports a read error as EOF.
                        check(clip.healthy?.invoke() != false &&
                            (openTracks == 0 || lastVideoUs >= endUs - 500_000L)) { "Incomplete video sample" }
                        baseUs += ((endUs - startUs) / speed.toDouble()).toLong()
                    }
                    completedMs += clip.endMs - clip.startMs
                }
                muxer.stop()
            } finally {
                muxer.release()
            }
            val output = info(part)
            check(output.durationMs > 0 && output.hasAudio == (audio && first.audioFormat != null)) { "Invalid video duration" }
            progress(100)
        }
    }
}
