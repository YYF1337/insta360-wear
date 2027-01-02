package com.insta360wear.app.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.camera.CameraPreset
import com.insta360wear.app.core.camera.PresetStore
import com.insta360wear.app.core.camera.attempt
import com.insta360wear.app.core.data.DeviceUiState
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.protocol.CameraSettings
import com.insta360wear.app.core.protocol.ProfileSettings
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.LocalAppPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PresetAction(st: DeviceUiState) {
    val current = remember(st) { CameraPreset.current(st) } ?: return
    var visible by remember(current.scope) { mutableStateOf(false) }
    AlbumAction("Watch presets", LocalAppPalette.current.accentText, st.canChangeMode && !st.readingSettings) {
        visible = true
    }
    if (visible) PresetDialog(st, current) { visible = false }
}

private enum class PresetActionType { REPLACE, DELETE, APPLY }

@Composable
private fun PresetDialog(st: DeviceUiState, current: CameraPreset, close: () -> Unit) {
    val ctx = LocalContext.current
    val accent = LocalAppPalette.current.accentText
    val scope = rememberCoroutineScope()
    val store = remember(current.scope) {
        PresetStore(ctx.getSharedPreferences("camera_presets", Context.MODE_PRIVATE), current.scope)
    }
    var slot by remember { mutableIntStateOf(1) }
    var saved by remember(slot) { mutableStateOf<CameraPreset?>(null) }
    var busy by remember(slot) { mutableStateOf(true) }
    var message by remember(slot) { mutableStateOf("") }
    var applying by remember(slot) { mutableStateOf(false) }
    var confirm by remember(slot) { mutableStateOf<PresetActionType?>(null) }
    val waiting = busy || st.settingBusy || st.readingSettings
    val enabled = st.canChangeMode && !waiting
    val target = saved
    val matches = target?.matches(st.properties) == true
    val sensor = when (st.activeSensor) { 1 -> "Front"; 2 -> "Rear"; else -> "360°" }
    LaunchedEffect(store, slot) {
        val loaded = attempt { withContext(Dispatchers.IO) { store.load(slot) } }
        saved = loaded.getOrNull()
        if (loaded.isFailure) message = "Cannot read preset"
        busy = false
    }
    fun save(next: CameraPreset?) {
        if (!enabled) return
        busy = true
        applying = false
        val id = slot
        scope.launch {
            if (attempt { withContext(Dispatchers.IO) { store.save(id, next) } }.getOrDefault(false)) {
                saved = next
                message = if (next == null) "Preset deleted" else "Saved"
            } else message = "Cannot save preset"
            busy = false
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PageShell("Watch presets", close) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr(sensor) + "  ·  " + tr(st.mode.label), color = KText, fontSize = 14.sp,
                    modifier = Modifier.weight(1f), lineHeight = 18.sp)
                AlbumAction("Refresh", accent, enabled) {
                    applying = false
                    message = ""
                    CameraManager.readSettings()
                }
            }
            OptionChips(mapOf(1 to "A", 2 to "B", 3 to "C"), slot, !waiting) { slot = it }
            val hint = when {
                st.settingBusy || applying -> st.message
                busy || st.readingSettings -> "Loading…"
                message.isNotEmpty() -> message
                target == null -> "Empty slot. Save the settings shown below."
                matches -> "Settings already match"
                else -> "Current → saved"
            }
            val failed = !waiting && (applying && hint != "Preset applied" || hint.startsWith("Cannot"))
            Text(tr(hint), color = if (failed) KRed else KDim, fontSize = 13.sp, lineHeight = 17.sp,
                modifier = Modifier.padding(vertical = 8.dp))
            if (failed && applying) Text(tr("Some settings may have changed. Check the camera before retrying."),
                color = KDim, fontSize = 12.sp, lineHeight = 16.sp)
            if (target != null) KButton("Apply preset", Modifier.fillMaxWidth(), enabled && !matches) {
                confirm = PresetActionType.APPLY
            }
            if (!busy) {
                for ((id, field) in (target ?: current).fields) {
                    val actual = st.properties[id]
                    val diff = actual != field.value
                    val before = if (actual == null) "—" else
                        ProfileSettings.forDisplay(id, actual, st.settingChoices[id].orEmpty()).getValue(actual)
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr(CameraSettings.advancedLabels.getValue(id)), color = KText, fontSize = 13.sp,
                            lineHeight = 17.sp, modifier = Modifier.weight(1f))
                        Text((if (diff) tr(before) + " → " else "") + tr(field.label),
                            color = if (diff) accent else KDim, textAlign = TextAlign.End, fontSize = 13.sp,
                            lineHeight = 17.sp, modifier = Modifier.weight(1.3f))
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                KButton("Save current", Modifier.weight(1.3f), enabled && current != target && message != "Cannot read preset") {
                    if (target == null) save(current) else confirm = PresetActionType.REPLACE
                }
                if (target != null) KButton("Delete", Modifier.weight(1f), enabled, danger = true) {
                    confirm = PresetActionType.DELETE
                }
            }
            Text(tr("Slots belong to this camera, firmware, lens and mode. The watch countdown stays separate."),
                fontSize = 12.sp, color = KDim, lineHeight = 16.sp, modifier = Modifier.padding(vertical = 8.dp))
        }
        when (confirm) {
            PresetActionType.REPLACE -> KConfirmDialog("Replace preset?", "Save current settings in this slot.",
                "Save", onConfirm = { save(current) }, onDismiss = { confirm = null })
            PresetActionType.DELETE -> KConfirmDialog("Delete preset?", "Only the watch preset will be deleted.",
                "Delete", true, { save(null) }, { confirm = null })
            PresetActionType.APPLY -> KConfirmDialog("Apply preset?", "Changes camera settings one at a time. A failure stops the remaining changes.",
                "Apply", onConfirm = {
                    if (target != null && enabled) {
                        applying = true
                        CameraManager.applyPreset(target)
                    }
                }, onDismiss = { confirm = null })
            null -> Unit
        }
    }
}
