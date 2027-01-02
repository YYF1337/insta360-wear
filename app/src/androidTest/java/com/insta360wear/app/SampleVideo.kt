package com.insta360wear.app

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer

/** Generate our own two-tone MP4 and Annex B stream on the device. No network or user media. */
internal object SampleVideo {
    fun make(file: File, width: Int = 640, height: Int = 320, pattern: ((ByteArray, Int) -> Unit)? = null): List<ByteArray> {
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val frames = mutableListOf<ByteArray>()
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
            val formats = codec.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).colorFormats
            val color = listOf(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible).first { it in formats }
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, color)
            format.setInteger(MediaFormat.KEY_BIT_RATE, 600000)
            format.setInteger(MediaFormat.KEY_FRAME_RATE, 20)
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var submitted = 0
            var track = -1
            val yuv = ByteArray(width * height * 3 / 2) { 128.toByte() }
            val deadline = SystemClock.elapsedRealtime() + 30000
            while (true) {
                check(SystemClock.elapsedRealtime() < deadline) { "Device encoder stalled" }
                if (submitted <= 60) {
                    val idx = codec.dequeueInputBuffer(8000)
                    if (idx >= 0) {
                        if (submitted == 60) codec.queueInputBuffer(idx, 0, 0, submitted * 50000L,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        else {
                            for (y in 0 until height) {
                                val row = y * width
                                val offset = if ((y + submitted * 4) % 100 < 10) 35 else 0
                                yuv.fill((48 + offset).toByte(), row, row + width / 2)
                                yuv.fill((180 + offset).toByte(), row + width / 2, row + width)
                            }
                            pattern?.invoke(yuv, submitted)
                            val input = requireNotNull(codec.getInputBuffer(idx))
                            input.clear()
                            input.put(yuv)
                            codec.queueInputBuffer(idx, 0, yuv.size, submitted * 50000L, 0)
                        }
                        submitted++
                    }
                }
                val idx = codec.dequeueOutputBuffer(info, 10000)
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val result = codec.outputFormat
                    track = muxer.addTrack(result)
                    muxer.start()
                    frames.add(result.getByteBuffer("csd-0")!!.toBytes() + result.getByteBuffer("csd-1")!!.toBytes())
                }
                if (idx >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val encoded = requireNotNull(codec.getOutputBuffer(idx))
                        val bytes = encoded.toBytes()
                        check(track >= 0)
                        muxer.writeSampleData(track, encoded, info)
                        frames.add(bytes)
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            muxer.stop()
            check(frames.size > 40)
            return frames
        } finally {
            runCatching { codec.stop() }
            codec.release()
            muxer.release()
        }
    }

    private fun ByteBuffer.toBytes(): ByteArray = ByteArray(remaining()).also { duplicate().get(it) }
}
