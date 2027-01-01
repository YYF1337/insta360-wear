package com.insta360wear.app.core.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.insta360wear.app.core.data.SettingsPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Loads and caches camera media previews (photos) over the camera's HTTP file server.
 */
object MediaPreview {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun cached(uri: String): Bitmap? = cache.get(uri)

    suspend fun loadPhoto(uri: String, maxSize: Int = 160): Bitmap? = withContext(Dispatchers.IO) {
        // Only small thumbnails share the cache; a full-screen preview must not reuse a tiny thumb.
        if (maxSize <= 256) cache.get(uri)?.let { return@withContext it }
        runCatching {
            val host = SettingsPrefs.state.value.cameraHost.trim().ifEmpty { "192.168.42.1" }
            val url = if (uri.startsWith("http", ignoreCase = true)) uri else "http://$host:80$uri"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 12000
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val bytes = conn.inputStream.use { it.readBytes() }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSize) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            } finally {
                conn.disconnect()
            }
        }.getOrNull()?.also { bmp ->
            // Only cache small thumbnails to keep memory bounded; large previews are kept by the caller.
            if (maxSize <= 256) cache.put(uri, bmp)
        }
    }
}
