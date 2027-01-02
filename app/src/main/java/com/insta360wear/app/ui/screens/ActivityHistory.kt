package com.insta360wear.app.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.insta360wear.app.core.camera.attempt
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.LocalLibrary
import com.insta360wear.app.core.media.MediaFiles
import com.insta360wear.app.core.tools.*
import com.insta360wear.app.ui.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun ActivityHistory(
    directory: File, close: () -> Unit,
    choose: ((TrackRef, SavedActivity) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<TrackRef>?>(null) }
    var current by remember { mutableStateOf<TrackRef?>(null) }
    var data by remember { mutableStateOf<SavedActivity?>(null) }
    var removing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || importing) return@rememberLauncherForActivityResult
        scope.launch {
            message = ""
            importing = true
            try {
                attempt {
                    withContext(Dispatchers.IO) {
                        require(uri.scheme == "content")
                        context.contentResolver.openInputStream(uri)?.use { TrackArchive.importGpx(directory, it) }
                            ?: error("Could not open file")
                    }
                }.onSuccess { ref ->
                    list = withContext(Dispatchers.IO) { TrackArchive.list(directory) }
                    current = ref
                }.onFailure { message = "Use a GPX file with timed track points, up to 16 MiB" }
            } finally { importing = false }
        }
    }
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM) }
    fun back() {
        if (current == null) close()
        else { current = null; data = null; message = "" }
    }
    LaunchedEffect(directory) { list = withContext(Dispatchers.IO) { TrackArchive.list(directory) } }
    LaunchedEffect(current) {
        data = null
        message = ""
        val ref = current ?: return@LaunchedEffect
        attempt { withContext(Dispatchers.IO) { TrackArchive.read(directory, ref) } }
            .onSuccess { data = it }.onFailure { message = "Saved activity unavailable" }
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val selected = current
        val loaded = data
        if (selected == null) PageShell("Saved activities", ::back, scrollable = false) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val history = list
                item {
                    KButton(if (importing) "Loading…" else "Import GPX", Modifier.fillMaxWidth(), !importing) {
                        // Some Android providers classify .gpx as text/plain or application/octet-stream.
                        runCatching { picker.launch(arrayOf("*/*")) }.onFailure { message = "No file picker" }
                    }
                    if (message.isNotBlank()) Text(tr(message), color = KRed, fontSize = 12.sp, lineHeight = 16.sp)
                }
                if (history == null) item { CircularProgressIndicator(Modifier.size(24.dp)) }
                else if (history.isEmpty()) item {
                    Text(tr("Record an activity on the watch or import GPX. The track stays on this device."),
                        color = KDim, fontSize = 13.sp, lineHeight = 18.sp)
                } else items(history, key = { it.name }) { ref ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(KPanel)
                        .clickable(enabled = !importing) { current = ref }.padding(12.dp)) {
                        val recorded = ref.name.removePrefix("Track_").takeWhile { it.isDigit() }.toLongOrNull()
                        Text(format.format(Date(recorded ?: ref.modified)), color = KText, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("GPX  ·  ${MediaFiles.formatSize(ref.bytes)}", color = KDim, fontSize = 12.sp)
                    }
                }
            }
        } else PageShell("Activity", ::back) {
            if (message.isNotBlank()) Text(tr(message), color = KRed, fontSize = 13.sp)
            if (loaded != null) {
                val stats = loaded.stats
                Text(format.format(Date(loaded.timeline.startMs)), color = KText, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                loaded.route?.let { RouteMap(it) }
                if (choose != null) {
                    KButton("Use this activity", Modifier.fillMaxWidth(), enabled = stats.samples > 1) {
                        choose(selected, loaded)
                        close()
                    }
                }
                KKeyValueRow("Distance", String.format(Locale.US, "%.2f km", stats.distanceM / 1000))
                KKeyValueRow("Active time", timeLabel(stats.elapsedMs))
                KKeyValueRow("Top speed", String.format(Locale.US, "%.1f km/h", stats.maxSpeedKmh))
                KKeyValueRow("Fix count", stats.samples.toString())
                if (choose == null) {
                    Text(tr("GPX contains precise locations and times."), color = KDim, fontSize = 12.sp, lineHeight = 16.sp)
                    KButton("Share GPX", Modifier.fillMaxWidth()) {
                        runCatching {
                            val file = TrackArchive.file(directory, selected)
                            context.startActivity(Intent.createChooser(LocalLibrary.share(file, "application/gpx+xml"), null))
                        }.onFailure { message = "No sharing app available" }
                    }
                }
            } else if (message.isBlank()) CircularProgressIndicator(Modifier.size(24.dp))
            if (choose == null) KButton("Delete", Modifier.fillMaxWidth(), danger = true) { removing = true }
        }
    }
    if (removing) current?.let { ref ->
        KConfirmDialog("Delete saved activity?", "This removes the GPX file and its data from linked drafts.",
            "Delete", true, {
                scope.launch {
                    val ok = attempt { withContext(Dispatchers.IO) { TrackArchive.delete(directory, ref) } }.getOrDefault(false)
                    if (ok) {
                        list = list.orEmpty() - ref
                        back()
                    } else message = "Delete failed"
                }
            }, { removing = false })
    }
}
