package com.insta360wear.app.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.LocalWork
import com.insta360wear.app.core.media.MediaPreview
import com.insta360wear.app.core.media.TrimWindow
import com.insta360wear.app.core.media.VideoInfo
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.Insta360WearTheme
import kotlinx.coroutines.delay

/** A temporary trim. A single Apply updates editor history, and Back leaves the old range alone. */
@Composable
internal fun TrimDialog(
    work: LocalWork, meta: VideoInfo, initial: LongRange, position: Long, close: () -> Unit,
    apply: (LongRange, Long) -> Unit, preview: @Composable (Modifier, Playhead, LongRange) -> Unit,
) {
    val duration = meta.durationMs
    val minimum = minOf(500L, duration)
    var start by rememberSaveable { mutableLongStateOf(initial.first) }
    var end by rememberSaveable { mutableLongStateOf(initial.last) }
    var left by rememberSaveable { mutableLongStateOf(0L) }
    var span by rememberSaveable { mutableLongStateOf(duration) }
    var anchor by rememberSaveable { mutableLongStateOf(position.coerceIn(start, end)) }
    val head = remember { Playhead().also { it.position = anchor } }
    val window = remember(left, span) { TrimWindow(duration, left, span) }
    val time = head.position.coerceIn(0, duration)
    val ready = head.ready && !head.playing
    fun setWindow(next: TrimWindow) {
        left = next.start
        span = next.span
    }
    fun jump(at: Long) {
        anchor = at.coerceIn(0, duration)
        head.seek(anchor)
        if (anchor !in window.start..window.end) {
            setWindow(window.copy(start = (anchor - window.span / 2).coerceIn(0, duration - window.span)))
        }
    }
    fun page(forward: Boolean) {
        val next = window.page(forward)
        val target = next.time(.5f)
        anchor = target
        head.seek(target)
        setWindow(next)
    }
    LaunchedEffect(ready) { if (ready) anchor = head.position.coerceIn(0, duration) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Insta360WearTheme(true) {
            BoxWithConstraints(Modifier.fillMaxSize().background(KBg).systemBarsPadding()) {
                val small = maxHeight < 340.dp
                val narrow = maxWidth < 280.dp
                val previewHeight = (maxHeight - if (small) 187.dp else 213.dp).coerceIn(90.dp, 320.dp)
                Column(Modifier.fillMaxWidth().heightIn(min = maxHeight).verticalScroll(rememberScrollState())) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        AlbumAction("Cancel", KDim, click = close)
                        Spacer(Modifier.weight(1f))
                        Text(frameTime(time), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Spacer(Modifier.weight(1f))
                        AlbumAction("Apply", KAccent) { apply(start..end, time.coerceIn(start, end)) }
                    }
                    preview(Modifier.fillMaxWidth().height(previewHeight), head, start..end)
                    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            val back = ready && window.start > 0
                            val next = ready && window.end < duration
                            Icon(Icons.Filled.KeyboardArrowLeft, tr("Earlier frames"), tint = if (back) KAccent else KDim,
                                modifier = Modifier.size(38.dp).clickable(enabled = back) { page(false) }.padding(6.dp))
                            ZoomButton("−", "Widen timeline", ready && window.canZoomOut) { setWindow(window.zoom(time, false)) }
                            Text(tr("All"), color = if (window.canZoomOut) KAccent else KDim, fontSize = 13.sp,
                                modifier = Modifier.clickable(enabled = ready && window.canZoomOut) {
                                    setWindow(TrimWindow(duration))
                                }.padding(9.dp))
                            ZoomButton("+", "Magnify timeline", ready && window.canZoomIn) { setWindow(window.zoom(time, true)) }
                            Icon(Icons.Filled.KeyboardArrowRight, tr("Later frames"), tint = if (next) KAccent else KDim,
                                modifier = Modifier.size(38.dp).clickable(enabled = next) { page(true) }.padding(6.dp))
                        }
                        SourceStrip(work, window, time, start..end, ready, if (narrow) 5 else 7, small, ::jump)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(preciseTime(window.start), fontSize = 11.sp, color = KDim)
                            Text(preciseTime(window.end), fontSize = 11.sp, color = KDim)
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            AlbumAction("Set in", KAccent, ready && time <= end - minimum) { start = time }
                            AlbumAction("−0.1 s", Color.White, ready && time > 0L) { jump(time - 100) }
                            AlbumAction("+0.1 s", Color.White, ready && time < duration) { jump(time + 100) }
                            AlbumAction("Set out", KAccent, ready && time >= start + minimum) { end = time }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                            Text(frameTime(start) + "  –  " + frameTime(end), color = KAccent, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

private fun frameTime(ms: Long) = timeLabel(ms) + "." + (ms % 1000).toString().padStart(3, '0')

@Composable
private fun ZoomButton(label: String, meaning: String, enabled: Boolean, click: () -> Unit) {
    val description = tr(meaning)
    Box(Modifier.size(38.dp).semantics { contentDescription = description }.clickable(enabled = enabled, onClick = click),
        contentAlignment = Alignment.Center) {
        Text(label, color = if (enabled) KAccent else KDim, fontSize = 24.sp)
    }
}

@Composable
private fun SourceStrip(
    work: LocalWork, window: TrimWindow, time: Long, range: LongRange, enabled: Boolean, count: Int,
    compact: Boolean, seek: (Long) -> Unit,
) {
    var frames by remember(work.cacheKey, window, count) { mutableStateOf<List<Bitmap?>?>(null) }
    val active = rememberStarted()
    LaunchedEffect(work.cacheKey, window, count, active) {
        if (!active || frames != null) return@LaunchedEffect
        delay(160)
        frames = MediaPreview.filmstrip(work, window, count)
    }
    var cursor by remember(window, enabled) { mutableStateOf<Long?>(null) }
    val move by rememberUpdatedState(seek)
    val label = tr("Seek in source")
    val playhead = cursor ?: time
    val strip = frames
    val shade = Color(0xAC000000)
    Box(Modifier.fillMaxWidth().height(if (compact) 38.dp else 52.dp).clip(RoundedCornerShape(5.dp))
        .background(KPanel).semantics {
            contentDescription = label
            stateDescription = frameTime(playhead)
            progressBarRangeInfo = ProgressBarRangeInfo(window.fraction(playhead), 0f..1f)
            if (enabled) setProgress { move(window.time(it)); true } else disabled()
        }.pointerInput(window, enabled) {
            if (enabled) detectTapGestures { move(window.time(it.x / size.width)) }
        }.pointerInput(window, enabled) {
            if (enabled) detectHorizontalDragGestures(
                onDragStart = { cursor = window.time(it.x / size.width) },
                onHorizontalDrag = { change, _ -> cursor = window.time(change.position.x / size.width) },
                onDragEnd = { cursor?.let(move); cursor = null }, onDragCancel = { cursor = null },
            )
        }, contentAlignment = Alignment.Center) {
        if (strip == null || strip.none { it != null }) {
            Text(tr(if (strip == null) "Loading…" else "No thumbnails"), color = KDim, fontSize = 12.sp)
        } else Row(Modifier.fillMaxSize()) {
            for (bitmap in strip) {
                val cell = Modifier.weight(1f).fillMaxHeight()
                if (bitmap == null) Spacer(cell)
                else Image(bitmap.asImageBitmap(), null, cell, contentScale = ContentScale.Crop)
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val a = size.width * window.fraction(range.first)
            val b = size.width * window.fraction(range.last)
            if (a > 0) drawRect(shade, size = Size(a, size.height))
            if (b < size.width) drawRect(shade, Offset(b, 0f), Size(size.width - b, size.height))
            if (b > a) drawRect(KAccent, Offset(a, 0f), Size(b - a, size.height), style = Stroke(4.dp.toPx()))
            for (index in 1 until count) {
                val x = size.width * index / count
                drawLine(Color.White, Offset(x, 0f), Offset(x, 5.dp.toPx()), 1.dp.toPx())
            }
            if (playhead in window.start..window.end) {
                val x = size.width * window.fraction(playhead)
                drawLine(Color.Black, Offset(x, 0f), Offset(x, size.height), 4.dp.toPx())
                drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
            }
        }
        if (cursor != null) Text(frameTime(playhead), color = Color.White, fontSize = 12.sp,
            modifier = Modifier.background(shade, RoundedCornerShape(4.dp)).padding(4.dp))
    }
}
