package com.insta360wear.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.CameraClips
import com.insta360wear.app.core.preview.Watermark
import com.insta360wear.app.core.preview.WatermarkBadge
import com.insta360wear.app.core.tools.DashboardCorner
import com.insta360wear.app.core.tools.DashboardStyle
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.Insta360WearTheme
import java.time.format.DateTimeFormatter

@Composable
internal fun WatermarkPreview(mark: Watermark, dashboard: DashboardStyle? = null) {
    val badge = remember(mark) { WatermarkBadge(mark) }
    Canvas(Modifier.fillMaxSize()) {
        badge.drawOn(drawContext.canvas.nativeCanvas, size.width, size.height, dashboard)
    }
}

@Composable
internal fun WatermarkDialog(
    name: String, mark: Watermark?, close: () -> Unit, apply: (Watermark?) -> Unit,
    preview: @Composable (Modifier, Watermark?) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(mark?.text ?: "Insta360 Wear") }
    var editing by remember { mutableStateOf(false) }
    var style by rememberSaveable { mutableStateOf(mark ?: Watermark("Insta360 Wear")) }
    val pending = text.trim().takeIf { it.isNotEmpty() }?.let { style.copy(text = it) }
    val date = remember(name) { CameraClips.captureTime(name)?.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Insta360WearTheme(true) {
            val focus = LocalFocusManager.current
            val field = remember { FocusRequester() }
            fun stopEditing() {
                focus.clearFocus()
                editing = false
            }
            BoxWithConstraints(Modifier.fillMaxSize().background(KBg).systemBarsPadding().imePadding()) {
                val inputHeight = minOf(164.dp, maxHeight * .47f)
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().height(44.dp).background(KPanel).padding(horizontal = 5.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        AlbumAction("Cancel", KText, click = close)
                        Spacer(Modifier.weight(1f))
                        if (mark != null) AlbumAction("Remove", KRed) { apply(null) }
                        AlbumAction("Apply", KAccent, pending != null) { apply(pending) }
                    }
                    preview(Modifier.fillMaxWidth().weight(1f), pending)
                    Column(Modifier.fillMaxWidth().heightIn(max = inputHeight).verticalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 4.dp)) {
                        if (editing) {
                            OutlinedTextField(text, { if (Watermark.valid(it)) text = it }, singleLine = true,
                                label = { Text(tr("Watermark text") + "  ${text.codePointCount(0, text.length)}/${Watermark.LIMIT}", fontSize = 12.sp) },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { stopEditing() }),
                                modifier = Modifier.fillMaxWidth().focusRequester(field))
                            LaunchedEffect(Unit) { field.requestFocus() }
                        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(text.ifEmpty { tr("Watermark text") }, color = KText, fontSize = 14.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            AlbumAction("Edit text", KAccent) { editing = true }
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                            if (editing) AlbumAction("Done", KAccent) { stopEditing() }
                            if (date != null) AlbumAction("Camera time", KAccent) { stopEditing(); text = date }
                            AlbumAction("Insta360 Wear", KAccent) { stopEditing(); text = "Insta360 Wear" }
                            AlbumAction("Clear", KText) { text = "" }
                        }
                        OptionChips(DashboardCorner.entries.associate { it.ordinal to it.label }, style.corner.ordinal,
                            compact = true) { style = style.copy(corner = DashboardCorner.entries[it]) }
                        Spacer(Modifier.height(8.dp))
                        KToggleRow("Larger text", checked = style.large) { style = style.copy(large = it) }
                        KToggleRow("Dark backing", checked = style.background) { style = style.copy(background = it) }
                        Text(tr("Only exported copies include this text."), color = KDim, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                }
            }
        }
    }
}
