package com.insta360wear.app.core.media

import androidx.compose.runtime.saveable.SaverScope
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class EditorStateTest {
    private val scope = SaverScope { true }

    @Test fun compactNamesAndTrimBoundsSurviveMaximumSelectionAndReordering() {
        val names = List(EditDrafts.MAX_SOURCES) { i -> "旅行" + "x".repeat(230) + "_$i.mp4" }
        val ranges = names.withIndex().filter { it.index % 2 == 0 }.associate {
            it.value to (it.index.toLong()..it.index + 3000L)
        }
        val reordered = names.reversed()
        val saved = with(EditorState.names) { requireNotNull(scope.save(reordered)) }
        val restored = requireNotNull(EditorState.names.restore(saved))
        val packed = with(EditorState.ranges(reordered)) { requireNotNull(scope.save(ranges)) }
        val works = reordered.mapIndexed { i, name -> LocalWork(File(name), i + 1L, Long.MAX_VALUE - i, false) }
        val pins = EditorState.pins(works)
        assertEquals(reordered, restored)
        assertEquals(ranges, EditorState.ranges(restored).restore(packed))
        assertTrue(saved.size + (pins.size + packed.size) * 8 < 300 * 1024)
        assertFalse(pins.contentEquals(EditorState.pins(works.reversed())))
        assertTrue(pins.contentEquals(EditorState.pins(works.map { it.copy(favorite = true) })))
        val changed = works.toMutableList().apply { this[3] = this[3].copy(modified = 0) }
        assertFalse(pins.contentEquals(EditorState.pins(changed)))
    }

    @Test fun trimDataDoesNotLeakBetweenSelectionsOrSurviveInvalidRanges() {
        val selected = listOf("a.mp4", "b.mp4")
        val bounds = mapOf("a.mp4" to 2L..900L, "c.mp4" to 0L..900L)
        val saver = EditorState.ranges(selected)
        val encoded = with(saver) { requireNotNull(scope.save(bounds)) }
        assertEquals(mapOf("a.mp4" to 2L..900L), saver.restore(encoded))
        assertTrue(saver.restore(longArrayOf(0L, 900L)).orEmpty().isEmpty())
        assertTrue(saver.restore(longArrayOf(-1, 40, 90, 80)).orEmpty().isEmpty())
        assertEquals(emptyList<String>(), EditorState.names.restore(byteArrayOf()))
    }
}
