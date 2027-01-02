package com.insta360wear.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360wear.app.R
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.data.LinkType
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.LocalLibrary
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.LocalAppPalette

@Composable
fun HomeScreen(
    onOpenCapture: () -> Unit,
    onOpenAlbum: (String?) -> Unit,
    onOpenDevice: () -> Unit,
    onOpenDiscovery: () -> Unit,
    onEdit: (String) -> Unit,
) {
    val st by AppState.state.collectAsState()
    val library by LocalLibrary.state.collectAsState()
    val pal = LocalAppPalette.current
    val small = narrowScreen(285)
    val margin = if (small) 10.dp else 16.dp
    val ink = OColors.TextMain
    val button = when {
        st.connecting -> "Connecting…"
        st.recording -> "Recording"
        st.connected -> "Capture"
        else -> "Connect Camera"
    }
    Column(
        Modifier.fillMaxSize().background(pal.cardBg).statusBarsPadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = margin),
    ) {
        Row(Modifier.fillMaxWidth().height(if (small) 44.dp else 55.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Insta360", color = pal.textPrimary, fontWeight = FontWeight.ExtraBold, fontSize = if (small) 17.sp else 22.sp,
                letterSpacing = (-0.7).sp)
            Text("Wear", color = ink, fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 13.sp,
                modifier = Modifier.padding(start = 5.dp).clip(RoundedCornerShape(5.dp)).background(OColors.Yellow)
                    .padding(horizontal = 5.dp, vertical = 2.dp))
            Spacer(Modifier.weight(1f))
            PressBox(Modifier.size(42.dp), onClick = onOpenDevice) {
                Image(painterResource(R.drawable.oi_me_dev_settings), tr("Device"), Modifier.size(23.dp),
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(pal.iconTint))
            }
        }
        PressBox(
            modifier = Modifier.fillMaxWidth().height(if (small) 115.dp else 137.dp)
                .clip(RoundedCornerShape(19.dp))
                .background(Brush.horizontalGradient(listOf(Color(0xFFFFDA19), Color(0xFFFFC800)))),
            onClick = when {
                st.connecting -> onOpenDevice
                st.connected -> onOpenCapture
                else -> onOpenDiscovery
            },
            scaleDown = 0.975f,
        ) {
            if (!small) {
                Box(Modifier.align(Alignment.CenterEnd).fillMaxWidth(0.44f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    if (st.connected) {
                        Image(painterResource(CameraImages.forModel(st.shortName)), null,
                            Modifier.size(146.dp).rotate(10f), contentScale = ContentScale.Fit)
                    } else {
                        Image(painterResource(R.drawable.oi_cam_ace_pro2), null,
                            Modifier.align(Alignment.BottomStart).size(86.dp).rotate(-7f))
                        Image(painterResource(R.drawable.oi_x5_product), null,
                            Modifier.align(Alignment.CenterEnd).padding(end = 24.dp).height(114.dp).rotate(12f))
                    }
                }
            }
            Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(if (small) 1f else 0.61f)
                .padding(start = if (small) 12.dp else 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (st.connected) st.shortName.ifBlank { tr("Camera Connected") } else tr("My camera"),
                    color = ink, fontSize = if (small) 16.sp else 20.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val link = when (st.link) {
                    LinkType.BLE -> tr("Bluetooth")
                    LinkType.WIFI -> "Wi-Fi"
                    LinkType.NONE -> tr("Bluetooth") + "  ·  Wi-Fi"
                }
                Text(link + (st.battery?.let { "  ·  $it%" } ?: ""), color = ink.copy(alpha = .76f),
                    fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                Text(tr(button), color = Color.White, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp).background(ink, RoundedCornerShape(24.dp))
                        .padding(horizontal = 16.dp, vertical = 9.dp))
            }
        }
        Row(Modifier.fillMaxWidth().height(50.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Local Works"), color = pal.textPrimary, fontWeight = FontWeight.Bold,
                fontSize = if (small) 14.sp else 16.sp, modifier = Modifier.weight(1f), maxLines = 1)
            Row(Modifier.clickable { onOpenAlbum(null) }.height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("All"), color = pal.textSecondary, fontSize = 13.sp)
                OImage(R.drawable.oi_me_chevron, 16.dp, tint = pal.textSecondary)
            }
        }
        if (library.works.isEmpty()) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(pal.cardAltBg)
                .clickable { onOpenAlbum(null) }.padding(horizontal = 14.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (!small) {
                    OImage(R.drawable.oi_tab_album_norm, 28.dp, tint = pal.textSecondary)
                    Spacer(Modifier.width(14.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(tr("No local works yet"), color = pal.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(tr("Import or download from Album"), color = pal.textSecondary, fontSize = 12.sp,
                        lineHeight = 16.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().heightIn(max = 160.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val count = if (small) 2 else 3
                repeat(count) { i ->
                    val work = library.works.getOrNull(i)
                    Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(12.dp))) {
                        if (work != null) AlbumTile(AlbumItem.Local(work), false, false, { onOpenAlbum(work.name) }) {
                            if (!work.video || com.insta360wear.app.core.media.MediaFiles.editableVideo(work.name)) onEdit(work.name)
                            else onOpenAlbum(work.name)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}
