package com.insta360wear.app.core.preview

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.SystemClock
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Socket callbacks only enqueue. A single worker owns the codec for its entire lifetime. */
class PreviewDecoder(private val surface: Surface) {
    private val queue = ArrayBlockingQueue<ByteArray>(16)
    private val queuedBytes = AtomicInteger()
    @Volatile private var running = false
    @Volatile private var reset = false
    @Volatile private var lastFrame = 0L
    @Volatile private var blocked = false
    var onLargeStream: (() -> Unit)? = null
    var onFrame: ((Int, Int) -> Unit)? = null
    var onError: (() -> Unit)? = null

    private val info = MediaCodec.BufferInfo()
    private var codec: MediaCodec? = null
    private var hevc = false
    private var vps: ByteArray? = null
    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    private var size: Pair<Int, Int>? = null
    private var codecFormat: Triple<Boolean, Int, Int>? = null
    private val pending = ArrayList<ByteArray>(8)
    private var length = 0
    private var hasSlice = false
    private var key = false
    private var waitingKey = true
    private var errors = 0
    private var timeUs = 0L

    fun start() {
        if (running) return
        running = true
        Thread(::loop, "insta-preview").apply { isDaemon = true; start() }
    }

    fun hasFrame() = lastFrame > 0L
    fun stalled() = SystemClock.elapsedRealtime() - lastFrame > 5000L

    fun feed(packet: ByteArray) {
        if (!running || blocked || packet.size !in 13..MAX_UNIT + 12 || packet[3].toInt() != 0x20) return
        if (queuedBytes.get() + packet.size > MAX_QUEUE || queue.remainingCapacity() == 0) resetStream()
        queuedBytes.addAndGet(packet.size)
        if (!queue.offer(packet)) queuedBytes.addAndGet(-packet.size)
    }

    fun resetStream() {
        while (true) {
            val removed = queue.poll() ?: break
            queuedBytes.addAndGet(-removed.size)
        }
        lastFrame = 0
        reset = true
        blocked = false
    }

    fun stop() {
        running = false
        resetStream()
        // No join on the UI thread. The worker wakes after at most one short poll.
    }

    private fun loop() {
        try {
            while (running) {
                val data = queue.poll(16, TimeUnit.MILLISECONDS)
                if (data != null) queuedBytes.addAndGet(-data.size)
                if (!running) break
                if (reset) {
                    reset = false
                    clearFrame()
                    waitingKey = true
                    errors = 0
                    size = null
                    sps = null
                    pps = null
                    vps = null
                    hevc = false
                }
                if (blocked || !surface.isValid) continue
                try {
                    if (data != null) {
                        for (nal in VideoBitstream.split(data, 12)) {
                            if (blocked || reset || !running) break
                            process(nal)
                        }
                    }
                    codec?.let { drain(it) }
                } catch (_: Exception) {
                    clearFrame()
                    releaseCodec()
                    if (!running || reset || !surface.isValid) continue
                    if (++errors >= 3) {
                        blocked = true
                        onError?.invoke()
                    }
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            releaseCodec()
        }
    }

    private fun process(nal: ByteArray) {
        val first = nal[0].toInt() and 255
        val avc = first and 31
        val h265 = first ushr 1 and 63
        val hevcSet = VideoBitstream.hevcParameter(nal)
        val avcSet = avc == 7 || (avc == 8 && !hevc)
        if (hevcSet || avcSet) {
            if (hasSlice) emit()
            if (hevc != hevcSet) {
                hevc = hevcSet
                vps = null
                sps = null
                pps = null
                size = null
                waitingKey = true
                clearFrame()
            }
            when {
                hevc && h265 == 32 -> vps = nal
                (hevc && h265 == 33) || (!hevc && avc == 7) -> {
                    val dimensions = VideoBitstream.dimensions(nal, hevc) ?: return
                    if (dimensions.first > 1920 || dimensions.second > 1088) {
                        blocked = true
                        clearFrame()
                        onLargeStream?.invoke()
                        return
                    }
                    if (dimensions != size) waitingKey = true
                    size = dimensions
                    sps = nal
                }
                else -> pps = nal
            }
            add(nal)
            return
        }
        val slice = if (hevc) h265 < 32 else avc == 1 || avc == 5
        val delimiter = if (hevc) h265 == 35 else avc == 9
        if (slice) {
            val start = VideoBitstream.firstSlice(nal, hevc)
            if (start && hasSlice) emit()
            if (!start && !hasSlice) return
            key = key || if (hevc) h265 in 16..21 else avc == 5
            hasSlice = true
            add(nal)
        } else if (delimiter && hasSlice) emit()
    }

    private fun add(nal: ByteArray) {
        length += 4 + nal.size
        if (length > MAX_UNIT || pending.size >= 128) {
            clearFrame()
            waitingKey = true
        } else pending += nal
    }

    private fun clearFrame() {
        pending.clear()
        length = 0
        key = false
        hasSlice = false
    }

    private fun emit() {
        try {
            if (!running || reset || !surface.isValid || !hasSlice || (waitingKey && !key)) return
            val (w, h) = size ?: return
            val s = sps ?: return
            val p = pps ?: return
            if (hevc && vps == null) return
            if (codecFormat != Triple(hevc, w, h)) {
                releaseCodec()
                if (!key) return
                val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
                val format = MediaFormat.createVideoFormat(mime, w, h)
                format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_UNIT)
                if (hevc) {
                    format.setByteBuffer("csd-0", ByteBuffer.wrap(VideoBitstream.annexB(requireNotNull(vps), s, p)))
                } else {
                    format.setByteBuffer("csd-0", ByteBuffer.wrap(VideoBitstream.annexB(s)))
                    format.setByteBuffer("csd-1", ByteBuffer.wrap(VideoBitstream.annexB(p)))
                }
                val c = MediaCodec.createDecoderByType(mime)
                codec = c
                c.configure(format, surface, null, 0)
                c.start()
                codecFormat = Triple(hevc, w, h)
            }
            val c = codec ?: return
            drain(c)
            val index = c.dequeueInputBuffer(15000)
            if (index < 0) {
                waitingKey = true
                return
            }
            val buffer = checkNotNull(c.getInputBuffer(index))
            buffer.clear()
            check(length <= buffer.remaining()) // Never feed a truncated picture.
            for (nal in pending) {
                buffer.put(START)
                buffer.put(nal)
            }
            c.queueInputBuffer(index, 0, length, timeUs, 0)
            timeUs += 33333
            waitingKey = false
        } finally {
            clearFrame()
        }
    }

    private fun drain(c: MediaCodec) {
        repeat(12) {
            val index = c.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) return@repeat
            if (index < 0) return
            val render = running && !reset && !waitingKey && !blocked && size != null
            c.releaseOutputBuffer(index, render)
            if (render) {
                val first = lastFrame == 0L
                lastFrame = SystemClock.elapsedRealtime()
                errors = 0
                if (first) size?.let { onFrame?.invoke(it.first, it.second) }
            }
        }
    }

    private fun releaseCodec() {
        val c = codec ?: return
        codec = null
        codecFormat = null
        waitingKey = true
        lastFrame = 0L
        runCatching { c.stop() }
        runCatching { c.release() }
    }

    private companion object {
        const val MAX_UNIT = 2 * 1024 * 1024
        const val MAX_QUEUE = 4 * 1024 * 1024
        val START = byteArrayOf(0, 0, 0, 1)
    }
}
