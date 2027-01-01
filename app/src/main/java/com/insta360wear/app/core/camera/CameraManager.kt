package com.insta360wear.app.core.camera

import android.content.Context
import android.os.Environment
import android.util.Log
import android.view.Surface
import com.insta360wear.app.core.ble.BleCameraClient
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.data.BleDeviceUi
import com.insta360wear.app.core.data.CameraFileUi
import com.insta360wear.app.core.data.SettingsPrefs
import com.insta360wear.app.core.wifi.WifiConnector
import com.insta360wear.app.core.preview.PreviewDecoder
import com.insta360wear.app.core.protocol.CameraCommands
import com.insta360wear.app.core.protocol.CameraMessages
import com.insta360wear.app.core.protocol.CameraOptions
import com.insta360wear.app.core.protocol.CameraProtocol
import com.insta360wear.app.core.protocol.MessageCode
import com.insta360wear.app.core.protocol.OptionType
import com.insta360wear.app.core.protocol.Proto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Owns the camera control connection and keeps [AppState] in sync.
 */
object CameraManager {
    private const val TAG = "InstaWearCam"
    private const val PREFERRED_CHANNEL_24G = 6
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var appCtx: Context? = null
    private var protocol: CameraProtocol? = null
    private var infoJob: Job? = null
    private var connectJob: Job? = null
    private var previewDecoder: PreviewDecoder? = null
    private var previewSurface: Surface? = null
    private var liveViewActive = false
    private var savedPhotoSubMode: Int? = null
    private var savedVideoSubMode: Int? = null
    private var previewJob: Job? = null
    private var watchdogJob: Job? = null
    private var liveViewJob: Job? = null
    private var liveViewAttempts = 0

