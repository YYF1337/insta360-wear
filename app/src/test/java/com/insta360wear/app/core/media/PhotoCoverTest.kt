package com.insta360wear.app.core.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.EmptyCoroutineContext

class PhotoCoverTest {
    private class Response(bytes: ByteArray, private val range: String? = null,
        private val tag: String = "\"a\"", private val length: Long = bytes.size.toLong(),
    ) : HttpURLConnection(URL("http://127.0.0.1/IMG.jpg")) {
        val input = ByteArrayInputStream(bytes)
        var closed = false
        override fun disconnect() { closed = true }
        override fun connect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = if (range == null) 200 else 206
        override fun getContentLengthLong() = length
        override fun getHeaderField(name: String?) = when (name) {
            "Content-Range" -> range
            "ETag" -> tag
            else -> null
        }
        override fun getInputStream() = input
    }

    private val size = 12 * 1024 * 1024L
    private val prefix = PhotoCover.PREFIX
    private fun head() = Response(ByteArray(prefix), "bytes 0-${prefix - 1}/$size")
    private fun footer(bytes: Int = 240000, tag: String = "\"a\""): Response {
        val tail = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN).apply {
            position(4096 - 78)
            put(0).put(2).putInt(bytes)
            position(4096 - 40)
            putInt(bytes + 78).putInt(3).put("8db42d694ccc418790edff439fe026bf".toByteArray())
        }.array()
        return Response(tail, "bytes ${size - 4096}-${size - 1}/$size", tag)
    }

    private fun cover(vararg responses: Response): PhotoCover {
        val queue = responses.iterator()
        return PhotoCover(CameraHttp("127.0.0.1") { queue.next() }, "/IMG.jpg", EmptyCoroutineContext)
    }

    @Test fun largePhotoFetchesJustTheHeaderFooterAndIndexedCover() {
        val bytes = ByteArray(240000) { it.toByte() }
        val a = head()
        val b = footer()
        val start = size - 78 - bytes.size
        val c = Response(bytes, "bytes $start-${size - 79}/$size")
        val source = cover(a, b, c)
        assertEquals(prefix, source.prefix()!!.size)
        assertFalse(source.complete)
        assertArrayEquals(bytes, source.embedded())
        assertEquals("bytes=0-${prefix - 1}", a.getRequestProperty("Range"))
        assertEquals("bytes=$start-${size - 79}", c.getRequestProperty("Range"))
        assertEquals("\"a\"", b.getRequestProperty("If-Range"))
        assertTrue(listOf(a, b, c).all { it.closed })
    }

    @Test fun ignoredRangeAndUnknownSizeCannotConsumeALargeOriginal() {
        for (length in listOf(size, -1L)) {
            val response = Response(ByteArray(prefix * 4), length = length)
            val source = cover(response)
            assertEquals(prefix, source.prefix()!!.size)
            assertEquals(prefix * 3, response.input.available())
            assertFalse(source.complete)
            assertNull(source.embedded())
            assertTrue(response.closed)
        }
        val small = cover(Response(ByteArray(7000), length = -1))
        assertEquals(7000, small.prefix()!!.size)
        assertTrue(small.complete)
    }

    @Test fun changedVersionIgnoredFollowUpOrTooLargeBlockCannotReadAnotherRange() {
        for (second in listOf(footer(tag = "\"different\""), footer(PhotoCover.MAX_BYTES), Response(ByteArray(4096)))) {
            val source = cover(head(), second)
            source.prefix()
            assertNull(source.embedded())
            assertTrue(second.closed)
        }
    }

    @Test fun wrongEndAndTruncationAreRejectedAndCancelledReadsDoNotConnect() {
        val wrongEnd = Response(ByteArray(prefix + 1), "bytes 0-$prefix/$size")
        assertThrows(InvalidRange::class.java) { cover(wrongEnd).prefix() }
        val truncated = Response(ByteArray(120), length = 130)
        assertThrows(EOFException::class.java) { cover(truncated).prefix() }
        assertTrue(wrongEnd.closed && truncated.closed)
        val job = Job().apply { cancel() }
        val source = PhotoCover(CameraHttp("127.0.0.1") { error("Unexpected network request") }, "/IMG.jpg", job)
        assertThrows(CancellationException::class.java) { source.prefix() }
    }
}
