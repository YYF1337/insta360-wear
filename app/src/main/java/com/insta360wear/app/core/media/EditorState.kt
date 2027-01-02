package com.insta360wear.app.core.media

import androidx.compose.runtime.saveable.Saver

/** Keep the watch's instance state proportional to the number of clips, without repeated absolute paths.
 * A range is restored only for the corresponding source name. The editor separately pins size and mtime.
 */
internal object EditorState {
    val names = Saver<List<String>, ByteArray>(
        save = { it.joinToString("\u0000").toByteArray() },
        restore = { bytes -> if (bytes.isEmpty()) emptyList() else bytes.toString(Charsets.UTF_8).split('\u0000') },
    )

    fun pins(works: List<LocalWork>) = LongArray(works.size * 2) { i ->
        val work = works[i / 2]
        if (i % 2 == 0) work.size else work.modified
    }

    fun ranges(names: List<String>) = Saver<Map<String, LongRange>, LongArray>(
        save = { selected ->
            LongArray(names.size * 2) { i ->
                val bounds = selected[names[i / 2]]
                if (bounds == null) -1 else if (i % 2 == 0) bounds.first else bounds.last
            }
        },
        restore = { values ->
            buildMap {
                if (values.size == names.size * 2) names.forEachIndexed { n, name ->
                    val start = values[2 * n]
                    val end = values[2 * n + 1]
                    if (start >= 0 && end > start) put(name, start..end)
                }
            }
        },
    )
}
