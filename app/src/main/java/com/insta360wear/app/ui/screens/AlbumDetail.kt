package com.insta360wear.app.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.saveable.rememberSaveable
import com.insta360wear.app.core.preview.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.*
import com.insta360wear.app.ui.components.*
import java.util.Locale

@Composable
internal fun AlbumDetail(
    item: AlbumItem, onClose: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, canDelete: Boolean,
    proxy: AlbumItem? = null, onOpenCopy: (AlbumItem) -> Unit = {},
    position: Int = 0, total: Int = 1, move: (Int) -> Unit = {},
    localCopies: Map<String, LocalWork> = emptyMap(), onLocalCopy: (String) -> Unit = {},
    pairedLens: AlbumItem? = null,
    expanded: MutableState<Boolean> = rememberSaveable { mutableStateOf(false) },
) {
    var fullscreen by expanded
    val downloads by CameraManager.downloads.collectAsState()
    val local = item as? AlbumItem.Local
    val library by LocalLibrary.state.collectAsState()
    val downloaded = localCopies[item.key]
    var preferProxy by rememberSaveable(item.key) { mutableStateOf(proxy != null) }
    val useProxy = item.video && preferProxy && proxy != null
    val source = if (useProxy) requireNotNull(proxy) else item
    // A download completing while a clip is playing must not tear down its decoder.
    val playback = remember(source.key) {
        localCopies[source.key]?.let { AlbumItem.Local(it) } ?: source
    }
    var savingStill by remember { mutableStateOf(false) }
    var frame by rememberSaveable(playback.key) { mutableStateOf(Reframe()) }
    val timeline = remember(playback.key) { Playhead() }
    var cutting by remember(playback.key) { mutableStateOf<LongRange?>(null) }
    val clip = cutting
    val savingClip = downloads.clipProgress != null && downloads.uri == playback.key
    val square = isSquareSource(timeline.ratio)
    val canReframe = (canProject(timeline.ratio) || square) && !timeline.fallback
    var controls by rememberSaveable(playback.key) { mutableStateOf(false) }
    var trackPicker by remember(item.key) { mutableStateOf(false) }
    if (trackPicker && local != null) {
        VideoTrackDialog(local.work, (pairedLens as? AlbumItem.Local)?.work, { trackPicker = false }) {
            trackPicker = false
            onLocalCopy(it)
        }
        return
    }
    val swipe: ((Int) -> Unit)? = if (total > 1 && position >= 0 && !frame.active && clip == null) {
        { delta -> if (position + delta in 0 until total) move(delta) }
    } else null
    fun back() {
        when {
            fullscreen -> fullscreen = false
            cutting != null -> cutting = null
            else -> onClose()
        }
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
            if (!fullscreen) Row(Modifier.fillMaxWidth().height(46.dp).padding(start = 4.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Close, tr("Close"), tint = Color.White, modifier = Modifier.size(44.dp).clickable { back() }.padding(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (clip == null) item.name else source.name, color = Color.White, maxLines = 1, fontSize = 13.sp, overflow = TextOverflow.Ellipsis)
                    val size = if (local != null) MediaFiles.formatSize(local.work.size) else ""
                    val count = if (total > 1 && position >= 0) "${position + 1} / $total  " else ""
                    val sourceLabel = when {
                        useProxy -> tr("LRV preview")
                        proxy != null -> tr("Original video")
                        else -> ""
                    }
                    val info = listOf(count.trim(), sourceLabel, size).filter { it.isNotBlank() }.joinToString("  ·  ")
                    if (info.isNotEmpty()) Text(info, color = if (useProxy) KAccent else KDim, fontSize = 11.sp, maxLines = 1)
                }
                if (canReframe && clip == null) {
                    AlbumAction(if (square) "Dewarp" else "360°", if (frame.active || controls) KAccent else Color.White) { controls = !controls }
                }
                if (local != null) Icon(if (local.work.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    tr("Favorites"), tint = if (local.work.favorite) KAccent else Color.White,
                    modifier = Modifier.size(42.dp).clickable { LocalLibrary.toggleFavorite(local.work) }.padding(10.dp))
            }
            val change: (Reframe) -> Unit = { frame = it }
            Box(Modifier.fillMaxWidth().weight(1f).clipToBounds(), contentAlignment = Alignment.Center) {
                key(playback.key) {
                    if (savingClip) {
                        KeepAwake(true)
                        CircularProgressIndicator(progress = { (downloads.percent ?: 0) / 100f }, color = KAccent)
                    } else if (item.video) VideoPlayer(playback, Modifier.fillMaxSize(), timeline,
                        if (clip == null) frame else Reframe(), change, trim = clip, editing = clip != null,
                        showControls = !fullscreen, onBrowse = swipe)
                    else ZoomPhoto(playback, timeline, frame, change, swipe) { fullscreen = !fullscreen }
                }
                if (fullscreen) {
                    Icon(Icons.Filled.Close, tr("Exit full screen"), tint = Color.White,
                        modifier = Modifier.align(Alignment.TopStart).padding(4.dp).size(42.dp)
                            .background(Color(0x88000000), androidx.compose.foundation.shape.CircleShape)
                            .clickable { fullscreen = false }.padding(10.dp))
                }
            }
            if (fullscreen) return@Column
            if (clip != null) {
                RemoteClipControls(source, timeline, clip, { cutting = it }, save = {
                    CameraManager.saveClip(source.key, clip)
                    cutting = null
                }, close = { cutting = null })
                return@Column
            }
            if (controls && canReframe) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                    FrameControls(frame, change, single = square)
                }
            }
            if (timeline.fallback) Text(tr("Projection unavailable"), color = KDim, fontSize = 12.sp)
            if (local != null && library.processing) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Processing ${library.progress}%"), color = Color.White,
                        modifier = Modifier.weight(1f).padding(start = 10.dp), fontSize = 12.sp)
                    AlbumAction("Cancel", KAccent) { LocalLibrary.cancel() }
                }
            }
            if (savingStill && !library.processing && library.message.isNotEmpty()) {
                Text(tr(library.message), color = KAccent, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp).clickable { savingStill = false })
            }
            if (local == null && (downloads.running || downloads.message.isNotBlank())) DownloadRow(downloads)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (total > 1 && position >= 0) {
                    Icon(Icons.Filled.KeyboardArrowLeft, tr("Previous"), tint = if (position > 0) KAccent else KDim,
                        modifier = Modifier.size(38.dp).clickable(enabled = position > 0) { move(-1) }.padding(6.dp))
                    Icon(Icons.Filled.KeyboardArrowRight, tr("Next"), tint = if (position < total - 1) KAccent else KDim,
                        modifier = Modifier.size(38.dp).clickable(enabled = position < total - 1) { move(1) }.padding(6.dp))
                }
                if (proxy != null) {
                    AlbumAction(if (useProxy) "Play original" else "Play LRV", KAccent) { preferProxy = !preferProxy }
                    AlbumAction("Open proxy", KAccent) { onOpenCopy(proxy) }
                }
                if (downloaded != null) AlbumAction("Open local copy", KAccent) { onLocalCopy(downloaded.name) }
                if (local != null && item.video && !MediaFiles.editableVideo(item.name)) {
                    AlbumAction("Video tracks", KAccent, !library.processing) { trackPicker = true }
                }
                if (pairedLens is AlbumItem.Remote && item is AlbumItem.Remote &&
                    (downloaded == null || pairedLens.key !in localCopies)) {
                    AlbumAction("Download lens pair", KAccent, !downloads.running) {
                        CameraManager.downloadFiles(listOf(item.key, pairedLens.key))
                    }
                }
                downloads.savedClip?.takeIf { downloads.clipSource == source.key && library.works.any { w -> w.name == it } }?.let {
                    AlbumAction("Open saved clip", KAccent) { onLocalCopy(it) }
                }
                if (playback is AlbumItem.Remote && item.video && MediaFiles.editableVideo(source.name) &&
                    timeline.ready && timeline.durationMs >= 500L) {
                    AlbumAction("Save clip", KAccent, !downloads.running) {
                        cutting = Highlights.around(timeline.position.coerceIn(0L, timeline.durationMs - 1), timeline.durationMs)
                        controls = false
                    }
                }
                if (item.video && timeline.ready && !timeline.fallback) {
                    AlbumAction("Save frame", KAccent, !library.processing) {
                        val screen = timeline.screen ?: return@AlbumAction
                        savingStill = true
                        LocalLibrary.process {
                            val file = FrameGrab.save(screen, LocalLibrary.directory)
                            "Saved to ${file.name}"
                        }
                    }
                }
                AlbumAction("View full screen", KAccent) { fullscreen = true }
                if (local != null) {
                    if (!item.video || MediaFiles.editableVideo(item.name)) AlbumAction("Edit", KAccent, click = onEdit)
                    if (item.video && MediaFiles.editableVideo(item.name)) {
                        AlbumAction("Video tracks", KAccent, !library.processing) { trackPicker = true }
                    }
                    LocalExportActions(listOf(local.work), !library.processing, original = useProxy) { savingStill = true }
                } else {
                    val download = when {
                        downloaded != null -> "Download again"
                        useProxy -> "Download original"
                        else -> "Download"
                    }
                    AlbumAction(download, KAccent, !downloads.running) {
                        CameraManager.downloadFiles(listOf(item.key), anotherCopy = downloaded != null)
                    }
                }
                AlbumAction(if (useProxy) "Delete original" else "Delete", OColors.Red, canDelete, onDelete)
            }
        }
    }
}

