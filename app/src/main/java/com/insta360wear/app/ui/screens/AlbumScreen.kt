package com.insta360wear.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360wear.app.R
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.data.CameraFileUi
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.*
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.Insta360WearTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal sealed class AlbumItem(val key: String, val name: String, val video: Boolean) {
    class Remote(file: CameraFileUi) : AlbumItem(file.uri, file.name, file.isVideo)
    class Local(val work: LocalWork) : AlbumItem(work.cacheKey, work.name, work.video)
    val path get() = if (this is Local) work.file.absolutePath else key
    val pano get() = name.endsWith(".insv", true) || name.endsWith(".insp", true) ||
        (name.startsWith("DUAL_") && name.endsWith(".mp4", true))
    val proxy get() = CameraClips.isProxy(name)

    suspend fun bitmap(max: Int) = when (this) {
        is Local -> MediaPreview.local(work, max)
        is Remote -> MediaPreview.loadPhoto(key, max)
    }
}

/** A new key immediately retires the old result. Never show or select items from a stale search. */
@Composable
private fun <T : Any> albumResult(count: Int, vararg keys: Any?, compute: (() -> Unit) -> T): T? {
    val slot = remember(*keys) {
        mutableStateOf(if (count <= CameraCatalog.PAGE_SIZE) compute {} else null)
    }
    if (slot.value == null) LaunchedEffect(slot) {
        slot.value = withContext(Dispatchers.Default) { compute { ensureActive() } }
    }
    return slot.value
}

