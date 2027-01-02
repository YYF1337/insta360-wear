package com.insta360wear.app.core.camera

import android.app.Application
import android.os.SystemClock
import android.view.Surface
import com.insta360wear.app.core.ble.BleCameraClient
import com.insta360wear.app.core.data.*
import com.insta360wear.app.core.media.CameraHttp
import com.insta360wear.app.core.media.CameraMedia
import com.insta360wear.app.core.media.LocalLibrary
import com.insta360wear.app.core.media.MediaPreview
import com.insta360wear.app.core.protocol.CameraChannel
import com.insta360wear.app.core.protocol.CameraProtocol
import com.insta360wear.app.core.protocol.ShootingMode
import com.insta360wear.app.core.wifi.CameraNetwork
import com.insta360wear.app.core.wifi.WifiConnector
import kotlinx.coroutines.*
import java.net.SocketTimeoutException

/** Main-thread owner of discovery, network requests and the current camera session. */
object CameraManager {
    private const val IDLE_GRACE_MS = 120_000L
    private lateinit var app: Application
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val state get() = AppState.state.value
    private var connecting: Job? = null
    private var closing: Job? = null
    private var idleDisconnect: Job? = null
    private var lastScanAt = -3000L
    private var generation = 0L
    private var network: CameraNetwork? = null
    private var tcp: CameraProtocol? = null
    private var session: CameraSession? = null
    private var endpoint = AppSettings.CAMERA_IP
    private var httpPort = 80
    private var controlPort = CameraProtocol.DEFAULT_PORT
    private var foreground = false
    internal var media: CameraMedia? = null
        private set
    val downloads = CameraMedia.downloadState

    fun init(application: Application) {
        if (::app.isInitialized) return
        app = application
        LocalLibrary.init(application)
        MediaPreview.init(application.cacheDir)
    }

    fun setForeground(active: Boolean) {
        val resumed = active && !foreground
        foreground = active
        idleDisconnect?.cancel()
        if (resumed && state.connected && state.initialized) session?.syncStatus()
        if (active) return
        cancelCountdown()
        stopBleScan()
        idleDisconnect = scope.launch {
            // Keep the link for a quick glance at another app, or for an active capture or transfer.
            while (!foreground) {
                delay(IDLE_GRACE_MS)
                if (!foreground && state.connected && !state.recording && !state.busy &&
                    !downloads.value.running && !state.filesLoading && !state.readingSettings
                ) {
                    disconnect()
                    break
                }
            }
        }
    }

