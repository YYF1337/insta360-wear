package com.insta360wear.app.ui.screens

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.insta360wear.app.R
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.*
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.preview.CameraView
import com.insta360wear.app.core.preview.CropRect
import com.insta360wear.app.core.preview.FlatCrop
import com.insta360wear.app.core.preview.FlatVideoView
import com.insta360wear.app.core.media.LocalLibrary
import com.insta360wear.app.core.media.FrameGrab
import com.insta360wear.app.core.media.Highlights
import com.insta360wear.app.core.preview.Viewport
import com.insta360wear.app.core.preview.isSquareSource
import com.insta360wear.app.core.protocol.ShootingMode
import com.insta360wear.app.core.tools.ActivityTrack
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.Insta360WearTheme
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun CaptureScreen(onExit: () -> Unit, onOpenAlbum: () -> Unit) {
    val st by AppState.state.collectAsState()
    val prefs by SettingsPrefs.state.collectAsState()
    val track by ActivityTrack.state.collectAsState()
    val active = rememberStarted()
    var panel by rememberSaveable { mutableStateOf("") }
    var touchLock by rememberSaveable(st.recordingStartedAt, st.connected) { mutableStateOf(false) }
    val locked = st.recording && st.connected && touchLock
    var view by remember { mutableStateOf(Viewport()) }
    var fallback by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var confirmLoop by remember(st.mode, st.canChangeMode, st.activeSensor) { mutableStateOf(false) }
    var screen by remember { mutableStateOf<CameraView?>(null) }
    val cleanAvailable = active && st.wifi && st.preview == PreviewStatus.PLAYING &&
        st.canChangeMode && !locked && panel.isEmpty()
    var clean by remember(cleanAvailable) { mutableStateOf(false) }
    var cleanHint by remember(clean) { mutableStateOf(clean) }
    LaunchedEffect(clean) {
        if (clean) { delay(1800); cleanHint = false }
    }
    val library by LocalLibrary.state.collectAsState()
    var savingFrame by remember { mutableStateOf(false) }
    LaunchedEffect(savingFrame, library.processing) {
        if (savingFrame && !library.processing) {
            delay(3200)
            savingFrame = false
        }
    }
    val root = LocalView.current
    val ratio = if (st.previewHeight <= 0 || st.previewWidth <= 0) 16f / 9 else st.previewWidth.toFloat() / st.previewHeight
    val roundPreview = !st.dualLens && st.activeSensor in 1..2 && isSquareSource(ratio)
    var correctRound by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(st.activeSensor, roundPreview) { view = Viewport() }
    val base = view.copy(dual = st.dualLens, project = prefs.panoramicPreview, ratio = ratio,
        singleFisheye = roundPreview && correctRound)
    KeepAwake(active && prefs.keepScreenOn && st.connected)
    LaunchedEffect(active, st.initialized, st.mode, st.activeSensor, st.settingBusy, panel) {
        if (active && panel.isEmpty() && st.profiled && st.mode.isPhotoMode && st.canChangeMode) {
            CameraManager.readPhotoTimer()
        }
    }
    DisposableEffect(Unit) { onDispose { CameraManager.cancelCountdown() } }
    LaunchedEffect(st.captureMessage, st.captureBusy) {
        notice = st.captureMessage
        if (!st.captureBusy) {
            delay(4500)
            notice = ""
        }
    }
    BackHandler(enabled = locked || clean || panel.isNotEmpty() || st.countdown > 0) {
        if (locked) return@BackHandler
        if (clean) clean = false else if (panel.isNotEmpty()) panel = "" else CameraManager.cancelCountdown()
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding()) {
        val small = maxHeight < 325.dp || maxWidth < 250.dp
        val shutterGap = if (small) 38.dp else 54.dp
        val controls = if (small) 56.dp else 68.dp
        val projected = !fallback && (base.singleFisheye || base.dual && base.project && !base.fullFrame)
        val source = if (!fallback && base.dual && !base.fullFrame && !base.project) 1f else ratio
        val aspect = constraints.maxWidth.coerceAtLeast(1).toFloat() / constraints.maxHeight.coerceAtLeast(1)
        var pan by remember(st.activeSensor, source, projected, base.back, base.fullFrame) { mutableStateOf(FlatCrop()) }
        val bounds = if (projected) null else pan.rect(source, fit = aspect)
        val display = if (projected) base else base.copy(zoom = 1f, crop = bounds)
        if (st.wifi && active) {
            val tapLabel = tr(if (clean) "Show controls" else "Hide controls")
            val gestures = if (locked || panel.isNotEmpty()) Modifier else Modifier.semantics {
                if (cleanAvailable) {
                    contentDescription = tapLabel
                    onClick(tapLabel) { clean = !clean; true }
                }
            }.pointerInput(cleanAvailable, source, projected, base.back, base.fullFrame, st.activeSensor) {
                detectTapGestures(
                    onTap = { if (cleanAvailable) clean = !clean },
                    onDoubleTap = {
                        pan = FlatCrop()
                        view = Viewport(fullFrame = view.fullFrame, back = view.back,
                            yaw = if (view.back) Math.PI.toFloat() else 0f)
                    },
                )
            }.pointerInput(st.activeSensor, source, projected, base.back, base.fullFrame, aspect) {
                detectTransformGestures { pivot, delta, zoom, _ ->
                    if (projected) {
                        val next = view.move(delta.x, delta.y, zoom, size.width)
                        view = if (roundPreview && correctRound) next.fitCircle(aspect) else next
                    } else if (size.width > 0 && size.height > 0) {
                        pan = pan.transform(source, delta.x / size.width, delta.y / size.height, zoom,
                            2 * pivot.x / size.width - 1f, 2 * pivot.y / size.height - 1f, fit = aspect)
                    }
                }
            }
            Box(Modifier.fillMaxSize().then(gestures)) {
                if (fallback) BasicPreview(display) else AndroidView(
                    factory = { context ->
                        CameraView(context, attach = CameraManager::startPreview, detach = CameraManager::stopPreview) {
                            fallback = true
                        }.also { screen = it }
                    },
                    onReset = null, onRelease = { if (screen === it) screen = null },
                    update = { it.update(display) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (st.preview == PreviewStatus.PLAYING && panel.isEmpty()) {
                if (prefs.gridOverlay) GridLines(bounds)
                if (prefs.levelGauge) WatchHorizon()
                if (!locked && !fallback && !st.captureBusy && st.countdown == 0 && (prefs.histogram || prefs.zebra)) {
                    screen?.let { surface ->
                        val timer = (st.cameraTimer ?: 0) > 0 && !st.recording
                        ExposureOverlay(surface, bounds, prefs.histogram, prefs.zebra,
                            if (clean) 8.dp else if (timer) 78.dp else 50.dp, small)
                    }
                }
            }
        }
        if (clean) {
            if (cleanHint) Text(tr("Tap to show controls"), color = Color.White, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)
                    .background(Color(0x99000000), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 6.dp))
            return@BoxWithConstraints
        }
        Box(Modifier.fillMaxWidth().height(78.dp).background(Brush.verticalGradient(listOf(Color(0xAA000000), Color.Transparent))))
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(if (small) 112.dp else 160.dp)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000)))))
        if (locked) {
            // Remove the controls from the accessibility tree and consume swipes over the preview.
            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            }) {
                Box(Modifier.align(Alignment.TopCenter).height(48.dp), contentAlignment = Alignment.Center) {
                    RecordClock(st.recordingSince, st.shotCount)
                }
                val unlock = tr("Hold to unlock")
                Row(Modifier.align(Alignment.BottomCenter).padding(bottom = if (small) 12.dp else 32.dp)
                    .clip(RoundedCornerShape(28.dp)).background(Color(0xBD161616))
                    .combinedClickable(onClick = {}, onLongClickLabel = unlock, onLongClick = {
                        if (prefs.haptics) root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        touchLock = false
                    }).padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Lock, null, tint = OColors.Yellow, modifier = Modifier.size(20.dp))
                    Text(unlock, color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
                }
            }
            return@BoxWithConstraints
        }
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionIcon(R.drawable.oi_cap_back, "Back", onExit)
            if (st.connected) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (st.recording) RecordClock(st.recordingSince, st.shotCount)
                    else Text(st.shortName.ifBlank { "Insta360" }, color = Color.White, fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        st.battery?.let {
                            OImage(R.drawable.oi_battery_icon, 15.dp)
                            Text("$it%", color = if (it <= 15) OColors.Red else Color.White, fontSize = 11.sp)
                        }
                        val capacity = st.cardError?.let { tr(it) }
                            ?: (if (st.mode.isPhotoMode) st.remainingPictures?.let { tr("$it shots") }
                                else st.remainingSeconds?.let { recordingTimeLeft(it) })
                            ?: st.storageFreeGb?.let { String.format(Locale.US, "%.1f GB", it) }
                        if (capacity != null) {
                            if (!small) OImage(R.drawable.oi_sd_icon, 13.dp, modifier = Modifier.padding(start = 3.dp))
                            Text(capacity, color = if (st.cardError == null) Color.White else OColors.Red, fontSize = 11.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (display.dual && st.wifi && !display.fullFrame) {
                    ActionIcon(R.drawable.oi_lens_flip, "Flip lens", {
                        view = Viewport(yaw = if (view.back) 0f else Math.PI.toFloat(), back = !view.back)
                    })
                }
                ActionIcon(R.drawable.oi_cap_hex_settings, "Settings", { panel = "settings" },
                    enabled = st.countdown == 0 && !st.captureBusy)
            }
        }
        Column(
            Modifier.align(Alignment.Center).padding(start = 10.dp, end = 10.dp, top = 42.dp, bottom = controls + shutterGap),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when {
                !st.connected -> {
                    StatusText(if (st.connecting) "Reconnecting…" else "Camera not connected")
                    if (!st.connecting) ActionText("Back", onExit)
                }
                !st.initialized -> StatusText("Reading camera status…")
                st.countdown > 0 -> Text(st.countdown.toString(), color = OColors.Yellow,
                    fontSize = if (small) 48.sp else 74.sp, fontWeight = FontWeight.Bold)
                st.captureBusy -> StatusText(st.captureMessage)
                notice.isNotBlank() && notice != "Recording" -> StatusText(notice)
                st.cameraBusy -> StatusText("Camera busy")
                savingFrame && !library.processing -> StatusText(library.message)
                !st.wifi -> StatusText("Bluetooth only")
                st.preview == PreviewStatus.FAILED -> {
                    StatusText(st.previewError)
                    if (!st.recording) ActionText("Retry") { CameraManager.retryPreview() }
                }
                st.preview == PreviewStatus.STARTING || st.preview == PreviewStatus.OFF ->
                    CircularProgressIndicator(Modifier.size(24.dp), color = OColors.Yellow, strokeWidth = 2.dp)
            }
        }
        st.cameraTimer?.takeIf { it > 0 && !st.recording && !st.captureBusy }?.let { seconds ->
            Text(tr("Camera timer") + "  ${seconds}s", color = OColors.Yellow, fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.TopStart)
                    .padding(top = 50.dp, start = 8.dp).background(Color(0xA6000000), RoundedCornerShape(12.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp))
        }
        if (st.wifi && screen != null && st.preview == PreviewStatus.PLAYING && !st.busy && st.countdown == 0) {
            val description = tr("Save frame")
            Box(Modifier.align(Alignment.TopEnd).padding(top = 48.dp, end = 5.dp)
                .size(42.dp).clip(CircleShape).background(Color(0x6A000000))
                .semantics { contentDescription = description }.clickable(enabled = !library.processing) {
                    val surface = screen ?: return@clickable
                    savingFrame = true
                    LocalLibrary.process {
                        val file = FrameGrab.save(surface, LocalLibrary.directory)
                        "Saved to ${file.name}"
                    }
                }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(22.dp)) {
                    val line = Stroke(width = 1.8.dp.toPx())
                    drawRoundRect(Color.White, Offset(1.dp.toPx(), 4.dp.toPx()), Size(20.dp.toPx(), 15.dp.toPx()),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()), style = line)
                    drawCircle(Color.White, 4.dp.toPx(), style = line)
                    drawLine(Color.White, Offset(8.dp.toPx(), 2.dp.toPx()), Offset(14.dp.toPx(), 2.dp.toPx()), 2.dp.toPx())
                }
            }
        }
        if (track.active && !small && st.connected && !st.captureBusy && st.countdown == 0) {
            val fix = track.stats
            val label = if (fix.latest == null) tr("Waiting for GPS fix") else
                String.format(Locale.US, "%.1f km/h   ·   %.2f km", fix.speedKmh, fix.distanceM / 1000)
            Text(label, color = Color.White, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = controls + shutterGap + 8.dp)
                    .background(Color(0x88000000), RoundedCornerShape(16.dp)).padding(horizontal = 10.dp, vertical = 3.dp))
        }
        if (st.connected) {
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = shutterGap).height(controls),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                ActionIcon(R.drawable.oi_tab_album_norm_dark, "Album", onOpenAlbum, enabled = !st.captureBusy)
                // Replacing the button cancels a held gesture if the camera changes state under our finger.
                key(st.recordingStartedAt, st.mode, st.recording) {
                    Box(contentAlignment = Alignment.Center) {
                        OfficialShutterButton(
                            isPhoto = st.mode.oneShot, isRecording = st.recording, isSaving = st.captureBusy,
                            enabled = !st.busy || st.countdown > 0, small = small, onClick = {
                                if (prefs.haptics) root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                if (st.mode.mayOverwrite && st.canChangeMode) confirmLoop = true
                                else CameraManager.shutter()
                            },
                        )
                        if (prefs.timerSeconds > 0 && !st.recording && !st.captureBusy && st.countdown == 0) {
                            Text("${prefs.timerSeconds}s", fontWeight = FontWeight.Bold, color = if (st.mode.oneShot) Color.Black else Color.White)
                        }
                        if (st.countdown > 0) Text("×", color = Color.Black, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (st.recording) {
                    PressBox(Modifier.size(44.dp), enabled = !st.captureBusy, onClick = {
                        if (prefs.haptics) root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        touchLock = true
                    }) {
                        Icon(Icons.Filled.Lock, tr("Lock controls"), tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                } else ActionIcon(R.drawable.oi_mode_menu, "Shooting modes", { panel = "modes" }, enabled = st.canChangeMode)
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(shutterGap),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                val start = st.recordingStartedAt
                if (st.recording && start != null && Highlights.supports(st.mode)) {
                    HighlightButton(start, !st.busy)
                    return@Row
                }
                val modes = listOf(ShootingMode.PHOTO, ShootingMode.VIDEO, st.mode).distinct()
                for (mode in modes) {
                    val selected = mode == st.mode
                    Column(Modifier.widthIn(min = if (small) 60.dp else 80.dp, max = 124.dp)
                        .clickable(enabled = st.canChangeMode) { CameraManager.selectMode(mode) }
                        .padding(horizontal = 6.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(tr(mode.label), color = if (selected) OColors.Yellow else Color.White, fontSize = 14.sp,
                            maxLines = 1, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                        Box(Modifier.padding(top = 3.dp).size(5.dp).background(if (selected) OColors.Yellow else Color.Transparent, CircleShape))
                    }
                }
            }
        }
        if (confirmLoop && st.canChangeMode && st.mode.mayOverwrite) {
            val pending = st.mode
            val dash = pending == ShootingMode.DASH_CAM
            KConfirmDialog(pending.label, if (dash) "The camera may overwrite older dashcam videos. Start now?"
                else "The camera may overwrite earlier parts of this recording. Start now?",
                "Start", dash, { CameraManager.shutter(pending) }, { confirmLoop = false })
        }
        if (panel.isNotEmpty()) {
            Insta360WearTheme(true) {
                if (panel == "modes") ModePanel(st) { panel = "" }
                else PageShell("Settings", { panel = "" }) {
                    CameraLens(st)
                    CameraControls()
                    if (st.connected) CameraParameters()
                    if (st.dualLens) {
                        KToggleRow("Show both lenses", checked = view.fullFrame) { v -> view = Viewport(fullFrame = v) }
                    }
                    if (roundPreview && !fallback) {
                        KToggleRow("Correct round preview", checked = correctRound) { value ->
                            correctRound = value
                            view = Viewport()
                        }
                    }
                    ViewfinderControls()
                }
            }
        }
    }
}

@Composable
private fun ModePanel(st: DeviceUiState, done: () -> Unit) {
    DisposableEffect(st.link) {
        if (st.connected) CameraManager.readSettings(modes = true)
        onDispose { CameraManager.stopReadingSettings() }
    }
    PageShell("Shooting modes", done) {
        CameraLens(st)
        if (st.readingSettings) Text(tr("Checking camera modes…"), color = KDim, fontSize = 12.sp)
        for (mode in ShootingMode.entries.filter { it in st.supportedModes }) {
            val current = st.mode == mode
            Text(tr(mode.label), color = if (current) Color.Black else Color.White,
                fontWeight = FontWeight.SemiBold, fontSize = 15.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(13.dp))
                    .background(if (current) OColors.Yellow else KPanel)
                    .clickable(enabled = st.canChangeMode) { CameraManager.selectMode(mode); done() }
                    .padding(14.dp))
        }
        Text(tr(if (st.profiled) "Modes for the active lens" else "Uses the camera’s preset. The mode is confirmed before shooting."), color = KDim, fontSize = 12.sp)
    }
}

@Composable
private fun BasicPreview(v: Viewport) {
    AndroidView(factory = { FlatVideoView(it, CameraManager::startPreview, CameraManager::stopPreview) },
        onReset = null, onRelease = FlatVideoView::releaseSurface,
        modifier = Modifier.fillMaxSize(), update = { it.update(v) })
}

@Composable
private fun GridLines(frame: CropRect?) {
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width * (frame?.visibleWidth ?: 1f)
        val h = size.height * (frame?.visibleHeight ?: 1f)
        val left = center.x - w / 2
        val top = center.y - h / 2
        for (n in 1..2) {
            val y = top + h * n / 3
            val x = left + w * n / 3
            drawLine(Color.White.copy(.5f), Offset(x, top), Offset(x, top + h))
            drawLine(Color.White.copy(.5f), Offset(left, y), Offset(left + w, y))
        }
    }
}

@Composable
private fun WatchHorizon() {
    val roll = rememberTilt()?.second ?: return
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width * .18f
        val color = if (kotlin.math.abs(roll) < 1.5f) OColors.Yellow else Color.White
        rotate(-roll) {
            drawLine(color, center - Offset(w, 0f), center + Offset(w, 0f), strokeWidth = 2.dp.toPx())
            drawCircle(color, 4.dp.toPx())
        }
    }
}

