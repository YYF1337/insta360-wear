package com.insta360wear.app.core.media

/** One source set per history. Merge a drag, while keeping discrete edits separately undoable. */
internal class EditHistory(initial: EditDraft) {
    private val past = ArrayDeque<EditDraft>()
    private val future = ArrayDeque<EditDraft>()
    private var current = initial
    private enum class Drag { TRIM, VIEW }
    private var drag: Drag? = null
    private var time = 0L
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun record(next: EditDraft, now: Long): Boolean {
        val previous = current
        if (previous == next) return false
        require(previous.sources.size == next.sources.size)
        current = next
        if (next.selected != previous.selected && previous.copy(selected = next.selected) == next) {
            drag = null
            return false
        }
        val kind = when {
            next.selected != previous.selected -> null
            next.frame.view != previous.frame.view && previous.frame.view.planet == next.frame.view.planet &&
                previous.frame.copy(view = next.frame.view) == next.frame &&
                previous.copy(frame = next.frame) == next -> Drag.VIEW
            next.sources != previous.sources && next.sources.map { it.name } == previous.sources.map { it.name } &&
                previous.copy(sources = next.sources, activity = next.activity) == next -> Drag.TRIM
            else -> null
        }
        if (kind == null || kind != drag || now - time !in 0L..450L) {
            past.addLast(previous)
            // Constrain both history length and memory used by long motion paths on 32-bit watches.
            while (past.size > 24 || past.size > 1 && past.sumOf { it.sources.size + it.frame.keys.size } > 16384) {
                past.removeFirst()
            }
            drag = kind
        } else if (past.lastOrNull() == next) {
            past.removeLast()
            drag = null
        }
        time = now
        future.clear()
        return true
    }

    fun undo(): EditDraft? = step(past, future)
    fun redo(): EditDraft? = step(future, past)

    private fun step(from: ArrayDeque<EditDraft>, to: ArrayDeque<EditDraft>): EditDraft? {
        val target = from.removeLastOrNull() ?: return null
        drag = null
        to.addLast(current)
        current = target
        return target
    }
}
