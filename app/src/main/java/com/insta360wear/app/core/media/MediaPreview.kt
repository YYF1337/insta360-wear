package com.insta360wear.app.core.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.util.LruCache
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.camera.attempt
import com.insta360wear.app.core.protocol.CameraCommands
import com.insta360wear.app.core.protocol.MessageCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File

object MediaPreview {
    private lateinit var temp: File
    private val localSlots = Semaphore(2)
    private val timelineSlot = Semaphore(1)
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 14)
        .coerceIn(1024 * 1024, 8 * 1024 * 1024).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    fun init(cacheDir: File) { temp = cacheDir }
    fun clear() = cache.evictAll()
    fun evict(key: String) { cache.remove(key) }
    fun cached(key: String): Bitmap? = cache.get(key)

    suspend fun local(work: LocalWork, maxSize: Int = 220): Bitmap? {
        if (maxSize <= 256) cache.get(work.cacheKey)?.let { return it }
        return localSlots.withPermit {
            attempt {
                withContext(Dispatchers.IO) {
                    val embedded = if (maxSize <= 256) attempt {
                        CameraThumbnail.embedded(work.file)?.let { decodeThumbnail(it, maxSize) }
                    }.getOrNull() else null
                    embedded ?: if (work.video) videoThumbnail(work.file, maxSize) else decode(work.file, maxSize)
                }
            }.getOrNull()?.also { if (maxSize <= 256) cache.put(work.cacheKey, it) }
        }
    }

    /** One retriever per window. The caller owns only the current set of scaled source frames. */
    internal suspend fun filmstrip(work: LocalWork, window: TrimWindow, count: Int): List<Bitmap?> {
        val times = window.thumbnails(count)
        return timelineSlot.withPermit {
            attempt {
                withContext(Dispatchers.IO) {
                    val reader = MediaMetadataRetriever()
                    try {
                        reader.setDataSource(work.file.absolutePath)
                        val mode = if (window.span <= 30_000) MediaMetadataRetriever.OPTION_CLOSEST
                            else MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                        times.map { time ->
                            ensureActive()
                            attempt { reader.getScaledFrameAtTime(time * 1000, mode, 112, 88) }.getOrNull()
                        }
                    } finally { reader.release() }
                }
            }.getOrNull() ?: List(count) { null }
        }
    }

    suspend fun loadPhoto(uri: String, maxSize: Int = 220): Bitmap? {
        val session = CameraManager.media ?: return null
        val thumb = maxSize <= 256
        if (thumb) cache.get(uri)?.let { return it }
        val key = session.state.downloaded[uri]
        if (key != null) {
            val copy = withContext(Dispatchers.IO) {
                LocalLibrary.state.value.works.firstOrNull { it.cacheKey == key }?.takeIf {
                    MediaFiles.isMedia(it.file) && it.file.length() == it.size && it.file.lastModified() == it.modified
                }
            }
            if (copy != null) {
                val image = local(copy, maxSize)
                if (CameraManager.media !== session) return null
                if (image != null && session.state.downloaded[uri] == key) return image
            }
        }
        val result = session.thumbnailSlots.withPermit {
            if (CameraManager.media !== session) return@withPermit null
            if (thumb) {
                cache.get(uri)?.let { return@withPermit it }
                val first = session.preferExtraThumbnail
                for (extra in listOf(first, !first)) {
                    if (CameraManager.media !== session) return@withPermit null
                    val code = if (extra) MessageCode.GET_FILE_EXTRA else MessageCode.GET_MINI_THUMBNAIL
                    val body = if (extra) CameraCommands.extraThumbnail(uri) else CameraCommands.thumbnail(uri)
                    val data = session.channel.command(code, body, if (extra) 5000 else 2500).getOrNull()?.payload ?: continue
                    val bitmap = withContext(Dispatchers.Default) { decodeThumbnail(data, maxSize) } ?: continue
                    session.preferExtraThumbnail = extra
                    return@withPermit bitmap
                }
            }
            if (CameraCommands.isVideoFile(uri)) return@withPermit null
            attempt {
                withContext(Dispatchers.IO) {
                    if (thumb) return@withContext photoCover(PhotoCover(session.http, uri, coroutineContext), maxSize)
                    val file = File.createTempFile("preview-", ".tmp", temp)
                    try {
                        val connection = session.http.open(uri)
                        try {
                            connection.inputStream.use { input ->
                                MediaFiles.copy(input, file, connection.contentLengthLong, 48L * 1024 * 1024)
                            }
                        } finally {
                            connection.disconnect()
                        }
                        decode(file, maxSize)
                    } finally {
                        file.delete()
                    }
                }
            }.getOrNull()
        }
        if (CameraManager.media !== session) return null
        if (result != null && thumb) cache.put(uri, result)
        return result
    }

    internal fun photoCover(cover: PhotoCover, max: Int): Bitmap? {
        val data = cover.prefix() ?: return null
        val exif = attempt { ExifInterface(ByteArrayInputStream(data)) }.getOrNull()
        val orientation = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            ?: ExifInterface.ORIENTATION_NORMAL
        if (cover.complete) decodeThumbnail(data, max)?.let { return orient(it, orientation) }
        attempt { exif?.thumbnail }.getOrNull()?.let { thumbnail ->
            decodeThumbnail(thumbnail, max)?.let { return orient(it, orientation) }
        }
        return cover.embedded()?.let { decodeThumbnail(it, max) }
    }

    internal fun decodeThumbnail(data: ByteArray, max: Int): Bitmap? {
        CameraThumbnail.decode(data, max)?.let {
            return Bitmap.createBitmap(it.argb, it.width, it.height, Bitmap.Config.RGB_565)
        }
        if (data.size < 4 || data[0] == 1.toByte()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth !in 1..8192 || bounds.outHeight !in 1..8192) return null
        return BitmapFactory.decodeByteArray(data, 0, data.size, sampling(bounds, max))
    }

    private fun sampling(bounds: BitmapFactory.Options, max: Int): BitmapFactory.Options {
        require(max in 1..4096)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > max * 3 / 2) sample *= 2
        return BitmapFactory.Options().apply {
            inSampleSize = sample
            if (max <= 256) inPreferredConfig = Bitmap.Config.RGB_565
        }
    }

    fun decode(file: File, maxSize: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth < 1 || bounds.outHeight < 1) return null
        val image = BitmapFactory.decodeFile(file.path, sampling(bounds, maxSize)) ?: return null
        val orientation = runCatching {
            ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        return orient(image, orientation)
    }

    private fun orient(image: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(270f); matrix.postScale(-1f, 1f) }
            else -> return image
        }
        return Bitmap.createBitmap(image, 0, 0, image.width, image.height, matrix, true)
    }

    private fun videoThumbnail(file: File, max: Int): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: max
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: max
            val ratio = max.toFloat() / maxOf(1, w, h)
            retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                (w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1))
        } finally {
            retriever.release()
        }
    }
}
