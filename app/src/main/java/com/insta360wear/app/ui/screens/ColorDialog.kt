package com.insta360wear.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.preview.ColorGrade
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.Insta360WearTheme
import kotlin.math.roundToInt

private val adjustments = listOf("Filter", "Brightness", "Contrast", "Saturation", "Warmth")
    .withIndex().associate { it.index to it.value }
private val filters = ColorGrade.filters.withIndex().associate { it.index to it.value }

@Composable
internal fun ColorDialog(
    grade: ColorGrade, close: () -> Unit, apply: (ColorGrade) -> Unit,
    preview: @Composable (Modifier, ColorGrade) -> Unit,
) {
    var pending by rememberSaveable(grade) { mutableStateOf(grade) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var before by remember { mutableStateOf(false) }
    fun change(value: ColorGrade) {
        before = false
        pending = value
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Insta360WearTheme(true) {
            Column(Modifier.fillMaxSize().background(KBg).systemBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().height(44.dp).background(KPanel), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly) {
                    AlbumAction("Cancel", KText, click = close)
                    AlbumAction(if (before) "After" else "Before", if (before) KAccent else KText, pending.active) {
                        before = !before
                    }
                    AlbumAction("Reset", KText, pending.active) { change(ColorGrade.NONE) }
                    AlbumAction("Apply", KAccent) { apply(pending) }
                }
                preview(Modifier.fillMaxWidth().weight(1f), if (before) ColorGrade.NONE else pending)
                Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                    OptionChips(adjustments, tab, compact = true) { tab = it }
                    Spacer(Modifier.height(6.dp))
                    if (tab == 0) {
                        OptionChips(filters, pending.filter, compact = true) { change(pending.copy(filter = it)) }
                    } else {
                        val label = tr(adjustments.getValue(tab))
                        val (number, limit) = when (tab) {
                            1 -> pending.brightness to 60
                            2 -> pending.contrast to 80
                            3 -> pending.saturation to 100
                            else -> pending.warmth to 60
                        }
                        fun set(v: Int) = change(when (tab) {
                            1 -> pending.copy(brightness = v)
                            2 -> pending.copy(contrast = v)
                            3 -> pending.copy(saturation = v)
                            else -> pending.copy(warmth = v)
                        })
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            AlbumAction("−", KText, number > -limit) { set(number - 1) }
                            Slider(value = number.toFloat(), valueRange = -limit.toFloat()..limit.toFloat(),
                                onValueChange = { set(it.roundToInt()) },
                                modifier = Modifier.weight(1f).semantics { contentDescription = label })
                            AlbumAction("+", KText, number < limit) { set(number + 1) }
                            Text(if (number > 0) "+$number" else number.toString(), fontSize = 13.sp, color = KAccent,
                                textAlign = TextAlign.Center, modifier = Modifier.width(40.dp))
                        }
                    }
                }
            }
        }
    }
}
