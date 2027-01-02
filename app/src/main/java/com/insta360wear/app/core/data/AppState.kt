package com.insta360wear.app.core.data

import com.insta360wear.app.core.protocol.CameraSettings
import com.insta360wear.app.core.protocol.ShootingMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class BleDeviceUi(val name: String, val address: String, val rssi: Int)

data class CameraFileUi(val uri: String, val name: String, val isVideo: Boolean)

enum class LinkType { NONE, WIFI, BLE }
enum class PreviewStatus { OFF, STARTING, PLAYING, FAILED, PAUSED }

data class DeviceUiState(
    val link: LinkType = LinkType.NONE,
    val connecting: Boolean = false,
    val initialized: Boolean = false,
    val model: String = "",
    val shortName: String = "",
    val serialNumber: String = "",
    val uuid: String = "",
    val activateTime: Long? = null,
    val firmware: String = "",
    val battery: Int? = null,
    val charging: Boolean = false,
    val storageFreeGb: Double? = null,
    val storageTotalGb: Double? = null,
    val cardState: Int? = null,
    val wifiSsid: String = "",
    val wifiChannel: Int = 0,
    val message: String = "",
    val mode: ShootingMode = ShootingMode.VIDEO,
    val supportedModes: Set<ShootingMode> = setOf(ShootingMode.PHOTO, ShootingMode.VIDEO),
    val switches: Map<Int, Int> = emptyMap(),
    val properties: Map<Int, Int> = emptyMap(),
    val profiled: Boolean = false,
    val settingChoices: Map<Int, Map<Int, String>> = emptyMap(),
    val readingSettings: Boolean = false,
    val settingBusy: Boolean = false,
    val recording: Boolean = false,
    val recordingSince: Long? = null,
    val recordingStartedAt: Long? = null,
    val shotCount: Int? = null,
    val remainingPictures: Int? = null,
    val remainingSeconds: Int? = null,
    val cameraBusy: Boolean = false,
    val captureBusy: Boolean = false,
    val photoSaving: Boolean = false,
    val countdown: Int = 0,
    val captureMessage: String = "",
    val preview: PreviewStatus = PreviewStatus.OFF,
    val previewWidth: Int = 0,
    val previewHeight: Int = 0,
    val dualLens: Boolean = false,
    val activeSensor: Int? = null,
    val previewError: String = "",
    val files: List<CameraFileUi> = emptyList(),
    val downloaded: Map<String, String> = emptyMap(),
    val filesLoading: Boolean = false,
    val fileScanCount: Int? = null,
    val filesTotal: Int = 0,
    val filesHaveMore: Boolean = false,
    val deleting: Boolean = false,
    val fileMessage: String = "",
    val bleDevices: List<BleDeviceUi> = emptyList(),
    val scanningBle: Boolean = false,
) {
    val connected get() = link != LinkType.NONE
    internal val cameraIdentity: String? get() {
        fun usable(id: String) = id.length in 4..256 && id.any { it.isLetterOrDigit() && it != '0' } &&
            !id.equals("unknown", true) && !id.equals("null", true)
        return when {
            usable(serialNumber) -> "serial:$serialNumber"
            usable(uuid) -> "uuid:$uuid"
            else -> null
        }
    }
    val wifi get() = link == LinkType.WIFI
    val busy get() = connected && !initialized || settingBusy || captureBusy || cameraBusy || deleting
    val canChangeMode get() = connected && !busy && !recording && countdown == 0
    val cameraTimer get() = properties[CameraSettings.PHOTO_TIMER]?.takeIf { profiled && mode.isPhotoMode && it in 0..60 }
    val cardError get() = when (cardState) {
        1 -> "No card"
        2 -> "Card full"
        3 -> "Invalid format"
        4 -> "Write protected"
        5 -> "Card error"
        else -> null
    }
}

object AppState {
    private val mutable = MutableStateFlow(DeviceUiState())
    val state: StateFlow<DeviceUiState> = mutable.asStateFlow()
    fun update(transform: (DeviceUiState) -> DeviceUiState) = mutable.update(transform)
}
