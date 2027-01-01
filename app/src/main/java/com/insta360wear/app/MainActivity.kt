package com.insta360wear.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.view.WindowCompat
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.SettingsPrefs
import com.insta360wear.app.core.i18n.LocalIsZh
import com.insta360wear.app.core.i18n.updateCurrentIsZh
import com.insta360wear.app.ui.AppRoot
import com.insta360wear.app.ui.theme.Insta360WearTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private fun debugRestartWifi(code: Int, channel: Int) {
        CoroutineScope(Dispatchers.Main).launch {
            val ctx = applicationContext
            val prep = com.insta360wear.app.core.ble.BleCameraClient.connectAndPrepare(ctx, "F0:23:AE:20:B3:C9")
            android.util.Log.d("InstaWearCam", "rw prep=${prep.isSuccess}")
            if (prep.isSuccess) {
                val before = com.insta360wear.app.core.ble.BleCameraClient.readWifiInfo().getOrNull()
                android.util.Log.d("InstaWearCam", "rw before ch=${before?.wifiChannel}")
                com.insta360wear.app.core.ble.BleCameraClient.sendRestartWifi(code, channel)
                for (i in 1..6) {
                    kotlinx.coroutines.delay(1500)
                    val now = com.insta360wear.app.core.ble.BleCameraClient.readWifiInfo().getOrNull()
                    android.util.Log.d("InstaWearCam", "rw poll#$i ch=${now?.wifiChannel}")
                    if (now?.wifiChannel != null && now.wifiChannel != before?.wifiChannel) break
                }
                com.insta360wear.app.core.ble.BleCameraClient.disconnect()
            }
        }
    }

    private fun debugBleSwitchRaw(f1: Int, f2: Int) {
        CoroutineScope(Dispatchers.Main).launch {
            val ctx = applicationContext
            val prep = com.insta360wear.app.core.ble.BleCameraClient.connectAndPrepare(ctx, "F0:23:AE:20:B3:C9")
            android.util.Log.d("InstaWearCam", "raw switch prep=${prep.isSuccess}")
            if (prep.isSuccess) {
                val before = com.insta360wear.app.core.ble.BleCameraClient.readWifiInfo().getOrNull()
                android.util.Log.d("InstaWearCam", "raw before ch=${before?.wifiChannel}")
                com.insta360wear.app.core.ble.BleCameraClient.sendSwitchRaw(f1, f2)
                for (i in 1..5) {
                    kotlinx.coroutines.delay(1500)
                    val now = com.insta360wear.app.core.ble.BleCameraClient.readWifiInfo().getOrNull()
                    android.util.Log.d("InstaWearCam", "raw poll#$i ch=${now?.wifiChannel}")
                    if (now?.wifiChannel != null && now.wifiChannel != before?.wifiChannel) break
                }
                com.insta360wear.app.core.ble.BleCameraClient.disconnect()
            }
        }
    }

    private fun debugBleSwitch(channel: Int) {
        CoroutineScope(Dispatchers.Main).launch {
            val ctx = applicationContext
            val prep = com.insta360wear.app.core.ble.BleCameraClient.connectAndPrepare(ctx, "F0:23:AE:20:B3:C9")
            android.util.Log.d("InstaWearCam", "switch test ble prep=${prep.isSuccess}")
            if (prep.isSuccess) {
                val before = com.insta360wear.app.core.ble.BleCameraClient.readWifiInfo().getOrNull()
                android.util.Log.d("InstaWearCam", "switch test before ch=${before?.wifiChannel}")
                com.insta360wear.app.core.ble.BleCameraClient.openCameraWifiOnChannel(channel)
                for (i in 1..8) {
                    kotlinx.coroutines.delay(1500)
                    val now = com.insta360wear.app.core.ble.BleCameraClient.readWifiInfo().getOrNull()
                    android.util.Log.d("InstaWearCam", "switch test poll#$i ch=${now?.wifiChannel}")
                    if (now?.wifiChannel == channel) break
                }
                com.insta360wear.app.core.ble.BleCameraClient.disconnect()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SettingsPrefs.init(applicationContext)
        CameraManager.init(applicationContext)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
            LaunchedEffect(Unit) {
                val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    perms.add(Manifest.permission.BLUETOOTH_SCAN)
                    perms.add(Manifest.permission.BLUETOOTH_CONNECT)
                }
                permLauncher.launch(perms.toTypedArray())
            }
            val settings by SettingsPrefs.state.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val dark = when (settings.themeMode) {
                "Light" -> false
                "Dark" -> true
                else -> systemDark
            }
            val window = window
            SideEffect {
                WindowCompat.setDecorFitsSystemWindows(window, false)
            }
            val systemLocale = LocalConfiguration.current.locales[0]
            val systemZh = systemLocale?.language == "zh"
            val isZh = when (settings.languageMode) {
                "Chinese" -> true
                "English" -> false
                else -> systemZh
            }
            updateCurrentIsZh(isZh)
            CompositionLocalProvider(LocalIsZh provides isZh) {
                Insta360WearTheme(darkTheme = dark) {
                    AppRoot()
                }
            }
        }
        if (intent?.hasExtra("prev_res") == true) {
            com.insta360wear.app.core.protocol.CameraCommands.previewResolution = intent.getIntExtra("prev_res", 9)
        }
        if (intent?.hasExtra("prev_res1") == true) {
            com.insta360wear.app.core.protocol.CameraCommands.previewResolution1 = intent.getIntExtra("prev_res1", 34)
        }
        if (intent?.hasExtra("prev_num") == true) {
            com.insta360wear.app.core.protocol.CameraCommands.previewStreamNum = intent.getIntExtra("prev_num", 0)
        }
        if (intent?.hasExtra("prev_live") == true) {
            val live = intent.getIntExtra("prev_live", 0) == 1
            com.insta360wear.app.core.protocol.CameraCommands.previewIsForLive = live
            com.insta360wear.app.core.protocol.CameraCommands.previewEnableAudio = live
            com.insta360wear.app.core.protocol.CameraCommands.previewAudioType = if (live) 1 else 0
        }
        if (intent?.getBooleanExtra("ble_auto", false) == true) {
            window.decorView.postDelayed({ CameraManager.startBleScan() }, 1500)
        }
        val switchChannel = intent?.getIntExtra("ble_switch", 0) ?: 0
        if (switchChannel in 1..13) {
            window.decorView.postDelayed({ debugBleSwitch(switchChannel) }, 1500)
        }
        if (intent?.hasExtra("rw_code") == true) {
            val code = intent.getIntExtra("rw_code", 33)
            val ch = intent.getIntExtra("rw_ch", 6)
            window.decorView.postDelayed({ debugRestartWifi(code, ch) }, 1500)
        }
        if (intent?.hasExtra("sw_f1") == true) {
            val f1 = intent.getIntExtra("sw_f1", 0)
            val f2 = intent.getIntExtra("sw_f2", 0)
            window.decorView.postDelayed({ debugBleSwitchRaw(f1, f2) }, 1500)
        }
    }
}
