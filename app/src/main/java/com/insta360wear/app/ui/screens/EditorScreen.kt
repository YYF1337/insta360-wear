package com.insta360wear.app.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.insta360wear.app.R
import com.insta360wear.app.core.camera.attempt
import com.insta360wear.app.core.data.SettingsPrefs
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.*
import com.insta360wear.app.core.preview.*
import com.insta360wear.app.core.tools.*
import com.insta360wear.app.ui.theme.LocalAppPalette
import com.insta360wear.app.ui.theme.Insta360WearTheme
import com.insta360wear.app.ui.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun EditorScreen(clips: List<String>, onClips: (List<String>) -> Unit, onAlbum: (String?) -> Unit) {
    val library by LocalLibrary.state.collectAsState()
    EditorContent(clips, onClips, onAlbum, library, LocalContext.current.filesDir.resolve("edits"))
}

@Composable
internal fun EditorContent(
    clips: List<String>, onClips: (List<String>) -> Unit, onAlbum: (String?) -> Unit,
    library: LibraryState, directory: java.io.File,
) {
    val available = remember(library.works) { library.works.filter { !it.video || MediaFiles.editableVideo(it.name) } }
    val byName = remember(available) { available.associateBy { it.name } }
    val selection = remember(byName, clips) { clips.mapNotNull(byName::get) }
    val selectedNames = remember(clips) { clips.toHashSet() }
    var pick by rememberSaveable { mutableStateOf(false) }
    var pendingClip by remember { mutableStateOf<String?>(null) }
    var index by rememberSaveable { mutableIntStateOf(0) }
    val rangeSaver = remember(clips) { EditorState.ranges(clips) }
    var ranges by rememberSaveable(stateSaver = rangeSaver) { mutableStateOf(emptyMap<String, LongRange>()) }
    var photo by rememberSaveable { mutableStateOf(PhotoEdit()) }
    var watermark by rememberSaveable { mutableStateOf<Watermark?>(null) }
    var soundtrack by rememberSaveable { mutableStateOf<Soundtrack?>(null) }
    val musicDirectory = LocalContext.current.filesDir.resolve("music")
    var frame by rememberSaveable { mutableStateOf(Reframe()) }
    var mute by rememberSaveable { mutableStateOf(false) }
    var precise by rememberSaveable { mutableStateOf(false) }
    var encoding by rememberSaveable { mutableStateOf(VideoEncoding.DEFAULT) }
    var activity by rememberSaveable { mutableStateOf<TrackLink?>(null) }
    val tracksDir = LocalContext.current.filesDir.resolve("tracks")
    val ref = activity?.ref
    var stats by remember(ref) { mutableStateOf<TrackTimeline?>(null) }
    var trackError by remember(ref) { mutableStateOf(false) }
    LaunchedEffect(ref) {
        if (ref != null) {
            stats = attempt { withContext(Dispatchers.IO) { TrackArchive.read(tracksDir, ref).timeline } }.getOrNull()
            trackError = stats == null
        }
    }
    var speed by rememberSaveable { mutableIntStateOf(1) }
    var rotation by rememberSaveable { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    var drafts by rememberSaveable { mutableStateOf(false) }
    val work = selection.getOrNull(index) ?: selection.firstOrNull()
    val selecting = pick || work == null
    val project = remember(selection) { selection.map { it.cacheKey }.sorted() }
    val versions = remember(selection) { EditorState.pins(selection) }
    var pinned by rememberSaveable(clips) { mutableStateOf<LongArray?>(null) }
    val replaced = pinned != null && !versions.contentEquals(pinned)
    val invalid = replaced || clips.size != selection.size || selection.size > 1 && selection.any { !it.video }
    LaunchedEffect(versions) {
        if (!invalid && pinned == null && work != null) pinned = versions
    }
    val speeds = listOf(.5f, 1f, 2f, 4f)
    val busy = library.processing
    val settings by SettingsPrefs.state.collectAsState()
    val snapshot = remember(project, selection, invalid, index, ranges, photo, frame, mute, precise,
        speed, rotation, activity, watermark, soundtrack, encoding) {
        if (work == null || invalid) null else runCatching {
            val sources = selection.map { w ->
                DraftSource(w.name, w.size, w.modified, ranges[w.name])
            }
            EditDraft(sources, index.coerceIn(sources.indices), photo, frame, mute, precise, speed, rotation, activity,
                watermark, soundtrack, encoding)
        }.getOrNull()
    }
    val session = rememberEditSession(directory, project, snapshot, settings.autoDrafts, drafts)
    fun restore(draft: EditDraft, works: List<LocalWork>) {
        index = draft.selected
        photo = draft.photo
        watermark = draft.watermark
        soundtrack = draft.soundtrack
        frame = draft.frame
        mute = draft.mute
        precise = draft.precise
        encoding = draft.encoding
        activity = draft.activity
        speed = draft.speed
        rotation = draft.rotation
        ranges = buildMap {
            draft.sources.forEach { source ->
                source.trim?.let { put(source.name, it) }
            }
        }
        pinned = EditorState.pins(works)
        pick = false
        error = ""
        onClips(works.map { it.name })
    }
    fun step(redo: Boolean) {
        val draft = session?.step(redo, settings.autoDrafts) ?: return
        val works = draft.resolve(available)
        if (works != null) restore(draft, works) else error = "A source file was changed or removed"
    }
    if (drafts && !busy) {
        DraftDialog(directory, available, snapshot != null, { requireNotNull(snapshot) }, ::restore, { drafts = false })
    }
    fun setSelection(names: List<String>) {
        val retained = names.toHashSet()
        ranges = ranges.filterKeys(retained::contains)
        if (names.none { it in selectedNames }) {
            speed = 1
            mute = false
            rotation = 0
        }
        frame = Reframe()
        photo = PhotoEdit()
        watermark = null
        soundtrack = null
        precise = false
        encoding = VideoEncoding.DEFAULT
        activity = null
        error = ""
        onClips(names)
    }
    fun choose(names: List<String>) {
        setSelection(names)
        index = names.lastIndex
        pick = false
    }
    pendingClip?.let { name ->
        KConfirmDialog("Join clips?", "Joining removes crop, color, music, watermark, GPS and precise trim settings. The original stays unchanged.",
            "Continue", onConfirm = {
                pendingClip = null
                if (available.any { it.name == name }) choose(clips + name)
            }, onDismiss = { pendingClip = null })
    }
    fun export() {
        val plan = frame
        val edit = photo
        val mark = watermark
        val music = soundtrack?.let { MusicInput(musicDirectory, it) }
        val currentRanges = ranges
        val speedValue = speeds[speed]
        val silence = mute
        val rotationValue = rotation
        val outputEncoding = encoding
        val link = activity
        val telemetry = stats
        val reencode = selection.size == 1 && (plan.active || precise || link != null ||
            edit.crop.active || edit.grade.active || mark != null || music != null)
        LocalLibrary.process { progress ->
            check(selection.all { MediaFiles.isMedia(it.file) && it.file.length() == it.size && it.file.lastModified() == it.modified }) {
                "A source file was changed or removed"
            }
            val result = if (work != null && !work.video) {
                PhotoEditor.export(work.file, edit, LocalLibrary.directory, plan, mark)
            } else {
                val parts = selection.map { w ->
                    val range = currentRanges[w.name]
                    VideoClip(w.file, range?.first ?: 0L, range?.last ?: VideoEditor.info(w.file).durationMs)
                }
                val dashboard = link?.let {
                    TrackArchive.file(tracksDir, it.ref)
                    StatsOverlay(checkNotNull(telemetry) { "Saved activity unavailable" }, it.offsetMs, parts.single().startMs, it.style)
                }
                if (reencode) VideoReframer.export(parts.single(), plan, LocalLibrary.directory, silence, speedValue,
                    rotationValue, dashboard, edit.grade, mark, music, edit.crop, outputEncoding, progress)
                else VideoEditor.export(parts, LocalLibrary.directory, silence, speedValue, rotationValue, progress)
            }
            "Saved to ${result.name}"
        }
    }
    Column(Modifier.fillMaxSize().background(KBg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                if (session != null && !busy && !selecting) {
                    AlbumAction("Undo", LocalAppPalette.current.accentText, session.canUndo) { step(false) }
                    AlbumAction("Redo", LocalAppPalette.current.accentText, session.canRedo) { step(true) }
                } else Text(tr("Edit"), color = KText, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!busy) EditorText("Drafts") { session?.flush(); drafts = true }
                if (clips.isNotEmpty() && !busy) {
                    EditorText("Clear") {
                        setSelection(emptyList())
                        index = 0
                        pick = false
                    }
                }
            }
            if (selecting && selection.isNotEmpty()) EditorText("Done") { pick = false }
            else if (!selecting && !busy && !invalid && (activity == null || stats != null)) {
                Text(tr("Export"), color = OColors.TextMain, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                    modifier = Modifier.clip(RoundedCornerShape(24.dp)).background(KAccent).clickable { export() }
                        .padding(horizontal = 15.dp, vertical = 8.dp))
            }
        }
        if (busy) {
            KeepAwake(true)
            Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Processing ${library.progress}%"), color = KText, modifier = Modifier.weight(1f), fontSize = 13.sp)
                EditorText("Cancel") { LocalLibrary.cancel() }
            }
            LinearProgressIndicator(progress = { library.progress / 100f }, modifier = Modifier.fillMaxWidth())
        } else if (session?.failed == true || snapshot == null && !invalid && work != null) {
            Text(tr(if (snapshot == null) "Cannot save this draft" else "Auto-save unavailable. Save a draft before leaving."),
                color = KRed, fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp))
        } else if (error.isNotBlank() || library.message.isNotBlank() && !selecting) {
            val msg = error.ifBlank { library.message }
            val saved = msg.startsWith("Saved to ")
            Text(tr(msg), color = if (saved) LocalAppPalette.current.accentText else KText, fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().clickable(enabled = saved) { onAlbum(msg.removePrefix("Saved to ")) }
                    .padding(horizontal = 14.dp, vertical = 5.dp))
        }
        if (selecting || invalid) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                item {
                    Text(tr(if (replaced) "A source file was changed or removed"
                        else if (invalid) "Choose one photo or compatible MP4 clips" else "Select a photo or MP4 video"),
                        color = KText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(tr("Trim, join, change speed or make a photo edit"), color = KDim, fontSize = 12.sp,
                        lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp))
                }
                item { KButton("Open Album", Modifier.fillMaxWidth()) { onAlbum(null) } }
                items(available, key = { it.cacheKey }) { w ->
                    val selected = w.name in selectedNames
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(KPanel).clickable(enabled = !busy) {
                        if (selected) {
                            setSelection(clips - w.name)
                            index = 0
                        } else {
                            val next = if (w.video && selection.all { it.video } && !invalid) clips + w.name else listOf(w.name)
                            if (next.size > 1 && (photo.crop.active || photo.grade.active || activity != null || precise || watermark != null ||
                                soundtrack != null)) pendingClip = w.name
                            else choose(next)
                        }
                    }.padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
                        WorkThumb(w, Modifier.size(50.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(w.name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = KText, fontSize = 14.sp)
                            Text(MediaFiles.formatSize(w.size), color = KDim, fontSize = 12.sp)
                        }
                        if (selected) Text("✓", color = LocalAppPalette.current.accentText, fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else if (work != null) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (work.video) {
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val strip = rememberLazyListState()
                            LaunchedEffect(index, selection.size) {
                                val visible = strip.layoutInfo
                                val selected = visible.visibleItemsInfo.firstOrNull { it.index == index }
                                if (index in selection.indices && (selected == null ||
                                    selected.offset + selected.size > visible.viewportEndOffset ||
                                    index <= strip.firstVisibleItemIndex)) {
                                    strip.scrollToItem((index - 1).coerceAtLeast(0))
                                }
                            }
                            LazyRow(Modifier.weight(1f), state = strip, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                itemsIndexed(selection, key = { _, item -> item.cacheKey }) { n, w ->
                                    Box(Modifier.clip(RoundedCornerShape(9.dp)).background(if (work == w) KAccent else KPanel)
                                        .clickable { index = n }.padding(3.dp)) {
                                        WorkThumb(w, Modifier.size(46.dp))
                                        Text("${n + 1}", color = KAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp,
                                            modifier = Modifier.background(OColors.TextMain).padding(horizontal = 4.dp))
                                    }
                                }
                            }
                            if (!frame.active && !busy && selection.size < EditDrafts.MAX_SOURCES) EditorText("+") { pick = true }
                        }
                    }
                    item(key = work.cacheKey) {
                        VideoTrim(work, ranges[work.name], enabled = !busy, frame = frame,
                            canReframe = selection.size == 1, onFrame = { frame = it },
                            precise = precise, onPrecision = { precise = it; if (!it) encoding = VideoEncoding.DEFAULT },
                            encoding = encoding, onEncoding = { encoding = it; precise = true }, angle = rotation,
                            previewSpeed = speeds[speed], silent = mute,
                            soundtrack = soundtrack, onSoundtrack = { soundtrack = it },
                            track = activity, telemetry = stats, missingTrack = trackError, onTrack = { activity = it },
                            watermark = watermark, onWatermark = { watermark = it },
                            crop = photo.crop, onCrop = { photo = photo.withCrop(it) },
                            grade = photo.grade, onGrade = { photo = photo.withGrade(it) }) { range ->
                            val lastStart = ranges[work.name]?.first ?: 0L
                            if (lastStart != range.first) activity = activity?.retime(lastStart, range.first)
                            ranges = ranges + (work.name to range)
                        }
                    }
                    if (!busy && !frame.active) item {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                            fun move(to: Int) {
                                val names = clips.toMutableList()
                                names.add(to, names.removeAt(index))
                                index = to
                                onClips(names)
                            }
                            if (index in 1..selection.lastIndex) EditorText("Move left") { move(index - 1) }
                            if (index in 0 until selection.lastIndex) EditorText("Move right") { move(index + 1) }
                            EditorText("Remove") {
                                setSelection(clips - work.name)
                                index = minOf(index, (selection.lastIndex - 1).coerceAtLeast(0))
                            }
                            EditorText("Rotate") {
                                rotation = (rotation + 90) % 360
                                photo = photo.withCrop(photo.crop.quarterTurn())
                            }
                            Text("$rotation°", color = KDim, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterVertically))
                        }
                    }
                    item {
                        KSectionTitle("Speed")
                        OptionChips(mapOf(0 to "0.5×", 1 to "1×", 2 to "2×", 3 to "4×"), speed, !busy) { speed = it }
                        KToggleRow(if (soundtrack == null) "Mute" else "Mute original",
                            if (speed != 1) "Changing speed removes the original sound" else "",
                            mute || speed != 1, !busy && speed == 1) { mute = it }
                        Text(tr(if (frame.active || precise || activity != null || photo.crop.active ||
                            photo.grade.active || watermark != null || soundtrack != null)
                            "Exports a new H.264 video. This may take a while."
                            else "Cuts start at the previous keyframe. Joined clips need matching codecs and dimensions."),
                            color = KDim, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                } else {
                    item(key = work.cacheKey) {
                        EditPhoto(work, photo, frame, { frame = it }, watermark, { watermark = it }) { photo = it }
                    }
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun EditorText(key: String, click: () -> Unit) {
    Text(tr(key), color = LocalAppPalette.current.accentText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clickable { click() }.padding(11.dp))
}

@Composable
private fun WorkThumb(work: LocalWork, modifier: Modifier) {
    var bitmap by remember(work.cacheKey) { mutableStateOf(MediaPreview.cached(work.cacheKey)) }
    LaunchedEffect(work.cacheKey) { if (bitmap == null) bitmap = MediaPreview.local(work) }
    Box(modifier.clip(RoundedCornerShape(7.dp)).background(KPanelHigh), contentAlignment = Alignment.Center) {
        bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: OImage(R.drawable.oi_tab_album_norm, 22.dp, tint = KDim)
    }
}

@Composable
internal fun VideoTrim(
    work: LocalWork, range: LongRange?, enabled: Boolean, frame: Reframe, canReframe: Boolean,
    onFrame: (Reframe) -> Unit, precise: Boolean, onPrecision: (Boolean) -> Unit,
    angle: Int = 0, track: TrackLink? = null, telemetry: TrackTimeline? = null,
    missingTrack: Boolean = false, onTrack: (TrackLink?) -> Unit = {},
    grade: ColorGrade = ColorGrade.NONE, onGrade: (ColorGrade) -> Unit = {},
    watermark: Watermark? = null, onWatermark: (Watermark?) -> Unit = {},
    soundtrack: Soundtrack? = null, onSoundtrack: (Soundtrack?) -> Unit = {},
    crop: FlatCrop = FlatCrop(), onCrop: (FlatCrop) -> Unit = {},
    encoding: VideoEncoding = VideoEncoding.DEFAULT, onEncoding: (VideoEncoding) -> Unit = {},
    previewSpeed: Float = 1f, silent: Boolean = false, changed: (LongRange) -> Unit,
) {
    val timeline = remember(work.cacheKey) { Playhead() }
    var seek by remember { mutableLongStateOf(0) }
    var focus by rememberSaveable { mutableStateOf(false) }
    var motion by remember(work.cacheKey) { mutableStateOf(false) }
    var scoring by rememberSaveable(work.cacheKey) { mutableStateOf(false) }
    var strip by rememberSaveable(work.cacheKey) { mutableStateOf(false) }
    var cropping by rememberSaveable(work.cacheKey) { mutableStateOf(false) }
    var color by rememberSaveable(work.cacheKey) { mutableStateOf(false) }
    var marking by rememberSaveable(work.cacheKey) { mutableStateOf(false) }
    var quality by rememberSaveable(work.cacheKey) { mutableStateOf(false) }
    var info by remember(work.cacheKey) { mutableStateOf<VideoInfo?>(null) }
    var failed by remember(work.cacheKey) { mutableStateOf(false) }
    LaunchedEffect(work.cacheKey) {
        info = withContext(Dispatchers.IO) { attempt { VideoEditor.info(work.file) }.getOrNull() }
        failed = info == null
    }
    if (failed) Text(tr("Video format not supported on this watch"), color = KRed, fontSize = 13.sp)
    val meta = info ?: return
    val ratio = meta.width.toFloat() / meta.height
    val (sourceW, sourceH) = meta.orientedSize(angle)
    val oriented = sourceW.toFloat() / sourceH
    val window = if (crop.active && !frame.active) crop.rect(oriented) else null
    val square = isSquareSource(ratio)
    val start = range?.first ?: 0L
    val end = range?.last ?: meta.durationMs
    val minimum = minOf(500L, meta.durationMs)
    val overlay = if (track != null && telemetry != null) StatsOverlay(telemetry, track.offsetMs, start, track.style) else null
    val overlays = track != null || watermark != null
    val effects = frame.active || crop.active || overlays || grade.active || soundtrack != null
    if (quality && enabled && canReframe && meta.canTranscode) {
        ExportQualityDialog(encoding, meta, frame, crop, angle, overlays, end - start, previewSpeed,
            close = { quality = false }, apply = { onEncoding(it); quality = false })
    }
    if (scoring && enabled) {
        MusicDialog(LocalContext.current.filesDir.resolve("music"), VideoClip(work.file, start, end), soundtrack,
            previewSpeed, meta.hasAudio && !silent, { scoring = false }) {
            onSoundtrack(it)
            scoring = false
        }
    }
    fun jump(ms: Long) {
        val target = ms.coerceIn(0L, meta.durationMs)
        timeline.seek(target)
        if (frame.keys.isNotEmpty()) onFrame(frame.copy(view = frame.at(target)))
    }
    if (cropping && enabled && !frame.active) {
        val head = remember(work.cacheKey) { Playhead().apply { position = timeline.position.coerceIn(start, end) } }
        CropDialog(oriented, crop, { cropping = false }, { onCrop(it); cropping = false }) { modifier, pending, reset ->
            VideoPlayer(AlbumItem.Local(work), modifier, head, Reframe(), {}, trim = start..end, editing = true,
                overlay = overlay, grade = grade, lockView = true, watermark = watermark, speed = previewSpeed,
                silent = true, turn = angle, showControls = false, crop = pending.rect(oriented), cropReset = reset)
        }
    }
    if (strip && enabled) {
        TrimDialog(work, meta, start..end, timeline.position, close = { strip = false }, apply = { bounds, time ->
            changed(bounds)
            jump(time)
            strip = false
        }) { modifier, head, bounds ->
            val view = if (frame.keys.isEmpty()) frame else frame.copy(view = frame.at(head.position))
            val badge = if (track != null && telemetry != null)
                StatsOverlay(telemetry, track.offsetMs, bounds.first, track.style) else null
            VideoPlayer(AlbumItem.Local(work), modifier, head, view, {}, trim = bounds, editing = true,
                overlay = badge, grade = grade, lockView = true, watermark = watermark, speed = previewSpeed,
                silent = true, turn = if (frame.active) 0 else angle, showControls = false, crop = window)
        }
    }
    @Composable
    fun player(modifier: Modifier, colors: ColorGrade = grade, locked: Boolean = false, mark: Watermark? = watermark) {
        VideoPlayer(AlbumItem.Local(work), modifier, timeline, frame, onFrame, trim = start..end, editing = true,
            overlay = overlay, grade = colors, lockView = locked, watermark = mark, speed = previewSpeed,
            silent = silent || !meta.hasAudio, turn = if (frame.active) 0 else angle, crop = window)
    }
    if (marking && enabled) WatermarkDialog(work.name, watermark, { marking = false }, {
        onWatermark(it)
        marking = false
    }) { modifier, pending -> player(modifier, locked = true, mark = pending) }
    if (color && enabled) ColorDialog(grade, { color = false }, { onGrade(it); color = false }) { modifier, pending ->
        player(modifier, pending, locked = true)
    }
    if (focus) FocusEditor(frame, onFrame, timeline, { focus = false }, square) { player(it) }
    if (motion && enabled && frame.active) MotionDialog(work, frame, start, end, timeline.position,
        close = { motion = false }, grade = grade, apply = { next, time ->
            onFrame(next)
            timeline.seek(time)
            motion = false
        })
    Column {
        if (!focus && !motion && !color && !marking && !scoring && !strip && !cropping && enabled)
            player(Modifier.fillMaxWidth().height(if (frame.active || window != null) 198.dp else 170.dp))
        else WorkThumb(work, Modifier.fillMaxWidth().height(122.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${meta.width}×${meta.height}   ${preciseTime(start)} – ${preciseTime(end)}", color = KText,
                fontSize = 13.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
            if (enabled && meta.canTranscode) AlbumAction("Filmstrip", LocalAppPalette.current.accentText) { strip = true }
        }
        if (previewSpeed != 1f || silent || angle != 0 && !frame.active) {
            val length = preciseTime(((end - start) / previewSpeed.toDouble()).toLong())
            val rate = previewSpeed.toString().removeSuffix(".0") + "×"
            val angleText = if (!frame.active && angle != 0) "  ·  $angle°" else ""
            val sound = when {
                soundtrack != null -> "  ·  " + tr("Music")
                silent || previewSpeed != 1f || !meta.hasAudio -> "  ·  " + tr("Muted")
                else -> ""
            }
            Text("≈ $length  ·  $rate$angleText$sound", color = KDim, fontSize = 12.sp, lineHeight = 16.sp)
        }
        RangeSlider(
            value = start.toFloat()..end.toFloat(), valueRange = 0f..meta.durationMs.toFloat(), enabled = enabled,
            onValueChange = { value ->
                val a = value.start.toLong().coerceAtLeast(0)
                val b = value.endInclusive.toLong().coerceAtMost(meta.durationMs)
                if (b - a >= minimum) {
                    seek = if (start != a) a else (b - 50).coerceAtLeast(a)
                    changed(a..b)
                }
            },
            onValueChangeFinished = { jump(seek) },
        )
        if (enabled) {
            val accent = LocalAppPalette.current.accentText
            val time = timeline.position.coerceIn(0, meta.durationMs)
            val ready = timeline.ready && !timeline.playing
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically) {
                AlbumAction("Set in", accent, ready && time <= end - minimum) { changed(time..end) }
                AlbumAction("−0.1 s", accent, ready && time > 0) { jump(time - 100) }
                AlbumAction("+0.1 s", accent, ready && time < meta.durationMs) { jump(time + 100) }
                AlbumAction("Set out", accent, ready && time >= start + minimum) { changed(start..time) }
                HighlightAction(meta.durationMs, ready) { ms, section ->
                    section?.let(changed)
                    jump(ms)
                }
                AlbumAction("Reset trim", accent, start > 0 || end < meta.durationMs) {
                    changed(0L..meta.durationMs)
                    jump(0)
                }
            }
            val output = if (canReframe && meta.canTranscode)
                VideoReframer.outputSize(meta, frame, crop, angle, overlays, encoding.quality) else null
            if (output != null && !frame.active) CropRow(crop, output) { cropping = true }
            if (output != null && !timeline.fallback) {
                val (w, h) = output
                val label = if (grade.active) "Color adjusted" else "Filters and adjustments"
                KNavRow("Adjust color", tr(label) + "  ·  H.264  ${w}×${h}") { color = true }
            } else if (grade.active) {
                KNavRow("Reset color", "Projection unavailable") { onGrade(ColorGrade.NONE) }
            }
            if (output != null) {
                KNavRow("Text watermark", watermark?.text ?: "Add text to this export") { marking = true }
                KNavRow("Music", soundtrack?.let { it.song.label + "  ·  " + tr("Preview mix") }
                    ?: "Add music and adjust the original sound") { scoring = true }
            }
            if (output != null && !effects) {
                val (w, h) = output
                KToggleRow("Precise trim", tr("Re-encode from the selected frame") + "  ·  ${w}×${h}",
                    precise) { onPrecision(it) }
            }
            if (output != null) {
                val description = if (effects || precise)
                    tr(encoding.quality.label) + "  ·  ${output.first}×${output.second}  ·  ${encoding.fps} fps"
                else tr("Quick cut with source encoding")
                KNavRow("Export quality", description) { quality = true }
                StatsControls(track, telemetry, missingTrack, timeline.position - start, work.name, start, end, onTrack)
            }
        }
        if (canReframe && enabled && (canProject(ratio) || square)) {
            if (meta.rotation != 0) {
                Text(tr("Choose an unrotated panorama"), color = KDim, fontSize = 12.sp)
            } else if (meta.canTranscode && !timeline.fallback) {
                FocusHeading(square) { focus = true }
                if (frame.active && end - start >= 500) KNavRow("Auto motion",
                    if (frame.view.planet) "Preview a camera move" else "Track a subject or preview a camera move") {
                    motion = true
                }
                FrameControls(frame, onFrame, timeline, editor = true, single = square)
            } else Text(tr(if (timeline.fallback) "Projection unavailable" else "Choose a square or 2:1 video up to 1920×1088"),
                color = KDim, fontSize = 12.sp)
        }
    }
}

@Composable
internal fun EditPhoto(
    work: LocalWork, edit: PhotoEdit, frame: Reframe, onFrame: (Reframe) -> Unit,
    watermark: Watermark?, onWatermark: (Watermark?) -> Unit, onChange: (PhotoEdit) -> Unit,
) {
    var image by remember(work.cacheKey) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(work.cacheKey) { mutableStateOf(false) }
    LaunchedEffect(work.cacheKey) {
        image = MediaPreview.local(work, 800)
        failed = image == null
    }
    var unavailable by remember(work.cacheKey) { mutableStateOf(false) }
    var focus by rememberSaveable { mutableStateOf(false) }
    var color by rememberSaveable(work.cacheKey) { mutableStateOf(false) }
    var marking by rememberSaveable(work.cacheKey) { mutableStateOf(false) }
    var cropping by rememberSaveable(work.cacheKey) { mutableStateOf(false) }
    val ratio = image?.let { it.width.toFloat() / it.height } ?: 0f
    val square = isSquareSource(ratio)
    @Composable
    fun picture(modifier: Modifier, grade: ColorGrade, locked: Boolean = false, mark: Watermark? = watermark,
        crop: FlatCrop = edit.crop) {
        val source = image ?: return
        val aspect = if (frame.active) frame.size.ratio else crop.ratio(edit.orientedRatio(source))
        Box(modifier, contentAlignment = Alignment.Center) {
            Box(Modifier.aspectRatio(aspect)) {
                if (frame.active) Photo360(source, Modifier.fillMaxSize(), frame, if (locked) ({}) else onFrame, grade) {
                    focus = false
                    color = false
                    marking = false
                    unavailable = true
                    onFrame(Reframe())
                } else {
                    val paint = remember(grade) { PhotoEditor.paint(grade) }
                    Canvas(Modifier.fillMaxSize().semantics { contentDescription = work.name }) {
                        drawIntoCanvas {
                            PhotoEditor.draw(it.nativeCanvas, source, edit.withCrop(crop), size.width, size.height, paint)
                        }
                    }
                }
                if (mark != null) WatermarkPreview(mark)
            }
        }
    }
    if (cropping && !frame.active) image?.let { source ->
        CropDialog(edit.orientedRatio(source), edit.crop, { cropping = false }, {
            onChange(edit.withCrop(it))
            cropping = false
        }) { modifier, pending, reset ->
            val centre by rememberUpdatedState(reset)
            picture(modifier.pointerInput(Unit) { detectTapGestures(onDoubleTap = { centre() }) },
                edit.grade, crop = pending)
        }
    }
    if (marking && image != null) WatermarkDialog(work.name, watermark, { marking = false }, {
        onWatermark(it)
        marking = false
    }) { modifier, pending -> picture(modifier, edit.grade, locked = true, mark = pending) }
    if (focus && image != null) FocusEditor(frame, onFrame, null, { focus = false }, square) { picture(it, edit.grade) }
    if (color && image != null) ColorDialog(edit.grade, { color = false }, { onChange(edit.withGrade(it)); color = false }) { modifier, pending ->
        picture(modifier, pending, locked = true)
    }
    Column {
        Box(Modifier.fillMaxWidth().height(164.dp).background(KPanel, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center) {
            if (!focus && !color && !marking && !cropping) picture(Modifier.fillMaxSize(), edit.grade)
            if (failed) Text(tr("Cannot preview this file"), color = KDim)
        }
        if (image != null && !frame.active) CropRow(edit.crop) { cropping = true }
        if (image != null) KNavRow("Adjust color", if (edit.grade.active) "Color adjusted" else "Filters and adjustments") { color = true }
        if (image != null) KNavRow("Text watermark", watermark?.text ?: "Add text to this export") { marking = true }
        if (unavailable) Text(tr("Projection unavailable"), color = KDim, fontSize = 12.sp)
        else if (canProject(ratio) || square) {
            FocusHeading(square) { focus = true }
            FrameControls(frame, onFrame, editor = true, single = square)
        }
        if (frame.active) {
            Text(tr("Drag and pinch to compose. Export saves this view as a new JPEG."),
                color = KDim, fontSize = 12.sp, lineHeight = 17.sp)
            return@Column
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            EditorText("Rotate") { onChange(edit.rotate()) }
            EditorText("Mirror") { onChange(edit.flip()) }
            EditorText("Reset") { onChange(PhotoEdit()) }
        }
        Text(tr("Saves a new JPEG sized for the watch. Original stays unchanged."), color = KDim, fontSize = 12.sp,
            lineHeight = 17.sp)
    }
}

@Composable
private fun FocusHeading(square: Boolean, open: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        KSectionTitle(if (square) "Dewarp" else "Reframe 360°")
        Spacer(Modifier.weight(1f))
        EditorText("Full screen", open)
    }
}

@Composable
internal fun FocusEditor(
    frame: Reframe, change: (Reframe) -> Unit, timeline: Playhead?,
    close: () -> Unit, single: Boolean = false, preview: @Composable (Modifier) -> Unit,
) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Insta360WearTheme(true) {
            var keys by rememberSaveable { mutableStateOf(false) }
            BoxWithConstraints(Modifier.fillMaxSize().background(KBg).systemBarsPadding()) {
                val compact = maxHeight < 335.dp
                val heading = if (single) "Dewarp" else "Reframe 360°"
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().height(43.dp).padding(horizontal = 5.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (timeline != null && frame.active) {
                            AlbumAction(if (keys) heading else "Keyframes", KAccent) { keys = !keys }
                            if (!keys && !timeline.playing) AlbumAction("◆ +", KAccent,
                                frame.keys.size < 4096 || frame.keyNear(timeline.position) != null) {
                                change(frame.withKey(timeline.position))
                            }
                        } else Text(tr(heading), color = KText, fontSize = 14.sp)
                        Spacer(Modifier.weight(1f))
                        AlbumAction("Done", KAccent) { close() }
                    }
                    preview(Modifier.fillMaxWidth().weight(1f))
                    key(keys) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(max = if (compact) 90.dp else 136.dp)
                            .verticalScroll(rememberScrollState())) {
                            if (keys && timeline != null && frame.active) {
                                FrameKeyControls(frame, change, timeline)
                            } else FrameControls(frame, change, editor = true, single = single)
                        }
                    }
                }
            }
        }
    }
}
