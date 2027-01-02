package com.insta360wear.app.core.media

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import android.view.Surface
import com.insta360wear.app.core.preview.Reframe
import com.insta360wear.app.core.preview.RenderTarget
import com.insta360wear.app.core.preview.Viewport
import com.insta360wear.app.core.preview.ColorGrade
import com.insta360wear.app.core.preview.FlatCrop
import com.insta360wear.app.core.preview.Watermark
import com.insta360wear.app.core.tools.StatsOverlay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.CoroutineContext

/** Decode the selected interval to an external texture, then render directly into an AVC encoder. */
internal object VideoReframer {
    private const val TIMEOUT_MS = 8000L
    private const val EOS = MediaCodec.BUFFER_FLAG_END_OF_STREAM

    /** Crops and overlays use display coordinates. Otherwise preserve the track orientation hint. */
    internal fun outputSize(info: VideoInfo, frame: Reframe, crop: FlatCrop = FlatCrop(), rotate: Int = 0,
        overlays: Boolean = false, quality: VideoQuality = VideoQuality.STANDARD): Pair<Int, Int> {
        if (frame.active) return quality.size(frame.size.width, frame.size.height, projected = true)
        require(info.canTranscode) { "Choose a video up to 1920×1088 or 1088×1920" }
        val (width, height) = if (crop.active || overlays) {
            val (w, h) = info.orientedSize(rotate)
            crop.size(w, h)
        } else info.width to info.height
        return quality.size(width, height, projected = false)
    }