@Composable
fun AlbumScreen(
    initialLocal: Boolean, initialWork: String?, onSource: (Boolean) -> Unit, onConsumed: () -> Unit,
    onOpenDiscovery: () -> Unit, onEdit: (List<String>) -> Unit, onLocalCopy: (String) -> Unit,
) {
    val st by AppState.state.collectAsState()
    val library by LocalLibrary.state.collectAsState()
    val downloads by CameraManager.downloads.collectAsState()
    val local = initialLocal
    val loading = if (local) library.loading else st.filesLoading
    val available = local || st.wifi
    val message = if (local) library.message else st.fileMessage
    var selecting by remember(local, available) { mutableStateOf(false) }
    var selected by remember(local, available) { mutableStateOf(setOf<String>()) }
    // Saveable inputs alone cannot distinguish a restored camera tab from the local library.
    var filter by key(local) { rememberSaveable { mutableIntStateOf(0) } }
    var query by key(local, available) { rememberSaveable { mutableStateOf(AlbumSearch()) } }
    var searching by key(local, available) { rememberSaveable { mutableStateOf(false) } }
    var detail by key(local, available) { rememberSaveable { mutableStateOf<String?>(null) } }
    var pendingDelete by remember(local, available) { mutableStateOf(emptyList<AlbumItem>()) }
    var dense by rememberSaveable { mutableStateOf(false) }
    var descending by rememberSaveable { mutableStateOf(true) }
    var groupProxies by rememberSaveable { mutableStateOf(true) }
    var byDate by rememberSaveable { mutableStateOf(false) }
    var importUnavailable by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        LocalLibrary.import(it)
    }
    fun importFiles() {
        runCatching { launcher.launch(arrayOf("image/*", "video/*", "application/octet-stream")) }
            .onFailure { importUnavailable = true }
    }
    val all = remember(if (local) library.works else st.files, local) {
        if (local) library.works.map { AlbumItem.Local(it) } else st.files.map { AlbumItem.Remote(it) }
    }
    val hasProxy = remember(all) { all.any { it.proxy } }
    val paths = remember(all) { all.map { it.path } }
    val links = albumResult(paths.size, paths) { CameraClips.links(paths, it) }
    val previews = links?.proxies.orEmpty()
    val hidden = links?.grouped.orEmpty()
    val lookup = remember(all) { all.associateBy { it.path } }
    val localByKey = remember(library.works) { library.works.associateBy { it.cacheKey } }
    val copies = remember(st.downloaded, localByKey) {
        buildMap {
            for ((uri, key) in st.downloaded) localByKey[key]?.let { put(uri, it) }
        }
    }
    val grouped = !query.active && groupProxies && filter in listOf(0, 3) && previews.isNotEmpty()
    val category = remember(all, filter) {
        when (filter) {
            1 -> all.filter { it.pano }
            2 -> all.filterNot { it.video }
            3 -> all.filter { it.video }
            4 -> all.filter { it is AlbumItem.Local && it.work.favorite }
            5 -> all.filter { it.proxy }
            else -> all
        }
    }
    val marked = if (local || query.mark == DownloadMark.ANY) emptySet() else copies.keys
    val index = if (searching || query.active || byDate) albumResult(category.size, category) { check ->
        AlbumIndex(category, { it.key }, { it.name }, { (it as? AlbumItem.Local)?.work?.modified }, checkActive = check)
    } else null
    val criteria = query
    val newest = descending
    val dated = byDate
    val result = if (links == null || (dated || criteria.active) && index == null) null
    else albumResult(category.size, category, if (dated || criteria.active) index else null,
        criteria, marked, newest, grouped, dated, links) {
        if (dated) requireNotNull(index).timeline(newest, criteria, marked) { grouped && it.path in hidden }
        else {
            val shown = when {
                grouped -> category.filterNot { it.path in hidden }
                !criteria.active -> category
                else -> requireNotNull(index).matches(criteria, marked)
            }
            mapOf(null to if (newest) shown else shown.asReversed())
        }
    }
    val sections = result.orEmpty()
    val files = remember(sections) { sections.values.singleOrNull() ?: sections.values.flatten() }
    val selectedItems = remember(files, selected) { if (selected.isEmpty()) emptyList() else files.filter { it.key in selected } }
    val allSelected = files.isNotEmpty() && files.size == selectedItems.size
    val current = remember(all, detail) { detail?.let { key -> all.firstOrNull { it.key == key } } }
    val position = remember(current, files) { if (current == null) -1 else files.indexOf(current) }
    val small = narrowScreen(275)
    val grid = rememberLazyGridState()
    LaunchedEffect(local, filter, query, descending, dense, grouped, byDate) { grid.scrollToItem(0) }
    fun clearSelection() { selecting = false; selected = emptySet() }
    BackHandler(enabled = query.active && !selecting && detail == null) { query = AlbumSearch() }
    BackHandler(enabled = selecting && detail == null) { clearSelection() }
    LaunchedEffect(local, st.wifi, hasProxy) {
        if ((!local && filter == 4) || (!hasProxy && filter == 5)) filter = 0
        if (local) LocalLibrary.refresh() else if (st.wifi) CameraManager.loadFiles()
    }
    LaunchedEffect(all, initialWork, library.loading) {
        if (local && initialWork != null && !library.loading) {
            query = AlbumSearch()
            filter = 0
            val opened = all.firstOrNull { it.name == initialWork }
            if (opened?.proxy == true) filter = 5
            detail = opened?.key
            onConsumed()
        }
        if (!loading && detail != null && all.none { it.key == detail }) detail = null
    }
    LaunchedEffect(files, result != null) {
        if (result == null || selected.isEmpty()) return@LaunchedEffect
        val keys = files.mapTo(mutableSetOf()) { it.key }
        selected = selected.intersect(keys)
    }

    Insta360WearTheme(true) {
        Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (selecting) {
                    AlbumAction("Cancel") { clearSelection() }
                    Text(tr("${selectedItems.size} selected"), modifier = Modifier.weight(1f), color = Color.White,
                        textAlign = TextAlign.Center, fontSize = 13.sp, maxLines = 1)
                    AlbumAction(if (allSelected) "Unselect all" else "Select all", OColors.Yellow) {
                        selected = if (allSelected) emptySet() else files.mapTo(mutableSetOf()) { it.key }
                    }
                } else {
                    for ((label, value) in listOf("Camera" to false, "Local" to true)) {
                        Text(tr(label), color = if (value == local) Color.White else OColors.White56, fontSize = if (small) 14.sp else 16.sp,
                            fontWeight = FontWeight.Bold, modifier = Modifier.clickable { onSource(value) }.padding(8.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    if (available) {
                        if (local) AlbumAction("Import", OColors.Yellow, !library.processing) { importFiles() }
                        else AlbumIcon(R.drawable.oi_album_date, "Refresh") { CameraManager.loadFiles(force = true) }
                        if (!small || files.isNotEmpty()) AlbumIcon(R.drawable.oi_album_choose, "Select") {
                            if (files.isNotEmpty()) selecting = true
                        }
                    }
                }
            }
            if (!selecting && available) {
                val options = key(query) { rememberScrollState() }
                Row(Modifier.fillMaxWidth().height(38.dp).horizontalScroll(options).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Search, tr("Find works"), tint = if (query.active) KAccent else Color.White,
                        modifier = Modifier.size(38.dp).clickable { searching = true }.padding(7.dp))
                    if (query.active) AlbumAction("Clear filters", KAccent) { query = AlbumSearch() }
                    val filters = listOf("All", "360°", "Photos", "Videos", "Favorites", "Proxy")
                    filters.forEachIndexed { i, label ->
                        if (i == 4 && !local || i == 5 && !hasProxy) return@forEachIndexed
                        Text(tr(label), color = if (i == filter) Color.Black else OColors.White80,
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(end = 5.dp)
                                .clip(RoundedCornerShape(15.dp)).background(if (i == filter) OColors.Yellow else KPanel)
                                .clickable { filter = i }.padding(horizontal = 11.dp, vertical = 6.dp))
                    }
                    AlbumIcon(R.drawable.oi_album_grid, "Grid size") { dense = !dense }
                    AlbumAction(if (descending) "↓" else "↑") { descending = !descending }
                    AlbumAction(if (byDate) "Hide dates" else "By date", if (byDate) KAccent else Color.White) {
                        byDate = !byDate
                    }
                    if (!query.active && filter in listOf(0, 3) && previews.isNotEmpty()) {
                        AlbumAction(if (grouped) "Show LRV files" else "Group LRV files", KAccent) {
                            groupProxies = !groupProxies
                        }
                    }
                }
            }
            if (downloads.running || downloads.failed.isNotEmpty() || (!local && downloads.message.isNotBlank())) {
                DownloadRow(downloads)
            }
            if (local && library.processing) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Processing ${library.progress}%"), color = Color.White,
                        modifier = Modifier.weight(1f).padding(start = 10.dp), fontSize = 12.sp)
                    AlbumAction("Cancel", OColors.Yellow) { LocalLibrary.cancel() }
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                when {
                    !available -> AlbumEmpty(if (st.connected) "Wi-Fi required for camera files" else "Connect to view camera files",
                        if (st.connected) "Local" else "Connect Camera", if (st.connected) ({ onSource(true) }) else onOpenDiscovery)
                    loading && all.isEmpty() || result == null ->
                        CircularProgressIndicator(Modifier.size(26.dp), color = KAccent)
                    files.isEmpty() && query.active && !loading -> {
                        val more = !local && st.filesHaveMore
                        AlbumEmpty(if (more) "No matches on loaded pages" else "No matches",
                            if (more) "Load more" else "Clear filters") {
                            if (more) CameraManager.loadFiles(more = true) else query = AlbumSearch()
                        }
                    }
                    files.isEmpty() && (local || !st.filesHaveMore) -> {
                        val text = when {
                            message.isNotBlank() -> message
                            local && all.isEmpty() -> "No local works yet"
                            filter == 4 -> "No favorites yet"
                            else -> "No content available"
                        }
                        AlbumEmpty(text, if (local) "Import" else "Refresh") {
                            if (local) importFiles() else CameraManager.loadFiles(force = true)
                        }
                    }
                    else -> LazyVerticalGrid(
                        columns = GridCells.Fixed(if (dense) 4 else if (small) 2 else 3), state = grid,
                        modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        for ((day, entries) in sections) {
                            if (byDate) item(key = "day:$day", span = { GridItemSpan(maxLineSpan) }) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text(day ?: tr("No date"), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    Spacer(Modifier.weight(1f))
                                    Text(entries.size.toString(), color = OColors.White56, fontSize = 12.sp)
                                }
                            }
                            items(entries, key = { it.key }) { f ->
                                AlbumTile(f, f.key in selected, selecting, {
                                    if (selecting) selected = if (f.key in selected) selected - f.key else selected + f.key
                                    else detail = f.key
                                }, paired = f.path in previews, downloaded = f.key in copies) {
                                    selecting = true
                                    selected = selected + f.key
                                }
                            }
                        }
                        if (!local && (st.filesHaveMore || loading)) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
                                    if (loading) CircularProgressIndicator(Modifier.size(22.dp), KAccent)
                                    else AlbumAction("Load more", KAccent) { CameraManager.loadFiles(more = true) }
                                }
                            }
                        }
                    }
                }
            }
            if (selecting) {
                Row(Modifier.fillMaxWidth().background(KPanel).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly) {
                    if (local && selectedItems.size > EditDrafts.MAX_SOURCES)
                        Text(tr("Edit up to 1024 clips at once"), fontSize = 12.sp, color = KDim)
                    else if (local) AlbumAction("Edit", KAccent, selectedItems.isNotEmpty() &&
                        selectedItems.all { !it.video || MediaFiles.editableVideo(it.name) } &&
                        (selectedItems.size == 1 || selectedItems.all { it.video })) {
                        onEdit(selectedItems.map { it.name })
                    } else AlbumAction("Download", KAccent, selectedItems.isNotEmpty() && !downloads.running) {
                        CameraManager.downloadFiles(selectedItems.map { it.key })
                        clearSelection()
                    }
                    if (local) {
                        val works = selectedItems.filterIsInstance<AlbumItem.Local>().map { it.work }
                        LocalExportActions(works, !library.processing, onCopy = ::clearSelection)
                        val remove = works.isNotEmpty() && works.all { it.favorite }
                        AlbumAction(if (remove) "Unfavorite" else "Favorite", KAccent, works.isNotEmpty() && !library.processing) {
                            LocalLibrary.setFavorites(works, !remove)
                            clearSelection()
                        }
                    }
                    AlbumAction("Delete", OColors.Red, selectedItems.isNotEmpty() && !st.deleting && !library.processing &&
                        (local || !st.recording && !st.busy && !downloads.running && !st.filesLoading)) { pendingDelete = selectedItems }
                }
            } else if (available && files.isNotEmpty()) {
                val hint = when {
                    message.isNotBlank() -> tr(message)
                    query.active -> "${files.size}  ·  " + listOfNotNull(query.text.takeIf { it.isNotBlank() },
                        query.day?.ifEmpty { tr("No date") }, when (query.mark) {
                            DownloadMark.ANY -> null
                            DownloadMark.SAVED -> tr("Downloaded")
                            DownloadMark.UNMARKED -> tr("Unmarked")
                        }).joinToString("  ·  ")
                    local -> "${files.size}  ·  ${MediaFiles.formatSize(library.freeBytes)} ${tr("free")}"
                    grouped -> "${files.size}  ·  ${tr("LRV grouped")}  ·  ${st.files.size} / ${st.filesTotal}"
                    else -> "${st.files.size} / ${st.filesTotal}"
                }
                Text(hint, fontSize = 11.sp, color = OColors.White56, modifier = Modifier.fillMaxWidth().padding(4.dp),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
        if (searching && available) AlbumSearchDialog(index, if (local) null else st, downloads.running, copies.keys, query,
            close = { searching = false }, apply = { query = it; searching = false })
        if (current != null && links != null) {
            // The video SurfaceView punches through the dialog window on older watch ROMs.
            // Cover the grid during playback so thumbnails cannot bleed through the letterbox.
            Box(Modifier.fillMaxSize().background(Color.Black))
            val expanded = rememberSaveable { mutableStateOf(false) }
            key(current.key) {
                AlbumDetail(current, onClose = { detail = null }, onEdit = { detail = null; onEdit(listOf(current.name)) },
                    onDelete = { pendingDelete = listOf(current) },
                    canDelete = !library.processing && (local || !st.recording && !st.busy && !downloads.running && !st.filesLoading),
                    position = position, total = files.size, expanded = expanded,
                    move = { delta ->
                        if (position >= 0) files.getOrNull(position + delta)?.let { detail = it.key }
                    },
                    pairedLens = links.lenses[current.path]?.let(lookup::get),
                    proxy = previews[current.path]?.let(lookup::get), onOpenCopy = { copy ->
                        query = AlbumSearch()
                        filter = if (copy.proxy) 5 else 0
                        detail = copy.key
                    }, localCopies = copies, onLocalCopy = { name -> detail = null; onLocalCopy(name) })
            }
        }
        if (pendingDelete.isNotEmpty()) {
            val items = pendingDelete
            val warning = if (local) tr("Only the local copies will be deleted.")
                else tr("Selected files on the camera will be permanently deleted.")
            KConfirmDialog("Delete ${items.size} item(s)?",
                if (items.size == 1) "${items.first().name}\n$warning" else warning,
                "Delete", true, {
                    if (local) LocalLibrary.delete(items.filterIsInstance<AlbumItem.Local>().map { it.work })
                    else CameraManager.deleteFiles(items.map { it.key })
                    detail = null
                    clearSelection()
                }, { pendingDelete = emptyList() })
        }
        if (importUnavailable) KConfirmDialog("No file picker", "Download from the camera or copy files to the app’s Download/camera folder.",
            "OK", onConfirm = {}, onDismiss = { importUnavailable = false })
    }
}

