package com.insta360wear.app.core.media

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection

/** Short-lived retries only. Partial media is never reused across jobs, cameras or app launches. */
internal class CameraTransfer(
    private val http: CameraHttp,
    private val backoffMs: Long = 500,
    private val onRequest: (HttpURLConnection?) -> Unit = {},
) {
    suspend fun copy(uri: String, part: File, progress: (Long, Long, Int) -> Unit = { _, _, _ -> }): String? {
        var validator: String? = null
        var expected = -1L
        val context = currentCoroutineContext()
        for (attempt in 0..2) {
            context.ensureActive()
            if (attempt > 0) delay(backoffMs * attempt)
            val have = part.length().takeIf { it in 1 until expected && validator != null }
            try {
                val c = http.open(uri, have, if (have != null) validator else null)
                onRequest(c)
                try {
                    context.ensureActive()
                    val tag = c.getHeaderField("ETag")?.trim()?.takeIf(::isStrongETag)
                    val resume = c.responseCode == HttpURLConnection.HTTP_PARTIAL
                    val offset = if (resume) requireNotNull(have) else 0L
                    if (resume) {
                        val range = c.byteRange() ?: throw InvalidRange()
                        if (tag == null || tag != validator || range.size != expected || range.last != expected - 1) {
                            throw InvalidRange()
                        }
                    } else {
                        // A failed full restart must never attach a new validator to old partial bytes.
                        validator = null
                        if (part.length() != 0L) part.outputStream().use { }
                        validator = tag
                        expected = c.contentLengthLong
                    }
                    progress(offset, expected, attempt)
                    c.inputStream.use { input ->
                        MediaFiles.copy(input, part, expected, offset = offset) { n -> progress(n, expected, attempt) }
                    }
                    context.ensureActive()
                    return validator.takeIf { expected > 0L && part.length() == expected }
                } finally {
                    onRequest(null)
                    c.disconnect()
                }
            } catch (failure: IOException) {
                context.ensureActive()
                if (attempt == 2 || failure is StorageFailure) throw failure
                if (failure is InvalidRange || failure is MediaHttpError && failure.status == 416) {
                    validator = null
                } else if (failure is MediaHttpError && failure.status !in listOf(408, 429) && failure.status < 500) {
                    throw failure
                }
            }
        }
        error("Incomplete download")
    }
}
