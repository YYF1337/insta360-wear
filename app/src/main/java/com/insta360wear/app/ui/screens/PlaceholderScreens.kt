package com.insta360wear.app.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360wear.app.R
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.data.CameraFileUi
import com.insta360wear.app.core.data.SettingsPrefs
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.MediaPreview
import com.insta360wear.app.ui.components.KButton
import com.insta360wear.app.ui.components.KConfirmDialog
import com.insta360wear.app.ui.components.KKeyValueRow
import com.insta360wear.app.ui.components.KPanel
import com.insta360wear.app.ui.components.KText
import com.insta360wear.app.ui.components.PageShell
import com.insta360wear.app.ui.components.PressBox
import com.insta360wear.app.ui.theme.LocalAppPalette

private val AlbumGridBg = Color(0xFF161616)
private val AlbumAccent = Color(0xFFFFD400)
private val AlbumDim = Color(0x99FFFFFF)
private val AlbumRed = Color(0xFFFF4040)

private fun isPanoFile(f: CameraFileUi): Boolean {
    val n = f.uri.lowercase()
    return n.contains(".insv") || n.contains(".insp")
}

/**
 * Album laid out like the Lite library: black background, header + compact
 * filter row, full-bleed 3-column square grid (big icons, no file names),
 * long-press multi-select with a bottom action bar, and a tap-to-open preview.
 */
