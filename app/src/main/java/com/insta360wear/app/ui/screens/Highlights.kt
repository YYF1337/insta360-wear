package com.insta360wear.app.ui.screens

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.data.SettingsPrefs
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.HighlightStore
import com.insta360wear.app.core.media.Highlights
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.Insta360WearTheme
import com.insta360wear.app.ui.theme.LocalAppPalette
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal val LocalHighlightStore = staticCompositionLocalOf<HighlightStore?> { null }

@Composable
private fun rememberStore(): HighlightStore {
    val context = LocalContext.current
    return LocalHighlightStore.current ?: remember(context) { HighlightStore(context) }
}

@Composable
internal fun HighlightButton(start: Long, enabled: Boolean) {
    val store = rememberStore()
    val root = LocalView.current
    var saved by remember(start) { mutableStateOf(store.read(start)) }
    val full = saved.points.size >= Highlights.LIMIT
    Row(Modifier.fillMaxHeight().padding(vertical = 2.dp).clip(RoundedCornerShape(28.dp))
        .background(Color(0x99000000)).clickable(enabled = enabled && !full) {
            val state = AppState.state.value
            val since = state.recordingSince ?: return@clickable
            if (!state.recording || state.busy || state.recordingStartedAt != start || !Highlights.supports(state.mode)) return@clickable
            val next = saved.withPoint(SystemClock.elapsedRealtime() - since) ?: return@clickable
            store.save(next)
            saved = next
            if (SettingsPrefs.state.value.haptics) root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Star, null, tint = OColors.Yellow, modifier = Modifier.size(18.dp))
        Text(tr(if (full) "Mark limit reached" else "Mark highlight"), color = Color.White,
            fontSize = 13.sp, modifier = Modifier.padding(horizontal = 6.dp))
        saved.points.lastOrNull()?.let {
            Text("#${saved.points.size}  " + preciseTime(it), color = OColors.Yellow, fontSize = 12.sp)
        }
    }
}

@Composable
internal fun HighlightAction(
    duration: Long, enabled: Boolean, select: (time: Long, range: LongRange?) -> Unit,
) {
    val store = rememberStore()
    var entries by remember(store) { mutableStateOf(store.list()) }
    if (entries.isEmpty()) return
    var show by remember { mutableStateOf(false) }
    AlbumAction("Highlights", LocalAppPalette.current.accentText, enabled && duration > 0) { show = true }
    if (show) HighlightPicker(entries, duration, close = { show = false }, delete = {
        store.remove(it)
        entries = store.list()
        if (entries.isEmpty()) show = false
    }) { time, range ->
        show = false
        select(time, range)
    }
}

@Composable
private fun HighlightPicker(
    entries: List<Highlights>, duration: Long, close: () -> Unit, delete: (Highlights) -> Unit,
    select: (time: Long, range: LongRange?) -> Unit,
) {
    var chosen by remember(entries) { mutableStateOf(entries.first()) }
    var confirm by remember { mutableStateOf(false) }
    val format = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd  HH:mm:ss").withZone(ZoneId.systemDefault()) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Insta360WearTheme(true) {
            Column(Modifier.fillMaxSize().background(KBg).systemBarsPadding().padding(horizontal = 10.dp)) {
                Row(Modifier.fillMaxWidth().height(46.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Highlights"), color = KText, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    AlbumAction("Close", KAccent, click = close)
                }
                LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 12.dp)) {
                    item {
                        Text(tr("Choose a recording by watch time. Marks are estimates. Check the frame before saving."),
                            color = KDim, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                    entries.forEach { entry ->
                        item(key = entry.startedAt) {
                            Row(Modifier.fillMaxWidth().padding(top = 6.dp).background(KPanel, RoundedCornerShape(12.dp))
                                .clickable { chosen = entry }.padding(horizontal = 10.dp).heightIn(min = 46.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(format.format(Instant.ofEpochMilli(entry.startedAt)) + "  ·  " + entry.points.size,
                                    color = if (chosen == entry) KAccent else KText, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                if (chosen == entry) AlbumAction("Delete", KRed) { confirm = true }
                            }
                        }
                        if (chosen == entry) items(entry.points) { point ->
                            val valid = point in 0 until duration
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).heightIn(min = 44.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("★ " + preciseTime(point), color = if (valid) KText else KDim, fontSize = 14.sp)
                                if (valid) {
                                    AlbumAction("Jump", KAccent) { select(point, null) }
                                    AlbumAction("Trim around", KAccent) { select(point, Highlights.around(point, duration)) }
                                } else Text(tr("Outside video"), color = KDim, fontSize = 12.sp, modifier = Modifier.padding(start = 10.dp))
                            }
                        }
                    }
                }
            }
            if (confirm) KConfirmDialog("Delete marks?", "Only these watch marks will be removed. Videos stay unchanged.",
                "Delete", true, onConfirm = { confirm = false; delete(chosen) }, onDismiss = { confirm = false })
        }
    }
}