internal fun recordingTimeLeft(seconds: Int): String = if (seconds < 3600) timeLabel(seconds * 1000L)
    else String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)

@Composable
private fun RecordClock(started: Long?, count: Int?) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(started) {
        while (true) { now = SystemClock.elapsedRealtime(); delay(500) }
    }
    val seconds = ((now - (started ?: now)) / 1000L).coerceAtLeast(0)
    Row(verticalAlignment = Alignment.CenterVertically) {
        OImage(R.drawable.oi_red_dot, 10.dp)
        if (count != null && count > 0) Text("  #$count", color = Color.White, fontSize = 12.sp)
        Text(String.format(Locale.US, "  %02d:%02d", seconds / 60, seconds % 60), color = Color.White,
            fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ActionIcon(icon: Int, label: String, action: () -> Unit, enabled: Boolean = true) {
    val description = tr(label)
    PressBox(Modifier.size(44.dp).semantics { contentDescription = description },
        onClick = action, enabled = enabled) {
        OImage(icon, if (icon == R.drawable.oi_lens_flip) 32.dp else 24.dp,
            tint = if (enabled) Color.White else OColors.White40)
    }
}

@Composable
private fun ActionText(label: String, action: () -> Unit) {
    Text(tr(label), color = OColors.Yellow, modifier = Modifier.clickable { action() }.padding(10.dp))
}

@Composable
private fun StatusText(key: String) {
    Text(tr(key), color = Color.White, fontSize = 13.sp, lineHeight = 18.sp, textAlign = TextAlign.Center,
        modifier = Modifier.background(Color(0xAA000000), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 7.dp))
}

@Composable
private fun OfficialShutterButton(
    isPhoto: Boolean,
    isRecording: Boolean,
    isSaving: Boolean,
    small: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = tr(if (isRecording) "Stop recording" else "Shutter")
    PressBox(modifier = modifier.size(if (small) 52.dp else 64.dp).semantics { contentDescription = label },
        onClick = onClick, enabled = enabled) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val strokePx = 2.67.dp.toPx()
            val ringRadius = w / 2f - strokePx / 2f
            // Soft dark rim keeps the white ring visible on bright preview scenes.
            drawCircle(
                Color(0x40000000),
                radius = ringRadius,
                style = Stroke(width = strokePx + 2.dp.toPx()),
            )
            drawCircle(
                Color.White,
                radius = ringRadius,
                style = Stroke(width = strokePx),
            )
            if (isRecording) {
                val side = 23.dp.toPx()
                drawRoundRect(
                    color = OColors.Red,
                    topLeft = Offset((w - side) / 2f, (w - side) / 2f),
                    size = Size(side, side),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
                )
            } else {
                drawCircle(
                    color = when {
                        isPhoto && isSaving -> Color.White.copy(alpha = 0.45f)
                        isPhoto -> Color.White
                        else -> OColors.Red
                    },
                    radius = w / 2f - 5.dp.toPx(),
                )
            }
        }
    }
}
