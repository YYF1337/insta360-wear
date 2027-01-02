package com.insta360wear.app.core.media

import com.insta360wear.app.core.preview.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteBuffer

/** Short, cancellable passes keep the watch responsive. No frames or intermediate files are saved. */
internal object VideoTracker {
    const val MAX_MS = 15_000L
    private const val STEP_US = 125_000L

    suspend fun track(clip: VideoClip, frame: Reframe, progress: (Int) -> Unit = {}): MotionPath {
        val context = currentCoroutineContext()
        context.ensureActive()
        val meta = VideoEditor.info(clip.file)
        val duration = clip.endMs - clip.startMs
        require(duration in 500..MAX_MS && clip.startMs >= 0 && clip.endMs <= meta.durationMs)
        require(meta.rotation == 0 && meta.canTranscode && frame.layout.supports(meta.width.toFloat() / meta.height))
        val tracker = MotionTracker(frame)
        val size = MotionTracker.SIZE
        val pixels = ByteBuffer.allocateDirect(size * size * 4)
        val bytes = ByteArray(pixels.capacity())
        val luma = IntArray(size * size)
        val samples = mutableListOf<ViewKey>()
        var next = clip.startMs * 1000
        var lost = false
        RenderTarget(size, size, external = true).use { target ->
            VideoFrames(clip, context).use { frames ->
                frames.decode(target, accept = { it >= next }) { timeUs ->
                    target.read(tracker.searchView, pixels)
                    pixels.get(bytes)
                    for (i in luma.indices) {
                        val p = i * 4
                        val r = bytes[p].toInt() and 255
                        val g = bytes[p + 1].toInt() and 255
                        val b = bytes[p + 2].toInt() and 255
                        luma[i] = (77 * r + 150 * g + 29 * b) ushr 8
                    }
                    val view = tracker.observe(luma)
                    if (view == null) lost = true
                    else {
                        val time = if (samples.isEmpty()) clip.startMs else timeUs / 1000L
                        samples.add(ViewKey(time, view))
                        do { next += STEP_US } while (next <= timeUs)
                        progress(((time - clip.startMs) * 100 / duration).toInt())
                    }
                    !lost
                }
            }
        }
        context.ensureActive()
        if (!lost && samples.size >= 3) {
            // Hold the last measured view for at most one sampling interval.
            val last = samples.last()
            if (clip.endMs - last.timeMs <= 200) samples[samples.lastIndex] = last.copy(timeMs = clip.endMs)
            else lost = true
        }
        return MotionPath.tracked(samples, lost).also { progress(100) }
    }
}
