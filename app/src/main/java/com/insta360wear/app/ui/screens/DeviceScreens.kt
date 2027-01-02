package com.insta360wear.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.*
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.protocol.CameraSettings
import com.insta360wear.app.core.protocol.ProfileSettings
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.LocalAppPalette
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DeviceScreen(onBack: () -> Unit, onOpenDiscovery: () -> Unit, onSettings: () -> Unit) {
    val st by AppState.state.collectAsState()
    val settings by SettingsPrefs.state.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    PageShell("Device information", onBack) {
        Column(Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(16.dp)).padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (st.connected && st.shortName.isNotBlank()) {
                    Image(painterResource(CameraImages.forModel(st.shortName)), null, Modifier.size(74.dp))
                }
                Column(Modifier.weight(1f)) {
                    val label = when {
                        st.connecting -> "Connecting…"
                        st.connected -> st.model.ifBlank { "Camera Connected" }
                        else -> "Not connected"
                    }
                    Text(tr(label), color = KText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text(tr(st.message.ifBlank { "Ensure the device is turned on" }), color = KDim, fontSize = 12.sp,
                        lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            if (st.connecting) KButton("Cancel", Modifier.fillMaxWidth()) { CameraManager.disconnect() }
            else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (st.connected) {
                    KButton("Refresh", Modifier.weight(1f)) { CameraManager.refresh() }
                    KButton("Disconnect", Modifier.weight(1f), enabled = !st.captureBusy && !st.deleting, danger = true) {
                        if (st.recording || CameraManager.downloads.value.running) confirm = true
                        else CameraManager.disconnect()
                    }
                } else {
                    KButton("Connect", Modifier.weight(1f), onClick = onOpenDiscovery)
                    KButton("Direct TCP", Modifier.weight(1f)) { CameraManager.connect() }
                }
            }
        }
        KNavRow("Device Settings", onClick = onSettings)
        if (st.connected) {
            KKeyValueRow("Connection", if (st.wifi) "Wi-Fi" else "Bluetooth")
            KKeyValueRow("Battery", st.battery?.let { "$it%" + if (st.charging) " · ${tr("Charging")}" else "" } ?: "—")
            val storage = if (st.storageTotalGb != null && st.storageFreeGb != null)
                String.format(Locale.US, "%.1f GB free / %.1f GB", st.storageFreeGb, st.storageTotalGb) else "—"
            KKeyValueRow("Storage", storage)
            st.remainingPictures?.let { KKeyValueRow("Photos remaining", it.toString()) }
            st.remainingSeconds?.let { KKeyValueRow("Recording time left", recordingTimeLeft(it)) }
            st.cardState?.let {
                KKeyValueRow("SD card", st.cardError ?: if (it == 0) "Ready" else "—")
            }
            KKeyValueRow("Model", st.model.ifBlank { "—" })
            KKeyValueRow("Serial Number", st.serialNumber.ifBlank { "—" })
            KKeyValueRow("Firmware Version", st.firmware.ifBlank { "—" })
            if (st.uuid.isNotBlank()) KKeyValueRow("UUID", st.uuid)
            st.activateTime?.takeIf { it > 0L }?.let {
                val time = if (it < 100000000000L) it * 1000L else it
                KKeyValueRow("Activation date", DateFormat.getDateInstance().format(Date(time)))
            }
            if (st.wifiSsid.isNotEmpty()) KKeyValueRow("Wi-Fi SSID", st.wifiSsid)
            if (st.wifiChannel > 0) KKeyValueRow("Wi-Fi channel", st.wifiChannel.toString())
        }
        KKeyValueRow("Camera address", settings.cameraHost)
    }
    if (confirm && st.connected) KConfirmDialog(
        "Disconnect?", "Downloads will stop. Recording on the camera will continue.",
        "Disconnect", true, { CameraManager.disconnect() }, { confirm = false },
    )
}

@Composable
fun DeviceSettingsScreen(onBack: () -> Unit, onConnect: () -> Unit) {
    val st by AppState.state.collectAsState()
    val settings by SettingsPrefs.state.collectAsState()
    PageShell("Device Settings", onBack) {
        CameraLens(st)
        CameraControls()
        if (st.connected) CameraParameters()
        else KButton("Connect Camera", Modifier.fillMaxWidth(), onClick = onConnect)
        ViewfinderControls()
        KSectionTitle("Connection")
        KToggleRow("Auto reconnect", "Retry twice after a lost Wi-Fi link", settings.autoReconnect) { value ->
            SettingsPrefs.update { it.copy(autoReconnect = value) }
        }
        KToggleRow("Use camera hostname", settings.cameraHost, settings.cameraHost == AppSettings.CAMERA_DNS,
            enabled = !st.connected && !st.connecting) { value ->
            SettingsPrefs.update { it.copy(cameraHost = if (value) AppSettings.CAMERA_DNS else AppSettings.CAMERA_IP) }
        }
    }
}

@Composable
internal fun CameraControls() {
    val prefs by SettingsPrefs.state.collectAsState()
    val st by AppState.state.collectAsState()
    KSectionTitle("Watch countdown")
    OptionChips(AppSettings.timerChoices.associateWith { if (it == 0) "Off" else "$it s" }, prefs.timerSeconds,
        enabled = !st.captureBusy && st.countdown == 0, compact = true) { s ->
        SettingsPrefs.update { it.copy(timerSeconds = s) }
    }
    if ((st.cameraTimer ?: 0) > 0 && prefs.timerSeconds > 0) {
        Text(tr("Both timers are on. Only the watch countdown can be cancelled here."),
            color = LocalAppPalette.current.accentText, fontSize = 12.sp, lineHeight = 16.sp,
            modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
internal fun ViewfinderControls() {
    val prefs by SettingsPrefs.state.collectAsState()
    KSectionTitle("Viewfinder")
    KToggleRow("Grid", checked = prefs.gridOverlay) { v -> SettingsPrefs.update { it.copy(gridOverlay = v) } }
    KToggleRow("Watch level", checked = prefs.levelGauge) { v -> SettingsPrefs.update { it.copy(levelGauge = v) } }
    KToggleRow("Histogram", "Brightness of the watch preview", prefs.histogram) { v ->
        SettingsPrefs.update { it.copy(histogram = v) }
    }
    KToggleRow("Zebra stripes", "Mark highlights at 95% and above. Saved frames stay clean.", prefs.zebra) { v ->
        SettingsPrefs.update { it.copy(zebra = v) }
    }
    KToggleRow("360° view", "Drag to look around a dual-fisheye preview", prefs.panoramicPreview) { v ->
        SettingsPrefs.update { it.copy(panoramicPreview = v) }
    }
    KToggleRow("Keep screen on", "While the viewfinder is open", prefs.keepScreenOn) { v ->
        SettingsPrefs.update { it.copy(keepScreenOn = v) }
    }
    KToggleRow("Shutter haptics", checked = prefs.haptics) { v -> SettingsPrefs.update { it.copy(haptics = v) } }
}

@Composable
internal fun CameraLens(st: DeviceUiState) {
    val sensor = st.activeSensor ?: return
    if (!st.wifi || sensor !in 1..3) return
    KSectionTitle("Camera lens")
    OptionChips(mapOf(1 to "Front", 2 to "Rear", 3 to "360°"), sensor, st.canChangeMode) { CameraManager.selectLens(it) }
    val hint = when (st.message) {
        "Switching lens…", "Camera did not confirm the lens", "Lens selection unavailable",
        "Camera state changed. Check before shooting.", "Camera mode restore failed", "Camera busy" -> st.message
        else -> "Changing lenses may change the camera preset."
    }
    Text(tr(hint), color = KDim, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(vertical = 6.dp))
}

@Composable
internal fun CameraParameters() {
    val st by AppState.state.collectAsState()
    DisposableEffect(st.link, st.mode, st.activeSensor, st.initialized) {
        if (st.initialized) CameraManager.readSettings()
        onDispose { CameraManager.stopReadingSettings() }
    }
    KSectionTitle("Camera")
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (st.settingBusy || st.readingSettings) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = LocalAppPalette.current.accentText)
            Spacer(Modifier.width(10.dp))
        }
        Text(tr(if (st.recording) "Recording" else st.message), color = KDim, fontSize = 12.sp, modifier = Modifier.weight(1f))
        PresetAction(st)
        Text(tr("Refresh"), color = LocalAppPalette.current.accentText, fontWeight = FontWeight.Bold, fontSize = 13.sp,
            modifier = Modifier.clickable(enabled = !st.readingSettings) { CameraManager.readSettings() }.padding(10.dp))
    }
    if (st.properties.isNotEmpty()) {
        val source = if (st.profiled) "Camera presets" else "The camera confirms each change. Available values vary by model."
        Text(tr(st.mode.label) + "  ·  " + tr(source), color = KDim, fontSize = 12.sp,
            lineHeight = 17.sp, modifier = Modifier.padding(bottom = 6.dp))
    }
    val labels = if (st.profiled) CameraSettings.advancedLabels else CameraSettings.properties
    var picking by remember(st.mode, st.activeSensor, st.link) { mutableStateOf<Int?>(null) }
    for ((id, label) in labels) {
        val value = st.properties[id] ?: continue
        val choices = if (st.profiled) ProfileSettings.forDisplay(id, value, st.settingChoices[id] ?: continue)
            else propertyChoices(id, st.dualLens, value)
        val enabled = st.canChangeMode && choices.size > 1
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)
            .background(KPanel, RoundedCornerShape(14.dp)).clickable(enabled = enabled) { picking = id }
            .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr(label), color = KText, fontSize = 14.sp, lineHeight = 17.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(tr(choices[value] ?: "#$value"), color = if (enabled) LocalAppPalette.current.accentText else KDim,
                fontSize = 13.sp, lineHeight = 16.sp, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        }
        if (picking == id) {
            SettingPicker(label, id, choices, value, st) { picking = null }
        }
    }
    for ((id, label) in CameraSettings.switches) {
        val v = st.switches[id] ?: continue
        KToggleRow(label, checked = v == 1, enabled = st.canChangeMode) {
            CameraManager.changeSetting(id, if (it) 1 else 0, false)
        }
    }
    if (!st.readingSettings && st.properties.isEmpty() && st.switches.isEmpty()) {
        Text(tr("Settings unavailable on this camera"), color = KDim, fontSize = 13.sp)
    }
}

