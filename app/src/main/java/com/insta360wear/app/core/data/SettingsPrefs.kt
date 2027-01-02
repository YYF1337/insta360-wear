package com.insta360wear.app.core.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val themeMode: String = "System",
    val languageMode: String = "System",
    val cameraHost: String = CAMERA_IP,
    val gridOverlay: Boolean = false,
    val levelGauge: Boolean = false,
    val histogram: Boolean = false,
    val zebra: Boolean = false,
    val force24Ghz: Boolean = true,
    val timerSeconds: Int = 0,
    val haptics: Boolean = true,
    val keepScreenOn: Boolean = true,
    val autoReconnect: Boolean = true,
    val panoramicPreview: Boolean = true,
    val autoDrafts: Boolean = true,
) {
    companion object {
        const val CAMERA_IP = "192.168.42.1"
        const val CAMERA_DNS = "aware.insta360.camera"
        val timerChoices = listOf(0, 3, 5, 10, 15, 30, 60)
    }
}

object SettingsPrefs {
    private val mutable = MutableStateFlow(AppSettings())
    val state = mutable.asStateFlow()
    private lateinit var prefs: SharedPreferences

    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.getSharedPreferences("insta_wear_settings", Context.MODE_PRIVATE)
        val p = prefs
        mutable.value = AppSettings(
            themeMode = p.getString("theme_mode", null) ?: "System",
            languageMode = p.getString("language_mode", null) ?: "System",
            cameraHost = p.getString("camera_host", null)?.takeIf { it == AppSettings.CAMERA_DNS } ?: AppSettings.CAMERA_IP,
            gridOverlay = p.getBoolean("grid", false),
            levelGauge = p.getBoolean("level", false),
            histogram = p.getBoolean("histogram", false),
            zebra = p.getBoolean("zebra", false),
            force24Ghz = p.getBoolean("force_24ghz", true),
            timerSeconds = p.getInt("timer", 0).takeIf { it in AppSettings.timerChoices } ?: 0,
            haptics = p.getBoolean("haptics", true),
            keepScreenOn = p.getBoolean("keep_screen", true),
            autoReconnect = p.getBoolean("reconnect", true),
            panoramicPreview = p.getBoolean("pano", true),
            autoDrafts = p.getBoolean("auto_drafts", true),
        )
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(mutable.value)
        mutable.value = next
        prefs.edit {
            putString("theme_mode", next.themeMode)
            putString("language_mode", next.languageMode)
            putString("camera_host", next.cameraHost)
            putBoolean("grid", next.gridOverlay)
            putBoolean("level", next.levelGauge)
            putBoolean("histogram", next.histogram)
            putBoolean("zebra", next.zebra)
            putBoolean("force_24ghz", next.force24Ghz)
            putInt("timer", next.timerSeconds)
            putBoolean("haptics", next.haptics)
            putBoolean("keep_screen", next.keepScreenOn)
            putBoolean("reconnect", next.autoReconnect)
            putBoolean("pano", next.panoramicPreview)
            putBoolean("auto_drafts", next.autoDrafts)
        }
    }
}
