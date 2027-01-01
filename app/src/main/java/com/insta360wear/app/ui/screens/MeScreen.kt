package com.insta360wear.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360wear.app.R
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.data.SettingsPrefs
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.wifi.WifiConnector
import com.insta360wear.app.ui.components.KLanguageSelector
import com.insta360wear.app.ui.components.KThemeSelector
import com.insta360wear.app.ui.components.KToggleRow
import com.insta360wear.app.ui.components.OColors
import com.insta360wear.app.ui.components.OImage
import com.insta360wear.app.ui.components.PressBox
import com.insta360wear.app.ui.theme.LocalAppPalette

@Composable
fun MeScreen(onOpen: (String) -> Unit = {}) {
    val status by AppState.state.collectAsState()
    val pal = LocalAppPalette.current
    val ctx = LocalContext.current
    val settings by SettingsPrefs.state.collectAsState()
    val supports5g = remember { WifiConnector.is5GhzSupported(ctx) }
    val force24Effective = settings.force24Ghz || !supports5g

    Column(
        Modifier.fillMaxSize().background(pal.groupBg).statusBarsPadding().verticalScroll(rememberScrollState()),
    ) {
        Spacer(Modifier.height(12.dp))

        // Device Management card
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(16.dp)).background(pal.cardBg)
                .padding(bottom = 20.dp),
        ) {
            Text(
                tr("Device Management"),
                fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary,
                modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 14.dp),
            )

            Box(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(64.dp)
                    .clip(RoundedCornerShape(8.dp)).background(pal.cardAltBg),
                contentAlignment = Alignment.Center,
            ) {
                if (status.connected) {
                    PressBox(
                        modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp),
                        onClick = { onOpen("devSettings") },
                        scaleDown = 0.97f,
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val tail = status.serialNumber.takeLast(6)
                            val name = ("${status.shortName} $tail").trim().ifBlank { "Insta360 Camera" }
                            Text(
                                tr(name), fontSize = 15.sp, fontWeight = FontWeight.Medium,
                                color = pal.textPrimary, modifier = Modifier.weight(1f),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            OImage(R.drawable.oi_me_chevron, 16.dp, tint = pal.iconTint)
                        }
                    }
                } else {
                    PressBox(
                        modifier = Modifier.fillMaxSize(),
                        onClick = { onOpen("connect") },
                        scaleDown = 0.97f,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OImage(R.drawable.oi_connect_icon, 20.dp, tint = pal.iconTint)
                            Spacer(Modifier.width(8.dp))
                            Text(tr("Connect Device"), fontSize = 14.sp, color = pal.textPrimary)
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                MeFeatureCell(
                    modifier = Modifier.weight(1f),
                    icon = R.drawable.oi_me_dashboard,
                    title = "Device information",
                ) { onOpen("devInfo") }
                MeFeatureCell(
                    modifier = Modifier.weight(1f),
                    icon = R.drawable.oi_me_dev_settings,
                    title = "Device Settings",
                ) { onOpen("devSettings") }
                MeFeatureCell(
                    modifier = Modifier.weight(1f),
                    icon = R.drawable.oi_me_gps,
                    title = "GPS Activity Stats",
                ) { onOpen("gpsStats") }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Appearance / Theme and Language
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(
                tr("Theme"),
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary,
                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
            )
            KThemeSelector()

            Text(
                tr("Language"),
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary,
                modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 8.dp),
            )
            KLanguageSelector()

            Text(
                tr("Connection"),
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary,
                modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 8.dp),
            )
            KToggleRow(
                label = "Force 2.4 GHz connection",
                subtitle = "Switch the camera to a 2.4 GHz channel over BLE when the current channel is outside 1-13",
                checked = force24Effective,
                enabled = supports5g,
                onChange = { on ->
                    if (supports5g) SettingsPrefs.update { it.copy(force24Ghz = on) }
                },
            )
            if (!supports5g) {
                Text(
                    tr("Current device does not support 5 GHz"),
                    color = pal.danger, fontSize = 12.sp,
                    modifier = Modifier.padding(start = 6.dp, top = 4.dp),
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // Smart Accessories card
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(16.dp)).background(pal.cardBg)
                .padding(vertical = 20.dp),
        ) {
            Text(
                tr("Smart Accessories"),
                fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary,
                modifier = Modifier.padding(start = 16.dp, bottom = 14.dp),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
            ) {
                AccCard(R.drawable.oi_me_acc_toast, "Toast") { onOpen("accessories") }
                AccCard(R.drawable.oi_me_acc_snap, "Snap") { onOpen("accessories") }
                AccCard(R.drawable.oi_me_acc_printer, "Pocket Printer") { onOpen("accessories") }
                AccCard(R.drawable.oi_me_acc_other, "Other Accessories") { onOpen("accessories") }
            }
        }

        Spacer(Modifier.height(14.dp))

        // List rows card
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(16.dp)).background(pal.cardBg),
        ) {
            MeListRow(R.drawable.oi_me_gps, "GPS Activity Stats") { onOpen("gpsStats") }
            MeListRow(R.drawable.oi_me_watermark, "Level Gauge") { onOpen("level") }
            MeListRow(R.drawable.oi_me_firmware, "Device information") { onOpen("devInfo") }
            MeListRow(R.drawable.ic_me_info, "About") { onOpen("about") }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun MeFeatureCell(
    modifier: Modifier = Modifier,
    icon: Int,
    title: String,
    onClick: () -> Unit,
) {
    val pal = LocalAppPalette.current
    Column(modifier = modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.TopCenter) {
            OImage(icon, 24.dp, modifier = Modifier.padding(top = 10.dp), tint = pal.iconTint)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            tr(title), fontSize = 12.sp, color = pal.textPrimary,
            textAlign = TextAlign.Center, lineHeight = 14.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AccCard(icon: Int, label: String, onClick: () -> Unit) {
    val pal = LocalAppPalette.current
    Column(
        Modifier.width(104.dp).clip(RoundedCornerShape(8.dp)).background(pal.cardAltBg)
            .clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.height(46.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(
                painter = painterResource(id = icon),
                contentDescription = label,
                modifier = Modifier.size(width = 76.dp, height = 44.dp),
                contentScale = ContentScale.Fit,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            tr(label), fontSize = 12.sp, color = pal.textPrimary,
            textAlign = TextAlign.Center, lineHeight = 14.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MeListRow(icon: Int, title: String, onClick: () -> Unit) {
    val pal = LocalAppPalette.current
    Row(
        Modifier.fillMaxWidth().height(56.dp).clickable(onClick = onClick).padding(start = 16.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OImage(icon, 20.dp, tint = pal.iconTint)
        Spacer(Modifier.width(6.dp))
        Text(
            tr(title), color = pal.textPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        OImage(R.drawable.oi_me_chevron, 16.dp, tint = pal.iconTint)
    }
}
