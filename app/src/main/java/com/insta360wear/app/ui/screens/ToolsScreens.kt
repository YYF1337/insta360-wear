package com.insta360wear.app.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360wear.app.core.ble.BleCameraClient
import com.insta360wear.app.core.camera.attempt
import com.insta360wear.app.core.data.BleDeviceUi
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.LocalLibrary
import com.insta360wear.app.core.tools.ActivityTrack
import com.insta360wear.app.core.tools.TrackGeometry
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.LocalAppPalette
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.math.abs

@Composable
fun LevelGaugeScreen(onBack: () -> Unit) {
    val palette = LocalAppPalette.current
    val angles = rememberTilt()
    val pitch = angles?.first ?: 0f
    val roll = angles?.second ?: 0f
    PageShell("Level Gauge", onBack) {
        if (angles == null) {
            Text(tr("Waiting for the motion sensor"), color = KDim, fontSize = 14.sp)
            return@PageShell
        }
        Column(
            Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(16.dp)).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(180.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(180.dp)) {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val r = size.minDimension * 0.42f
                    val ring = palette.accentText
                    val inner = palette.textSecondary.copy(alpha = 0.4f)
                    val dot = palette.textPrimary
                    drawCircle(ring, radius = r, center = c, style = Stroke(width = 2.dp.toPx()))
                    drawCircle(inner, radius = r * 0.5f, center = c, style = Stroke(width = 1.dp.toPx()))
                    drawLine(
                        ring,
                        Offset(c.x - r, c.y),
                        Offset(c.x + r, c.y),
                        strokeWidth = 1.dp.toPx(),
                    )
                    val dx = (-roll.coerceIn(-45f, 45f) / 45f) * r * 0.8f
                    val dy = (pitch.coerceIn(-45f, 45f) / 45f) * r * 0.8f
                    drawCircle(dot, radius = 8.dp.toPx(), center = Offset(c.x + dx, c.y + dy))
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                tr(String.format(Locale.US, "Pitch %+.1f°   Roll %+.1f°", pitch, roll)),
                color = KText, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                tr(if (abs(pitch) < 1.5f && abs(roll) < 1.5f) "Level" else "Tilt the watch to level"),
                color = palette.textSecondary, fontSize = 12.sp,
            )
        }
    }
}

@Composable
fun GpsStatsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val current by ActivityTrack.state.collectAsState()
    val stats = current.stats
    val point = stats.latest
    val active = current.active
    var denied by remember { mutableStateOf(false) }
    var reset by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(false) }
    var shareMessage by remember { mutableStateOf("") }
    val start = rememberPermissionAction(locationPermissions(), { denied = true }) {
        denied = false
        ActivityTrack.start(ctx.applicationContext as android.app.Application)
    }
    fun fmt(pattern: String, v: Number) = String.format(Locale.US, pattern, v.toDouble())
    val directory = File(ctx.filesDir, "tracks")
    fun save(share: Boolean) {
        if (sharing) return
        sharing = true
        scope.launch {
            try {
                val file = attempt { ActivityTrack.export(directory) }.getOrNull()
                shareMessage = when {
                    file == null -> "Export failed"
                    !share -> "GPX saved"
                    runCatching {
                        ctx.startActivity(Intent.createChooser(LocalLibrary.share(file, "application/gpx+xml"), null))
                    }.isSuccess -> "GPX saved"
                    else -> "GPX saved in files/tracks"
                }
            } finally { sharing = false }
        }
    }
    if (history) ActivityHistory(directory, { history = false })
    PageShell("GPS Activity Stats", onBack) {
        Column(Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(16.dp)).padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(tr(when {
                denied -> "Location permission is required"
                current.notice.isNotEmpty() -> current.notice
                else -> "Start an activity"
            }), color = KText, fontWeight = FontWeight.Bold, fontSize = 16.sp, textAlign = TextAlign.Center)
            Text(tr("Tracking continues on other pages and pauses when the app leaves the foreground."),
                color = KDim, fontSize = 12.sp, textAlign = TextAlign.Center, lineHeight = 16.sp, modifier = Modifier.padding(6.dp))
            Text(fmt("%.2f km", stats.distanceM / 1000), color = KText, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            Text(timeLabel(stats.elapsedMs), color = LocalAppPalette.current.accentText, fontSize = 16.sp)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                KButton(if (active) "Pause" else if (point != null) "Resume" else "Start", Modifier.weight(1f),
                    enabled = !sharing) { if (active) ActivityTrack.pause() else start() }
                if (point != null) KButton("Reset", Modifier.weight(1f), enabled = !sharing, danger = true) { reset = true }
            }
        }
        if (point != null) {
            val route = remember(stats) { ActivityTrack.route() }
            if (route != null) RouteMap(route)
        }
        if (denied || current.notice == "No location provider enabled") {
            KButton("Settings", Modifier.fillMaxWidth()) {
                if (denied) appSettings(ctx)
                else runCatching { ctx.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            }
        }
        if (point != null && !active) {
            KButton("Save activity", Modifier.fillMaxWidth(), enabled = !sharing) { save(false) }
            Text(tr("GPX contains precise locations and times."), color = KDim, fontSize = 12.sp, lineHeight = 16.sp)
            KButton("Export GPX", Modifier.fillMaxWidth(), enabled = !sharing) { save(true) }
        }
        if (shareMessage.isNotBlank()) Text(tr(shareMessage), color = KDim, fontSize = 12.sp)
        KNavRow("Saved activities") { history = true }
        KKeyValueRow("Speed", if (active && point != null) fmt("%.1f km/h", stats.speedKmh) else "—")
        KKeyValueRow("Top speed", fmt("%.1f km/h", stats.maxSpeedKmh))
        KKeyValueRow("Altitude", point?.elevation?.let { fmt("%.1f m", it) } ?: "—")
        KKeyValueRow("Accuracy", point?.let { fmt("%.0f m", it.accuracy) } ?: "—")
        KKeyValueRow("Latitude", point?.let { fmt("%.6f", it.lat) } ?: "—")
        KKeyValueRow("Longitude", point?.let { fmt("%.6f", it.lon) } ?: "—")
        KKeyValueRow("Fix count", stats.samples.toString())
    }
    if (reset) KConfirmDialog("Clear track?", "Unsaved points will be lost.", "Reset", true,
        { ActivityTrack.reset(); shareMessage = "" }, { reset = false })
}

