package com.insta360wear.app.ui.screens

import android.os.SystemClock
import androidx.compose.runtime.*
import com.insta360wear.app.core.camera.attempt
import com.insta360wear.app.core.media.EditDraft
import com.insta360wear.app.core.media.EditDrafts
import com.insta360wear.app.core.media.EditHistory
import com.insta360wear.app.ui.components.rememberStarted
import kotlinx.coroutines.*
import java.io.File

/** Queue on the main thread, serialize the small writes on IO even across editor changes. */
internal object DraftWrites {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var last: Job? = null

    fun enqueue(directory: File, value: EditDraft, report: (Boolean) -> Unit) {
        val previous = last
        last = scope.launch {
            previous?.join()
            val result = attempt { withContext(Dispatchers.IO) { EditDrafts.recoverable(directory, value) } }
            report(result.isSuccess)
        }
    }

    suspend fun awaitPending() { last?.join() }
}

internal class EditSession(private val directory: File, initial: EditDraft) {
    private val history = EditHistory(initial)
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var pending: EditDraft? = null
    private var revision = 0L

    fun observe(draft: EditDraft, enabled: Boolean) {
        if (!enabled) {
            pending = null
            failed = false
        }
        if (history.record(draft, SystemClock.elapsedRealtime())) changed(draft, enabled)
    }

    fun step(redo: Boolean, enabled: Boolean): EditDraft? {
        val next = if (redo) history.redo() else history.undo()
        if (next != null) changed(next, enabled)
        return next
    }

    private fun changed(next: EditDraft, enabled: Boolean) {
        revision++
        canUndo = history.canUndo
        canRedo = history.canRedo
        pending = next.takeIf { enabled && it.hasEdits }
    }

    fun flush() {
        val value = pending ?: return
        val writing = revision
        pending = null
        DraftWrites.enqueue(directory, value) { success ->
            if (writing == revision) {
                failed = !success
                if (!success) pending = value
            }
        }
    }
}

@Composable
internal fun rememberEditSession(
    directory: File, project: List<String>, draft: EditDraft?, enabled: Boolean, showingDrafts: Boolean,
): EditSession? {
    if (draft == null) return null
    val session = remember(directory, project) { EditSession(directory, draft) }
    val active = rememberStarted()
    SideEffect { session.observe(draft, enabled) }
    LaunchedEffect(session, draft, active, showingDrafts, enabled) {
        if (enabled) {
            if (active && !showingDrafts) delay(900)
            session.flush()
        }
    }
    DisposableEffect(session) { onDispose { session.flush() } }
    return session
}