    /** Snapshot of the camera state used to decide whether live-view is needed. */
    private data class CameraState(
        val photoSubMode: Int?,
        val videoSubMode: Int?,
        val focusSensor: Int?,
    )
    private var bleJob: Job? = null
    private var bleScanRunning = false
    private var lastScanAt = 0L

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
    }

    fun connect() {
        val st = AppState.state.value
        if (st.connecting || st.connected) return
        val host = SettingsPrefs.state.value.cameraHost.trim().ifEmpty { "192.168.42.1" }
        AppState.update { it.copy(connecting = true, connected = false, message = "Connecting…") }
        connectJob = scope.launch {
            val p = CameraProtocol(host, onDisconnected = { reason -> onConnectionLost(reason) })
            protocol = p
            val result = p.openWithHandshake()
            result.onSuccess {
                Log.d(TAG, "connected to $host")
                if (protocol === p) {
                    AppState.update { it.copy(connecting = false, connected = true, message = "Connected") }
                    refresh()
                } else {
                    p.close()
                }
            }.onFailure { e ->
                Log.e(TAG, "connect failed", e)
                if (protocol === p) protocol = null
                p.close()
                AppState.update {
                    it.copy(connecting = false, connected = false, message = friendlyError(e.message))
                }
            }
        }
    }

    // --------------------------------------------------------- BLE flow

    fun startBleScan() {
        val ctx = appCtx
        Log.d(TAG, "startBleScan ctx=${ctx != null}")
        if (ctx == null) return
        if (bleScanRunning || AppState.state.value.connecting) return
        val now = System.currentTimeMillis()
        if (now - lastScanAt < 2500L) {
            AppState.update { it.copy(message = "Please wait a moment before scanning again") }
            return
        }
        lastScanAt = now
        bleScanRunning = true
        BleCameraClient.disconnect()
        AppState.update {
            it.copy(
                bleDevices = emptyList(), scanningBle = true, connected = false,
                connecting = false, message = "Scanning BLE…",
            )
        }
        BleCameraClient.startScan(ctx, timeoutMs = 6000, onDevice = { dev ->
            AppState.update { st ->
                val item = BleDeviceUi(dev.name, dev.address, dev.rssi)
                val idx = st.bleDevices.indexOfFirst { it.address == dev.address }
                val list = if (idx >= 0) st.bleDevices.toMutableList().also { it[idx] = item } else st.bleDevices + item
                st.copy(bleDevices = list)
            }
        }, onError = { msg ->
            bleScanRunning = false
            AppState.update { it.copy(scanningBle = false, message = msg) }
        }, onFinished = {
            bleScanRunning = false
            val st = AppState.state.value
            AppState.update {
                it.copy(
                    scanningBle = false,
                    message = when {
                        st.bleDevices.isEmpty() -> "No camera found nearby"
                        else -> "${st.bleDevices.size} camera(s) found"
                    },
                )
            }
        })
    }

    fun connectBle(address: String) {
        val ctx = appCtx ?: return
        if (AppState.state.value.connecting) return
        bleScanRunning = false
        bleJob?.cancel()
        AppState.update { it.copy(connecting = true, connected = false, message = "Connecting via BLE…") }
        bleJob = scope.launch {
            // 1. BLE GATT connect + notify + sync
            val ble = BleCameraClient.connectAndPrepare(ctx, address)
            if (ble.isFailure) {
                AppState.update {
                    it.copy(connecting = false, connected = false, message = "BLE connect failed: ${friendlyError(ble.exceptionOrNull()?.message)}")
                }
                return@launch
            }
            try {
                // 2. Read Wi-Fi info (ssid / password / channel) over BLE
                AppState.update { it.copy(message = "Reading camera Wi-Fi info…") }
                var info = BleCameraClient.readWifiInfo().getOrNull()
                Log.d(TAG, "ble wifi info ssid=${info?.wifiSsid} pwd=${info?.wifiPassword} ch=${info?.wifiChannel}")
                if (info == null || info.wifiSsid.isNullOrEmpty()) {
                    AppState.update { it.copy(connecting = false, message = "Reading camera Wi-Fi info failed") }
                    return@launch
                }
                applyOptions(info)

                // 3. If the camera is not on a 2.4 GHz channel (1..13), switch it over BLE
                //    unless "Force 2.4 GHz connection" is off on a 5 GHz-capable device.
                var channel = info.wifiChannel ?: 0
                val force24 = SettingsPrefs.state.value.force24Ghz || !WifiConnector.is5GhzSupported(ctx)
                if (channel !in 1..13 && !force24) {
                    Log.d(TAG, "force 2.4GHz disabled and device supports 5GHz; keeping camera channel=$channel")
                } else if (channel !in 1..13) {
                    AppState.update { it.copy(message = "Switching camera Wi-Fi to 2.4 GHz…") }
                    BleCameraClient.openCameraWifiOnChannel(PREFERRED_CHANNEL_24G)
                    val deadline = System.currentTimeMillis() + 12_000
                    var switched = false
                    while (System.currentTimeMillis() < deadline) {
                        kotlinx.coroutines.delay(1200)
                        val next = BleCameraClient.readWifiInfo().getOrNull() ?: continue
                        applyOptions(next)
                        channel = next.wifiChannel ?: 0
                        if (channel in 1..13) { switched = true; break }
                    }
                    if (!switched) {
                        AppState.update { it.copy(connecting = false, message = "Could not switch camera Wi-Fi channel") }
                        return@launch
                    }
                    info = BleCameraClient.readWifiInfo().getOrNull() ?: info
                }

                // 4. Join the camera hotspot with the credentials obtained over BLE.
                AppState.update { it.copy(message = "Joining camera Wi-Fi…") }
                val joined = WifiConnector.connect(ctx, info.wifiSsid!!, info.wifiPassword.orEmpty(), 20_000)
                if (joined.isFailure) {
                    AppState.update {
                        it.copy(connecting = false, message = "Wi-Fi join failed: ${friendlyError(joined.exceptionOrNull()?.message)}")
                    }
                    return@launch
                }

                // 5. BLE is no longer needed once Wi-Fi is up; release it before the TCP session.
                BleCameraClient.disconnect()
                kotlinx.coroutines.delay(600)
                AppState.update { it.copy(message = "Opening control channel…") }
                val host = SettingsPrefs.state.value.cameraHost.trim().ifEmpty { "192.168.42.1" }
                Log.d(TAG, "opening tcp $host after wifi join")
                var pRef: CameraProtocol? = null
                val p = CameraProtocol(host, onDisconnected = { reason ->
                    // Ignore aborts that happen while still connecting; retries handle those.
                    if (protocol === pRef && AppState.state.value.connected) onConnectionLost(reason)
                })
                pRef = p
                protocol = p
                var tcp = p.openWithHandshake(4500)
                if (tcp.isFailure) {
                    Log.w(TAG, "first tcp handshake failed: ${tcp.exceptionOrNull()?.message}; retrying")
                    kotlinx.coroutines.delay(900)
                    protocol = p
                    tcp = p.openWithHandshake(4500)
                }
                Log.d(TAG, "tcp result ok=${tcp.isSuccess} err=${tcp.exceptionOrNull()}")
                if (tcp.isFailure) {
                    if (protocol === p) protocol = null
                    p.close()
                    AppState.update {
                        it.copy(connecting = false, message = "TCP connect failed: ${friendlyError(tcp.exceptionOrNull()?.message)}")
                    }
                    return@launch
                }
                // A failed first handshake may have cleared [protocol]; restore it before going live.
                protocol = p
                Log.d(TAG, "connected to $host via BLE flow protocolSame=${protocol === p}")
                AppState.update { it.copy(connecting = false, connected = true, message = "Connected") }
                refresh()
            } catch (t: Throwable) {
                Log.e(TAG, "BLE flow error", t)
                AppState.update { it.copy(connecting = false, message = friendlyError(t.message)) }
            } finally {
                // BLE is only needed for discovery / Wi-Fi setup; the TCP channel carries control traffic.
                BleCameraClient.disconnect()
            }
        }
    }

    fun disconnect() {
        val p = protocol
        val wasPreviewing = previewDecoder != null
        val hadLiveView = liveViewActive
        stopPreviewInternal(sendStop = false)
        BleCameraClient.disconnect()
        infoJob?.cancel(); infoJob = null
        connectJob?.cancel(); connectJob = null
        protocol = null
        if (p != null) {
            if (wasPreviewing && p.isConnected) {
                scope.launch {
                    runCatching { p.command(MessageCode.STOP_LIVE_STREAM, CameraCommands.STOP_PREVIEW_PAYLOAD, 1_500) }
                    if (hadLiveView) leaveLiveView(p)
                    resetLiveViewState()
                    p.close()
                }
            } else {
                resetLiveViewState()
                p.close()
            }
        } else {
            resetLiveViewState()
        }
        AppState.update {
            it.copy(
                connected = false, connecting = false, recording = false, photoSaving = false,
                files = emptyList(), filesTotal = 0, message = "Disconnected",
            )
        }
    }

    fun refresh() {
        Log.d(TAG, "refresh() protocol=${protocol != null} connected=${protocol?.isConnected}")
        val p = protocol ?: return
        if (!p.isConnected) return
        infoJob?.cancel()
        infoJob = scope.launch {
            AppState.update { it.copy(message = "Reading device info…") }
            val res = p.command(MessageCode.GET_OPTIONS, CameraMessages.buildGetOptions(), 5000)
            res.onSuccess { resp ->
                val opt = CameraMessages.parseGetOptionsResp(resp.payload)
                if (opt != null) {
                    applyOptions(opt)
                    AppState.update { it.copy(message = "Device info updated") }
                } else {
                    AppState.update { it.copy(message = "Unexpected device info response") }
                }
            }.onFailure { e ->
                Log.e(TAG, "GET_OPTIONS failed", e)
                AppState.update { it.copy(message = friendlyError(e.message)) }
            }
        }
    }

    // ---------------------------------------------------------------- capture

    fun takePhoto() {
        val p = protocol ?: return
        if (!p.isConnected) return
        scope.launch {
            AppState.update { it.copy(message = "Capturing photo…", photoSaving = true) }
            previewJob?.cancel(); watchdogJob?.cancel(); liveViewJob?.cancel()
            // Stop the preview stream before switching modes; the decoder keeps the
            // last clean frame and avoids reconfiguring on the same Surface.
            runCatching { p.command(MessageCode.STOP_LIVE_STREAM, CameraCommands.STOP_PREVIEW_PAYLOAD, 2_000) }
            if (liveViewActive) {
                // 360 live-view: leave it and switch the camera to normal photo mode.
                leaveLiveView(p, CameraCommands.FUNCTION_MODE_NORMAL_IMAGE)
            }
            // Photo mode needs photo_sub_mode = PHOTO_SINGLE; otherwise the camera stays
            // in PHOTO_NONE and silently ignores TAKE_PICTURE.
            runCatching {
                p.command(
                    MessageCode.SET_OPTIONS,
                    CameraCommands.buildSetPhotoSubMode(CameraCommands.PHOTO_SUB_MODE_SINGLE),
                    2_000,
                )
            }
            kotlinx.coroutines.delay(500)
            // X5 takes several seconds to process a 72MP photo; wait for its response
            // before restarting the preview stream, otherwise the photo completion
            // resets the camera back to the normal 2656x1328 preview stream.
            p.command(MessageCode.TAKE_PICTURE, CameraCommands.buildTakePicture(), 12_000)
                .onSuccess { AppState.update { it.copy(message = "Photo captured") } }
                .onFailure { e ->
                    // Some firmware builds do not answer TAKE_PICTURE even though the
                    // photo is written to the card; treat a timeout as success.
                    if (e.message?.contains("timed out", ignoreCase = true) == true) {
                        Log.d(TAG, "TAKE_PICTURE timed out (camera does not reply); photo assumed saved")
                        AppState.update { it.copy(message = "Photo captured") }
                    } else {
                        Log.e(TAG, "TAKE_PICTURE failed", e)
                        AppState.update { it.copy(message = friendlyError(e.message)) }
                    }
                }
            AppState.update { it.copy(photoSaving = false) }
            // Return to normal video mode so the normal preview stream can resume.
            // Switching video_sub_mode keeps the current lens mode (single-lens stays
            // single-lens; 360 stays 360) and only leaves the photo submode.
            if (p.isConnected) {
                runCatching { p.command(MessageCode.SET_OPTIONS, CameraCommands.buildSetVideoSubMode(0), 2_000) }
                runCatching {
                    p.command(
                        MessageCode.SET_PHOTOGRAPHY_OPTIONS,
                        CameraCommands.buildSetFunctionMode(CameraCommands.FUNCTION_MODE_NORMAL_VIDEO),
                        2_000,
                    )
                }
                kotlinx.coroutines.delay(300)
            }
            restartPreviewStream(p)
            loadFiles()
        }
    }

    fun startRecording() {
        val p = protocol ?: return
        if (!p.isConnected) return
        scope.launch {
            AppState.update { it.copy(message = "Starting recording…") }
            previewJob?.cancel(); watchdogJob?.cancel(); liveViewJob?.cancel()
            // Stop the preview stream before switching modes so the camera does not push
            // a stream that would force a codec rebuild.
            runCatching { p.command(MessageCode.STOP_LIVE_STREAM, CameraCommands.STOP_PREVIEW_PAYLOAD, 2_000) }
            if (liveViewActive) {
                // 360 live-view: leave it and restore normal video mode for recording.
                leaveLiveView(p, CameraCommands.FUNCTION_MODE_NORMAL_VIDEO)
            } else {
                // Single-lens / normal mode: only switch photo -> video when needed,
                // without touching the lens mode.
                val inPhotoMode = readCameraState(p)?.photoSubMode?.let { it != 100 } == true
                if (inPhotoMode) {
                    runCatching { p.command(MessageCode.SET_OPTIONS, CameraCommands.buildSetVideoSubMode(0), 2_000) }
                    runCatching {
                        p.command(
                            MessageCode.SET_PHOTOGRAPHY_OPTIONS,
                            CameraCommands.buildSetFunctionMode(CameraCommands.FUNCTION_MODE_NORMAL_VIDEO),
                            2_000,
                        )
                    }
                }
            }
            kotlinx.coroutines.delay(400)
            p.command(MessageCode.START_CAPTURE, CameraCommands.buildStartCapture(), 8_000)
                .onSuccess { AppState.update { it.copy(recording = true, message = "Recording") } }
                .onFailure { e -> AppState.update { it.copy(message = friendlyError(e.message)) } }
        }
    }

    fun stopRecording() {
        val p = protocol ?: return
        if (!p.isConnected) return
        scope.launch {
            AppState.update { it.copy(message = "Stopping recording…") }
            p.command(MessageCode.STOP_CAPTURE, CameraCommands.buildStopCapture(), 10_000)
                .onSuccess {
                    AppState.update { it.copy(recording = false, message = "Recording stopped") }
                    restartPreviewStream(p)
                }
                .onFailure { e -> AppState.update { it.copy(message = friendlyError(e.message)) } }
        }
    }

    // ------------------------------------------------------------------ files

    fun loadFiles() {
        val p = protocol ?: return
        if (!p.isConnected) return
        scope.launch {
            AppState.update { it.copy(filesLoading = true, message = "Loading files…") }
            p.command(MessageCode.GET_FILE_LIST, CameraCommands.buildGetFileList(), 8_000)
                .onSuccess { resp ->
                    val (files, total) = CameraCommands.parseGetFileList(resp.payload)
                    Log.d(TAG, "files: ${files.size}/$total")
                    files.forEach { Log.d(TAG, "file: ${it.uri}") }
                    AppState.update {
                        it.copy(
                            filesLoading = false,
                            files = files.map { f -> CameraFileUi(f.uri, f.name, f.isVideo) },
                            filesTotal = total,
                            message = "${files.size} file(s)",
                        )
                    }
                }
                .onFailure { e ->
                    Log.e(TAG, "GET_FILE_LIST failed", e)
                    AppState.update { it.copy(filesLoading = false, message = friendlyError(e.message)) }
                }
        }
    }

    fun deleteFile(uri: String) {
        val p = protocol ?: return
        if (!p.isConnected) return
        scope.launch {
            AppState.update { it.copy(message = "Deleting…") }
            p.command(MessageCode.DELETE_FILES, CameraCommands.buildDeleteFiles(listOf(uri)), 8_000)
                .onSuccess { resp ->
                    val failed = CameraCommands.parseDeleteFilesResp(resp.payload)
                    if (failed.isEmpty()) {
                        AppState.update { st ->
                            st.copy(files = st.files.filterNot { it.uri == uri }, message = "File deleted")
                        }
                    } else {
                        AppState.update { it.copy(message = "Delete failed") }
                    }
                }
                .onFailure { e -> AppState.update { it.copy(message = friendlyError(e.message)) } }
        }
    }

    fun downloadFile(uri: String) {
        val ctx = appCtx ?: return
        val host = SettingsPrefs.state.value.cameraHost.trim().ifEmpty { "192.168.42.1" }
        val name = uri.substringBefore('?').substringAfterLast('/').ifBlank { "camera_file" }
        scope.launch {
            AppState.update { it.copy(message = "Downloading…", downloading = uri) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val url = if (uri.startsWith("http", ignoreCase = true)) uri else "http://$host:80$uri"
                    val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir, "camera")
                    dir.mkdirs()
                    val out = File(dir, name)
                    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8000
                        readTimeout = 20000
                    }
                    try {
                        val code = conn.responseCode
                        if (code !in 200..299) throw IllegalStateException("HTTP $code")
                        conn.inputStream.use { input -> out.outputStream().use { output -> input.copyTo(output) } }
                    } finally {
                        conn.disconnect()
                    }
                    out
                }
            }
            result.onSuccess { file ->
                Log.d(TAG, "downloaded ${file.absolutePath} (${file.length()} bytes)")
                AppState.update {
                    it.copy(message = "Saved: ${file.name} (${file.length()} bytes)", downloading = "")
                }
            }.onFailure { e ->
                Log.e(TAG, "download failed", e)
                AppState.update { it.copy(message = "Download failed: ${e.message}", downloading = "") }
            }
        }
    }

    // ---------------------------------------------------------------- preview

    fun startPreview(surface: Surface) {
        Log.d(TAG, "startPreview() protocol=${protocol != null} connected=${protocol?.isConnected}")
        val p = protocol ?: return
        if (!p.isConnected) return
        stopPreviewInternal(sendStop = false)
        previewSurface = surface
        val decoder = PreviewDecoder(surface)
        decoder.onLargeStream = { requestLiveView(p, decoder) }
        previewDecoder = decoder
        decoder.start()
        p.streamListener = { packet -> decoder.feed(packet) }
        Log.d(TAG, "startPreview decoder=${System.identityHashCode(decoder)} surface=${System.identityHashCode(surface)}")
        beginPreviewStream(p, decoder, announce = true, delayMs = 400)
    }

    fun stopPreview() {
        scope.launch { stopPreviewInternal(sendStop = true) }
    }

    private fun stopPreviewInternal(sendStop: Boolean = true) {
        val p = protocol
        p?.streamListener = null
        previewDecoder?.stop()
        previewDecoder = null
        previewSurface = null
        previewJob?.cancel(); previewJob = null
        watchdogJob?.cancel(); watchdogJob = null
        liveViewJob?.cancel(); liveViewJob = null
        if (sendStop && p != null && p.isConnected) {
            val hadLiveView = liveViewActive
            scope.launch {
                runCatching { p.command(MessageCode.STOP_LIVE_STREAM, CameraCommands.STOP_PREVIEW_PAYLOAD, 3_000) }
                // Only touch the camera's mode when this preview session entered live-view;
                // in normal (single-lens) mode the camera mode is left exactly as it was.
                if (hadLiveView) leaveLiveView(p) else resetLiveViewState()
            }
        }
    }

    /**
     * Start the preview stream. The camera's lens mode decides the flow:
     * - 360° dual-lens (focus_sensor == 3): enter live-view so the camera outputs
     *   1920x960@30 instead of the oversized 2656x1328 stream.
     * - single-lens: never change the camera mode; stream normally (the camera outputs
     *   1024x576 directly). If the camera is in photo mode (which sends no stream) the
     *   no-stream watchdog switches it back to normal video while keeping single-lens.
     * For cameras without focus_sensor the decoder falls back to stream-size detection.
     */
    private fun beginPreviewStream(p: CameraProtocol, decoder: PreviewDecoder, announce: Boolean, delayMs: Long = 300) {
        previewJob?.cancel()
        watchdogJob?.cancel()
        previewJob = scope.launch {
            val state = if (liveViewActive) null else readCameraState(p)
            val dualLens = state?.focusSensor?.let { (it and 3) == 3 } == true
            if (dualLens && !liveViewActive) {
                savedPhotoSubMode = state?.photoSubMode
                savedVideoSubMode = state?.videoSubMode
                liveViewActive = true
                liveViewAttempts = 1
                Log.d(TAG, "camera is in 360 dual-lens mode; using live-view preview")
                runCatching { p.command(MessageCode.STOP_LIVE_STREAM, CameraCommands.STOP_PREVIEW_PAYLOAD, 2_000) }
                kotlinx.coroutines.delay(delayMs)
                if (previewDecoder !== decoder || !p.isConnected) return@launch
                enterLiveView(p)
                if (previewDecoder !== decoder || !p.isConnected) return@launch
                startStreamNow(p, decoder, announce)
                return@launch
            }
            runCatching { p.command(MessageCode.STOP_LIVE_STREAM, CameraCommands.STOP_PREVIEW_PAYLOAD, 2_000) }
            kotlinx.coroutines.delay(delayMs)
            if (previewDecoder !== decoder || !p.isConnected) return@launch
            startStreamNow(p, decoder, announce)
            scheduleNoStreamRecovery(p, decoder)
        }
    }

    private suspend fun startStreamNow(p: CameraProtocol, decoder: PreviewDecoder, announce: Boolean) {
        p.command(MessageCode.START_LIVE_STREAM, CameraCommands.startPreviewPayload(), 8_000)
            .onSuccess {
                if (announce) AppState.update { it.copy(message = "Preview stream requested") }
            }
            .onFailure { e ->
                Log.e(TAG, "START_LIVE_STREAM failed", e)
                if (announce) AppState.update { it.copy(message = "Preview failed: ${friendlyError(e.message)}") }
            }
    }

    /**
     * If the camera accepted START_LIVE_STREAM but sends no video for a while, it is in
     * a shooting mode that does not stream normally (single-lens photo mode). Switch it
     * back to normal video mode — which keeps the lens mode — and retry the stream.
     */
    private fun scheduleNoStreamRecovery(p: CameraProtocol, decoder: PreviewDecoder) {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            kotlinx.coroutines.delay(2_800)
            if (previewDecoder !== decoder || !p.isConnected || liveViewActive) return@launch
            if (decoder.hasSeenSps()) return@launch
            Log.d(TAG, "no preview stream received; switching camera back to normal video mode")
            runCatching { p.command(MessageCode.SET_OPTIONS, CameraCommands.buildSetVideoSubMode(0), 2_000) }
            runCatching {
                p.command(
                    MessageCode.SET_PHOTOGRAPHY_OPTIONS,
                    CameraCommands.buildSetFunctionMode(CameraCommands.FUNCTION_MODE_NORMAL_VIDEO),
                    2_000,
                )
            }
            kotlinx.coroutines.delay(400)
            if (previewDecoder !== decoder || !p.isConnected || liveViewActive) return@launch
            runCatching { p.command(MessageCode.STOP_LIVE_STREAM, CameraCommands.STOP_PREVIEW_PAYLOAD, 2_000) }
            kotlinx.coroutines.delay(300)
            if (previewDecoder !== decoder || !p.isConnected || liveViewActive) return@launch
            startStreamNow(p, decoder, announce = false)
        }
    }

    /**
     * Called from the decoder thread when the normal stream exceeds 1080p (360° mode).
     * Only in this case is the camera switched to the live-view flow so it outputs
     * 1920x960@30, which the watch's hardware decoder handles at full frame rate.
     */
    private fun requestLiveView(p: CameraProtocol, decoder: PreviewDecoder) {
        if (previewDecoder !== decoder) return
        if (liveViewJob?.isActive == true) return
        if (liveViewAttempts >= 2) return
        liveViewJob = scope.launch {
            if (previewDecoder !== decoder || !p.isConnected) return@launch
            watchdogJob?.cancel()
            liveViewAttempts++
            if (!liveViewActive) {
                // Remember the camera's shooting mode so leaving preview restores it.
                val state = readCameraState(p)
                savedPhotoSubMode = state?.photoSubMode
                savedVideoSubMode = state?.videoSubMode
                liveViewActive = true
            }
            Log.d(TAG, "normal stream exceeds 1080p; entering live-view mode (attempt $liveViewAttempts)")
            runCatching { p.command(MessageCode.STOP_LIVE_STREAM, CameraCommands.STOP_PREVIEW_PAYLOAD, 2_000) }
            kotlinx.coroutines.delay(300)
            if (previewDecoder !== decoder || !p.isConnected) return@launch
            enterLiveView(p)
            if (previewDecoder !== decoder || !p.isConnected) return@launch
            decoder.allowLiveViewRequestAgain()
            p.command(MessageCode.START_LIVE_STREAM, CameraCommands.startPreviewPayload(), 8_000)
                .onFailure { e -> Log.e(TAG, "live-view stream restart failed", e) }
        }
    }

    /** Enter the camera live-view submode and select the 1920x960@30 preview preset. */
    private suspend fun enterLiveView(p: CameraProtocol) {
        runCatching {
            p.command(
                MessageCode.SET_OPTIONS,
                CameraCommands.buildSetVideoSubMode(CameraCommands.VIDEO_SUB_MODE_LIVEVIEW),
                2_000,
            )
        }.onFailure { Log.w(TAG, "SET_OPTIONS video_sub_mode failed: ${it.message}") }
        kotlinx.coroutines.delay(250)
        runCatching {
            p.command(
                MessageCode.SET_PHOTOGRAPHY_OPTIONS,
                CameraCommands.buildLiveViewOptions(),
                2_000,
            )
        }.onFailure { Log.w(TAG, "SET_PHOTOGRAPHY_OPTIONS live-view failed: ${it.message}") }
        kotlinx.coroutines.delay(300)
    }

    /**
     * Leave live-view mode. With [functionMode] set, force that function mode (recording
     * or photo capture); otherwise restore the mode saved before live-view was entered.
     * Only valid when [liveViewActive] is true — normal previews never touch camera mode.
     */
    private suspend fun leaveLiveView(p: CameraProtocol, functionMode: Int? = null) {
        if (!liveViewActive) return
        liveViewActive = false
        val photo = savedPhotoSubMode
        val video = savedVideoSubMode
        savedPhotoSubMode = null
        savedVideoSubMode = null
        liveViewAttempts = 0
        if (!p.isConnected) return
        if (functionMode != null) {
            runCatching { p.command(MessageCode.SET_OPTIONS, CameraCommands.buildSetVideoSubMode(0), 2_000) }
            runCatching {
                p.command(MessageCode.SET_PHOTOGRAPHY_OPTIONS, CameraCommands.buildSetFunctionMode(functionMode), 2_000)
            }
            if (functionMode == CameraCommands.FUNCTION_MODE_NORMAL_IMAGE) {
                runCatching {
                    p.command(
                        MessageCode.SET_OPTIONS,
                        CameraCommands.buildSetPhotoSubMode(CameraCommands.PHOTO_SUB_MODE_SINGLE),
                        2_000,
                    )
                }
            }
            return
        }
        val wasPhoto = photo != null && photo != 100
        val restoreVideoSub = if (wasPhoto) 0 else (video?.takeIf { it != CameraCommands.VIDEO_SUB_MODE_LIVEVIEW } ?: 0)
        runCatching { p.command(MessageCode.SET_OPTIONS, CameraCommands.buildSetVideoSubMode(restoreVideoSub), 2_000) }
        runCatching {
            p.command(
                MessageCode.SET_PHOTOGRAPHY_OPTIONS,
                CameraCommands.buildSetFunctionMode(
                    if (wasPhoto) CameraCommands.FUNCTION_MODE_NORMAL_IMAGE else CameraCommands.FUNCTION_MODE_NORMAL_VIDEO,
                ),
                2_000,
            )
        }
        if (wasPhoto && photo != null) {
            runCatching { p.command(MessageCode.SET_OPTIONS, CameraCommands.buildSetPhotoSubMode(photo), 2_000) }
        }
    }

    /** Restart the preview stream after capture; the decoder re-selects live-view if needed. */
    private fun restartPreviewStream(p: CameraProtocol) {
        val decoder = previewDecoder ?: return
        if (previewSurface == null) return
        if (!p.isConnected) return
        beginPreviewStream(p, decoder, announce = false, delayMs = 300)
    }

    /** Reads photo/video sub modes and the active lens sensor bitmask; null on failure. */
    private suspend fun readCameraState(p: CameraProtocol): CameraState? {
        if (!p.isConnected) return null
        val resp = p.command(
            MessageCode.GET_OPTIONS,
            CameraMessages.buildGetOptions(
                intArrayOf(OptionType.PHOTO_SUB_MODE, OptionType.VIDEO_SUB_MODE, OptionType.FOCUS_SENSOR),
            ),
            1_500,
        ).getOrNull() ?: return null
        var photo: Int? = null
        var video: Int? = null
        var focus: Int? = null
        for (f in Proto.decodeFields(resp.payload)) {
            if (f.number == 2 && f.wireType == Proto.WIRE_BYTES) {
                for (o in Proto.decodeFields(f.bytes)) {
                    if (o.wireType == Proto.WIRE_VARINT) {
                        when (o.number) {
                            OptionType.PHOTO_SUB_MODE -> photo = o.longValue.toInt()
                            OptionType.VIDEO_SUB_MODE -> video = o.longValue.toInt()
                            OptionType.FOCUS_SENSOR -> focus = o.longValue.toInt()
                        }
                    }
                }
            }
        }
        return CameraState(photo, video, focus)
    }

    private fun resetLiveViewState() {
        liveViewActive = false
        savedPhotoSubMode = null
        savedVideoSubMode = null
        liveViewAttempts = 0
        previewJob?.cancel(); previewJob = null
        watchdogJob?.cancel(); watchdogJob = null
        liveViewJob?.cancel(); liveViewJob = null
    }

    // --------------------------------------------------------------- internal

    private fun onConnectionLost(reason: String) {
        Log.w(TAG, "onConnectionLost reason=$reason protocol=${protocol != null}", Throwable("stack"))
        if (protocol == null && !AppState.state.value.connected) return
        previewDecoder?.stop(); previewDecoder = null
        previewSurface = null
        resetLiveViewState()
        protocol = null
        AppState.update {
            it.copy(
                connected = false, connecting = false, recording = false, photoSaving = false,
                message = "Connection lost: ${friendlyError(reason)}",
            )
        }
    }

    private fun applyOptions(o: CameraOptions) {
        AppState.update { st ->
            val model = o.cameraType?.takeIf { it.isNotBlank() }?.let { raw ->
                if (raw.startsWith("Insta360", ignoreCase = true)) raw else "Insta360 $raw"
            } ?: st.model
            val shortName = model.removePrefix("Insta360 ").ifBlank { st.shortName }
            val percent = o.batteryLevel?.let { level ->
                val scale = o.batteryScale ?: 100
                if (scale > 0 && scale != 100) ((level.toLong() * 100) / scale).toInt() else level
            }?.coerceIn(0, 100) ?: st.battery
            st.copy(
                model = model,
                shortName = shortName,
                serialNumber = o.serialNumber?.takeIf { it.isNotBlank() } ?: st.serialNumber,
                firmware = o.firmware?.takeIf { it.isNotBlank() } ?: st.firmware,
                battery = percent,
                charging = o.charging ?: st.charging,
                storageFreeGb = o.storageFreeBytes?.let { it / 1024.0 / 1024.0 / 1024.0 } ?: st.storageFreeGb,
                storageTotalGb = o.storageTotalBytes?.let { it / 1024.0 / 1024.0 / 1024.0 } ?: st.storageTotalGb,
                wifiSsid = o.wifiSsid ?: st.wifiSsid,
                wifiPwd = o.wifiPassword ?: st.wifiPwd,
                wifiChannel = o.wifiChannel ?: st.wifiChannel,
            )
        }
    }

    private fun friendlyError(raw: String?): String {
        val msg = raw?.trim().orEmpty()
        return when {
            msg.isEmpty() -> "Unknown error"
            msg.contains("ECONNREFUSED", true) || msg.contains("Connection refused", true) ->
                "Connection refused — is the camera control port reachable?"
            msg.contains("timeout", true) || msg.contains("timed out", true) ||
                msg.contains("ETIMEDOUT", true) -> "Connection timed out — check the camera Wi-Fi hotspot"
            msg.contains("No route to host", true) || msg.contains("ENETUNREACH", true) ||
                msg.contains("EHOSTUNREACH", true) -> "Camera unreachable — join the camera Wi-Fi hotspot first"
            else -> msg
        }
    }
}
