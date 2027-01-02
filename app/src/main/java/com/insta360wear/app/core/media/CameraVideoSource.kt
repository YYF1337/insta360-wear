package com.insta360wear.app.core.media

import android.media.MediaDataSource
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection

/**
 * Android's MP4 demuxer alternates between tracks, often seeking a few bytes backwards between calls.
 * Keep a bounded read window across those seeks. Large jumps start a validated HTTP Range request.
 */
internal class CameraVideoSource(private val http: CameraHttp, private val uri: String) : MediaDataSource() {
    @Volatile private var connection: HttpURLConnection? = null
    private var input: InputStream? = null
    private var offset = 0L
    private var start = 0L
    private var length = -1L
    @Volatile private var closed = false
    private var etag: String? = null
    @Volatile var supportsRange = false
        private set
    @Volatile var failed = false
        private set
    private val buffer = ByteArray(CACHE_SIZE)

    @Synchronized
    override fun getSize(): Long {
        if (!closed && input == null && length < 0) seek(0)
        return length
    }

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, dst: Int, size: Int): Int {
        return try {
            readWindow(position, buffer, dst, size)
        } catch (e: IOException) {
            failed = true
            throw e
        }
    }

    private fun readWindow(position: Long, buffer: ByteArray, dst: Int, size: Int): Int {
        if (size == 0) return 0
        if (closed || position < 0 || (length >= 0 && position >= length)) return -1
        if (input == null || position < start || position - offset > PREFETCH) seek(position)
        val n = if (length < 0) size.toLong() else minOf(size.toLong(), length - position)
        if (n <= 0) return -1
        // Fill short reads in a single call across a circular buffer boundary.
        val requested = minOf(n, MAX_READ.toLong()).toInt()
        while (!closed && offset - position < requested) {
            val index = (offset % CACHE_SIZE).toInt()
            val bytes = input?.read(this.buffer, index, minOf(MAX_READ, CACHE_SIZE - index)) ?: break
            if (bytes <= 0) {
                if (offset < length) failed = true
                break
            }
            offset += bytes
            start = maxOf(start, offset - CACHE_SIZE)
        }
        if (closed || position < start || position >= offset) return -1
        val total = minOf(requested.toLong(), offset - position).toInt()
        val index = (position % CACHE_SIZE).toInt()
        val first = minOf(total, CACHE_SIZE - index)
        this.buffer.copyInto(buffer, dst, index, index + first)
        if (first < total) this.buffer.copyInto(buffer, dst + first, 0, total - first)
        return total
    }

    private fun seek(position: Long) {
        reset()
        if (closed) throw IOException("Video closed")
        val c = http.open(uri, position, etag?.takeIf { position > 0 })
        connection = c
        try {
            if (c.responseCode == 200 && position > 0) throw IOException("Download to play this video")
            supportsRange = c.responseCode == 206
            if (closed) throw IOException("Video closed")
            val tag = c.getHeaderField("ETag")?.trim()?.takeIf(::isStrongETag)
            val size = c.byteRange()?.size ?: c.contentLengthLong
            if (etag != null && tag != etag || length >= 0 && size != length) throw IOException("Video changed")
            etag = tag
            length = size
            offset = position
            start = position
            input = c.inputStream
        } catch (e: Exception) {
            reset()
            throw e
        }
    }

    private fun reset() {
        connection?.disconnect()
        runCatching { input?.close() }
        input = null
        connection = null
    }

    override fun close() {
        closed = true
        connection?.disconnect()
        synchronized(this) { reset() }
    }

    companion object {
        private const val CACHE_SIZE = 2 * 1024 * 1024
        private const val PREFETCH = 384 * 1024
        private const val MAX_READ = 64 * 1024
    }
}
