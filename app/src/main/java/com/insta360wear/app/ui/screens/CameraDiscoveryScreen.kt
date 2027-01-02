package com.insta360wear.app.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.wifi.WifiConnector
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.LocalAppPalette

@Composable
fun CameraDiscoveryScreen(onBack: () -> Unit, onConnected: () -> Unit) {
    val st by AppState.state.collectAsState()
    val ctx = LocalContext.current
    val pal = LocalAppPalette.current
    var remoteOnly by rememberSaveable { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    var pendingAddress by rememberSaveable { mutableStateOf("") }
    var onCameraSubnet by remember { mutableStateOf(false) }
    var wifiEnabled by remember { mutableStateOf(true) }
    KeepAwake(st.connecting || st.scanningBle)
    LifecycleResumeEffect(st.connecting) {
        wifiEnabled = WifiConnector.isEnabled(ctx)
        onCameraSubnet = !st.connecting && WifiConnector.cameraRoute(ctx) != null
        onPauseOrDispose { }
    }
    val scan = rememberPermissionAction(bluetoothPermissions(), { denied = true }) {
        denied = false
        CameraManager.startBleScan()
    }
    val requestWifi = rememberPermissionAction(wifiPermissions(), { denied = true }) {
        denied = false
        CameraManager.connectBle(pendingAddress)
    }
    fun exit() {
        if (st.connecting) CameraManager.disconnect()
        onBack()
    }
    BackHandler { exit() }
    LaunchedEffect(Unit) {
        if (!st.connected && !st.connecting && !st.scanningBle && WifiConnector.cameraRoute(ctx) == null) scan()
    }
    LaunchedEffect(st.connected) { if (st.connected) onConnected() }
    DisposableEffect(Unit) { onDispose { CameraManager.stopBleScan() } }

    PageShell("Camera Discovery", { exit() }) {
        if (onCameraSubnet && !remoteOnly && !st.connecting) {
            Text(tr("Already on the camera Wi-Fi?"), color = KDim, fontSize = 13.sp,
                modifier = Modifier.padding(bottom = 6.dp))
            KButton("Direct TCP", Modifier.fillMaxWidth()) { CameraManager.connect() }
            Spacer(Modifier.height(12.dp))
        }
        if (!wifiEnabled && !remoteOnly && !st.connecting) {
            KNavRow("Wi-Fi is off", "Turn on Wi-Fi for preview and album") { WifiConnector.openSettings(ctx) }
        }
        Column(Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(16.dp)).padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val busy = st.connecting || st.scanningBle
                if (busy) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = pal.accentText, strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    tr(when {
                        denied -> "Access required to find cameras"
                        onCameraSubnet && !st.scanningBle && st.message in listOf("", "Disconnected") ->
                            "Scan for another camera"
                        st.message == "Disconnected" -> "Ensure the device is turned on"
                        st.message.isNotBlank() -> st.message
                        else -> "Ensure the device is turned on"
                    }), color = KText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                    lineHeight = 18.sp, modifier = Modifier.weight(1f),
                )
                if (!busy) Text(tr(if (onCameraSubnet || st.bleDevices.isEmpty()) "Scan" else "Retry"), color = pal.accentText, fontWeight = FontWeight.Bold,
                    fontSize = 14.sp, modifier = Modifier.clickable { scan() }.padding(10.dp))
            }
            if (denied || st.message == "Bluetooth is off") {
                KButton("Settings", Modifier.fillMaxWidth()) {
                    if (denied) appSettings(ctx)
                    else runCatching { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                }
            }
            if (st.connecting) KButton("Cancel", Modifier.fillMaxWidth()) { CameraManager.disconnect() }
            if (st.bleDevices.isEmpty() && !st.connecting && !onCameraSubnet) {
                Text(tr("Keep the camera on and close to the watch"), color = KDim, fontSize = 12.sp, lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 4.dp))
            }
        }
        if (!st.connecting) {
            Spacer(Modifier.height(6.dp))
            KToggleRow("Bluetooth only", "Capture without Wi-Fi or preview", remoteOnly) {
                remoteOnly = it
                if (it && st.bleDevices.isEmpty() && !st.scanningBle) scan()
            }
        }
        st.bleDevices.forEach { dev ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)
                .background(KPanel, RoundedCornerShape(14.dp)).clickable(enabled = !st.connecting) {
                    if (remoteOnly) CameraManager.connectBle(dev.address, true)
                    else {
                        pendingAddress = dev.address
                        requestWifi()
                    }
                }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(CameraImages.forDeviceLabel(dev.name)), null, Modifier.size(54.dp))
                Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                    Text(dev.name, color = KText, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        overflow = TextOverflow.Ellipsis, maxLines = 2)
                    Text("${dev.rssi} dBm  ·  ${dev.address.takeLast(5)}", color = KDim, fontSize = 11.sp)
                }
                if (!st.connecting) Text(tr("Connect"), color = pal.accentText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (!st.connecting) {
            if (!onCameraSubnet && !remoteOnly && wifiEnabled) {
                KSectionTitle("Already on the camera Wi-Fi?")
                KButton("Direct TCP", Modifier.fillMaxWidth()) { CameraManager.connect() }
            }
            if (wifiEnabled && !remoteOnly) KNavRow("Wi-Fi settings", "Connect to the camera Wi-Fi hotspot first") {
                WifiConnector.openSettings(ctx)
            }
        }
    }
}