@Composable
private fun RemoteClipControls(
    source: AlbumItem, timeline: Playhead, range: LongRange, set: (LongRange) -> Unit, save: () -> Unit, close: () -> Unit,
) {
    val duration = timeline.durationMs
    val time = timeline.position
    val ready = timeline.ready && !timeline.playing
    var seek by remember { mutableLongStateOf(range.first) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
        Text((if (source.proxy) "LRV" else "MP4") + "   " + preciseTime(range.first) + " – " + preciseTime(range.last),
            color = KAccent, fontSize = 13.sp)
        RangeSlider(value = range.first.toFloat()..range.last.toFloat(), valueRange = 0f..duration.toFloat(),
            enabled = ready, onValueChange = { value ->
                val start = value.start.toLong().coerceAtLeast(0)
                val end = value.endInclusive.toLong().coerceAtMost(duration)
                if (end - start >= 500) {
                    seek = if (range.first != start) start else end - 50
                    set(start..end)
                }
            }, onValueChangeFinished = { timeline.seek(seek) })
        Text(tr(if (timeline.playing) "Pause to adjust the clip" else "Saves from the previous keyframe without view edits."),
            color = OColors.White80, fontSize = 12.sp, lineHeight = 16.sp)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AlbumAction("Cancel", click = close)
            AlbumAction("Set in", KAccent, ready && time <= range.last - 500) { set(time..range.last) }
            AlbumAction("Set out", KAccent, ready && time >= range.first + 500) { set(range.first..time) }
            HighlightAction(duration, ready) { ms, section ->
                section?.let(set)
                timeline.seek(ms)
            }
            AlbumAction(if (source.proxy) "Save LRV clip" else "Save MP4 clip", KAccent, ready, save)
        }
    }
}

