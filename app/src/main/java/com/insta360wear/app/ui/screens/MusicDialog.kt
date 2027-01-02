package com.insta360wear.app.ui.screens

import android.media.MediaPlayer
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.insta360wear.app.core.camera.attempt
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.*
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.LocalAppPalette
import kotlinx.coroutines.*
import java.io.File
import kotlin.math.roundToInt

@Composable
internal fun MusicDialog(
    directory: File, clip: VideoClip, initial: Soundtrack?, speed: Float, originalAvailable: Boolean,
    close: () -> Unit, apply: (Soundtrack?) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val active = rememberStarted()
    val accent = LocalAppPalette.current.accentText
    var library by remember { mutableStateOf<List<Song>?>(null) }
    var draft by rememberSaveable { mutableStateOf(initial) }
    var choosing by rememberSaveable { mutableStateOf(initial == null) }
    var importing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Song?>(null) }
    var message by remember { mutableStateOf("") }
    var playback by remember { mutableStateOf<Job?>(null) }
    var ready by remember { mutableStateOf(false) }
    val mixing = playback != null
    val canKeep = originalAvailable && speed == 1f

    LaunchedEffect(directory) { library = withContext(Dispatchers.IO) { SoundLibrary.list(directory) } }
    LaunchedEffect(active) { if (!active) playback?.cancel() }
    fun choose(song: Song) {
        draft = draft?.takeIf { it.song == song } ?: Soundtrack(song)
        choosing = false
        message = ""
    }
    fun back() {
        playback?.cancel()
        if (choosing && draft != null) { choosing = false; message = "" } else close()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || importing) return@rememberLauncherForActivityResult
        importing = true
        message = ""
        scope.launch {
            try {
                attempt {
                    withContext(Dispatchers.IO) {
                        require(uri.scheme == "content")
                        val resolver = ctx.contentResolver
                        val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
                        val name = resolver.query(uri, columns, null, null, null)?.use { rows ->
                            if (!rows.moveToFirst()) return@use null
                            val size = rows.getColumnIndex(OpenableColumns.SIZE)
                            if (size >= 0 && !rows.isNull(size)) require(rows.getLong(size) <= Song.MAX_BYTES)
                            val title = rows.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (title >= 0) rows.getString(title) else null
                        }
                        resolver.openInputStream(uri)?.use { SoundLibrary.import(directory, name ?: "Audio", it) }
                            ?: error("Could not open file")
                    }
                }.onSuccess {
                    library = listOf(it) + library.orEmpty()
                    choose(it)
                }.onFailure { message = "Choose playable mono or stereo audio up to 32 MiB and 15 minutes." }
            } finally { importing = false }
        }
    }
    fun listen(mix: Soundtrack) {
        if (mixing) { playback?.cancel(); return }
        ready = false
        message = ""
        playback = scope.launch(start = CoroutineStart.LAZY) {
            try {
                attempt {
                    val temp = File.createTempFile("preview-", ".m4a", ctx.cacheDir)
                    try {
                        withContext(Dispatchers.IO) {
                            AudioMixer.render(temp, clip, MusicInput(directory, mix), speed, canKeep, preview = true)
                        }
                        ready = true
                        listenToMix(temp)
                    } finally { temp.delete() }
                }.onFailure { message = "Cannot mix this audio" }
            } finally {
                ready = false
                playback = null
            }
        }
        playback?.start()
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val mix = draft
        if (choosing || mix == null) PageShell("Music", ::back, scrollable = false) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    KButton(if (importing) "Loading…" else "Import audio", Modifier.fillMaxWidth(), !importing && library != null) {
                        runCatching { picker.launch(arrayOf("audio/*")) }.onFailure { message = "No file picker" }
                    }
                    Text(tr("Choose playable mono or stereo audio up to 32 MiB and 15 minutes."),
                        color = KDim, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(vertical = 6.dp))
                    if (message.isNotEmpty()) Text(tr(message), color = KRed, fontSize = 12.sp)
                }
                items(library.orEmpty(), key = { it.name }) { song ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable(enabled = !importing) { choose(song) }.padding(vertical = 8.dp)) {
                            Text(song.label, color = KText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(timeLabel(song.durationMs) + "  ·  " + MediaFiles.formatSize(song.bytes),
                                color = KDim, fontSize = 12.sp)
                        }
                        if (song == initial?.song) {
                            Text(tr("In use"), color = accent, fontSize = 13.sp, modifier = Modifier.padding(9.dp))
                        } else AlbumAction("Delete", KRed, !importing) { removing = song }
                    }
                }
            }
        } else PageShell("Music", ::back) {
            val available = library?.contains(mix.song) == true
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(mix.song.label, color = KText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                AlbumAction("Change", accent, !mixing) { choosing = true; message = "" }
                AlbumAction("Remove", KRed, !mixing) { apply(null) }
            }
            if (library != null && !available) Text(tr("Music file unavailable"), color = KRed, fontSize = 13.sp)
            if (message.isNotEmpty()) Text(tr(message), color = KRed, fontSize = 12.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val label = if (!mixing) "Preview mix" else if (ready) "Stop" else "Cancel"
                KButton(label, Modifier.weight(1.25f), available && active) { listen(mix) }
                KButton("Apply", Modifier.weight(1f), available && !mixing) { apply(mix) }
            }
            Text(tr(if (mixing && !ready) "Mixing…" else "Listen to the first 8 seconds of the mix."),
                color = KDim, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(vertical = 6.dp))
            if (!available) return@PageShell
            val last = mix.song.durationMs - 500
            Text(tr("Music start") + "   " + preciseTime(mix.offsetMs) + " / " + preciseTime(mix.song.durationMs),
                color = KText, fontSize = 13.sp)
            if (last > 0) Slider(value = mix.offsetMs.toFloat(), valueRange = 0f..last.toFloat(), enabled = !mixing,
                onValueChange = { draft = mix.copy(offsetMs = it.toLong().coerceIn(0, last)) })
            Volume("Music volume", mix.music, 1, !mixing) { draft = mix.copy(music = it) }
            if (canKeep) Volume("Original sound", mix.original, 0, !mixing) { draft = mix.copy(original = it) }
            else Text(tr("Only music will play in this export."), color = KDim, fontSize = 12.sp, lineHeight = 16.sp)
            KToggleRow("Loop music", checked = mix.loop, enabled = !mixing) { draft = mix.copy(loop = it) }
            KToggleRow("Fade music in and out", checked = mix.fade, enabled = !mixing) { draft = mix.copy(fade = it) }
        }
    }
    removing?.let { song ->
        KConfirmDialog("Delete music?", "This removes the watch copy. Drafts that use it will need another track.",
            "Delete", true, {
                scope.launch {
                    val deleted = attempt { withContext(Dispatchers.IO) { SoundLibrary.delete(directory, song) } }.getOrDefault(false)
                    if (deleted) {
                        library = library.orEmpty() - song
                        if (draft?.song == song) draft = null
                    } else message = "Delete failed"
                }
            }, { removing = null })
    }
}

@Composable
private fun Volume(title: String, value: Int, minimum: Int, enabled: Boolean, change: (Int) -> Unit) {
    Text(tr(title) + "   $value%", color = KText, fontSize = 13.sp)
    Slider(value = value.toFloat(), valueRange = minimum.toFloat()..100f, enabled = enabled,
        onValueChange = { change(it.roundToInt().coerceIn(minimum, 100)) })
}

private suspend fun listenToMix(file: File) {
    val player = MediaPlayer()
    val completed = CompletableDeferred<Boolean>()
    try {
        player.setOnCompletionListener { completed.complete(true) }
        player.setOnErrorListener { _, _, _ -> completed.complete(false); true }
        withContext(Dispatchers.IO) {
            player.setDataSource(file.absolutePath)
            player.prepare()
        }
        currentCoroutineContext().ensureActive()
        player.start()
        check(withTimeoutOrNull(12000) { completed.await() } == true)
    } finally {
        player.release()
    }
}