@Composable
internal fun RouteMap(route: TrackGeometry) {
    val color = LocalAppPalette.current.accentText
    val foreground = KText
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(16.dp)).background(KPanel)) {
        Canvas(Modifier.fillMaxWidth().height(144.dp).padding(16.dp)) {
            val scale = minOf(size.width / route.width, size.height / route.height)
            fun position(point: com.insta360wear.app.core.tools.RoutePoint) =
                center + Offset(point.x * scale, point.y * scale)
            val step = 24.dp.toPx()
            var line = 0f
            while (line < maxOf(size.width, size.height)) {
                if (line < size.width) drawLine(foreground.copy(.07f), Offset(line, 0f), Offset(line, size.height))
                if (line < size.height) drawLine(foreground.copy(.07f), Offset(0f, line), Offset(size.width, line))
                line += step
            }
            for (points in route.paths) {
                val path = Path()
                for ((index, point) in points.withIndex()) {
                    val pos = position(point)
                    if (index == 0) path.moveTo(pos.x, pos.y) else path.lineTo(pos.x, pos.y)
                }
                drawPath(path, color, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            val a = position(route.paths.first().first())
            val b = position(route.paths.last().last())
            drawCircle(foreground, 4.dp.toPx(), a)
            drawCircle(foreground, 6.dp.toPx(), b)
            drawCircle(color, 4.dp.toPx(), b)
        }
        Text("N ↑", color = KDim, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp), fontSize = 11.sp)
    }
}

@Composable
fun BleScanScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val started = rememberStarted()
    val devices = remember { mutableStateListOf<BleDeviceUi>() }
    var scanning by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    val scan = rememberPermissionAction(bluetoothPermissions(), { notice = "Bluetooth permission is required" }) {
        devices.clear()
        scanning = true
        notice = "Scanning for BLE devices…"
        BleCameraClient.startScan(ctx, camerasOnly = false, onDevice = { item ->
            val i = devices.indexOfFirst { it.address == item.address }
            if (i < 0) devices.add(item) else devices[i] = item
        }, onFinished = {
            scanning = false
            notice = "Nearby BLE Devices (${devices.size})"
        }, onError = { scanning = false; notice = it })
    }
    DisposableEffect(started) {
        onDispose { if (scanning) { BleCameraClient.stopScan(); scanning = false; notice = "BLE scan" } }
    }
    LaunchedEffect(Unit) { scan() }
    PageShell("Nearby devices", onBack) {
        Text(tr(notice), color = KText, fontSize = 14.sp)
        KButton(if (scanning) "Cancel" else "Scan Again", Modifier.fillMaxWidth()) {
            if (scanning) {
                BleCameraClient.stopScan()
                scanning = false
                notice = "BLE scan"
            } else scan()
        }
        if (notice == "Bluetooth permission is required") KButton("Settings", Modifier.fillMaxWidth()) { appSettings(ctx) }
        devices.forEach { device ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).background(KPanel, RoundedCornerShape(12.dp))
                .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr(device.name), color = KText, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(device.address, color = KDim, fontSize = 11.sp)
                }
                Spacer(Modifier.width(8.dp))
                Text("${device.rssi} dBm", color = KDim, fontSize = 12.sp)
            }
        }
    }
}