@Composable
private fun ZoomPhoto(item: AlbumItem, timeline: Playhead, frame: Reframe, change: (Reframe) -> Unit,
    browse: ((Int) -> Unit)?, toggle: () -> Unit) {
    var photo by remember(item.key) { mutableStateOf(MediaPreview.cached(item.key)) }
    var loading by remember(item.key) { mutableStateOf(true) }
    LaunchedEffect(item.key) {
        photo = item.bitmap(1280) ?: photo
        photo?.let { timeline.ratio = it.width.toFloat() / it.height }
        loading = false
    }
    var zoom by remember(item.key) { mutableFloatStateOf(1f) }
    var pan by remember(item.key) { mutableStateOf(Offset.Zero) }
    val tap by rememberUpdatedState(toggle)
    photo?.let { source ->
        if (frame.active && !timeline.fallback) Photo360(source, Modifier.fillMaxSize(), frame, change) { timeline.fallback = true }
        else {
            val aspect = source.width.toFloat() / source.height
            fun bounded(point: Offset, w: Float, h: Float): Offset {
                // Clamp against the image, excluding the fitted empty space around it.
                val x = ((minOf(w, h * aspect) * zoom - w) / 2).coerceAtLeast(0f)
                val y = ((minOf(h, w / aspect) * zoom - h) / 2).coerceAtLeast(0f)
                return Offset(point.x.coerceIn(-x, x), point.y.coerceIn(-y, y))
            }
            fun transform(w: Int, h: Int, where: Offset, delta: Offset, scale: Float) {
                val old = zoom
                zoom = (old * scale).coerceIn(1f, 5f)
                val anchor = where - Offset(w / 2f, h / 2f)
                pan = bounded(anchor + (pan - anchor) * (zoom / old) + delta, w.toFloat(), h.toFloat())
            }
            // Keep the gesture layer stable while a pinch changes whether swipes are enabled.
            Box(Modifier.fillMaxSize().browseWorks(if (zoom == 1f) browse else null)) {
                Image(source.asImageBitmap(), item.name, modifier = Modifier.fillMaxSize().pointerInput(source) {
                    detectTapGestures(onTap = { tap() }, onDoubleTap = {
                        if (zoom > 1f) { zoom = 1f; pan = Offset.Zero }
                        else transform(size.width, size.height, it, Offset.Zero, 2.5f)
                    })
                }.pointerInput(source) {
                    detectTransformGestures { pivot, delta, scale, _ ->
                        transform(size.width, size.height, pivot, delta, scale)
                    }
                }.graphicsLayer {
                    val point = bounded(pan, size.width, size.height)
                    scaleX = zoom; scaleY = zoom; translationX = point.x; translationY = point.y
                }, contentScale = ContentScale.Fit)
            }
        }
    }
    if (loading) CircularProgressIndicator(Modifier.size(28.dp), color = KAccent)
    else if (photo == null) Text(tr("Cannot preview this file"), color = KDim, fontSize = 13.sp)
}

internal fun timeLabel(ms: Long): String {
    val sec = ms.coerceAtLeast(0) / 1000
    return String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60)
}

internal fun preciseTime(ms: Long) = timeLabel(ms) + "." + (ms.coerceAtLeast(0) / 100 % 10)
