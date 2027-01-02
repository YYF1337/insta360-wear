package com.insta360wear.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.*
import com.insta360wear.app.core.preview.FlatCrop
import com.insta360wear.app.core.preview.Reframe
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.LocalAppPalette

@Composable
internal fun ExportQualityDialog(
    initial: VideoEncoding, info: VideoInfo, frame: Reframe, crop: FlatCrop, rotation: Int, overlays: Boolean,
    durationMs: Long, speed: Float, close: () -> Unit, apply: (VideoEncoding) -> Unit,
) {
    var pending by rememberSaveable(initial) { mutableStateOf(initial) }
    val total = pending.videoBytes(durationMs, speed)
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PageShell("Export quality", close, scrollable = false) {
            val accent = LocalAppPalette.current.accentText
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                VideoQuality.entries.forEach { level ->
                    val selected = pending.quality == level
                    val (w, h) = VideoReframer.outputSize(info, frame, crop, rotation, overlays, level)
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (selected) KAccent else KPanel)
                        .selectable(selected, role = Role.RadioButton) { pending = pending.copy(quality = level) }
                        .padding(horizontal = 11.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr(level.label), color = if (selected) OColors.TextMain else KText,
                            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("${w}×${h}  ·  ${level.mbps} Mbps", fontSize = 12.sp,
                            color = if (selected) OColors.TextMain else KDim)
                    }
                }
                Text(tr("Frame rate limit"), color = KDim, fontSize = 13.sp)
                OptionChips(mapOf(24 to "24 fps", 25 to "25 fps", 30 to "30 fps"), pending.fps, compact = true) {
                    pending = pending.copy(fps = it)
                }
                Text("H.264  ·  ${preciseTime((durationMs / speed.toDouble()).toLong())}  ·  ≈ ${MediaFiles.formatSize(total)}",
                    fontWeight = FontWeight.SemiBold, color = accent, fontSize = 14.sp)
                Text(tr("Estimate excludes audio. Encoding speed and file size vary by device."), color = KDim,
                    fontSize = 12.sp, lineHeight = 16.sp)
                Spacer(Modifier.height(4.dp))
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween) {
                AlbumAction("Cancel", KDim, click = close)
                AlbumAction("Apply", accent) { apply(pending) }
            }
        }
    }
}
