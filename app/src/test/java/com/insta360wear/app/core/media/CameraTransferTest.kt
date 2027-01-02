package com.insta360wear.app.core.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class CameraTransferTest {
    @get:Rule val temporary = TemporaryFolder()

    private class Response(
        val status: Int, val body: String, val size: Long,
        val tag: String? = "\"v1\"", val range: String? = null,
    ) : HttpURLConnection(URL("http://127.0.0.1/film.mp4")) {
        var closed = false
        override fun disconnect() { closed = true }
        override fun connect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getContentLengthLong() = size
        override fun getHeaderField(name: String?) = when (name) {
            "Content-Range" -> range
            "ETag" -> tag
            else -> null
        }
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
    }

    private fun transfer(vararg responses: Response, progress: (Long, Long, Int) -> Unit = { _, _, _ -> }): String {
        val queue = responses.iterator()
        val http = CameraHttp("127.0.0.1") { queue.next() }
        val dir = temporary.newFolder()
        val saved = runBlocking {
            MediaFiles.create(dir, "film.mp4") { part ->
                CameraTransfer(http, 0).copy("/film.mp4", part, progress)
            }
        }
        assertTrue(responses.all { response -> response.closed })
        assertEquals(1, dir.listFiles()!!.size)
        return saved.readText()
    }

    @Test fun resumeOnlyWithStrongValidatorAndExactRange() {
        val tail = Response(206, "def", 3, range = "bytes 3-5/6")
        val contents = transfer(Response(200, "abc", 6), tail)
        assertEquals("abcdef", contents)
        assertEquals("bytes=3-", tail.getRequestProperty("Range"))
        assertEquals("\"v1\"", tail.getRequestProperty("If-Range"))
    }

    @Test fun weakValidatorsAlwaysRestart() {
        for (tag in listOf(null, "W/\"weak\"", "", "etag", "\"bad\n\"")) {
            val full = Response(200, "SECRET", 6, tag)
            assertEquals("SECRET", transfer(Response(200, "abc", 6, tag), full))
            assertNull(full.getRequestProperty("Range"))
        }
    }

    @Test fun rejectBadRangeChangedSizeOrEtagAndRestartFromZero() {
        for (second in listOf(
            Response(206, "def", 3, range = "bytes 3-5/7"),
            Response(206, "def", 3, range = "bytes 2-4/6"),
            Response(206, "def", 3, range = "bytes 3-6/6"),
            Response(206, "def", 3, range = "bytes 3-5/6", tag = "\"v2\""),
            Response(206, "def", 3, range = "bytes 3-5/6", tag = null),
            Response(416, "", 0),
        )) {
            val full = Response(200, "UVWXYZ", 6)
            assertEquals("UVWXYZ", transfer(Response(200, "abc", 6), second, full))
            assertNull(full.getRequestProperty("Range"))
        }
    }

    @Test fun serverIgnoringRangeDoesNotAppend() {
        assertEquals("complete", transfer(Response(200, "stale", 8), Response(200, "complete", 8)))
    }

    @Test fun noRetryOnCancellationOrPermanentHttpErrors() {
        val missing = Response(404, "", 0)
        assertThrows(MediaHttpError::class.java) { transfer(missing) }
        assertTrue(missing.closed)
        val cancelled = Response(200, "body", 4)
        assertThrows(CancellationException::class.java) {
            transfer(cancelled) { n, _, _ -> if (n > 0L) throw CancellationException() }
        }
        assertTrue(cancelled.closed)
    }

    @Test fun incompleteTransferFailsAfterTwoRetries() {
        val attempts = Array(3) { Response(200, "short", 6) }
        assertThrows(IOException::class.java) { transfer(*attempts) }
        assertTrue(attempts.all { it.closed })
    }
}
