package com.insta360wear.app.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.preview.*
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.LocalAppPalette

@Stable
internal class Playhead {
    var position by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    var seekTo by mutableStateOf<Long?>(null)
    var ratio by mutableFloatStateOf(0f)
    var fallback by mutableStateOf(false)
    var screen by mutableStateOf<CameraView?>(null)
    var ready by mutableStateOf(false)
    fun seek(timeMs: Long) {
        position = timeMs.coerceAtLeast(0)
        seekTo = position
    }
}

@Composable
internal fun Modifier.dragView(frame: Reframe, change: (Reframe) -> Unit, onTap: (() -> Unit)? = null): Modifier {
    if (!frame.active) return this
    val latest by rememberUpdatedState(frame)
    val apply by rememberUpdatedState(change)
    val tap by rememberUpdatedState(onTap)
    return pointerInput(frame.layout) {
        detectTapGestures(
            onTap = { tap?.invoke() },
            onDoubleTap = { apply(latest.copy(view = Viewport(planet = latest.view.planet))) },
        )
    }.pointerInput(frame.layout) {
        detectTransformGestures { _, delta, scale, _ ->
            if (delta.x == 0f && delta.y == 0f && scale == 1f) return@detectTransformGestures
            apply(latest.move(delta.x, delta.y, scale, size.width))
        }
    }
}

@Composable
internal fun Photo360(
    bitmap: Bitmap, modifier: Modifier, frame: Reframe, change: (Reframe) -> Unit,
    grade: ColorGrade = ColorGrade.NONE, onFailure: () -> Unit,
) {
    key(bitmap) {
        Box(modifier.background(Color.Black).dragView(frame, change), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { CameraView(it, photo = bitmap, fallback = onFailure) },
                update = { it.update(frame.display(), grade) }, modifier = Modifier.fillMaxSize().clipToBounds(),
            )
        }
    }
}

@Composable
internal fun FrameControls(
    frame: Reframe, change: (Reframe) -> Unit, timeline: Playhead? = null, editor: Boolean = false,
    single: Boolean = frame.layout == Layout360.SINGLE,
) {
    val text = LocalAppPalette.current.accentText
    val layouts = if (single) listOf(Layout360.FLAT, Layout360.SINGLE)
        else listOf(Layout360.FLAT, Layout360.SPHERE, Layout360.FISHEYE)
    OptionChips(layouts.associate { it.ordinal to it.label }, frame.layout.ordinal) {
        change(frame.copy(layout = Layout360.entries[it]))
    }
    if (!frame.active) return
    if (editor) {
        Spacer(Modifier.height(6.dp))
        OptionChips(FrameSize.entries.associate { it.ordinal to it.label }, frame.size.ordinal) {
            change(frame.copy(size = FrameSize.entries[it]))
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        val v = frame.view
        if (!single) AlbumAction(if (v.planet) "Perspective" else "Tiny planet", text) {
            change(frame.copy(view = Viewport(planet = !v.planet)))
        }
        AlbumAction("−", text) { change(frame.move(0f, 0f, .8f, 1)) }
        AlbumAction("+", text) { change(frame.move(0f, 0f, 1.25f, 1)) }
        if (!single) AlbumAction("Flip lens", text) { change(frame.copy(view = v.copy(yaw = v.yaw + Math.PI.toFloat()))) }
        AlbumAction("Reset", text) { change(frame.copy(view = Viewport())) }
    }
    if (timeline != null) FrameKeyControls(frame, change, timeline)
}

@Composable
internal fun FrameKeyControls(frame: Reframe, change: (Reframe) -> Unit, timeline: Playhead) {
    val text = LocalAppPalette.current.accentText
    val time = timeline.position
    val key = frame.keyNear(time)
    val paused = !timeline.playing
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        AlbumAction(if (key == null) "Add keyframe" else "Update keyframe", text,
            paused && (key != null || frame.keys.size < 4096)) {
            change(frame.withKey(time))
        }
        if (key != null) AlbumAction("Remove", KRed, paused) { change(frame.copy(keys = frame.keys - key)) }
        if (frame.keys.isNotEmpty()) AlbumAction("Clear path", text, paused) { change(frame.copy(keys = emptyList())) }
    }
    if (frame.keys.isNotEmpty()) {
        LazyRow(Modifier.fillMaxWidth()) {
            items(frame.keys, key = { it.timeMs }) { mark ->
                AlbumAction("◆ " + preciseTime(mark.timeMs), if (mark === key) text else KText, paused) {
                    timeline.seek(mark.timeMs)
                    change(frame.copy(view = mark.view))
                }
            }
        }
    }
    Text(tr(if (frame.keys.size >= 4096) "Too many keyframes"
        else "Pause, drag to frame the shot, then add a keyframe. Playback follows the saved path."),
        color = KDim, fontSize = 12.sp, lineHeight = 17.sp)
}
