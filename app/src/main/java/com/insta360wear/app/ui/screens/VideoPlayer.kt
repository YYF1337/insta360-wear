package com.insta360wear.app.ui.screens

import android.media.MediaPlayer
import android.media.PlaybackParams
import android.view.Surface
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.CameraVideoSource
import com.insta360wear.app.core.preview.*
import com.insta360wear.app.core.tools.StatsOverlay
import com.insta360wear.app.ui.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.EmptyCoroutineContext

/** One player per visible item. Remote media preparation and teardown can block on Wi-Fi. */
@Composable
internal fun VideoPlayer(
    item: AlbumItem, modifier: Modifier, timeline: Playhead, frame: Reframe,
    change: (Reframe) -> Unit, trim: LongRange? = null, editing: Boolean = false,
    overlay: StatsOverlay? = null, targeting: Boolean = false, lockView: Boolean = false,
    grade: ColorGrade = ColorGrade.NONE,
    watermark: Watermark? = null,
    speed: Float = 1f, silent: Boolean = false, turn: Int = 0, showControls: Boolean = true,
    crop: CropRect? = null, cropReset: (() -> Unit)? = null,
    onBrowse: ((Int) -> Unit)? = null,
) {
    var player by remember(item.key) { mutableStateOf<MediaPlayer?>(null) }
    var duration by remember { mutableLongStateOf(0) }
    var error by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var muted by remember(item.key) { mutableStateOf(true) }
    val noSound = silent || speed != 1f
    val volume by rememberUpdatedState(if (muted || noSound) 0f else 1f)
    var currentSpeed by remember(player) { mutableFloatStateOf(1f) }
    var speedFallback by remember(player, speed) { mutableStateOf(false) }
    var output by remember { mutableStateOf<Surface?>(null) }
    val started = rememberStarted()
    val latest by rememberUpdatedState(frame)
    val first = trim?.first ?: 0L
    val last = trim?.last ?: duration
    val end by rememberUpdatedState(last)
    val seekStart by rememberUpdatedState(first)
    val projected = frame.active && !timeline.fallback && frame.layout.supports(timeline.ratio)
    KeepAwake(started && timeline.playing)
    fun show(time: Long) {
        timeline.position = time
        if (latest.keys.isNotEmpty()) change(latest.copy(view = latest.at(time)))
    }
    DisposableEffect(item.key, started, output) {
        val target = output
        if (!started || target == null) return@DisposableEffect onDispose {}
        val p = MediaPlayer()
        val active = AtomicBoolean(true)
        val remote = CameraManager.media?.http
        val source = if (item is AlbumItem.Remote && remote != null) CameraVideoSource(remote, item.key) else null
        error = false
        p.setOnErrorListener { _, _, _ ->
            if (active.get()) { error = true; timeline.playing = false; timeline.ready = false; player = null }
            true
        }
        p.setOnCompletionListener {
            if (active.get()) {
                timeline.playing = false
                show(end)
            }
        }
        p.setOnVideoSizeChangedListener { _, w, h -> if (active.get() && w > 0 && h > 0) timeline.ratio = w.toFloat() / h }
        p.setOnPreparedListener {
            if (active.get()) {
                runCatching {
                    duration = p.duration.toLong().coerceAtLeast(0)
                    timeline.durationMs = duration
                    p.setVolume(volume, volume)
                    val time = timeline.position.coerceIn(seekStart, duration.coerceAtLeast(seekStart))
                    // On Android 8.1 a prepared Surface may stay black until an explicit seek, even at 0.
                    if (duration > 0L) p.seekTo(time.coerceAtMost(duration - 1), MediaPlayer.SEEK_CLOSEST)
                    timeline.position = time
                    player = p
                    timeline.ready = true
                }.onFailure { error = true }
            }
        }
        val gate = Any()
        Dispatchers.IO.dispatch(EmptyCoroutineContext) {
            synchronized(gate) {
                if (active.get()) runCatching {
                    p.setSurface(target)
                    when (item) {
                        is AlbumItem.Local -> p.setDataSource(item.work.file.absolutePath)
                        is AlbumItem.Remote -> p.setDataSource(requireNotNull(source))
                    }
                    if (active.get()) p.prepareAsync()
                }.onFailure {
                    Dispatchers.Main.dispatch(EmptyCoroutineContext) { if (active.get()) error = true }
                }
            }
        }
        onDispose {
            active.set(false)
            timeline.playing = false
            timeline.ready = false
            player = null
            Dispatchers.IO.dispatch(EmptyCoroutineContext) {
                source?.close()
                synchronized(gate) { runCatching { p.release() } }
            }
        }
    }
    LaunchedEffect(timeline.seekTo, player) {
        val p = player ?: return@LaunchedEffect
        val time = timeline.seekTo ?: return@LaunchedEffect
        runCatching { p.seekTo(time, MediaPlayer.SEEK_CLOSEST) }.onFailure { error = true }
        timeline.seekTo = null
    }
    LaunchedEffect(player, volume) {
        runCatching { player?.setVolume(volume, volume) }
    }
    // A nonzero playback rate can start a paused MediaPlayer on Android 8. Apply it only during play.
    fun applySpeed(p: MediaPlayer) {
        if (currentSpeed == speed || speedFallback) return
        val result = runCatching {
            p.playbackParams = PlaybackParams().allowDefaults()
                .setAudioFallbackMode(PlaybackParams.AUDIO_FALLBACK_MODE_MUTE).setSpeed(speed)
            check(kotlin.math.abs(p.playbackParams.speed - speed) < .01f)
        }
        speedFallback = result.isFailure
        currentSpeed = if (result.isSuccess) speed else {
            runCatching { p.playbackParams = PlaybackParams().allowDefaults().setSpeed(1f) }
            1f
        }
    }
    LaunchedEffect(player, speed) {
        if (timeline.playing) player?.let(::applySpeed)
    }
    LaunchedEffect(timeline.playing, player) {
        val p = player ?: return@LaunchedEffect
        while (timeline.playing) {
            if (!dragging && timeline.seekTo == null) {
                val ms = runCatching { p.currentPosition }.getOrNull()?.toLong() ?: break
                if (ms >= end && end > 0) {
                    runCatching { p.pause() }
                    timeline.playing = false
                    show(end)
                } else timeline.position = ms
            }
            delay(if (latest.keys.isNotEmpty()) 40L else if (editing) (75 / currentSpeed).toLong().coerceIn(20L, 75L) else 250L)
        }
    }
    fun toggle() {
        val p = player ?: return
        runCatching {
            if (timeline.playing) {
                p.pause()
                show(p.currentPosition.toLong())
            } else {
                if (timeline.position < first || timeline.position >= last - 30) {
                    p.seekTo(first, MediaPlayer.SEEK_CLOSEST)
                    timeline.position = first
                }
                applySpeed(p)
                p.start()
            }
            timeline.playing = !timeline.playing
        }.onFailure { error = true; timeline.playing = false }
    }
    val taps = if (cropReset != null) {
        val reset by rememberUpdatedState(cropReset)
        val tap by rememberUpdatedState(::toggle)
        Modifier.pointerInput(player) { detectTapGestures(onDoubleTap = { reset() }, onTap = { tap() }) }
    } else Modifier.clickable(enabled = player != null) { toggle() }
    Column(modifier.background(Color.Black), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth().browseWorks(onBrowse).then(taps), contentAlignment = Alignment.Center) {
            val rawRatio = timeline.ratio.takeIf { it > 0f } ?: 16f / 9
            val angle = if (projected) 0 else turn
            val ratio = crop?.ratio ?: if (angle == 90 || angle == 270) 1f / rawRatio else rawRatio
            val bounds = when {
                !projected -> Modifier.aspectRatio(ratio)
                editing -> Modifier.aspectRatio(frame.size.ratio)
                else -> Modifier.fillMaxSize()
            }
            val display = if (!projected) Viewport(ratio = ratio, turn = angle, crop = crop) else if (timeline.playing) frame.at(timeline.position)
                else frame.display()
            Box(if (projected && !lockView && (!timeline.playing || frame.keys.isEmpty())) bounds.dragView(frame, change, ::toggle) else bounds,
                contentAlignment = Alignment.Center) {
                if (!timeline.fallback) AndroidView(
                    factory = { ctx -> CameraView(ctx, attach = { output = it }, detach = { if (output === it) output = null }) {
                        timeline.fallback = true
                    }.also { timeline.screen = it } },
                    onReset = null, onRelease = { if (timeline.screen === it) timeline.screen = null },
                    // On API 27, SurfaceView clears the current canvas clip when punching its window.
                    // Constrain that clip so it cannot erase the toolbar or previously drawn rows.
                    update = { it.update(display, grade) }, modifier = Modifier.fillMaxSize().clipToBounds(),
                ) else AndroidView(factory = { ctx ->
                    FlatVideoView(ctx, { output = it }, { if (output === it) output = null })
                }, onReset = null, onRelease = FlatVideoView::releaseSurface, modifier = Modifier.fillMaxSize(),
                    update = { it.update(display) })
                overlay?.at(timeline.position)?.let { StatsPreview(it, overlay.style) }
                if (watermark != null) WatermarkPreview(watermark, overlay?.style)
                if (targeting && projected && !timeline.playing) Canvas(Modifier.matchParentSize()) {
                    val d = size.minDimension * MotionTracker.BOX
                    val origin = Offset(center.x - d / 2, center.y - d / 2)
                    drawRect(Color.Black.copy(alpha = .6f), origin, Size(d, d), style = Stroke(3.dp.toPx()))
                    drawRect(KAccent, origin, Size(d, d), style = Stroke(1.5.dp.toPx()))
                }
            }
            if (speedFallback) Text(tr("Preview at 1×"), color = KAccent, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.TopStart).background(Color(0x99000000)).padding(4.dp))
            when {
                error -> Text(tr(if (item is AlbumItem.Remote) "Download to play this video" else "Video format not supported on this watch"),
                    color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(12.dp))
                player == null -> CircularProgressIndicator(Modifier.size(28.dp), color = KAccent)
                !timeline.playing -> Icon(Icons.Filled.PlayArrow, tr("Play"), tint = Color.White,
                    modifier = (if (targeting || cropReset != null) Modifier.align(Alignment.BottomStart).padding(5.dp).size(32.dp)
                        else Modifier.size(48.dp)).background(Color(0x99000000), androidx.compose.foundation.shape.CircleShape).padding(6.dp))
            }
        }
        if (showControls && player != null && !error) Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(if (editing) preciseTime(timeline.position) else timeLabel(timeline.position), color = Color.White, fontSize = 11.sp)
            Slider(value = timeline.position.toFloat(), onValueChange = { dragging = true; show(it.toLong()) },
                valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                onValueChangeFinished = { dragging = false; timeline.seek(timeline.position) },
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
            Text(timeLabel(duration), color = Color.White, fontSize = 11.sp)
            if (noSound) Text(tr("Muted"), color = OColors.White56, fontSize = 11.sp, modifier = Modifier.padding(start = 8.dp))
            else AlbumAction(if (muted) "Unmute" else "Mute", KAccent) { muted = !muted }
        }
    }
}