@Composable
private fun AlbumEmpty(label: String, action: String, click: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        OImage(R.drawable.oi_tab_album_norm_dark, 32.dp, tint = OColors.White56)
        Text(tr(label), color = OColors.White80, fontSize = 13.sp, textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 10.dp))
        Text(tr(action), color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(CircleShape).background(KAccent).clickable { click() }.padding(horizontal = 18.dp, vertical = 10.dp))
    }
}

@Composable
internal fun AlbumAction(key: String, tint: Color = Color.White, enabled: Boolean = true, click: () -> Unit) {
    Box(Modifier.heightIn(min = 38.dp).clickable(enabled = enabled) { click() }
        .padding(horizontal = 9.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        Text(tr(key), color = if (enabled) tint else tint.copy(alpha = .4f),
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun AlbumIcon(res: Int, label: String, click: () -> Unit) {
    Icon(androidx.compose.ui.res.painterResource(res), tr(label), tint = Color.White,
        modifier = Modifier.size(38.dp).clickable { click() }.padding(9.dp))
}

@Composable
internal fun DownloadRow(download: DownloadState) {
    Row(Modifier.fillMaxWidth().background(KPanel).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (download.running) {
            val progress = download.percent?.let { "$it%" } ?: MediaFiles.formatSize(download.bytes)
            val label = when {
                download.clipProgress != null -> tr("Saving clip…")
                download.retry > 0 -> tr("Retry") + " " + download.retry
                else -> tr("Downloading…")
            }
            Text("$label  ${download.index}/${download.count}  $progress",
                color = KAccent, fontSize = 12.sp, modifier = Modifier.weight(1f))
            AlbumAction("Cancel") { CameraManager.cancelDownloads() }
        } else {
            Text(tr(download.message), color = OColors.White80, fontSize = 12.sp, maxLines = 2,
                modifier = Modifier.weight(1f).padding(vertical = 4.dp))
            if (download.failed.isNotEmpty()) AlbumAction("Retry", KAccent) { CameraManager.downloadFiles(download.failed) }
        }
    }
}

@Composable
internal fun AlbumTile(
    file: AlbumItem, selected: Boolean, selectionActive: Boolean, onClick: () -> Unit,
    paired: Boolean = false, downloaded: Boolean = false, onLongClick: () -> Unit,
) {
    var bitmap by remember(file.key) { mutableStateOf(MediaPreview.cached(file.key)) }
    LaunchedEffect(file.key, downloaded) { if (bitmap == null) bitmap = file.bitmap(220) }
    Box(Modifier.aspectRatio(1f).background(Color(0xFF202023))
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        bitmap?.let {
            Image(it.asImageBitmap(), contentDescription = file.name, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } ?: Text(file.name, color = OColors.White56, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
        if (file.video) Icon(Icons.Filled.PlayArrow, tr("Play"), tint = Color.White,
            modifier = Modifier.align(Alignment.Center).size(32.dp).background(Color(0x77000000), CircleShape).padding(4.dp))
        val badge = when {
            file.proxy -> "LRV"
            paired -> if (file.pano) "360° · LRV" else "+ LRV"
            file.pano -> "360°"
            else -> null
        }
        if (badge != null) Text(badge, color = Color.White, fontSize = 10.sp, modifier = Modifier.padding(5.dp)
            .background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(3.dp))
        if (downloaded) Icon(Icons.Filled.Check, tr("Downloaded"), tint = KAccent,
            modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp).size(18.dp)
                .background(Color(0x99000000), CircleShape).padding(2.dp))
        if (selectionActive) {
            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(21.dp)
                .background(if (selected) KAccent else Color(0x77000000), CircleShape)
                .border(1.dp, if (selected) KAccent else Color.White, CircleShape)) {
                if (selected) Icon(Icons.Filled.Check, null, tint = Color.Black, modifier = Modifier.size(20.dp))
            }
        } else if (file is AlbumItem.Local && file.work.favorite) {
            OImage(R.drawable.oi_favorite, 16.dp, Modifier.align(Alignment.TopEnd).padding(6.dp), tint = KAccent)
        }
    }
}
