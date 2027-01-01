package com.insta360wear.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.ui.components.CameraImages
import com.insta360wear.app.ui.components.KDim
import com.insta360wear.app.ui.components.KText
import com.insta360wear.app.ui.components.OColors
import com.insta360wear.app.ui.components.PressBox
import com.insta360wear.app.ui.theme.LocalAppPalette

/**
 * Camera discovery sheet mirroring the Lite "Device found" sheet.
 * The product render is only shown once a device has actually been discovered
 * (or connected); before that a neutral placeholder is displayed instead of
 * assuming a camera model. Model images/titles follow Lite's CameraImages
 * mapping so every supported Insta360 model is labelled correctly.
 */
@Composable
fun CameraDiscoveryScreen(onBack: () -> Unit) {
    val st by AppState.state.collectAsState()
    val pal = LocalAppPalette.current
    val dark = pal.dark
    val busy = st.connecting || st.scanningBle
    val noIndication = remember { MutableInteractionSource() }

    LaunchedEffect(Unit) {
        if (!st.connected && !st.connecting && !st.scanningBle) CameraManager.startBleScan()
    }
    LaunchedEffect(st.connected) {
        if (st.connected) onBack()
    }

    val sheetBg = if (dark) pal.pageBg else Color.White
    val cardBg = if (dark) pal.cardBg else Color(0xFFFAFAFA)
    val listBg = if (dark) pal.cardAltBg else OColors.CardGrey
    val dividerInk = if (dark) Color(0xFFCCCCD2) else Color(0xFF222222)
    val closeTint = pal.textSecondary

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(
            Modifier.fillMaxWidth().fillMaxSize()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(sheetBg)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(bottom = 10.dp),
        ) {
            // Top bar: ? circle | Device found | X
            Box(Modifier.fillMaxWidth().height(48.dp)) {
                Box(
                    Modifier.align(Alignment.CenterStart).padding(start = 16.dp).size(24.dp)
                        .border(1.5.dp, dividerInk, CircleShape).clickable { onBack() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(tr("?"), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = KText)
                }
                Text(
                    tr("Device found"),
                    fontSize = 18.sp, fontWeight = FontWeight.Bold, color = KText,
                    modifier = Modifier.align(Alignment.Center),
                )
                Box(
                    Modifier.align(Alignment.CenterEnd).padding(end = 12.dp).size(32.dp)
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Close, contentDescription = "Close",
                        tint = closeTint, modifier = Modifier.size(22.dp),
                    )
                }
            }

            // Product card
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(8.dp)).background(cardBg)
                    .padding(vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val discoveredLabel = st.bleDevices.firstOrNull()?.name
                val knownLabel = discoveredLabel?.takeIf { it.isNotBlank() }
                    ?: st.shortName.takeIf { it.isNotBlank() }
                val title = when {
                    discoveredLabel != null -> CameraImages.modelHintFromRaw(discoveredLabel).ifEmpty { cleanDeviceLabel(discoveredLabel) }
                    st.shortName.isNotBlank() -> st.shortName
                    else -> "Insta360 Camera"
                }
                if (knownLabel != null) {
                    Image(
                        painter = painterResource(id = CameraImages.forDeviceLabel(knownLabel)),
                        contentDescription = title,
                        modifier = Modifier.height(84.dp).padding(horizontal = 8.dp),
                        contentScale = ContentScale.Fit,
                    )
                } else {
                    // No device identified yet: show a neutral placeholder instead of guessing a model.
                    Box(Modifier.height(84.dp).width(120.dp), contentAlignment = Alignment.Center) {
                        CameraPlaceholderGlyph(tint = pal.textSecondary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    tr(title), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = KText,
                    textAlign = TextAlign.Center, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    tr("Ensure the device is turned on"), fontSize = 13.sp, color = KDim,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 12.dp),
                )

                Spacer(Modifier.height(10.dp))
                PressBox(
                    modifier = Modifier.width(128.dp).height(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (busy) OColors.YellowSoft else OColors.Yellow),
                    onClick = {
                        if (st.connecting || st.scanningBle) return@PressBox
                        if (st.bleDevices.isNotEmpty()) CameraManager.connectBle(st.bleDevices[0].address)
                        else CameraManager.startBleScan()
                    },
                    scaleDown = 0.95f,
                ) {
                    Text(
                        text = tr(
                            when {
                                st.connecting -> "Connecting..."
                                st.scanningBle -> "Searching."
                                st.bleDevices.isNotEmpty() -> "Connect"
                                else -> "Retry"
                            },
                        ),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (busy) Color(0xFF5C4E1F) else Color(0xFF0F0F0D),
                    )
                }
            }

            // Discovered devices label + yellow progress arc
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("Discovered devices"), fontSize = 14.sp, color = KDim)
                if (busy) {
                    Spacer(Modifier.width(8.dp))
                    CircularProgressIndicator(
                        color = OColors.Yellow,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (st.bleDevices.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 170.dp)
                        .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                ) {
                    st.bleDevices.forEachIndexed { idx, dev ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                .clip(RoundedCornerShape(10.dp)).background(listBg)
                                .clickable(enabled = !st.connecting) { CameraManager.connectBle(dev.address) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    tr(cleanDeviceLabel(dev.name)), fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium, color = KText,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                                Text(
                                    tr("Tap to connect"), fontSize = 12.sp, color = KDim,
                                    maxLines = 1,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                tr(if (st.connecting) "Connecting" else "Connect"),
                                fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = pal.accentText,
                                maxLines = 1,
                            )
                        }
                    }
                }
            } else if (st.message.isNotBlank() && !st.scanningBle) {
                Text(
                    tr(st.message), fontSize = 12.sp, color = KDim,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun CameraPlaceholderGlyph(tint: Color) {
    Canvas(Modifier.size(44.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.075f)
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.08f, h * 0.30f),
            size = Size(w * 0.84f, h * 0.58f),
            cornerRadius = CornerRadius(w * 0.12f),
            style = stroke,
        )
        drawLine(tint, Offset(w * 0.34f, h * 0.30f), Offset(w * 0.40f, h * 0.16f), strokeWidth = w * 0.075f)
        drawLine(tint, Offset(w * 0.40f, h * 0.16f), Offset(w * 0.62f, h * 0.16f), strokeWidth = w * 0.075f)
        drawLine(tint, Offset(w * 0.62f, h * 0.16f), Offset(w * 0.66f, h * 0.30f), strokeWidth = w * 0.075f)
        drawCircle(tint, radius = w * 0.16f, center = Offset(w * 0.5f, h * 0.59f), style = stroke)
    }
}

private fun cleanDeviceLabel(raw: String): String {
    val beforeParen = raw.substringBefore('(').trim()
    return beforeParen.ifBlank { raw }.let { s ->
        if (s.length > 24) s.take(24) else s
    }
}