@Composable
fun AlbumScreen(onOpenDiscovery: () -> Unit = {}) {
    val st by AppState.state.collectAsState()
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var filter by remember { mutableStateOf(0) }
    var detailUri by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<List<String>?>(null) }

    LaunchedEffect(st.connected) { if (st.connected) CameraManager.loadFiles() }
    LaunchedEffect(st.connected) {
        if (!st.connected) {
            selecting = false
            selected = emptySet()
            detailUri = null
        }
    }
    // Drop selections of files that no longer exist (deleted / refreshed).
    LaunchedEffect(st.files) {
        val alive = st.files.map { it.uri }.toSet()
        selected = selected.filter { it in alive }.toSet()
    }

    val files = remember(st.files, filter) {
        when (filter) {
            1 -> st.files.filter { isPanoFile(it) }
            2 -> st.files.filter { !it.isVideo }
            3 -> st.files.filter { it.isVideo }
            else -> st.files
        }
    }
    val allSelected = files.isNotEmpty() && files.all { it.uri in selected }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().height(42.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selecting) {
                    Icon(
                        Icons.Filled.Close, "Close", tint = Color.White,
                        modifier = Modifier.size(22.dp).clickable {
                            selecting = false
                            selected = emptySet()
                        },
                    )
                    Text(
                        tr("${selected.size} selected"),
                        color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        tr(if (allSelected) "Unselect all" else "Select all"),
                        color = AlbumAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable {
                            selected = if (allSelected) emptySet() else files.map { it.uri }.toSet()
                        }.padding(4.dp),
                    )
                } else {
                    Text(
                        tr("Album"), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    if (st.connected) {
                        Text(
                            tr("Refresh"), color = AlbumAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { CameraManager.loadFiles() }.padding(4.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        if (st.files.isNotEmpty()) {
                            Text(
                                tr("Select"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable {
                                    selecting = true
                                    selected = emptySet()
                                }.padding(4.dp),
                            )
                        }
                    }
                }
            }

            if (!selecting && st.connected) {
                Row(
                    Modifier.fillMaxWidth().height(28.dp).padding(start = 10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    val filters = listOf("All", "360", "Photos", "Videos")
                    filters.forEachIndexed { idx, label ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(end = 14.dp).clickable { filter = idx },
                        ) {
                            Text(
                                if (label == "360") "360" else tr(label),
                                color = if (filter == idx) Color.White else AlbumDim,
                                fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                            Spacer(Modifier.height(3.dp))
                            Box(
                                Modifier.width(14.dp).height(2.dp)
                                    .background(if (filter == idx) AlbumAccent else Color.Transparent),
                            )
                        }
                    }
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    !st.connected -> AlbumEmpty(
                        tr("No content available"),
                        action = tr("Connect Camera") to onOpenDiscovery,
                    )
                    st.filesLoading && st.files.isEmpty() -> Column(
                        Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(color = AlbumAccent, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                        Spacer(Modifier.height(8.dp))
                        Text(tr("Loading media…"), color = AlbumDim, fontSize = 12.sp)
                    }
                    files.isEmpty() -> AlbumEmpty(tr("No content available"))
                    else -> LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = if (selecting) 8.dp else 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        items(files, key = { it.uri }) { f ->
                            AlbumTile(
                                file = f,
                                selected = f.uri in selected,
                                selectionActive = selecting,
                                onClick = {
                                    if (selecting) {
                                        selected = if (f.uri in selected) selected - f.uri else selected + f.uri
                                    } else {
                                        detailUri = f.uri
                                    }
                                },
                                onLongClick = {
                                    selecting = true
                                    selected = selected + f.uri
                                },
                            )
                        }
                    }
                }
            }

            if (selecting) {
                Row(
                    Modifier.fillMaxWidth().height(46.dp).background(Color(0xF2161616)).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        tr("Download (${selected.size})"),
                        color = if (selected.isEmpty()) Color(0x66FFD400) else AlbumAccent,
                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.clickable(enabled = selected.isNotEmpty()) {
                            selected.forEach { CameraManager.downloadFile(it) }
                            selecting = false
                            selected = emptySet()
                        }.padding(4.dp),
                    )
                    Text(
                        tr("Delete"),
                        color = if (selected.isEmpty()) Color(0x66FF4040) else AlbumRed,
                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable(enabled = selected.isNotEmpty()) {
                            pendingDelete = selected.toList()
                        }.padding(4.dp),
                    )
                    Text(
                        tr("Done"), color = Color.White, fontSize = 13.sp,
                        modifier = Modifier.clickable {
                            selecting = false
                            selected = emptySet()
                        }.padding(4.dp),
                    )
                }
            } else if (!st.connected || st.files.isNotEmpty()) {
                if (st.message.isNotBlank() && st.connected) {
                    Text(
                        tr(st.message), color = Color(0xFFABABB3), fontSize = 11.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
        }

        // Tap-to-open single-file preview with download / delete actions.
        detailUri?.let { uri ->
            val file = st.files.firstOrNull { it.uri == uri }
            AlbumDetail(
                uri = uri,
                isVideo = file?.isVideo == true,
                onClose = { detailUri = null },
                onDownload = { CameraManager.downloadFile(uri) },
                onDelete = { pendingDelete = listOf(uri) },
            )
        }
    }

    pendingDelete?.let { uris ->
        KConfirmDialog(
            title = if (uris.size == 1) tr("Delete file?") else tr("Delete selected files?"),
            message = if (uris.size == 1) uris.first().substringAfterLast('/')
            else tr("Selected files on the camera will be permanently deleted."),
            confirmText = "Delete",
            danger = true,
            onConfirm = {
                uris.forEach { CameraManager.deleteFile(it) }
                if (uris.size > 1) {
                    selecting = false
                    selected = emptySet()
                }
                detailUri = null
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
private fun AlbumEmpty(label: String, action: Pair<String, () -> Unit>? = null) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        EmptyBoxOutline()
        Spacer(Modifier.height(10.dp))
        Text(
            label, color = AlbumDim, fontSize = 13.sp,
            textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp),
        )
        if (action != null) {
            Spacer(Modifier.height(14.dp))
            Box(
                Modifier.clip(RoundedCornerShape(20.dp)).background(AlbumAccent)
                    .clickable { action.second() }
                    .padding(horizontal = 18.dp, vertical = 8.dp),
            ) {
                Text(action.first, color = Color(0xFF1A1A1A), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumTile(
    file: CameraFileUi,
    selected: Boolean,
    selectionActive: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Box(
        Modifier.aspectRatio(1f).background(AlbumGridBg)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        if (file.isVideo) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(Color(0x33FFFFFF)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.PlayArrow, contentDescription = null,
                        tint = Color.White, modifier = Modifier.size(26.dp),
                    )
                }
            }
        } else {
            var thumb by remember(file.uri) { mutableStateOf(MediaPreview.cached(file.uri)) }
            LaunchedEffect(file.uri) {
                if (thumb == null) thumb = MediaPreview.loadPhoto(file.uri, 256)
            }
            val t = thumb
            if (t != null) {
                Image(
                    bitmap = t.asImageBitmap(), contentDescription = null,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                )
            }
        }

        if (isPanoFile(file)) {
            Text(
                "360", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
                    .background(Color(0x66000000), RoundedCornerShape(3.dp)).padding(horizontal = 3.dp),
            )
        }

        if (selectionActive) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp)
                    .background(if (selected) AlbumAccent else Color(0x66000000), CircleShape)
                    .then(if (selected) Modifier else Modifier.border(1.5.dp, Color.White, CircleShape)),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(Icons.Filled.Check, null, tint = Color.Black, modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}

@Composable
private fun AlbumDetail(
    uri: String,
    isVideo: Boolean,
    onClose: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    var bmp by remember(uri) { mutableStateOf<android.graphics.Bitmap?>(MediaPreview.cached(uri)) }
    var loading by remember(uri) { mutableStateOf(!isVideo) }
    LaunchedEffect(uri, isVideo) {
        if (!isVideo) {
            loading = true
            bmp = MediaPreview.loadPhoto(uri, 1024)
            loading = false
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding()) {
        Box(Modifier.fillMaxSize().clickable { onClose() }, contentAlignment = Alignment.Center) {
            when {
                isVideo -> Box(
                    Modifier.size(74.dp).clip(CircleShape).background(Color(0x33FFFFFF)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.PlayArrow, contentDescription = null,
                        tint = Color.White, modifier = Modifier.size(52.dp),
                    )
                }
                loading -> CircularProgressIndicator(color = AlbumAccent, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                bmp != null -> Image(
                    bitmap = bmp!!.asImageBitmap(), contentDescription = null,
                    modifier = Modifier.fillMaxWidth().padding(8.dp), contentScale = ContentScale.Fit,
                )
                else -> Text(tr("No content available"), color = AlbumDim, fontSize = 12.sp)
            }
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(8.dp).size(32.dp)
                .clip(CircleShape).background(Color(0x99000000)).clickable { onClose() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.Close, "Close", tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
        // Bottom scrim keeps the action pills readable over bright photos.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(76.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))),
        )
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.clip(RoundedCornerShape(18.dp)).background(Color(0xCC1C1C1E)).clickable { onDownload() }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(tr("Download"), color = AlbumAccent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Box(
                Modifier.clip(RoundedCornerShape(18.dp)).background(Color(0xCC1C1C1E)).clickable { onDelete() }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(tr("Delete"), color = AlbumRed, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun EmptyBoxOutline() {
    androidx.compose.foundation.Canvas(Modifier.size(54.dp)) {
        val w = size.width
        val h = size.height
        val c = Color(0x55FFFFFF)
        val sw = w * 0.035f
        val cx = w * 0.5f
        val top = h * 0.16f
        val mid = h * 0.36f
        val bot = h * 0.80f
        drawLine(c, androidx.compose.ui.geometry.Offset(cx, top), androidx.compose.ui.geometry.Offset(w * 0.88f, mid), sw)
        drawLine(c, androidx.compose.ui.geometry.Offset(cx, top), androidx.compose.ui.geometry.Offset(w * 0.12f, mid), sw)
        drawLine(c, androidx.compose.ui.geometry.Offset(w * 0.12f, mid), androidx.compose.ui.geometry.Offset(w * 0.12f, bot - h * 0.14f), sw)
        drawLine(c, androidx.compose.ui.geometry.Offset(w * 0.88f, mid), androidx.compose.ui.geometry.Offset(w * 0.88f, bot - h * 0.14f), sw)
        drawLine(c, androidx.compose.ui.geometry.Offset(w * 0.12f, bot - h * 0.14f), androidx.compose.ui.geometry.Offset(cx, bot), sw)
        drawLine(c, androidx.compose.ui.geometry.Offset(w * 0.88f, bot - h * 0.14f), androidx.compose.ui.geometry.Offset(cx, bot), sw)
        drawLine(c, androidx.compose.ui.geometry.Offset(w * 0.12f, mid), androidx.compose.ui.geometry.Offset(cx, mid + h * 0.2f), sw)
        drawLine(c, androidx.compose.ui.geometry.Offset(w * 0.88f, mid), androidx.compose.ui.geometry.Offset(cx, mid + h * 0.2f), sw)
        drawLine(c, androidx.compose.ui.geometry.Offset(cx, mid + h * 0.2f), androidx.compose.ui.geometry.Offset(cx, bot), sw)
    }
}

@Composable
fun DeviceScreen(onBack: () -> Unit, onOpenDiscovery: () -> Unit = {}) {
    val st by AppState.state.collectAsState()
    val settings by SettingsPrefs.state.collectAsState()
    val palette = LocalAppPalette.current
    PageShell("Device", onBack) {
        Column(
            Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(16.dp)).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                tr(
                    when {
                        st.connecting -> "Connecting…"
                        st.connected -> "Camera Connected"
                        else -> "Not connected"
                    },
                ),
                color = KText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                tr(
                    st.message.ifBlank {
                        if (st.connected) "Camera Wi-Fi channel is ready"
                        else "Connect to the camera Wi-Fi hotspot first"
                    },
                ),
                color = palette.textSecondary, fontSize = 12.sp, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (st.connected) {
                    KButton(tr("Refresh"), modifier = Modifier.weight(1f)) { CameraManager.refresh() }
                    KButton(tr("Disconnect"), modifier = Modifier.weight(1f), danger = true) { CameraManager.disconnect() }
                } else {
                    KButton(
                        tr("Connect via BLE"),
                        modifier = Modifier.weight(1f),
                        enabled = !st.connecting && !st.scanningBle,
                    ) { onOpenDiscovery() }
                    KButton(tr("Direct TCP"), modifier = Modifier.weight(1f), enabled = !st.connecting) {
                        CameraManager.connect()
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        KKeyValueRow("Connection status", when {
            st.connecting -> "Connecting…"
            st.connected -> "Connected"
            else -> "Not connected"
        })
        KKeyValueRow("Camera address", settings.cameraHost)
        KKeyValueRow("Model", st.model.ifBlank { "—" })
        KKeyValueRow("Serial Number", st.serialNumber.ifBlank { "—" })
        KKeyValueRow("Firmware Version", st.firmware.ifBlank { "—" })
        KKeyValueRow(
            "Battery",
            if (st.connected) "${st.battery}%${if (st.charging) " · ${tr("Charging")}" else ""}" else "—",
        )
        KKeyValueRow(
            "Storage",
            if (st.connected && st.storageTotalGb > 0.0) {
                String.format(java.util.Locale.US, "%.1f / %.1f GB", st.storageTotalGb - st.storageFreeGb, st.storageTotalGb)
            } else "—",
        )
        KKeyValueRow("Wi-Fi SSID", st.wifiSsid.ifBlank { "—" })
        KKeyValueRow("Wi-Fi channel", if (st.wifiChannel > 0) st.wifiChannel.toString() else "—")
    }
}

@Composable
fun CaptureStubScreen(connected: Boolean, onExit: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.ArrowBack, "Back", tint = Color.White,
                modifier = Modifier.size(26.dp).clickable { onExit() },
            )
            Text(
                tr("Capture"), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
            )
            Spacer(Modifier.size(26.dp))
        }

        Column(
            Modifier.align(Alignment.Center).padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                tr(if (connected) "Live preview is not implemented yet" else "Camera not connected"),
                color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                tr(if (connected) "Preview stream coming in a later build" else "Connect to the camera Wi-Fi hotspot first"),
                color = Color(0xFFABABB3), fontSize = 12.sp, textAlign = TextAlign.Center,
            )
        }

        PressBox(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp).size(58.dp),
            onClick = {},
            enabled = connected,
            scaleDown = 0.92f,
        ) {
            Image(
                painter = painterResource(
                    id = if (connected) R.drawable.oi_main_shutter_conn else R.drawable.oi_main_shutter_unconn,
                ),
                contentDescription = "Shutter",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

@Composable
fun PlaceholderScreen(title: String, onBack: () -> Unit) {
    PageShell(title, onBack) {
        Column(
            Modifier.fillMaxWidth().padding(top = 4.dp).background(KPanel, RoundedCornerShape(16.dp))
                .padding(vertical = 28.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(tr("Coming soon"), color = KText, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(
                tr("This page will be available in a later build"),
                color = pal().textSecondary, fontSize = 12.sp, textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun pal() = LocalAppPalette.current