@Composable
private fun SettingPicker(
    label: String, id: Int, choices: Map<Int, String>, selected: Int, st: DeviceUiState, done: () -> Unit,
) {
    var requested by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(requested, st.settingBusy, selected) {
        if (!st.settingBusy && requested == selected) done()
    }
    Dialog(onDismissRequest = done, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PageShell(label, done, scrollable = false) {
            val entries = choices.entries.toList()
            val columns = if (entries.any { it.value.length > 12 }) 1 else 2
            val index = entries.indexOfFirst { it.key == selected }
            val grid = rememberLazyGridState((index - columns).coerceAtLeast(0))
            if (id == CameraSettings.PHOTO_TIMER) {
                Text(tr("Saved on the camera. Starts after the watch countdown."),
                    color = KDim, fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 14.dp))
            }
            if (requested != null) {
                Text(tr(st.message), color = if (st.settingBusy) KDim else KRed, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
            }
            LazyVerticalGrid(columns = GridCells.Fixed(columns), state = grid, contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(entries, key = { it.key }) { (number, text) ->
                    val chosen = number == selected
                    Box(Modifier.clip(RoundedCornerShape(14.dp)).background(if (chosen) KAccent else KPanel)
                        .clickable(enabled = st.canChangeMode) {
                            if (chosen) done() else {
                                requested = number
                                CameraManager.changeSetting(id, number, true)
                            }
                        }.heightIn(min = 46.dp).padding(8.dp), contentAlignment = Alignment.Center) {
                        Text(tr(text), color = if (chosen) OColors.TextMain else KText, fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

private fun propertyChoices(id: Int, dual: Boolean, current: Int): Map<Int, String> {
    val choices = when (id) {
        CameraSettings.VIDEO_SIZE -> if (dual) linkedMapOf(0 to "3840×1920 30", 11 to "3840×1920 60", 12 to "3840×1920 50",
            97 to "3840×1920 24", 3 to "2560×1280 60", 2 to "1920×960 30")
        else linkedMapOf(24 to "4K 30", 23 to "4K 60", 48 to "4K 25", 49 to "4K 24", 39 to "2.7K 30",
            29 to "1080p 30", 40 to "1080p 60", 28 to "1080p 120", 52 to "1080p 25", 53 to "1080p 24")
        CameraSettings.PHOTO_SIZE -> if (dual) linkedMapOf(11 to "11968×5984", 12 to "5952×2976", 2 to "6080×3040")
            else linkedMapOf(3 to "4000×3000", 4 to "4000×2250", 7 to "8000×6000", 8 to "8000×4500")
        CameraSettings.BURST_COUNT -> listOf(3, 5, 7, 9, 10, 14, 30).associateWith { it.toString() }
        CameraSettings.AEB_COUNT -> listOf(3, 5, 7, 9).associateWith { it.toString() }
        else -> CameraSettings.choices[id].orEmpty().withIndex().associate { it.index to it.value }
    }
    val other = when (id) {
        CameraSettings.VIDEO_SIZE -> mapOf(9 to "1440×720 30", 10 to "2880×2880 30", 24 to "4K 30",
            132 to "1530×2720 60", 167 to "3840×3840 30")
        CameraSettings.PHOTO_SIZE -> mapOf(0 to "6912×3456", 1 to "6272×3136", 9 to "2976×2976",
            10 to "5984×5984", 17 to "8192×6144", 18 to "8192×4608", 19 to "4096×3072")
        else -> emptyMap()
    }
    return mapOf(current to (choices[current] ?: other[current] ?: "#$current")) + choices
}

@Composable
internal fun OptionChips(
    options: Map<Int, String>, selected: Int, enabled: Boolean = true,
    compact: Boolean = false, onSelect: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((key, text) in options) {
            val active = selected == key
            Box(Modifier.clip(RoundedCornerShape(14.dp)).background(if (active) KAccent else KPanelHigh)
                .clickable(enabled = enabled && !active) { onSelect(key) }
                .heightIn(min = 40.dp).padding(horizontal = if (compact) 9.dp else 15.dp), contentAlignment = Alignment.Center) {
                Text(tr(text), color = if (active) OColors.TextMain else if (enabled) KText else KDim, fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}
