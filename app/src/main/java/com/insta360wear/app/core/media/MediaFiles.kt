package com.insta360wear.app.core.media

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.util.Locale

internal class StorageFailure(message: String) : IOException(message)

internal object MediaFiles {
    private const val FREE_RESERVE = 8L * 1024 * 1024
    private val illegal = Regex("""[\\/:*?"<>|\p{Cc}]""")
    private val supported = setOf("mp4", "mov", "insv", "lrv", "ts", "mkv", "webm", "m4v",
        "jpg", "jpeg", "insp", "heic", "heif", "dng", "png", "webp", "bmp")

    fun editableVideo(name: String): Boolean = name.substringAfterLast('.').lowercase() in setOf("mp4", "lrv")

    fun cleanName(input: String): String {
        val name = input.substringBefore('?').substringAfterLast('/').substringAfterLast('\\')
            .replace(illegal, "_").trim(' ', '.')
        require(name.isNotBlank() && name.substringAfterLast('.', "").lowercase() in supported) {
            "Unsupported media type"
        }
        val stem = name.substringBeforeLast('.').take(55).trim().ifBlank { "camera" }
        return "$stem.${name.substringAfterLast('.')}"
    }

    fun isMedia(file: File) = !file.name.startsWith('.') && file.extension.lowercase() in supported &&
        file.isFile && file.length() > 0 && !Files.isSymbolicLink(file.toPath())

    fun formatSize(bytes: Long) = when {
        bytes >= 1073741824 -> String.format(Locale.US, "%.2f GB", bytes / 1073741824.0)
        bytes >= 1048576 -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
        bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        bytes >= 0 -> "$bytes B"
        else -> "—"
    }

    fun ensureSpace(directory: File, expected: Long) {
        if (directory.usableSpace - FREE_RESERVE < maxOf(expected, 0L)) throw StorageFailure("Not enough space on watch")
    }

    /** Only completed downloads/exports are visible. Never overwrite a previous import or recording. */
    suspend fun create(directory: File, suggestedName: String, reuseIdentical: Boolean = false,
        write: suspend (File) -> Unit): File {
        val name = cleanName(suggestedName)
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) { "Storage unavailable" }
        val part = File.createTempFile(".wear-", ".part", directory)
        try {
            write(part)
            currentCoroutineContext().ensureActive()
            if (part.length() <= 0) throw IOException("Empty media file")
            if (reuseIdentical) identicalCopy(part, name)?.let { return it }
            currentCoroutineContext().ensureActive()
            return publish(part, name)
        } finally {
            part.delete()
        }
    }

    /** Missing or weak validators require comparing every byte before reusing an existing local copy. */
    private suspend fun identicalCopy(part: File, name: String): File? {
        val directory = requireNotNull(part.parentFile)
        val stem = Regex.escape(name.substringBeforeLast('.'))
        val ext = Regex.escape(name.substringAfterLast('.'))
        val pattern = Regex("""$stem(?: \([1-9]\d{0,3}\))?\.$ext""")
        val size = part.length()
        val context = currentCoroutineContext()
        for (candidate in directory.listFiles().orEmpty()) {
            context.ensureActive()
            if (!pattern.matches(candidate.name) || !isMedia(candidate) || candidate.length() != size) continue
            val modified = candidate.lastModified()
            try {
                val a = ByteArray(64 * 1024)
                val b = ByteArray(a.size)
                part.inputStream().use { source ->
                    candidate.inputStream().use { existing ->
                        val reader = java.io.DataInputStream(existing)
                        var checked = 0L
                        while (checked < size) {
                            context.ensureActive()
                            val n = source.read(a)
                            if (n <= 0) break
                            reader.readFully(b, 0, n)
                            if (!a.contentEquals(b)) break
                            checked += n
                        }
                        if (checked == size && reader.read() == -1 && isMedia(candidate) &&
                            candidate.lastModified() == modified && candidate.length() == size) return candidate
                    }
                }
            } catch (_: IOException) {
                // A concurrently removed local copy must not block publishing the new download.
            }
        }
        return null
    }

    @Synchronized
    private fun publish(part: File, name: String): File {
        val stem = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.')
        for (i in 0..9999) {
            val out = File(part.parentFile, if (i == 0) name else "$stem ($i).$ext")
            if (out.exists()) continue
            try {
                Files.move(part.toPath(), out.toPath())
                return out
            } catch (_: FileAlreadyExistsException) {
                continue
            }
        }
        throw IOException("Too many duplicate names")
    }

    suspend fun copy(
        input: InputStream, out: File, expected: Long = -1, limit: Long = Long.MAX_VALUE,
        offset: Long = 0L, progress: (Long) -> Unit = {},
    ) {
        if (expected > limit) throw IOException("Media file too large")
        val dir = requireNotNull(out.parentFile)
        require(offset == 0L || offset in 1 until expected && out.length() == offset)
        ensureSpace(dir, expected - offset)
        val context = currentCoroutineContext()
        val buffer = ByteArray(64 * 1024)
        var total = offset
        var nextCheck = offset + 1024 * 1024L
        FileOutputStream(out, offset > 0L).buffered().use { output ->
            while (true) {
                context.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > limit || (expected >= 0 && total > expected)) throw IOException("Unexpected file length")
                if (total >= nextCheck) {
                    ensureSpace(dir, expected - total)
                    nextCheck = total + 1024 * 1024
                }
                output.write(buffer, 0, n)
                progress(total)
            }
        }
        if (total == 0L || (expected >= 0 && total != expected)) throw IOException("Incomplete download")
    }
}
