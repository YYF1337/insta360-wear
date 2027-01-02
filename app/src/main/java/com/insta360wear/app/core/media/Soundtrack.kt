package com.insta360wear.app.core.media

import java.io.File
import java.io.InputStream
import java.io.Serializable
import java.nio.file.Files

/** References are local and immutable. A draft never supplies a path or an external Uri. */
internal data class Song(val name: String, val bytes: Long, val modified: Long, val durationMs: Long) : Serializable {
    val label get() = name.substringAfter('_').removeSuffix(".sound")
    init {
        require(name.length in 1..128 && NAME.matches(name) && name.none { it.isISOControl() })
        require(bytes in 1..MAX_BYTES && modified >= 0 && durationMs in 500..MAX_DURATION)
    }
    companion object {
        const val MAX_BYTES = 32L * 1024 * 1024
        const val MAX_DURATION = 15L * 60 * 1000
        val NAME = Regex("""sound-[0-9]+_[^/\\:]+\.sound""")
    }
}

internal data class Soundtrack(
    val song: Song, val offsetMs: Long = 0, val music: Int = 70, val original: Int = 30,
    val loop: Boolean = true, val fade: Boolean = true,
) : Serializable {
    init {
        require(offsetMs in 0..song.durationMs - 500 && music in 1..100 && original in 0..100)
    }
    val lengthMs get() = song.durationMs - offsetMs

    fun musicTime(timeMs: Long): Long? {
        if (timeMs < 0 || !loop && timeMs >= lengthMs) return null
        return offsetMs + timeMs % lengthMs
    }

    fun gain(timeMs: Long, totalMs: Long): Float {
        val end = if (loop) totalMs else minOf(totalMs, lengthMs)
        if (timeMs !in 0 until end) return 0f
        if (!fade) return music / 100f
        val ramp = (end / 2).coerceIn(1, 1000)
        return music / 100f * minOf(timeMs, end - timeMs, ramp) / ramp
    }
}

internal data class MusicInput(val directory: File, val mix: Soundtrack)

internal object SoundLibrary {
    private fun reference(file: File): Song? {
        if (!Song.NAME.matches(file.name) || !file.isFile || Files.isSymbolicLink(file.toPath())) return null
        return runCatching { Song(file.name, file.length(), file.lastModified(), AudioReader.duration(file)) }.getOrNull()
    }

    fun list(directory: File): List<Song> = directory.listFiles().orEmpty().mapNotNull(::reference)
        .sortedByDescending { it.modified }

    fun file(directory: File, song: Song): File {
        val f = directory.resolve(song.name)
        check(f.parentFile == directory && f.isFile && !Files.isSymbolicLink(f.toPath()) && f.length() == song.bytes &&
            f.lastModified() == song.modified) { "Music file unavailable" }
        return f
    }

    fun delete(directory: File, song: Song) = file(directory, song).delete()

    suspend fun import(directory: File, title: String, source: InputStream): Song {
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) { "Storage unavailable" }
        val label = title.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
            .filterNot { it.isISOControl() || it == ':' || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }
            .trim().take(48).trimEnd { it.isHighSurrogate() }.ifBlank { "Audio" }
        val temp = File.createTempFile("sound-", ".tmp", directory)
        try {
            MediaFiles.copy(source, temp, limit = Song.MAX_BYTES)
            val duration = AudioReader.duration(temp)
            require(duration in 500..Song.MAX_DURATION) { "Choose audio from 0.5 seconds to 15 minutes" }
            AudioReader.verify(temp)
            val result = File(directory, "${temp.nameWithoutExtension}_$label.sound")
            Files.move(temp.toPath(), result.toPath())
            return Song(result.name, result.length(), result.lastModified(), duration)
        } finally { temp.delete() }
    }
}
