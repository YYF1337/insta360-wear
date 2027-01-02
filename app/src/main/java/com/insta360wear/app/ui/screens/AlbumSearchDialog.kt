package com.insta360wear.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.DeviceUiState
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.AlbumSearch
import com.insta360wear.app.core.media.AlbumIndex
import com.insta360wear.app.core.media.DownloadMark
import com.insta360wear.app.ui.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun AlbumSearchDialog(
    index: AlbumIndex<AlbumItem>?, camera: DeviceUiState?, downloading: Boolean, copies: Set<String>,
    initial: AlbumSearch, close: () -> Unit, apply: (AlbumSearch) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf(initial) }
    var typing by remember { mutableStateOf(false) }
    val marked = if (camera == null || query.mark == DownloadMark.ANY) emptySet() else copies
    val criteria = remember(query.text, query.mark) { query.copy(day = null) }
    val started = rememberStarted()
    val media = if (camera != null) CameraManager.media else null
    DisposableEffect(started, media) {
        onDispose { media?.stopScan() }
    }
    val results by produceState<Map<String, Int>?>(null, index, criteria, marked) {
        value = null
        if (index != null) value = withContext(Dispatchers.Default) { index.counts(criteria, marked) }
    }
    val counts = results.orEmpty()
    val total = counts.values.sum()
    val days = remember(counts, query.day) { (listOfNotNull(query.day) + counts.keys).distinct().sortedDescending() }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        fun endInput() {
            if (typing) {
                focus.clearFocus()
                keyboard?.hide()
                typing = false
            }
        }
        PageShell("Find works", close, scrollable = false) {
            Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 12.dp)) {
                LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    item {
                        // Some watch IMEs occupy the whole screen if an editable field exists on entry.
                        if (!typing) {
                            Text(query.text.ifBlank { tr("Name, date or number") },
                                color = if (query.text.isBlank()) KDim else KText, fontSize = 14.sp,
                                modifier = Modifier.fillMaxWidth().background(KPanelHigh, RoundedCornerShape(12.dp))
                                    .clickable { typing = true }.padding(horizontal = 12.dp, vertical = 12.dp))
                        } else {
                            val request = remember { FocusRequester() }
                            OutlinedTextField(query.text, onValueChange = { raw ->
                                query = query.copy(text = raw.filterNot(Char::isISOControl).take(80).trimEnd { it.isHighSurrogate() })
                            }, label = { Text(tr("Name, date or number"), fontSize = 12.sp) },
                                singleLine = true, modifier = Modifier.fillMaxWidth().focusRequester(request),
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None,
                                    autoCorrectEnabled = false, imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { endInput() }))
                            LaunchedEffect(request) { request.requestFocus(); keyboard?.show() }
                        }
                    }
                    if (camera != null) item {
                        OptionChips(mapOf(0 to "All", 1 to "Downloaded", 2 to "Unmarked"), query.mark.ordinal,
                            compact = true) { endInput(); query = query.copy(mark = DownloadMark.entries[it]) }
                        if (camera.filesHaveMore) {
                            val count = camera.fileScanCount ?: camera.files.size
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (camera.filesTotal > count) "$count / ${camera.filesTotal}" else count.toString(),
                                    color = KText, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                if (camera.fileScanCount != null) {
                                    AlbumAction("Stop loading", KAccent) { CameraManager.stopFileScan() }
                                } else AlbumAction("Load more pages", KAccent,
                                    !camera.filesLoading && !downloading && camera.canChangeMode && started) {
                                    endInput()
                                    CameraManager.scanFilePages()
                                }
                            }
                            Text(tr("Search covers loaded pages. Load up to 100 more at a time."),
                                fontSize = 12.sp, lineHeight = 16.sp, color = KDim)
                            if (camera.fileMessage.isNotBlank()) Text(tr(camera.fileMessage), color = KDim, fontSize = 12.sp)
                        }
                    }
                    item {
                        Text(tr("Grouped LRV files are shown separately in results."), color = KDim,
                            fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(vertical = 3.dp))
                        DayRow(tr("All dates"), total, query.day == null) { endInput(); query = query.copy(day = null) }
                    }
                    items(days, key = { "day:$it" }) { date ->
                        DayRow(date.ifEmpty { tr("No date") }, counts[date] ?: 0, query.day == date) {
                            endInput()
                            query = query.copy(day = if (date == query.day) null else date)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 46.dp), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    AlbumAction("Clear", KDim, query.active) { endInput(); query = AlbumSearch() }
                    val value = query.day?.let { counts[it] ?: 0 } ?: total
                    Text(if (results == null) "…" else value.toString(), color = KText, fontSize = 13.sp)
                    AlbumAction("Apply", KAccent, index != null) { endInput(); apply(query.copy(text = query.text.trim())) }
                }
            }
        }
    }
}

@Composable
private fun DayRow(label: String, count: Int, selected: Boolean, click: () -> Unit) {
    val color = if (selected) Color.Black else KText
    Row(Modifier.fillMaxWidth().background(if (selected) KAccent else KPanel, RoundedCornerShape(10.dp))
        .clickable(onClick = click).heightIn(min = 40.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = color, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(count.toString(), color = color, fontSize = 12.sp)
    }
}