    suspend fun export(
        clip: VideoClip, frame: Reframe, directory: File, mute: Boolean, speed: Float,
        rotate: Int = 0, overlay: StatsOverlay? = null, grade: ColorGrade = ColorGrade.NONE,
        watermark: Watermark? = null, music: MusicInput? = null, crop: FlatCrop = FlatCrop(),
        encoding: VideoEncoding = VideoEncoding.DEFAULT,
        progress: (Int) -> Unit = {},
    ): File {
        require(speed in listOf(.5f, 1f, 2f, 4f) && rotate in listOf(0, 90, 180, 270))
        val info = VideoEditor.info(clip.file, clip.trackIndex)
        require(clip.startMs >= 0 && clip.endMs in (clip.startMs + 1)..info.durationMs)
        require(frame.layout.supports(info.width.toFloat() / info.height) && info.canTranscode) {
            if (frame.active) "Choose a square or 2:1 video up to 1920×1088" else "Choose a video up to 1920×1088 or 1088×1920"
        }
        val overlays = watermark != null || overlay != null
        val (width, height) = outputSize(info, frame, crop, rotate, overlays, encoding.quality)
        require(!frame.active || info.rotation == 0) { "Choose an unrotated panorama" }
        val composed = !frame.active && (crop.active || overlays)
        val turn = (info.rotation + rotate + 360) % 360
        val flat = if (composed) {
            val (w, h) = info.orientedSize(rotate)
            Viewport(ratio = width.toFloat() / height, turn = turn, crop = crop.rect(w.toFloat() / h))
        } else Viewport(ratio = width.toFloat() / height)
        val angle = if (frame.active || composed) 0 else turn
        if (overlay != null) {
            require(overlay.trimStartMs == clip.startMs &&
                overlay.timeline.intersects(overlay.offsetMs, clip.endMs - clip.startMs)) { "No GPS data in this range" }
        }
        val originalAudio = info.hasAudio && !mute && speed == 1f
        val withAudio = originalAudio || music != null
        return MediaFiles.create(directory, "FRAME_${System.currentTimeMillis()}.mp4") { part ->
            val context = currentCoroutineContext()
            val duration = clip.endMs - clip.startMs
            val reservedRate = encoding.quality.bitrate + if (music == null) 256_000 else 448_000
            MediaFiles.ensureSpace(directory, (duration / speed.toDouble() * reservedRate / 8000).toLong())
            val mixFile = music?.let { File.createTempFile(".music-", ".m4a", directory) }
            try {
                if (music != null) {
                    AudioMixer.render(requireNotNull(mixFile), clip, music, speed, originalAudio) { progress(it / 5) }
                }
                val report: (Int) -> Unit = if (mixFile == null) progress else { p -> progress(20 + p * 4 / 5) }
                Pipeline(clip, frame, speed, context, report, width, height, overlay, grade, watermark,
                    music = mixFile, flat = flat, encoding = encoding)
                    .use { it.run(part, withAudio, angle) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: MediaCodec.CodecException) {
                throw IllegalStateException("Cannot encode this video", failure)
            } finally { mixFile?.delete() }
            context.ensureActive()
            val result = VideoEditor.info(part)
            check(result.width == width && result.height == height && result.rotation == angle &&
                result.durationMs > 0 && result.hasAudio == withAudio) { "Cannot encode this video" }
            progress(100)
        }
    }

    /** Build a watch-sized side-by-side proxy. Each input retains its own sampler and source clock. */
    suspend fun pair(
        first: VideoClip, second: VideoClip, directory: File, swap: Boolean = false, progress: (Int) -> Unit = {},
    ): File {
        fun lens(clip: VideoClip) = VideoEditor.streams(clip.file).single { it.index == clip.trackIndex }
        val a = lens(first)
        val b = lens(second)
        require(first.file.canonicalFile != second.file.canonicalFile || a.index != b.index) { "Choose two different lenses" }
        require(a.compatible(b)) { "Lens tracks do not match" }
        val end = minOf(a.info.durationMs, b.info.durationMs)
        require(first.startMs == 0L && second.startMs == 0L && first.endMs == a.info.durationMs && second.endMs == b.info.durationMs)
        val side = minOf(640, a.info.width)
        val useOtherAudio = !a.aac && b.aac
        val primary = (if (useOtherAudio) second else first).copy(endMs = end)
        val secondary = (if (useOtherAudio) first else second).copy(endMs = end)
        val audio = a.aac || b.aac
        return MediaFiles.create(directory, "DUAL_${System.currentTimeMillis()}.mp4") { part ->
            val context = currentCoroutineContext()
            MediaFiles.ensureSpace(directory, (end / 8000.0 * (VideoQuality.STANDARD.bitrate + 256_000)).toLong())
            try {
                Pipeline(primary, Reframe(), 1f, context, progress, side * 2, side, null, ColorGrade.NONE,
                    null, secondary, swap xor useOtherAudio).use { it.run(part, audio, 0) }
            } catch (e: MediaCodec.CodecException) {
                throw IllegalStateException("Dual decoding unavailable", e)
            }
            context.ensureActive()
            val result = VideoEditor.info(part)
            check(result.width == 2 * side && result.height == side && result.hasAudio == audio &&
                kotlin.math.abs(result.durationMs - end) <= 150) { "Lens tracks do not match" }
            progress(100)
        }
    }

    /** All codec calls, GL work and cleanup run on the same thread. No suspensions while EGL is bound. */
    private class Pipeline(
        private val clip: VideoClip, private val frame: Reframe, private val speed: Float,
        private val job: CoroutineContext, private val progress: (Int) -> Unit,
        private val width: Int, private val height: Int, private val overlay: StatsOverlay?,
        private val grade: ColorGrade, private val watermark: Watermark?,
        private val other: VideoClip? = null, private val swap: Boolean = false, private val music: File? = null,
        private val flat: Viewport = Viewport(),
        private val encoding: VideoEncoding = VideoEncoding.DEFAULT,
    ) : Closeable {
        private val startUs = clip.startMs * 1000L
        private val endUs = clip.endMs * 1000L
        private val audioStartUs = if (music == null) startUs else 0L
        private val audioEndUs = if (music == null) endUs else ((endUs - startUs) / speed.toDouble()).toLong()
        private var audio: MediaExtractor? = null
        private var audioFormat: MediaFormat? = null
        private var audioBuffer: ByteBuffer? = null
        private lateinit var encoder: MediaCodec
        private lateinit var muxer: MediaMuxer
        private lateinit var outputSurface: Surface
        private lateinit var target: RenderTarget
        private val encoded = MediaCodec.BufferInfo()
        private val audioSample = MediaCodec.BufferInfo()
        private var videoTrack = -1
        private var audioTrack = -1
        private var writes = 0
        private var lastProgress = -1
        private var lastPts = -1L
        private var nextFrame = 0L
        private var lastActivity = 0L
        private var decodedEnd = false

        private fun setupExtractor(extractor: MediaExtractor, prefix: String): MediaFormat {
            extractor.setDataSource((music ?: clip.file).absolutePath)
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(prefix) == true
            }
            extractor.selectTrack(track)
            extractor.seekTo(audioStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            return extractor.getTrackFormat(track)
        }

        fun run(part: File, withAudio: Boolean, angle: Int) {
            if (withAudio) {
                val machine = MediaExtractor()
                audio = machine
                audioFormat = setupExtractor(machine, "audio/")
                audioBuffer = ByteBuffer.allocateDirect(256 * 1024)
            }
            muxer = MediaMuxer(part.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer.setOrientationHint(angle)
            val output = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
            output.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            output.setInteger(MediaFormat.KEY_BIT_RATE, encoding.quality.bitrate)
            output.setInteger(MediaFormat.KEY_FRAME_RATE, encoding.fps)
            output.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder.configure(output, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            outputSurface = encoder.createInputSurface()
            encoder.start()
            target = RenderTarget(width, height, outputSurface, dashboard = overlay?.style, grade = grade, watermark = watermark)
            fun timestamp(time: Long) = ((time - startUs) / speed.toDouble()).toLong()
            if (other != null) renderPair(other) else VideoFrames(clip, job).use { frames ->
                frames.decode(target, beforePoll = { drain() }, accept = { time ->
                    val pts = timestamp(time)
                    pts > lastPts && pts + 1000 >= nextFrame
                }) { time ->
                    val pts = timestamp(time)
                    target.submit(if (frame.active) frame.at(time / 1000) else flat, pts, overlay?.at(time / 1000))
                    lastPts = pts
                    nextFrame = ((pts + 1000) * encoding.fps / 1_000_000 + 1) * 1_000_000 / encoding.fps
                    true
                }
            }
            decodedEnd = true
            encoder.signalEndOfInputStream()
            lastActivity = SystemClock.elapsedRealtime()
            while (!drain()) {
                job.ensureActive()
                check(SystemClock.elapsedRealtime() - lastActivity < TIMEOUT_MS) { "Video processing timed out" }
            }
            check(writes > 0) { "No usable video frames" }
            copyAudio(audioEndUs - audioStartUs)
            muxer.stop()
        }

        private fun renderPair(other: VideoClip) {
            VideoFrames(clip, job).use { a ->
                VideoFrames(other, job).use { b ->
                    a.start(target.renderer)
                    b.start(target.secondLens)
                    val poll = { drain(); Unit }
                    val accept: (Long) -> Boolean = { it > lastPts && it + 1000 >= nextFrame }
                    while (true) {
                        val left = a.next(poll, accept) ?: break
                        val right = b.next(poll) { it >= left - 12000 } ?: error("Lens tracks do not match")
                        // A missing or offset frame is more distracting than a failed export.
                        check(kotlin.math.abs(left - right) <= 12000) { "Lens tracks do not match" }
                        target.submitPair(left, swap)
                        lastPts = left
                        nextFrame = ((left + 1000) * encoding.fps / 1_000_000 + 1) * 1_000_000 / encoding.fps
                    }
                }
            }
            check(lastPts >= endUs - 150000) { "Lens tracks do not match" }
        }

        private fun drain(): Boolean {
            while (true) {
                val index = encoder.dequeueOutputBuffer(encoded, if (decodedEnd) 8000L else 0L)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(videoTrack == -1)
                        videoTrack = muxer.addTrack(encoder.outputFormat)
                        audioFormat?.let { audioTrack = muxer.addTrack(it) }
                        muxer.start()
                    }
                    index < 0 -> return false
                    else -> {
                        lastActivity = SystemClock.elapsedRealtime()
                        if (encoded.size > 0 && encoded.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            val bytes = requireNotNull(encoder.getOutputBuffer(index))
                            muxer.writeSampleData(videoTrack, bytes, encoded)
                            writes++
                            copyAudio(encoded.presentationTimeUs)
                            val fraction = (encoded.presentationTimeUs * speed.toDouble() * 100 / (endUs - startUs))
                                .toInt().coerceIn(0, 99)
                            if (fraction > lastProgress) {
                                MediaFiles.ensureSpace(requireNotNull(clip.file.parentFile), 0)
                                progress(fraction)
                                lastProgress = fraction
                            }
                        }
                        encoder.releaseOutputBuffer(index, false)
                        if (encoded.flags and EOS != 0) return true
                    }
                }
            }
        }

        private fun copyAudio(untilUs: Long) {
            val source = audio ?: return
            val buffer = requireNotNull(audioBuffer)
            while (source.sampleTime in 0 until audioEndUs && source.sampleTime - audioStartUs <= untilUs) {
                job.ensureActive()
                if (source.sampleTime >= audioStartUs) {
                    buffer.clear()
                    val length = source.readSampleData(buffer, 0)
                    check(length in 1..buffer.capacity()) { "Incomplete audio sample" }
                    audioSample.set(0, length, source.sampleTime - audioStartUs, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    muxer.writeSampleData(audioTrack, buffer, audioSample)
                }
                if (!source.advance()) break
            }
        }

        override fun close() {
            if (::target.isInitialized) target.close()
            if (::outputSurface.isInitialized) outputSurface.release()
            if (::encoder.isInitialized) runCatching { encoder.release() }
            if (::muxer.isInitialized) runCatching { muxer.release() }
            audio?.release()
        }
    }
}
