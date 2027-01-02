package com.insta360wear.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.insta360wear.app.core.camera.attempt
import com.insta360wear.app.core.data.SettingsPrefs
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.EditDraft
import com.insta360wear.app.core.media.EditDrafts
import com.insta360wear.app.core.media.LocalWork
import com.insta360wear.app.ui.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

@Composable
internal fun DraftDialog(
    directory: File, available: List<LocalWork>, canSave: Boolean,
    create: () -> EditDraft, restore: (EditDraft, List<LocalWork>) -> Unit, close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<EditDrafts.Entry>?>(null) }
    var removing by remember { mutableStateOf<EditDrafts.Entry?>(null) }
    var opening by remember { mutableStateOf<EditDrafts.Entry?>(null) }
    var message by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM) }
    val latest by rememberUpdatedState(available)
    val settings by SettingsPrefs.state.collectAsState()
    LaunchedEffect(directory) {
        DraftWrites.awaitPending()
        entries = withContext(Dispatchers.IO) { EditDrafts.list(directory) }
    }
    fun load(entry: EditDrafts.Entry) {
        if (saving) return
        saving = true
        scope.launch {
            val draft = attempt { withContext(Dispatchers.IO) { EditDrafts.load(directory, entry.file) } }.getOrNull()
            val works = draft?.resolve(latest)
            saving = false
            when {
                draft == null -> message = "Cannot open this draft"
                works == null -> message = "A source file was changed or removed"
                else -> {
                    restore(draft, works)
                    close()
                }
            }
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PageShell("Drafts", close, scrollable = false) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (canSave) item {
                    KButton("Save Draft", Modifier.fillMaxWidth(), enabled = !saving && entries != null) {
                        saving = true
                        scope.launch {
                            val result = attempt {
                                val draft = create()
                                withContext(Dispatchers.IO) {
                                    EditDrafts.save(directory, draft)
                                    EditDrafts.list(directory)
                                }
                            }
                            result.onSuccess { entries = it }
                            saving = false
                            message = if (result.isSuccess) "Draft saved" else "Cannot save this draft"
                        }
                    }
                }
                item {
                    Text(tr("Drafts keep edit settings on this watch. Keep the original files."),
                        color = KDim, fontSize = 12.sp, lineHeight = 16.sp)
                }
                item {
                    KToggleRow("Auto-save edits", "Keep the latest edit for up to eight projects.", settings.autoDrafts) { on ->
                        SettingsPrefs.update { it.copy(autoDrafts = on) }
                    }
                }
                if (message.isNotBlank()) item {
                    Text(tr(message), color = if (message == "Draft saved") KText else KRed,
                        fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
                val saved = entries
                if (saved == null) item { CircularProgressIndicator(Modifier.size(24.dp)) }
                else if (saved.isEmpty()) item {
                    Text(tr("No saved drafts yet. Save a project from the editor."), color = KDim, fontSize = 13.sp)
                } else items(saved, key = { it.file.name }) { entry ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable(enabled = !saving) {
                            if (canSave) opening = entry else load(entry)
                        }.padding(vertical = 10.dp)) {
                            if (entry.automatic) Text(tr("Auto-saved"), color = KDim, fontSize = 12.sp)
                            Text(entry.first ?: tr("Cannot open this draft"), color = KText, fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val count = if (entry.count > 1) "  +${entry.count - 1}" else ""
                            Text(format.format(Date(entry.modified)) + count, color = KDim, fontSize = 12.sp)
                        }
                        AlbumAction("Delete", KRed, !saving) { removing = entry }
                    }
                }
            }
        }
    }
    opening?.let { entry ->
        KConfirmDialog("Open draft?", "The current edit will be replaced. Original files stay unchanged.",
            "Open", false, { load(entry) }, { opening = null })
    }
    removing?.let { entry ->
        KConfirmDialog("Delete draft?", "Only the saved edit settings will be removed.", "Delete", true, {
            saving = true
            scope.launch {
                val ok = attempt { withContext(Dispatchers.IO) { EditDrafts.delete(directory, entry) } }.getOrDefault(false)
                if (ok) entries = entries.orEmpty() - entry
                message = if (ok) "" else "Delete failed"
                saving = false
            }
        }, { removing = null })
    }
}
