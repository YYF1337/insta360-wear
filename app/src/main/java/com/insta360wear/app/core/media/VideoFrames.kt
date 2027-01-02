package com.insta360wear.app.core.media

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import com.insta360wear.app.core.preview.RenderTarget
import com.insta360wear.app.core.preview.ProjectionRenderer
import kotlinx.coroutines.ensureActive
import java.io.Closeable
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/** Decode in presentation order. Both tracking and export use the same texture transform and source clock.
 * All callbacks run synchronously on the thread that owns the EGL context. */
internal class VideoFrames(private val clip: VideoClip, private val job: CoroutineContext) : Closeable {
    private val input = MediaExtractor()
    private lateinit var texture: SurfaceTexture
    private lateinit var surface: Surface
    private lateinit var decoder: MediaCodec
    private val ready = Semaphore(0)
    private val startUs = clip.startMs * 1000L
    private val endUs = clip.endMs * 1000L
    private var lastActivity = 0L
    private var inputEnded = false
    private var outputEnded = false
    private val info = MediaCodec.BufferInfo()
    private lateinit var renderer: ProjectionRenderer

    fun decode(
        target: RenderTarget,
        beforePoll: () -> Unit = {},
        accept: (Long) -> Boolean,
        onFrame: (Long) -> Boolean,
    ) {
        start(target.renderer)
        while (true) {
            val time = next(beforePoll, accept) ?: return
            if (!onFrame(time)) return
        }
    }

    fun start(output: ProjectionRenderer) {
        renderer = output
        input.setDataSource(clip.file.absolutePath)
        val track = clip.trackIndex ?: (0 until input.trackCount).first {
            input.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
        }
        input.selectTrack(track)
        input.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val video = input.getTrackFormat(track)
        // The output track or the crop renderer applies the rotation once.
        if (video.containsKey(MediaFormat.KEY_ROTATION)) video.setInteger(MediaFormat.KEY_ROTATION, 0)
        texture = SurfaceTexture(renderer.texture)
        texture.setOnFrameAvailableListener({ ready.release() }, Handler(Looper.getMainLooper()))
        surface = Surface(texture)
        decoder = MediaCodec.createDecoderByType(requireNotNull(video.getString(MediaFormat.KEY_MIME)))
        decoder.configure(video, surface, null, 0)
        decoder.start()
        lastActivity = SystemClock.elapsedRealtime()
    }

    /** Advance just this lens. A second decoder can now be stepped without a queue of bitmaps. */
    fun next(beforePoll: () -> Unit, accept: (Long) -> Boolean): Long? {
        while (!outputEnded) {
            checkActive()
            beforePoll()
            if (!inputEnded) feed()
            val index = decoder.dequeueOutputBuffer(info, 4000)
            if (index < 0) continue
            lastActivity = SystemClock.elapsedRealtime()
            val time = info.presentationTimeUs
            val render = info.size > 0 && time in startUs until endUs && accept(time)
            outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || (info.size > 0 && time >= endUs)
            decoder.releaseOutputBuffer(index, render)
            if (render) {
                while (!ready.tryAcquire(100, TimeUnit.MILLISECONDS)) checkActive()
                texture.updateTexImage()
                texture.getTransformMatrix(renderer.transform)
                return time
            }
        }
        return null
    }

    private fun checkActive() {
        job.ensureActive()
        check(SystemClock.elapsedRealtime() - lastActivity < 8000) { "Video processing timed out" }
    }

    private fun feed() {
        val index = decoder.dequeueInputBuffer(1500)
        if (index < 0) return
        val time = input.sampleTime
        // A P-frame can have a later timestamp than B-frames following it in the input.
        // Stop at the first decoded output beyond the cut, not at the first such input packet.
        if (time < 0) {
            inputEnded = true
            decoder.queueInputBuffer(index, 0, 0, endUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        } else {
            val buffer = requireNotNull(decoder.getInputBuffer(index))
            buffer.clear()
            val length = input.readSampleData(buffer, 0)
            check(length in 1..buffer.capacity()) { "Incomplete video sample" }
            decoder.queueInputBuffer(index, 0, length, time, 0)
            input.advance()
        }
        lastActivity = SystemClock.elapsedRealtime()
    }

    override fun close() {
        if (::decoder.isInitialized) runCatching { decoder.release() }
        if (::surface.isInitialized) surface.release()
        if (::texture.isInitialized) texture.release()
        input.release()
    }
}
