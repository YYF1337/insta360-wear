package com.insta360wear.app.core.preview

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Decodes the camera preview stream (Annex B H.264/H.265 inside 01 00 00
 * packets) directly onto a Surface with MediaCodec.
 *
 * The camera streams 360° preview as dual-fisheye split into many slice NAL
 * units, each slice arriving in its own packet. Slices are re-assembled into
 * complete access units (one picture per MediaCodec input buffer) using the
 * slice header picture-boundary flag.
 */
class PreviewDecoder(private val surface: Surface) {
    private val tag = "InstaWearPreview"
    private val queue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var running = false
    private var thread: Thread? = null

    private var codec: MediaCodec? = null
    private var mime: String? = null
    private var vps: ByteArray? = null
    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    private var frameIndex = 0L
    private val pending = ArrayList<ByteArray>()
    private var pendingHasVcl = false
    private var feedLogged = 0
    private var procChunks = 0
    private var emittedFrames = 0
    private var slideMode = false
    private var formatChanged = false
    private var configuredW = 0
    private var configuredH = 0
    private val seenSubtypes = HashSet<Int>()
    private var errorCount = 0
    private var inFrames = 0L
    private var outFrames = 0L
    private var neg1 = 0L
    private var neg2 = 0L
    private var neg3 = 0L
    private var otherNeg = 0L
    private var inTimeout = 0L

    /**
     * Invoked once when the incoming stream exceeds the watch's 1080p hardware
     * decoder limit (e.g. the 2656x1328 360° normal preview). The owner is expected
     * to switch the camera into live-view mode and restart the stream; until a
     * small stream arrives the decoder drops all frames and never creates a codec.
     */
    @Volatile var onLargeStream: (() -> Unit)? = null
    @Volatile private var sawSps = false
    private var awaitingLiveView = false
    private var liveViewNotified = false

    fun hasSeenSps(): Boolean = sawSps

