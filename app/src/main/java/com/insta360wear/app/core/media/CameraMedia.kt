package com.insta360wear.app.core.media

import android.os.SystemClock
import com.insta360wear.app.core.camera.attempt
import com.insta360wear.app.core.camera.userMessage
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.protocol.CameraChannel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import java.net.HttpURLConnection

data class DownloadState(
    val uri: String = "",
    val index: Int = 0,
    val count: Int = 0,
    val bytes: Long = 0,
    val size: Long = -1,
    val retry: Int = 0,
    val message: String = "",
    val failed: List<String> = emptyList(),
    val clipProgress: Int? = null,
    val savedClip: String? = null,
    val clipSource: String? = null,
) {
    val running get() = uri.isNotEmpty()
    val percent get() = clipProgress ?: if (size > 0) (bytes * 100 / size).coerceIn(0, 100).toInt() else null
}

/** Per-connection catalog and a single cancellable transfer queue. */
internal class CameraMedia(val channel: CameraChannel, val http: CameraHttp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val catalog = CameraCatalog(channel, http)
    private var page = CameraPage()
    private var loadJob: Job? = null
    private var checks: Job? = null
    private var downloadJob: Job? = null
    private var dirty = true
    private var forceRefresh = false
    private var scanning = false
    // Appending a page preserves the prefix in CameraCatalog. Resume at the first unchecked item.
    private var verifiedThrough = 0
    private var verificationErrors = 0
    private var queued = emptySet<String>()
    @Volatile private var active: HttpURLConnection? = null
    @Volatile private var activeClip: CameraVideoSource? = null
    val thumbnailSlots = Semaphore(2)
    // Some cameras only expose the regular thumbnail. Remember a successful fallback per connection.
    @Volatile var preferExtraThumbnail = false
    val state get() = AppState.state.value

    fun invalidate() { dirty = true }

    fun stopScan() { scanning = false }

    private fun canScan() = !state.busy && !state.recording && state.countdown == 0 && queued.isEmpty()

    fun load(more: Boolean = false, force: Boolean = false, scan: Boolean = false) {
        if (state.deleting) return
        if (scan && !canScan()) return
        if (force) {
            if (forceRefresh && loadJob?.isActive == true) return
            forceRefresh = true
            dirty = true
        }
        if (loadJob?.isActive == true || !dirty && !(more && page.hasMore)) return
        loadJob = scope.launch {
            scanning = scan && more && !dirty
            AppState.update { it.copy(filesLoading = true, fileMessage = "", fileScanCount = if (scanning) page.files.size else null) }
            while (isActive) {
                val append = more && !dirty
                val base = if (append) page else CameraPage()
                if (!append) {
                    checks?.cancel()
                    checks = null
                    scanning = false
                }
                dirty = false
                val listing = withContext(Dispatchers.IO) { catalog.Listing(base) }
                val failure = attempt {
                    do {
                        withContext(Dispatchers.IO) { listing.read() }
                        if (!scanning || !listing.hasMore || listing.completed >= CameraCatalog.PAGES_PER_SCAN ||
                            dirty || !canScan()) break
                        // Only publish the counter between pages. Rebuild the grid and search index once.
                        AppState.update { it.copy(fileScanCount = listing.count) }
                    } while (isActive)
                }.exceptionOrNull()
                scanning = false
                val next = withContext(Dispatchers.Default) { listing.snapshot() }
                // A capture or manual refresh during the request invalidates even a successful response.
                if (dirty) continue
                if (failure != null && listing.completed == 0) {
                    dirty = !append
                    AppState.update { it.copy(fileMessage = failure.userMessage(), filesLoading = false, fileScanCount = null) }
                    return@launch
                }
                if (!append) {
                    verifiedThrough = 0
                    verificationErrors = 0
                }
                page = next
                val clear = forceRefresh && queued.isEmpty()
                forceRefresh = false
                AppState.update {
                    it.copy(files = next.files, filesTotal = next.total, filesHaveMore = next.hasMore, filesLoading = false,
                        fileScanCount = null, fileMessage = failure?.userMessage().orEmpty(),
                        downloaded = when {
                            clear -> emptyMap()
                            append || it.downloaded.isEmpty() -> it.downloaded
                            else -> it.downloaded.filterKeys(next.files.mapTo(mutableSetOf()) { item -> item.uri }::contains)
                        })
                }
                verifyCopies()
                return@launch
            }
        }
    }

    private fun verifyCopies() {
        if (checks?.isActive == true || dirty || queued.isNotEmpty() || state.deleting || state.filesLoading ||
            verifiedThrough >= page.files.size || verificationErrors >= 2) return
        checks = scope.launch {
            val camera = DownloadIndex.identity(AppState.state.first { it.initialized }) ?: return@launch
            while (verifiedThrough < page.files.size && verificationErrors < 2) {
                AppState.state.first { !it.recording && !it.captureBusy && !it.cameraBusy && it.countdown == 0 }
                if (dirty || state.deleting || queued.isNotEmpty() || camera != DownloadIndex.identity(state)) break
                val list = page.files
                val saved = state.downloaded
                val start = verifiedThrough
                // Large catalogs usually have few receipts. Skip whole runs off the main thread.
                val next = withContext(Dispatchers.IO) {
                    val index = LocalLibrary.downloadIndex
                    for (i in start until list.size) {
                        if (i % 64 == 0) ensureActive()
                        val uri = list[i].uri
                        if (uri !in saved && index.hasReceipt(camera, uri)) return@withContext i
                    }
                    list.size
                }
                verifiedThrough = next
                if (next == list.size) continue
                val item = list[next]
                AppState.state.first { !it.recording && !it.captureBusy && !it.cameraBusy && it.countdown == 0 }
                if (dirty || state.deleting || queued.isNotEmpty() || camera != DownloadIndex.identity(state)) break
                val lookup = attempt {
                    withContext(Dispatchers.IO) {
                        LocalLibrary.downloadIndex.restore(camera, item.uri, LocalLibrary.directory, http)
                    }
                }
                verifiedThrough++
                if (lookup.isFailure) {
                    val status = (lookup.exceptionOrNull() as? MediaHttpError)?.status
                    verificationErrors += if (status == 405 || status == 501) 2 else 1
                }
                val local = lookup.getOrNull() ?: continue
                if (state.downloaded[item.uri] == null && !dirty && camera == DownloadIndex.identity(state)) {
                    AppState.update { it.copy(downloaded = it.downloaded + (item.uri to local.cacheKey)) }
                }
            }
        }
    }

    fun delete(request: List<String>) {
        if (state.deleting || state.filesLoading || state.busy || state.recording || state.countdown > 0) return
        val selected = request.toSet()
        if (queued.isNotEmpty() || selected.isEmpty()) {
            AppState.update { it.copy(fileMessage = "Wait for downloads to finish") }
            return
        }
        val uris = page.files.map { it.uri }.filter { it in selected }
        if (selected.size != uris.size) return
        checks?.cancel()
        scope.launch {
            AppState.update { it.copy(deleting = true, fileMessage = "Deleting…") }
            val removed = mutableSetOf<String>()
            for (batch in uris.chunked(CameraCatalog.DELETE_BATCH)) {
                val success = attempt { catalog.delete(batch) }.getOrNull() ?: break
                removed.addAll(success)
                if (success.size != batch.size) break
            }
            page = page.copy(
                files = page.files.filterNot { it.uri in removed },
                total = (page.total - removed.size).coerceAtLeast(0),
                nextOffset = (page.nextOffset - removed.size).coerceAtLeast(0),
            )
            dirty = true
            removed.forEach { MediaPreview.evict(it) }
            LocalLibrary.downloadIndex.forget(DownloadIndex.identity(state), removed)
            AppState.update {
                it.copy(files = page.files, filesTotal = page.total, deleting = false,
                    downloaded = it.downloaded - removed,
                    fileMessage = if (removed.size == uris.size) "File deleted" else "Some files could not be deleted")
            }
        }
    }

    fun download(request: List<String>, anotherCopy: Boolean = false) {
        if (downloadJob?.isCompleted == false || state.deleting) return
        val selected = request.toSet()
        val local = LocalLibrary.state.value.works.mapTo(mutableSetOf()) { it.cacheKey }
        val saved = state.downloaded
        val files = page.files.filter { it.uri in selected && (anotherCopy || saved[it.uri] !in local) }
        if (files.isEmpty()) {
            if (selected.isNotEmpty() && selected.all { saved[it] in local }) downloads.value = DownloadState(message = "Already saved on watch")
            return
        }
        checks?.cancel()
        checks = null
        val camera = DownloadIndex.identity(state)
        queued = files.map { it.uri }.toSet()
        downloadJob = scope.launch {
            val failures = mutableListOf<String>()
            var lastError = ""
            files.forEachIndexed { i, file ->
                val transfer = DownloadState(file.uri, i + 1, files.size)
                downloads.value = transfer
                attempt {
                    withContext(Dispatchers.IO) {
                        var tag: String? = null
                        val copy = MediaFiles.create(LocalLibrary.directory, file.name, reuseIdentical = !anotherCopy) { part ->
                            val download = CameraTransfer(http) { active = it }
                            var last = 0L
                            tag = download.copy(file.uri, part) { n, size, attempt ->
                                val now = SystemClock.elapsedRealtime()
                                if (now - last >= 180 || n == size || n == 0L) {
                                    ensureActive()
                                    downloads.compareAndSetIfCurrent(transfer, transfer.copy(bytes = n, size = size, retry = attempt))
                                    last = now
                                }
                            }
                        }
                        attempt { LocalLibrary.downloadIndex.save(camera, file.uri, copy, tag) }
                        LocalWork(copy, copy.length(), copy.lastModified(), false).cacheKey
                    }
                }.onSuccess { key ->
                    AppState.update { it.copy(downloaded = it.downloaded + (file.uri to key)) }
                    LocalLibrary.refresh()
                }.onFailure { e ->
                    failures += file.uri
                    lastError = e.userMessage()
                }
            }
            queued = emptySet()
            downloads.value = DownloadState(
                message = if (failures.isEmpty()) "Downloaded (${files.size})" else "Download failed: $lastError",
                failed = failures.toList(),
            )
            verifyCopies()
        }
    }

    fun saveClip(uri: String, range: LongRange) {
        if (downloadJob?.isCompleted == false || state.deleting) return
        val file = page.files.firstOrNull { it.uri == uri && it.isVideo && MediaFiles.editableVideo(it.name) } ?: return
        checks?.cancel()
        checks = null
        queued = setOf(uri)
        downloadJob = scope.launch {
            val transfer = DownloadState(uri, 1, 1, clipProgress = 0)
            downloads.value = transfer
            try {
                attempt {
                    withContext(Dispatchers.IO) {
                        CameraVideoSource(http, uri).use { source ->
                            activeClip = source
                            ensureActive()
                            VideoEditor.cutRemote(source, range, LocalLibrary.directory, CameraClips.isProxy(file.name)) { percent ->
                                downloads.compareAndSetIfCurrent(transfer, transfer.copy(clipProgress = percent))
                            }
                        }
                    }
                }.onSuccess { copy ->
                    LocalLibrary.refresh()
                    downloads.value = DownloadState(message = "Clip saved", savedClip = copy.name, clipSource = uri)
                }.onFailure { error ->
                    downloads.value = DownloadState(message = if (error.message == "Not enough space on watch")
                        "Not enough space on watch" else "Could not save clip. Check camera and format.")
                }
            } finally {
                activeClip = null
                queued = emptySet()
                if (isActive) verifyCopies()
            }
        }
    }

    private fun MutableStateFlow<DownloadState>.compareAndSetIfCurrent(transfer: DownloadState, next: DownloadState) {
        val previous = value
        if (previous.uri == transfer.uri && previous.index == transfer.index) compareAndSet(previous, next)
    }

    fun cancelDownloads(resumeChecks: Boolean = true) {
        if (downloadJob?.isCompleted == false) {
            downloadJob?.cancel()
            val request = active
            if (request != null) Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext) { request.disconnect() }
            val clip = activeClip
            if (clip != null) Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext) { clip.close() }
            downloads.value = DownloadState(message = "Cancelled")
        }
        queued = emptySet()
        if (resumeChecks) verifyCopies()
    }

    fun close() {
        cancelDownloads(resumeChecks = false)
        scope.cancel()
        downloads.value = DownloadState()
    }

    companion object {
        private val downloads = MutableStateFlow(DownloadState())
        val downloadState = downloads.asStateFlow()
    }
}
