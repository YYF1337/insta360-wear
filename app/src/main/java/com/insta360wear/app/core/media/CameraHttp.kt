package com.insta360wear.app.core.media

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** A camera list may contain relative paths, absolute paths or complete same-camera URLs. */
internal class CameraHttp(
    private val host: String,
    private val port: Int = 80,
    private val openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    fun url(path: String): URL {
        require(path.isNotBlank() && path.length <= 4096 && path.none { it.isISOControl() || it == '\\' })
        val uri = URI(path.replace(" ", "%20"))
        require(uri.userInfo == null && uri.fragment == null && !path.startsWith("//"))
        if (uri.isAbsolute || uri.rawAuthority != null) {
            require(uri.scheme.equals("http", true) && host.equals(uri.host, true))
            require(uri.port == -1 || uri.port == port)
        }
        require(!uri.path.isNullOrBlank() && uri.path.split('/').none { it == ".." || it == "." })
        require(uri.path.none { it.isISOControl() || it == '\\' })
        val target = "/" + uri.rawPath.trimStart('/') + (uri.rawQuery?.let { "?$it" } ?: "")
        return URL("http", host, port, target)
    }

    fun open(path: String, start: Long? = null, ifRange: String? = null, metadataOnly: Boolean = false,
        last: Long? = null): HttpURLConnection {
        require(last == null || start != null && start in 0..last)
        val connection = openConnection(url(path))
        try {
            connection.instanceFollowRedirects = false
            if (metadataOnly) {
                require(start == null && ifRange == null)
                connection.requestMethod = "HEAD"
            }
            connection.connectTimeout = if (metadataOnly || last != null) 1600 else 6000
            connection.readTimeout = if (metadataOnly || last != null) 1600 else 12000
            connection.useCaches = false
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (start != null) connection.setRequestProperty("Range", "bytes=$start-${last ?: ""}")
            if (ifRange != null) {
                require(start != null && start > 0 && isStrongETag(ifRange))
                connection.setRequestProperty("If-Range", ifRange)
            }
            val status = connection.responseCode
            if (status != 200 && !(start != null && status == 206)) throw MediaHttpError(status)
            if (!connection.contentEncoding.isNullOrEmpty() && !connection.contentEncoding.equals("identity", true)) {
                throw IOException("Unsupported media encoding")
            }
            if (start != null && status == 206) {
                val range = connection.byteRange()
                if (range == null || range.first != start || last != null && range.last != minOf(last, range.size - 1) ||
                    (connection.contentLengthLong >= 0 && range.last - range.first + 1L != connection.contentLengthLong)
                ) throw InvalidRange()
            }
            return connection
        } catch (e: Exception) {
            connection.disconnect()
            throw e
        }
    }
}

internal class MediaHttpError(val status: Int) : IOException("HTTP $status")
internal class InvalidRange : IOException("Invalid video range")

internal data class MediaRange(val first: Long, val last: Long, val size: Long)

private val byteRangePattern = Regex("""bytes (\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)

internal fun HttpURLConnection.byteRange(): MediaRange? {
    val values = byteRangePattern.matchEntire(getHeaderField("Content-Range")?.trim().orEmpty())?.groupValues ?: return null
    val first = values[1].toLongOrNull() ?: return null
    val last = values[2].toLongOrNull() ?: return null
    val size = values[3].toLongOrNull() ?: return null
    return if (first <= last && last < size) MediaRange(first, last, size) else null
}

internal fun isStrongETag(value: String) = value.length in 3..512 && value.first() == '"' && value.last() == '"' &&
    value.substring(1, value.lastIndex).all { it != '"' && it.code in 33..126 }