    /** Lets the decoder request live-view again if the restarted stream is still too large. */
    fun allowLiveViewRequestAgain() {
        liveViewNotified = false
    }

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "insta-preview-decoder").also { it.isDaemon = true; it.start() }
    }

    fun feed(packet: ByteArray) {
        if (packet.size > 12) {
            val st = packet[3].toInt() and 0xFF
            if (seenSubtypes.add(st)) Log.d(tag, "new subtype=0x${String.format("%02x", st)} size=${packet.size} head=${packet.copyOfRange(12, minOf(packet.size, 28)).joinToString("") { String.format("%02x", it) }}")
        }
        // packet[3] is the stream sub-type: 0x20 = video, 0x30 = gyro, 0x40 = sensor.
        if (packet.size > 12 && (packet[3].toInt() and 0xFF) == 0x20) {
            val data = packet.copyOfRange(12, packet.size)
            if (feedLogged < 3) {
                feedLogged++
                Log.d(tag, "chunk size=${data.size}")
            }
            queue.offer(data)
        }
    }

    fun stop() {
        running = false
        queue.clear()
        queue.offer(ByteArray(0))
        runCatching { thread?.join(600) }
        releaseCodec()
    }

    private fun loop() {
        while (running) {
            val chunk = try {
                // Poll so decoded frames can be drained while no new data arrives.
                queue.poll(20, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                break
            }
            if (chunk == null) {
                codec?.let { c -> runCatching { drainOnce(c, 0) } }
                continue
            }
            if (chunk.isEmpty()) continue
            if (queue.size > (if (slideMode) 120 else 150)) {
                // Drop stale backlog, and any partially assembled picture with it,
                // so an incomplete frame is never queued to the decoder.
                queue.clear()
                pending.clear()
                pendingHasVcl = false
            }
            try {
                processChunk(chunk)
            } catch (t: Throwable) {
                errorCount++
                if (errorCount <= 3) Log.w(tag, "decode error", t)
                if (t is IllegalStateException) resetCodec()
            }
        }
        releaseCodec()
    }

    private fun processChunk(chunk: ByteArray) {
        val dbgChunk = procChunks++
        var dbgFirst = true
        for (nal in splitNals(chunk)) {
            if (nal.isEmpty()) continue
            val b0 = nal[0].toInt() and 0xFF
            val h265Type = (b0 ushr 1) and 0x3F
            val h264Type = b0 and 0x1F
            val hevcNal = (b0 and 0x80) == 0 && h265Type in 32..34
            if (hevcNal) {
                when (h265Type) {
                    32 -> vps = nal
                    33 -> {
                        sps?.let { if (!it.contentEquals(nal)) formatChanged = true }
                        sps = nal
                    }
                    34 -> {
                        pps?.let { if (!it.contentEquals(nal)) formatChanged = true }
                        pps = nal
                    }
                }
                // Keep parameter sets right before the next IDR slice.
                if (!pendingHasVcl) pending.add(nal)
                continue
            }
            when (h264Type) {
                7 -> {
                    sawSps = true
                    val size = avcSpsSizeOrNull(nal)
                    val tooBig = size != null && size.first.toLong() * size.second > 1920L * 1088L
                    if (tooBig && onLargeStream != null) {
                        // The camera is streaming a >1080p picture (360° normal preview).
                        // Do not configure a software decoder for it; ask the owner to
                        // switch to live-view and wait for a small SPS instead.
                        awaitingLiveView = true
                        pending.clear()
                        pendingHasVcl = false
                        if (!liveViewNotified) {
                            liveViewNotified = true
                            Log.d(tag, "stream ${size!!.first}x${size.second} exceeds 1080p; requesting live-view")
                            onLargeStream?.invoke()
                        }
                        continue
                    }
                    awaitingLiveView = false
                    liveViewNotified = false
                    sps?.let { old ->
                        if (!old.contentEquals(nal)) {
                            val (nw, nh) = avcSpsSize(nal)
                            // Only rebuild the codec when the resolution really changes;
                            // reusing the same Surface with a new codec renders green on
                            // this platform, so an identical SPS must keep the decoder.
                            if (codec != null && (nw != configuredW || nh != configuredH)) formatChanged = true
                        }
                    }
                    sps = nal
                    if (!pendingHasVcl) pending.add(nal)
                    continue
                }
                8 -> {
                    pps = nal
                    if (!pendingHasVcl) pending.add(nal)
                    continue
                }
            }
            // While waiting for the live-view stream, drop everything from the oversized stream.
            if (awaitingLiveView) continue
            val isVcl: Boolean
            val startsPicture: Boolean
            if (mime == "video/hevc" || (vps != null)) {
                isVcl = h265Type < 32
                startsPicture = isVcl && hevcFirstSliceFlag(nal)
            } else {
                isVcl = h264Type == 1 || h264Type == 5
                startsPicture = isVcl && avcFirstMb(nal) == 0
            }
            if (isVcl) {
                if (dbgChunk < 30 && dbgFirst) {
                    dbgFirst = false
                    Log.d(tag, "c#$dbgChunk nal=0x${String.format("%02x", b0)} len=${nal.size} startsPic=$startsPicture pendingVcl=$pendingHasVcl pending=${pending.size}")
                }
                if (startsPicture && pendingHasVcl) emitFrame()
                pending.add(nal)
                pendingHasVcl = true
            } else if (h264Type == 9 || h265Type == 35) {
                // Access unit delimiter: flush the previous picture, keep AUD for the next.
                if (pendingHasVcl) emitFrame()
                pending.add(nal)
            } else {
                // SEI / filler etc.: belongs to the current picture.
                if (pendingHasVcl) pending.add(nal)
            }
        }
    }

    private fun emitFrame() {
        if (awaitingLiveView) { pending.clear(); pendingHasVcl = false; return }
        if (pending.isEmpty()) { pendingHasVcl = false; return }
        val isHevc = vps != null || (sps?.let { hevcOrNull(it) } == true)
        val hasIdr = if (isHevc) {
            pending.any { nal ->
                val t = (nal[0].toInt() ushr 1) and 0x3F
                t in 16..21
            }
        } else {
            pending.any { nal -> (nal[0].toInt() and 0x1F) == 5 }
        }
        if (slideMode && !hasIdr) {
            pending.clear(); pendingHasVcl = false; return
        }
        val frame = joinWithStartCodes(pending)
        val fidx = emittedFrames++
        if (fidx < 12 || slideMode) Log.d(tag, "emit frame#$fidx bytes=${frame.size} idr=$hasIdr t=${System.currentTimeMillis()}")
        pending.clear()
        pendingHasVcl = false
        if (formatChanged) {
            formatChanged = false
            if (codec != null) resetCodec()
        }
        if (codec == null) {
            if (!tryConfigure()) return
        }
        decodeFrame(frame)
    }

    private fun tryConfigure(): Boolean {
        val s = sps
        val p = pps
        if (s == null || p == null) return false
        val isHevc = vps != null || hevcOrNull(s)
        Log.d(tag, "csd ready sps=${s.size} pps=${p.size} hevc=$isHevc")
        val m = if (isHevc) "video/hevc" else "video/avc"
        val (w, h) = if (!isHevc) avcSpsSize(s) else Pair(2656, 1328)
        Log.d(tag, "sps size=${s.size} -> ${w}x$h")
        // The low-end OMX decoder on Wear only supports up to ~1080p. Streams within
        // that limit (the live-view 1920x960 preview) decode every frame in hardware;
        // larger streams (e.g. 2656x1328 360 fallback) would fall back to a software
        // decoder that cannot keep up, so keep the IDR snapshot fallback there.
        slideMode = w.toLong() * h.toLong() > 1920L * 1088L
        if (slideMode) {
            Log.w(tag, "stream ${w}x$h exceeds 1080p; switch to snapshot-refresh mode")
        } else {
            Log.d(tag, "stream ${w}x$h -> full decode mode")
        }
        val format = MediaFormat.createVideoFormat(m, w, h)
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2 * 1024 * 1024)
        if (isHevc) {
            vps?.let { format.setByteBuffer("csd-0", ByteBuffer.wrap(it)) }
            format.setByteBuffer("csd-1", ByteBuffer.wrap(s))
            format.setByteBuffer("csd-2", ByteBuffer.wrap(p))
        } else {
            format.setByteBuffer("csd-0", ByteBuffer.wrap(s))
            format.setByteBuffer("csd-1", ByteBuffer.wrap(p))
        }
        val c = MediaCodec.createDecoderByType(m)
        c.configure(format, surface, null, 0)
        c.start()
        codec = c
        mime = m
        configuredW = w
        configuredH = h
        Log.d(tag, "configured $m codec=${runCatching { c.name }.getOrNull()}")
        return true
    }

    private fun resetCodec() {
        val c = codec ?: return
        codec = null
        runCatching { c.stop() }
        runCatching { c.release() }
    }

    private fun hevcOrNull(spsNal: ByteArray): Boolean {
        val b0 = spsNal[0].toInt() and 0xFF
        return ((b0 ushr 1) and 0x3F) == 33
    }

    private fun decodeFrame(buf: ByteArray) {
        val c = codec ?: return
        val inIdx = c.dequeueInputBuffer(20_000)
        if (inIdx < 0) inTimeout++
        if (inIdx < 0) {
            if (inFrames < 20) Log.d(tag, "inBuf unavailable (inIdx=$inIdx)")
        }
        if (inIdx >= 0) {
            val input = c.getInputBuffer(inIdx)
            if (input != null) {
                input.clear()
                if (buf.size <= input.capacity()) {
                    input.put(buf)
                    val fi = frameIndex++
                    c.queueInputBuffer(inIdx, 0, buf.size, fi * 33_333L, 0)
                    inFrames++
                    if (inFrames % 30L == 0L) Log.d(tag, "inFrames=$inFrames outFrames=$outFrames q=${queue.size} neg1=$neg1 neg2=$neg2 neg3=$neg3 other=$otherNeg inTimeout=$inTimeout")
                } else {
                    // Frame larger than codec input buffer: queue as much as fits.
                    val n = input.capacity()
                    input.put(buf, 0, n)
                    val fi = frameIndex++
                    c.queueInputBuffer(inIdx, 0, n, fi * 33_333L, 0)
                    inFrames++
                    Log.w(tag, "frame truncated ${buf.size} -> $n")
                }
            }
        }
        drainOnce(c, 0)
    }

    private fun drainOnce(c: MediaCodec, timeoutUs: Long) {
        val info = MediaCodec.BufferInfo()
        var guard = 0
        while (guard++ < 16) {
            val outIdx = c.dequeueOutputBuffer(info, timeoutUs)
            if (outIdx >= 0) {
                c.releaseOutputBuffer(outIdx, true)
                outFrames++
                if (outFrames <= 12) Log.d(tag, "output#$outFrames idx=$outIdx size=${info.size} flags=${info.flags} pts=${info.presentationTimeUs}")
                if (outFrames % 30L == 0L) Log.d(tag, "outFrames=$outFrames flag=${info.flags} size=${info.size}")
            } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = c.outputFormat
                Log.d(tag, "output format ${f.getString(MediaFormat.KEY_MIME)} ${f.getInteger(MediaFormat.KEY_WIDTH)}x${f.getInteger(MediaFormat.KEY_HEIGHT)}")
            } else {
                when (outIdx) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> neg1++
                    MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> neg3++
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {}
                    else -> otherNeg++
                }
                break
            }
        }
    }

    private fun releaseCodec() {
        val c = codec ?: return
        codec = null
        runCatching { c.stop() }
        runCatching { c.release() }
    }

    // ------------------------------------------------------------ NAL helpers

    private fun splitNals(data: ByteArray): List<ByteArray> {
        val result = ArrayList<ByteArray>()
        var i = 0
        var start = -1
        while (i + 3 < data.size) {
            val sc3 = data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1
            val sc4 = i + 4 < data.size && data[i].toInt() == 0 && data[i + 1].toInt() == 0 &&
                data[i + 2].toInt() == 0 && data[i + 3].toInt() == 1
            if (sc3 || sc4) {
                val scLen = if (sc4) 4 else 3
                if (start >= 0) {
                    val end = i
                    if (end > start) result.add(data.copyOfRange(start, end))
                }
                i += scLen
                start = i
            } else {
                i++
            }
        }
        if (start >= 0 && start < data.size) result.add(data.copyOfRange(start, data.size))
        return result
    }

    private fun joinWithStartCodes(nals: List<ByteArray>): ByteArray {
        var size = 0
        nals.forEach { size += 4 + it.size }
        val out = ByteArray(size)
        var pos = 0
        for (nal in nals) {
            out[pos] = 0; out[pos + 1] = 0; out[pos + 2] = 0; out[pos + 3] = 1
            pos += 4
            System.arraycopy(nal, 0, out, pos, nal.size)
            pos += nal.size
        }
        return out
    }

    /** Reads first_mb_in_slice (Exp-Golomb) from an H.264 slice NAL. */
    private fun avcFirstMb(nal: ByteArray): Int {
        return try {
            val rbsp = rbsp(nal, 1)
            if (rbsp.isEmpty()) 0 else BitReader(rbsp).ue()
        } catch (_: Throwable) {
            0
        }
    }

    /** Reads first_slice_segment_in_pic_flag from an HEVC slice NAL. */
    private fun hevcFirstSliceFlag(nal: ByteArray): Boolean {
        return try {
            val rbsp = rbsp(nal, 2)
            if (rbsp.isEmpty()) true else BitReader(rbsp).u(1) == 1
        } catch (_: Throwable) {
            true
        }
    }

    /** Strips the NAL header and removes emulation-prevention bytes. */
    private fun rbsp(nal: ByteArray, headerLen: Int): List<Int> {
        val out = ArrayList<Int>()
        var zeros = 0
        var i = headerLen
        while (i < nal.size) {
            val b = nal[i].toInt() and 0xFF
            if (zeros >= 2 && b == 3) {
                zeros = 0
                i++
                continue
            }
            out.add(b)
            zeros = if (b == 0) zeros + 1 else 0
            i++
        }
        return out
    }

    private class BitReader(private val data: List<Int>) {
        private var bitPos = 0
        fun u(n: Int): Int {
            var v = 0
            repeat(n) {
                val byte = data[bitPos ushr 3]
                val bit = (byte ushr (7 - (bitPos and 7))) and 1
                v = (v shl 1) or bit
                bitPos++
            }
            return v
        }
        fun ue(): Int {
            var zeros = 0
            while (u(1) == 0) zeros++
            if (zeros == 0) return 0
            return ((1 shl zeros) - 1) + u(zeros)
        }
        fun se(): Int {
            val k = ue()
            return if (k % 2 == 0) -(k / 2) else (k + 1) / 2
        }
    }

    /** Minimal H.264 SPS parser returning coded width/height (after cropping). */
    private fun avcSpsSize(sps: ByteArray): Pair<Int, Int> {
        return avcSpsSizeOrNull(sps) ?: Pair(2656, 1328)
    }

    /** Same as [avcSpsSize] but returns null when the SPS cannot be parsed. */
    private fun avcSpsSizeOrNull(sps: ByteArray): Pair<Int, Int>? {
        return try {
            val r = BitReader(rbsp(sps, 1))
            val profile = r.u(8); r.u(8); r.u(8); r.ue()
            var chromaFormat = 1
            if (profile == 100 || profile == 110 || profile == 122 || profile == 244 || profile == 44 ||
                profile == 83 || profile == 86 || profile == 118 || profile == 128 || profile == 138 || profile == 139 || profile == 134) {
                chromaFormat = r.ue()
                if (chromaFormat == 3) r.u(1)
                r.ue(); r.ue(); r.u(1)
                if (r.u(1) == 1) {
                    for (k in 0 until if (chromaFormat != 3) 8 else 12) {
                        if (r.u(1) == 1) skipScaling(r, if (k < 6) 16 else 64)
                    }
                }
            }
            r.ue()
            when (r.ue()) {
                0 -> r.ue()
                1 -> { r.u(1); r.se(); r.se(); val n = r.ue(); repeat(n) { r.se() } }
            }
            r.ue(); r.u(1)
            val wMbs = r.ue() + 1
            val hMap = r.ue() + 1
            val frameMbsOnly = r.u(1)
            if (frameMbsOnly == 0) r.u(1)
            r.u(1)
            var cropL = 0; var cropR = 0; var cropT = 0; var cropB = 0
            if (r.u(1) == 1) { cropL = r.ue(); cropR = r.ue(); cropT = r.ue(); cropB = r.ue() }
            val subW = if (chromaFormat == 3) 1 else 2
            val subH = if (chromaFormat == 1) 2 else 1
            val cropUnitY = subH * (2 - frameMbsOnly)
            val width = wMbs * 16 - (cropL + cropR) * subW
            val height = (2 - frameMbsOnly) * hMap * 16 - (cropT + cropB) * cropUnitY
            Pair(width, height)
        } catch (_: Throwable) {
            null
        }
    }

    private fun skipScaling(r: BitReader, size: Int) {
        val last = r.ue(); val next = r.ue()
        if (last != 0 || next != 0) {
            val step = if (last != 0) (last + next + 1) else (next + 1)
            var j = 0
            while (j < size) {
                if (r.u(1) == 1) r.se()
                j += step
            }
        }
    }
}
