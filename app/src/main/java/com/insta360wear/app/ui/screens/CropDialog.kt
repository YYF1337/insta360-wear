package com.insta360wear.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.preview.FlatCrop
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.Insta360WearTheme
import kotlin.math.roundToInt

private val aspects = FlatCrop.labels.withIndex().associate { it.index to it.value }
private fun FlatCrop.percent() = "${(zoom * 100).roundToInt()}%"

@Composable
internal fun CropRow(value: FlatCrop, output: Pair<Int, Int>? = null, open: () -> Unit) {
    val detail = if (value.active) tr(value.label) + "  ·  " + value.percent() +
        (output?.let { "  ·  ${it.first}×${it.second}" } ?: "") else tr("Drag to frame, pinch to zoom")
    KNavRow("Crop", detail, open)
}

@Composable
internal fun CropDialog(
    sourceRatio: Float, initial: FlatCrop, close: () -> Unit, apply: (FlatCrop) -> Unit,
    preview: @Composable (Modifier, FlatCrop, () -> Unit) -> Unit,
) {
    var pending by rememberSaveable(initial, sourceRatio) { mutableStateOf(initial) }
    var grid by rememberSaveable { mutableStateOf(true) }
    var window by remember { mutableStateOf(IntSize.Zero) }
    fun zoom(value: Float) { pending = pending.transform(sourceRatio, scale = value / pending.zoom) }
    val label = tr("Crop preview")
    val zoomLabel = tr("Crop zoom")
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Insta360WearTheme(true) {
            Column(Modifier.fillMaxSize().background(KBg).systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().height(44.dp).background(KPanel),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                    AlbumAction("Cancel", KText, click = close)
                    AlbumAction("Crop grid", if (grid) KAccent else KText) { grid = !grid }
                    AlbumAction("Reset", KText, pending.active) { pending = FlatCrop() }
                    AlbumAction("Apply", KAccent) { apply(pending) }
                }
                // The black gutters are also touchable, so portraits remain easy to move on a small watch.
                Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black).semantics { contentDescription = label }
                    .pointerInput(sourceRatio) {
                        detectTransformGestures { pivot, delta, scale, _ ->
                            val w = window.width.toFloat()
                            val h = window.height.toFloat()
                            if (w > 0 && h > 0) {
                                pending = pending.transform(sourceRatio, delta.x / w, delta.y / h, scale,
                                    (2 * pivot.x - size.width) / w, (2 * pivot.y - size.height) / h)
                            }
                        }
                    }, contentAlignment = Alignment.Center) {
                    Box(Modifier.aspectRatio(pending.ratio(sourceRatio)).clipToBounds().onSizeChanged { window = it }) {
                        preview(Modifier.fillMaxSize(), pending) { pending = FlatCrop(pending.aspect) }
                        if (grid) Canvas(Modifier.matchParentSize()) {
                            val line = Color.White.copy(alpha = .55f)
                            for (i in 1..2) {
                                val x = size.width * i / 3
                                val y = size.height * i / 3
                                drawLine(line, Offset(x, 0f), Offset(x, size.height))
                                drawLine(line, Offset(0f, y), Offset(size.width, y))
                            }
                            drawRect(line, style = Stroke(2.dp.toPx()))
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp)) {
                    OptionChips(aspects, pending.aspect, compact = true) {
                        pending = pending.transform(sourceRatio, newAspect = it)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        AlbumAction("−", KText, pending.zoom > 1f) { zoom(pending.zoom - .1f) }
                        Slider(value = pending.zoom, valueRange = 1f..4f, onValueChange = ::zoom,
                            modifier = Modifier.weight(1f).semantics { contentDescription = zoomLabel })
                        AlbumAction("+", KText, pending.zoom < 4f) { zoom(pending.zoom + .1f) }
                        Text(pending.percent(), color = KAccent, fontSize = 13.sp,
                            textAlign = TextAlign.Center, modifier = Modifier.width(46.dp))
                    }
                }
            }
        }
    }
}
