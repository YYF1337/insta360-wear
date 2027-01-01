package com.insta360wear.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360wear.app.R
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.ui.components.OColors
import com.insta360wear.app.ui.components.OImage
import com.insta360wear.app.ui.components.PressBox
import com.insta360wear.app.ui.theme.LocalAppPalette

/**
 * Home page following the Lite layout: connection pill, large capture tile,
 * secondary tiles and the Local Works section.
 */
@Composable
fun HomeScreen(
    onOpenCapture: () -> Unit = {},
    onOpenAlbum: () -> Unit = {},
    onOpenDevice: () -> Unit = {},
    onOpenDiscovery: () -> Unit = {},
) {
    val st by AppState.state.collectAsState()
    val pal = LocalAppPalette.current
    val mainBg = if (pal.dark) pal.pageBg else Color.White

    Column(
        Modifier.fillMaxSize().background(mainBg).statusBarsPadding().verticalScroll(rememberScrollState()),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 22.dp).height(27.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PressBox(
                modifier = Modifier.clip(RoundedCornerShape(50.dp)).background(pal.cardAltBg)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                onClick = { if (st.connected) onOpenDevice() else onOpenDiscovery() },
                scaleDown = 0.95f,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tr(if (st.connected) st.shortName.ifEmpty { "Camera Connected" } else "Connect Camera"),
                        fontSize = 12.sp, fontWeight = FontWeight.Medium, color = pal.textPrimary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(5.dp))
                    OImage(R.drawable.oi_arrow_small, 11.dp, tint = pal.iconTint)
                }
            }
            Spacer(Modifier.weight(1f))
            PressBox(onClick = onOpenAlbum) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OImage(R.drawable.oi_album_choose, 16.dp, tint = pal.iconTint)
                    Spacer(Modifier.width(5.dp))
                    Text(tr("Album"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary)
                }
            }
        }

        Spacer(Modifier.height(9.33.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(119.dp)) {
            PressBox(
                modifier = Modifier.weight(177f).fillMaxSize().clip(RoundedCornerShape(12.dp)).background(OColors.Yellow),
                onClick = onOpenCapture,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CameraOutlineGlyph()
                    Spacer(Modifier.height(8.dp))
                    Text(tr("Capture"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = OColors.TextMain)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(177f).fillMaxSize()) {
                Box(
                    Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(4.dp)).background(pal.cardAltBg)
                        .clickable { onOpenAlbum() },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        tr("Album"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary,
                        modifier = Modifier.padding(start = 20.dp),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(4.dp)).background(pal.cardAltBg)
                        .clickable { onOpenDevice() },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        tr("Device"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary,
                        modifier = Modifier.padding(start = 20.dp),
                    )
                }
            }
        }

        Text(
            tr("Local Works"),
            fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary,
            modifier = Modifier.padding(start = 20.dp, top = 22.dp, bottom = 12.dp),
        )

        Box(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(180.dp)
                .clip(RoundedCornerShape(12.dp)).background(pal.cardAltBg),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    tr("No local works yet"), fontSize = 14.sp, color = pal.textSecondary,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    tr("Shoot on camera or download from Album"), fontSize = 12.sp,
                    color = pal.textSecondary, textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun CameraOutlineGlyph() {
    Canvas(Modifier.size(28.dp)) {
        val w = size.width
        val h = size.height
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.085f)
        val dark = Color(0xFF0F0F0D)
        drawRoundRect(
            color = dark,
            topLeft = Offset(w * 0.08f, h * 0.28f),
            size = androidx.compose.ui.geometry.Size(w * 0.84f, h * 0.62f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.12f),
            style = stroke,
        )
        drawLine(dark, Offset(w * 0.34f, h * 0.28f), Offset(w * 0.40f, h * 0.14f), strokeWidth = w * 0.085f)
        drawLine(dark, Offset(w * 0.40f, h * 0.14f), Offset(w * 0.62f, h * 0.14f), strokeWidth = w * 0.085f)
        drawLine(dark, Offset(w * 0.62f, h * 0.14f), Offset(w * 0.66f, h * 0.28f), strokeWidth = w * 0.085f)
        drawCircle(dark, radius = w * 0.17f, center = Offset(w * 0.5f, h * 0.59f), style = stroke)
    }
}
