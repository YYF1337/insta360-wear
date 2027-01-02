package com.insta360wear.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.insta360wear.app.core.camera.attempt
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.*
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.Insta360WearTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class TrackChoice(val source: LocalWork, val stream: VideoStream) {
    val clip get() = stream.clip(source.file)
    val title get() = with(stream) {
        val codec = when (mime) {
            "video/avc" -> "H.264"
            "video/hevc" -> "H.265"
            else -> mime.substringAfter('/')
        }
        "#${index + 1}   ${info.width}×${info.height}   $codec"
    }
    fun validate() {
        val file = source.file
        require(MediaFiles.isMedia(file) && file.length() == source.size && file.lastModified() == source.modified) {
            "Source file changed"
        }
    }
}

internal fun lensChoices(choices: List<TrackChoice>): Pair<TrackChoice, TrackChoice>? {
    val lenses = choices.filter { it.stream.lens }
    if (lenses.size != 2 || !lenses.first().stream.compatible(lenses.last().stream)) return null
    if (choices.map { it.source }.distinct().size > 1 && lenses.first().source == lenses.last().source) return null
    return lenses.first() to lenses.last()
}

/** The original is never repackaged in place. The user chooses a track or a synchronized pair explicitly. */
@Composable
internal fun VideoTrackDialog(
    source: LocalWork, partner: LocalWork?, close: () -> Unit, open: (String) -> Unit,
) {
    val library by LocalLibrary.state.collectAsState()
    var choices by remember { mutableStateOf<List<TrackChoice>?>(null) }
    var swap by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }
    val entries = choices
    val pair = remember(entries) { entries?.let(::lensChoices) }
    val busy = library.processing
    KeepAwake(busy && submitted)
    LaunchedEffect(source, partner) {
        choices = withContext(Dispatchers.IO) {
            listOfNotNull(source, partner).distinct().sortedBy { it.name.lowercase() }.flatMap { work ->
                attempt { VideoEditor.streams(work.file) }.getOrNull().orEmpty().map { TrackChoice(work, it) }
            }
        }
    }
    fun save(first: TrackChoice, second: TrackChoice? = null) {
        if (busy) return
        val reverse = swap
        submitted = true
        LocalLibrary.process { progress ->
            first.validate()
            second?.validate()
            val file = if (second == null) {
                VideoEditor.export(listOf(first.clip), LocalLibrary.directory, !first.stream.aac, progress = progress)
            } else {
                VideoReframer.pair(first.clip, second.clip, LocalLibrary.directory, reverse, progress)
            }
            "Saved to ${file.name}"
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Insta360WearTheme(true) {
            Column(Modifier.fillMaxSize().background(KBg).systemBarsPadding().padding(horizontal = 12.dp)) {
                Row(Modifier.fillMaxWidth().height(46.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Video tracks"), color = KText, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    AlbumAction("Close", KAccent, click = close)
                }
                if (busy) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Processing ${library.progress}%"), color = KText, modifier = Modifier.weight(1f), fontSize = 13.sp)
                        if (submitted) AlbumAction("Cancel", KRed) { LocalLibrary.cancel() }
                    }
                    LinearProgressIndicator(progress = { library.progress / 100f }, modifier = Modifier.fillMaxWidth())
                } else if (submitted && library.message.isNotBlank()) {
                    val msg = library.message
                    if (msg.startsWith("Saved to ")) {
                        val name = msg.removePrefix("Saved to ")
                        if (library.works.any { it.name == name }) KNavRow("Open saved copy", name) { open(name) }
                    } else Text(tr(msg), color = KRed, fontSize = 13.sp)
                }
                LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (entries == null) item { Text(tr("Loading…"), color = KDim) }
                    else if (entries.isEmpty()) item { Text(tr("No readable video tracks. Try the paired LRV."), color = KDim) }
                    else {
                        if (pair != null) item {
                            val side = minOf(pair.first.stream.info.width, 640)
                            val sound = pair.first.stream.aac || pair.second.stream.aac
                            Text(tr("Dual fisheye") + "   ${2 * side}×$side  " + if (sound) "AAC" else tr("Silent"),
                                color = KAccent, fontSize = 14.sp)
                            Text(tr("Combine synchronized square lenses side by side. Choose Dual fisheye to reframe the copy."),
                                color = KDim, fontSize = 12.sp, lineHeight = 16.sp)
                            KToggleRow("Swap lenses", checked = swap, enabled = !busy) { swap = it }
                            KButton("Make dual-lens copy", Modifier.fillMaxWidth(), enabled = !busy) {
                                save(pair.first, pair.second)
                            }
                        }
                        item {
                            KSectionTitle("Extract one track")
                            Text(tr("Copy one video track and compatible AAC into MP4. Other lenses and camera metadata stay in the original."),
                                color = KDim, fontSize = 12.sp, lineHeight = 16.sp)
                            if (pair == null && (partner != null || entries.size > 1)) {
                                Text(tr("Dual preview requires two matching, unrotated square tracks up to 1024 px per lens."),
                                    color = KDim, fontSize = 12.sp, lineHeight = 16.sp)
                            }
                        }
                        items(entries) { choice ->
                            Column(Modifier.fillMaxWidth().background(KPanel).padding(horizontal = 10.dp, vertical = 6.dp)) {
                                Text(choice.source.name, color = KDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(choice.title, color = KText, fontSize = 14.sp)
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(timeLabel(choice.stream.info.durationMs) + "  " + if (choice.stream.aac) "AAC" else tr("Silent"),
                                        color = KDim, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                    if (choice.stream.supported) AlbumAction("Save MP4", KAccent, !busy) { save(choice) }
                                    else Text(tr("Unsupported video track"), color = KRed, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
