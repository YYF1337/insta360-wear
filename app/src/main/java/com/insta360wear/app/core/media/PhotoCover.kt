package com.insta360wear.app.core.media

import java.io.EOFException
import java.net.HttpURLConnection
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ensureActive

/** Bounded HTTP fallback for a single grid tile when neither camera command supplies a cover. */
internal class PhotoCover(private val http: CameraHttp, private val uri: String, private val context: CoroutineContext) {
    private var size = -1L
    private var tag: String? = null
    private var remaining = MAX_BYTES
    private var requests = 0
    private var ranges = false
    private var buffer = ByteArray(0)
    private var offset = 0L

    /** A complete small image or just enough for an EXIF thumbnail. Never decode a partial original. */
    fun prefix(): ByteArray? {
        check(requests == 0)
        return fetch(0, PREFIX)
    }

    val complete get() = size > 0 && size == buffer.size.toLong() && offset == 0L

    /** Skip over unrelated trailer blocks instead of downloading video data or extended metadata. */
    fun embedded(): ByteArray? {
        if (!ranges && !complete) return null
        return CameraThumbnail.embedded(size) { start, length ->
            if (start >= offset && start - offset <= buffer.size - length) {
                val index = (start - offset).toInt()
                buffer.copyOfRange(index, index + length)
            } else if (length <= 40) {
                // Read a short look-behind window. Adjacent descriptors usually share this request.
                val count = minOf(4096L, start + length).toInt()
                fetch(start + length - count, count)?.copyOfRange(count - length, count)
            } else fetch(start, length)
        }
    }

    private fun fetch(start: Long, count: Int): ByteArray? {
        if (count !in 1..remaining || requests >= 6) return null
        context.ensureActive()
        val first = requests++ == 0
        val connection = http.open(uri, start, if (start > 0) tag?.takeIf(::isStrongETag) else null,
            last = start + (count - 1L))
        try {
            val range = if (connection.responseCode == HttpURLConnection.HTTP_PARTIAL) connection.byteRange() else null
            val total = range?.size ?: connection.contentLengthLong
            val validator = connection.getHeaderField("ETag")?.trim()
            if (first) {
                size = total
                tag = validator
                ranges = range != null
            } else if (range == null || total != size || validator != tag) return null
            // A camera ignoring Range may send a full 200 response. Consume at most the prefix.
            val expected = if (total < 0) count else minOf(count.toLong(), total - start).toInt()
            if (expected <= 0 || !first && expected != count) return null
            val bytes = ByteArray(expected)
            val input = connection.inputStream
            var pos = 0
            while (pos < expected) {
                context.ensureActive()
                val n = input.read(bytes, pos, minOf(16384, expected - pos))
                if (n < 0 && total < 0 && pos > 0) {
                    size = pos.toLong()
                    break
                }
                if (n <= 0) throw EOFException()
                pos += n
            }
            context.ensureActive()
            remaining -= pos
            offset = start
            buffer = if (pos == bytes.size) bytes else bytes.copyOf(pos)
            return buffer
        } finally { connection.disconnect() }
    }

    companion object {
        const val PREFIX = 128 * 1024
        const val MAX_BYTES = 1024 * 1024
    }
}
