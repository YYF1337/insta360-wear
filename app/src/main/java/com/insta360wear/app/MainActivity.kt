package com.insta360wear.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalConfiguration
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.SettingsPrefs
import com.insta360wear.app.core.i18n.LocalIsZh
import com.insta360wear.app.core.i18n.updateCurrentIsZh
import com.insta360wear.app.core.media.MediaPreview
import com.insta360wear.app.ui.AppRoot
import com.insta360wear.app.ui.theme.Insta360WearTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SettingsPrefs.init(application)
        CameraManager.init(application)
        enableEdgeToEdge()
        setContent {
            val settings by SettingsPrefs.state.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val dark = when (settings.themeMode) {
                "Light" -> false
                "Dark" -> true
                else -> systemDark
            }
            val system = LocalConfiguration.current.locales[0]?.language == "zh"
            val zh = when (settings.languageMode) {
                "Chinese" -> true
                "English" -> false
                else -> system
            }
            updateCurrentIsZh(zh)
            CompositionLocalProvider(LocalIsZh provides zh) {
                Insta360WearTheme(darkTheme = dark) { AppRoot() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        CameraManager.setForeground(true)
    }

    override fun onStop() {
        CameraManager.setForeground(false)
        val track = com.insta360wear.app.core.tools.ActivityTrack
        if (track.state.value.active) track.pause()
        if (isFinishing) CameraManager.disconnect()
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) MediaPreview.clear()
    }
}
