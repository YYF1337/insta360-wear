package com.insta360wear.app.core.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BleDeviceUi(
    val name: String,
    val address: String,
    val rssi: Int,
)

data class CameraFileUi(
    val uri: String,
    val name: String,
    val isVideo: Boolean,
)

/**
 * UI-facing camera state. The protocol layer (CameraManager) drives these fields.
 */
data class DeviceUiState(
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val model: String = "",
    val shortName: String = "",
    val serialNumber: String = "",
    val firmware: String = "",
    val battery: Int = 0,
    val charging: Boolean = false,
    val storageFreeGb: Double = 0.0,
    val storageTotalGb: Double = 0.0,
    val wifiSsid: String = "",
    val wifiPwd: String = "",
    val wifiChannel: Int = 0,
    val message: String = "",
    val recording: Boolean = false,
    val photoSaving: Boolean = false,
    val files: List<CameraFileUi> = emptyList(),
    val filesLoading: Boolean = false,
    val filesTotal: Int = 0,
    val downloading: String = "",
    val bleDevices: List<BleDeviceUi> = emptyList(),
    val scanningBle: Boolean = false,
)

object AppState {
    private val _state = MutableStateFlow(DeviceUiState())
    val state: StateFlow<DeviceUiState> = _state.asStateFlow()

    fun update(transform: (DeviceUiState) -> DeviceUiState) {
        _state.value = transform(_state.value)
    }
}