    fun startBleScan() {
        if (state.connected || state.connecting || state.scanningBle) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastScanAt < 2500L) {
            AppState.update { it.copy(message = "Please wait a moment before scanning again") }
            return
        }
        lastScanAt = now
        AppState.update { it.copy(scanningBle = true, bleDevices = emptyList(), message = "Scanning BLE…") }
        BleCameraClient.startScan(app, onDevice = { device ->
            AppState.update { st ->
                val devices = st.bleDevices.filterNot { it.address == device.address } + device
                st.copy(bleDevices = devices.sortedByDescending { it.rssi })
            }
        }, onFinished = {
            AppState.update {
                it.copy(scanningBle = false, message = if (it.bleDevices.isEmpty()) "No camera found nearby"
                    else "${it.bleDevices.size} camera(s) found")
            }
        }, onError = { msg -> AppState.update { it.copy(scanningBle = false, message = msg) } })
    }

    fun stopBleScan() {
        if (!state.scanningBle) return
        BleCameraClient.stopScan()
        AppState.update { it.copy(scanningBle = false) }
    }

    fun connect() = connectDirect(SettingsPrefs.state.value.cameraHost)

    internal fun connectDirect(host: String, mediaPort: Int = 80, port: Int = CameraProtocol.DEFAULT_PORT) {
        startConnection {
            endpoint = host
            httpPort = mediaPort
            controlPort = port
            val cameraAp = host == AppSettings.CAMERA_IP || host == AppSettings.CAMERA_DNS
            network = CameraNetwork(if (cameraAp) WifiConnector.cameraRoute(app) else null)
            openTcp(attempts = 1)
        }
    }

    fun connectBle(address: String, remoteOnly: Boolean = false) {
        startConnection { id ->
            endpoint = SettingsPrefs.state.value.cameraHost
            httpPort = 80
            controlPort = CameraProtocol.DEFAULT_PORT
            notify("Connecting via BLE…")
            BleCameraClient.connectAndPrepare(app, address) {
                if (generation == id && state.link == LinkType.BLE) lost("BLE disconnected")
            }
            if (remoteOnly) {
                establish(BleCameraClient, LinkType.BLE)
                return@startConnection
            }
            notify("Reading camera Wi-Fi info…")
            var info = BleCameraClient.readWifiInfo()
            val force24 = SettingsPrefs.state.value.force24Ghz || !WifiConnector.is5GhzSupported(app)
            if (force24 && (info.wifiChannel ?: 0) > 13) {
                notify("Switching camera Wi-Fi to 2.4 GHz…")
                // A camera restarting its radio may not return an ACK. Confirm via a fresh read.
                try {
                    BleCameraClient.openCameraWifiOnChannel(6)
                } catch (_: SocketTimeoutException) {
                    // Verify the new channel before passing any credentials to Wi-Fi.
                }
                withTimeoutOrNull(15000) {
                    while (info.wifiChannel !in 1..13) {
                        delay(1200)
                        info = attempt { BleCameraClient.readWifiInfo() }.getOrNull() ?: continue
                    }
                } ?: error("Could not switch camera Wi-Fi channel")
            }
            notify("Joining camera Wi-Fi…")
            network = WifiConnector.connect(app, requireNotNull(info.wifiSsid), info.wifiPassword.orEmpty())
            BleCameraClient.disconnect()
            delay(600)
            notify("Opening control channel…")
            openTcp(attempts = 2)
        }
    }

    private fun notify(text: String) = AppState.update { it.copy(message = text) }

    private fun startConnection(action: suspend (Long) -> Unit) {
        if (state.connected || state.connecting) return
        stopBleScan()
        val id = ++generation
        AppState.update { it.copy(connecting = true, message = "Connecting…") }
        connecting = scope.launch {
            closing?.join()
            attempt { action(id) }.onFailure { error ->
                if (id != generation) return@onFailure
                releaseTransport()
                AppState.update { it.copy(connecting = false, link = LinkType.NONE, message = error.userMessage()) }
            }
        }
    }

    private suspend fun openTcp(attempts: Int) {
        val wifi = requireNotNull(network)
        repeat(attempts) { index ->
            if (index > 0) delay(900L * index)
            lateinit var channel: CameraProtocol
            channel = CameraProtocol(endpoint, port = controlPort, createSocket = wifi::newSocket,
                resolve = wifi::resolve, onDisconnected = { reason ->
                scope.launch {
                    if (tcp === channel && state.wifi) lost(reason)
                }
            })
            tcp = channel
            val result = channel.openWithHandshake()
            currentCoroutineContext().ensureActive()
            if (result.isSuccess && channel.isConnected) {
                media = CameraMedia(channel, CameraHttp(endpoint, httpPort, wifi::open))
                establish(channel, LinkType.WIFI)
                return
            }
            channel.close()
            if (index + 1 == attempts) throw result.exceptionOrNull() ?: error("Camera unreachable")
        }
    }

    private fun establish(channel: CameraChannel, type: LinkType) {
        val id = generation
        session = CameraSession(
            channel,
            onUnresponsive = { if (generation == id) lost("Camera stopped responding") },
            onFilesChanged = { media?.invalidate() },
        )
        AppState.update { DeviceUiState(link = type, message = "Connected") }
        session?.begin()
    }

    private fun lost(reason: String) {
        if (!state.connected) return
        val retry = (foreground || state.recording) && state.wifi && SettingsPrefs.state.value.autoReconnect
        val old = session
        session = null
        generation++
        media?.close()
        media = null
        MediaPreview.clear()
        tcp?.close()
        tcp = null
        AppState.update { DeviceUiState(message = "Connection lost: $reason") }
        scope.launch { old?.close(false) }
        if (retry) {
            startConnection {
                notify("Reconnecting…")
                delay(700)
                openTcp(attempts = 2)
            }
        } else releaseTransport()
    }

    fun disconnect() {
        if (closing?.isActive == true && !state.connecting) return
        generation++
        stopBleScan()
        connecting?.cancel()
        val wasRecording = state.recording || state.cameraBusy
        val old = session
        session = null
        media?.close()
        media = null
        MediaPreview.clear()
        AppState.update { DeviceUiState(message = "Disconnected") }
        if (closing?.isActive == true) return
        closing = scope.launch {
            try {
                old?.close(graceful = true, wasRecording = wasRecording)
            } finally {
                releaseTransport()
            }
        }
    }

    private fun releaseTransport() {
        tcp?.close()
        tcp = null
        BleCameraClient.disconnect()
        network?.close()
        network = null
    }

    fun refresh() { session?.refresh() }
    suspend fun readPhotoTimer() { session?.readPhotoTimer() }
    fun readSettings(modes: Boolean = false) { session?.readSettings(modes) }
    fun stopReadingSettings() { session?.stopReadingSettings() }
    fun changeSetting(id: Int, value: Int, photography: Boolean) { session?.changeSetting(id, value, photography) }
    internal fun applyPreset(preset: CameraPreset) { session?.applyPreset(preset) }
    fun selectMode(mode: ShootingMode) { session?.selectMode(mode) }
    fun selectLens(value: Int) { session?.selectLens(value) }
    fun shutter(confirmedMode: ShootingMode? = null) { session?.shutter(confirmedMode) }
    fun cancelCountdown() { session?.cancelCountdown() }
    fun startPreview(surface: Surface) { session?.attach(surface) }
    fun stopPreview(surface: Surface) { session?.detach(surface) }
    fun retryPreview() { session?.retryPreview() }
    fun loadFiles(more: Boolean = false, force: Boolean = false) { media?.load(more, force) }
    fun scanFilePages() { media?.load(more = true, scan = true) }
    fun stopFileScan() { media?.stopScan() }
    fun deleteFiles(uris: List<String>) { media?.delete(uris) }
    fun downloadFiles(uris: List<String>, anotherCopy: Boolean = false) { media?.download(uris, anotherCopy) }
    fun saveClip(uri: String, range: LongRange) { media?.saveClip(uri, range) }
    fun cancelDownloads() { media?.cancelDownloads() }
}
