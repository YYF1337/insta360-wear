package com.insta360wear.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360wear.app.core.data.SettingsPrefs
import com.insta360wear.app.ui.theme.LocalAppPalette
import com.insta360wear.app.core.i18n.tr

val KBg: Color @Composable get() = LocalAppPalette.current.pageBg
val KPanel: Color @Composable get() = LocalAppPalette.current.cardBg
val KPanelHigh: Color @Composable get() = LocalAppPalette.current.cardAltBg
val KAccent = Color(0xFFFFD400)
val KText: Color @Composable get() = LocalAppPalette.current.textPrimary
val KDim: Color @Composable get() = LocalAppPalette.current.textSecondary
val KRed: Color @Composable get() = LocalAppPalette.current.danger

@Composable
fun PageShell(
    title: String,
    onBack: () -> Unit,
    right: (@Composable RowScope.() -> Unit)? = null,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(KBg).pointerInput(Unit) { /* Block taps through overlay pages. */ }) {
        Box(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 14.dp)) {
            Icon(
                Icons.Filled.ArrowBack, tr("Back"), tint = KText,
                modifier = Modifier.align(Alignment.CenterStart).size(44.dp).clickable { onBack() }.padding(9.dp),
            )
            Text(tr(title), color = KText, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 44.dp),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (right != null) {
                Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) { right() }
            }
        }
        val base = Modifier.weight(1f).fillMaxWidth()
        if (scrollable) {
            Column(base.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                Spacer(Modifier.height(12.dp))
                content()
                Spacer(Modifier.height(24.dp))
            }
        } else {
            Column(base) { content() }
        }
    }
}

@Composable
fun KSectionTitle(text: String) {
    Text(tr(text), color = KDim, fontSize = 12.sp,
        modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 8.dp),
    )
}

@Composable
fun KNavRow(label: String, subtitle: String = "", onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(KPanel, RoundedCornerShape(12.dp))
            .clickable { onClick() }.padding(horizontal = 16.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(tr(label), color = KText, fontSize = 15.sp)
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(tr(subtitle), color = KDim, fontSize = 12.sp)
            }
        }
        Icon(Icons.Filled.KeyboardArrowRight, null, tint = KDim)
    }
}

@Composable
fun KKeyValueRow(key: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(KPanel, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(tr(key), color = KDim, fontSize = 15.sp)
        Spacer(Modifier.width(12.dp))
        Text(
            tr(value), color = KText, fontSize = 14.sp, fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End, modifier = Modifier.weight(1f),
        )
    }
}

@Composable
fun KToggleRow(
    label: String,
    subtitle: String = "",
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(KPanel, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled) { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(tr(label), color = if (enabled) KText else KDim, fontSize = 15.sp)
            if (subtitle.isNotEmpty()) Text(tr(subtitle), color = KDim, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        }
        Switch(
            checked = checked,
            onCheckedChange = if (enabled) onChange else null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = KAccent,
                disabledCheckedThumbColor = Color.White,
                disabledCheckedTrackColor = KAccent.copy(alpha = 0.45f),
                uncheckedThumbColor = if (LocalAppPalette.current.dark) Color(0xFFCCCCD2) else Color(0xFF8E8E93),
                uncheckedTrackColor = LocalAppPalette.current.cardAltBg,
                uncheckedBorderColor = KDim,
                disabledUncheckedThumbColor = if (LocalAppPalette.current.dark) Color(0xFFCCCCD2) else Color(0xFF8E8E93),
                disabledUncheckedTrackColor = LocalAppPalette.current.cardAltBg,
                disabledUncheckedBorderColor = KDim,
            ),
        )
    }
}

@Composable
fun KButton(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    val pal = LocalAppPalette.current
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (danger) (if (pal.dark) Color(0xFF3A1515) else Color(0xFFFFE6E4)) else pal.cardAltBg,
            contentColor = if (danger) KRed else pal.textPrimary,
            disabledContainerColor = if (pal.dark) Color(0xFF26262A) else Color(0xFFE5E5EA),
            disabledContentColor = pal.textSecondary,
        ),
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
    ) {
        Text(
            tr(label), fontSize = 14.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun KConfirmDialog(title: String, message: String, confirmText: String = "Confirm", danger: Boolean = false, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = KPanel,
        title = { Text(tr(title), color = KText) },
        text = { Text(tr(message), color = KDim, fontSize = 14.sp) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) {
                Text(tr(confirmText), color = if (danger) KRed else LocalAppPalette.current.accentText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("Cancel"), color = KDim) }
        },
    )
}

/**
 * Reusable Light / Dark / Follow System selector with high-contrast pills.
 */
@Composable
fun KThemeSelector() {
    val pal = LocalAppPalette.current
    val settings by SettingsPrefs.state.collectAsState()
    val options = listOf(
        Triple("System", "Follow System", "Matches phone light/dark mode automatically"),
        Triple("Light", "Light", "Light background with dark text and icons"),
        Triple("Dark", "Dark", "Dark background with light text and icons"),
    )
    val currentDesc = options.firstOrNull { it.first == settings.themeMode }?.third ?: options.first().third
    Column(
        Modifier.fillMaxWidth().padding(vertical = 5.dp)
            .background(KPanel, RoundedCornerShape(12.dp))
            .padding(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (key, label, _) ->
                val sel = settings.themeMode == key
                Box(
                    Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (sel) KAccent else pal.cardAltBg)
                        .clickable { SettingsPrefs.update { s -> s.copy(themeMode = key) } },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(tr(label),
                        color = if (sel) pal.onAccent else pal.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(tr(currentDesc), color = pal.textSecondary, fontSize = 12.sp)
    }
}

/**
 * Reusable Follow System / Chinese / English language selector.
 */
@Composable
fun KLanguageSelector() {
    val pal = LocalAppPalette.current
    val settings by SettingsPrefs.state.collectAsState()
    val options = listOf(
        Triple("System", "Follow System", "Matches phone system language automatically"),
        Triple("Chinese", "中文", "UI and prompts in Simplified Chinese"),
        Triple("English", "English", "UI and prompts in English"),
    )
    val currentDesc = options.firstOrNull { it.first == settings.languageMode }?.third ?: options.first().third
    Column(
        Modifier.fillMaxWidth().padding(vertical = 5.dp)
            .background(KPanel, RoundedCornerShape(12.dp))
            .padding(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (key, label, _) ->
                val sel = settings.languageMode == key
                Box(
                    Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (sel) KAccent else pal.cardAltBg)
                        .clickable { SettingsPrefs.update { s -> s.copy(languageMode = key) } },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        tr(label),
                        color = if (sel) pal.onAccent else pal.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(tr(currentDesc), color = pal.textSecondary, fontSize = 12.sp)
    }
}
