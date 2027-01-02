package com.insta360wear.app.core.media

import java.io.Serializable
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

internal enum class DownloadMark { ANY, SAVED, UNMARKED }

/** Search only the current source. A missing download receipt says nothing about an unverified copy. */
internal data class AlbumSearch(
    val text: String = "",
    val day: String? = null,
    val mark: DownloadMark = DownloadMark.ANY,
) : Serializable {
    val active get() = text.isNotBlank() || day != null || mark != DownloadMark.ANY

    private val terms = text.trim().split(space).map(::normalize).filter(String::isNotEmpty).distinct()

    fun matches(name: String, saved: Boolean) = matchesKey(normalize(name), saved)

    fun matchesKey(key: String, saved: Boolean): Boolean {
        if (mark == DownloadMark.SAVED && !saved || mark == DownloadMark.UNMARKED && saved) return false
        if (terms.isEmpty()) return text.isBlank()
        return terms.all { key.contains(it) }
    }

    companion object {
        const val UNKNOWN = ""
        private val space = Regex("""\s+""")
        fun normalize(name: String): String = name.lowercase(Locale.ROOT)
            .filterNot { it.isWhitespace() || it == '_' || it == '-' || it == '.' || it == ':' }
    }
}

/** Index dates and normalized names once per source snapshot, never once per keystroke. */
internal class AlbumIndex<T>(
    source: List<T>, key: (T) -> String, name: (T) -> String, modified: (T) -> Long?, zone: ZoneId = ZoneId.systemDefault(),
    checkActive: () -> Unit = {},
) {
    private class Entry<T>(val item: T, val key: String, val name: String, val time: LocalDateTime?) {
        val day = time?.toLocalDate()?.toString() ?: AlbumSearch.UNKNOWN
        fun matches(query: AlbumSearch, marked: Set<String>) = (query.day == null || query.day == day) &&
            query.matchesKey(name, query.mark != DownloadMark.ANY && key in marked)
    }
    private val entries = source.mapIndexed { i, item ->
        if (i % 64 == 0) checkActive()
        val filename = name(item)
        Entry(item, key(item), AlbumSearch.normalize(filename), CameraClips.time(filename, modified(item), zone))
    }

    fun counts(query: AlbumSearch, marked: Set<String>): Map<String, Int> {
        val result = mutableMapOf<String, Int>()
        for (entry in entries) {
            if (query.matchesKey(entry.name, entry.key in marked)) {
                result[entry.day] = (result[entry.day] ?: 0) + 1
            }
        }
        return result.toSortedMap(reverseOrder())
    }

    fun matches(query: AlbumSearch, marked: Set<String>) = entries.mapNotNull { entry ->
        entry.item.takeIf { entry.matches(query, marked) }
    }

    /** Sort by capture time once per direction. Unknown dates stay last in either direction. */
    private fun sorted(newestFirst: Boolean): List<Entry<T>> {
        val (known, other) = entries.partition { it.time != null }
        return if (newestFirst) known.sortedByDescending { it.time } + other
            else known.sortedBy { it.time } + other.asReversed()
    }
    private val newest by lazy { sorted(true) }
    private val oldest by lazy { sorted(false) }

    fun timeline(newestFirst: Boolean, query: AlbumSearch = AlbumSearch(), marked: Set<String> = emptySet(),
        hidden: (T) -> Boolean = { false }): Map<String?, List<T>> {
        val result = linkedMapOf<String?, MutableList<T>>()
        val active = query.active
        for (entry in if (newestFirst) newest else oldest) {
            if (hidden(entry.item) || active && !entry.matches(query, marked)) continue
            result.getOrPut(entry.day.takeUnless { it == AlbumSearch.UNKNOWN }) { mutableListOf() }.add(entry.item)
        }
        return result
    }
}
