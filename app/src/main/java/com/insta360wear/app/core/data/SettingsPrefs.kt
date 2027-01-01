package com.insta360wear.app.core.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val themeMode: String = "System",   // "System" / "Light" / "Dark"
    val languageMode: String = "System", // "System" / "Chinese" / "English"
    val cameraHost: String = "192.168.42.1",
    val gridOverlay: Boolean = false,
    val levelGauge: Boolean = false,
    val gpsEnabled: Boolean = true,
    val force24Ghz: Boolean = true,
)

object SettingsPrefs {
    private val _state = MutableStateFlow(AppSettings())
    val state: StateFlow<AppSettings> = _state.asStateFlow()
    private var appCtx: Context? = null
    private var loaded = false

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        if (loaded) return
        loaded = true
        val p = ctx.getSharedPreferences("insta_wear_settings", Context.MODE_PRIVATE)
        _state.value = AppSettings(
            themeMode = p.getString("theme_mode", "System") ?: "System",
            languageMode = p.getString("language_mode", "System") ?: "System",
            cameraHost = p.getString("camera_host", "192.168.42.1") ?: "192.168.42.1",
            gridOverlay = p.getBoolean("grid", false),
            levelGauge = p.getBoolean("level", false),
            gpsEnabled = p.getBoolean("gps", true),
            force24Ghz = p.getBoolean("force_24ghz", true),
        )
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_state.value)
        _state.value = next
        val ctx = appCtx ?: return
        ctx.getSharedPreferences("insta_wear_settings", Context.MODE_PRIVATE).edit().apply {
            putString("theme_mode", next.themeMode)
            putString("language_mode", next.languageMode)
            putString("camera_host", next.cameraHost)
            putBoolean("grid", next.gridOverlay)
            putBoolean("level", next.levelGauge)
            putBoolean("gps", next.gpsEnabled)
            putBoolean("force_24ghz", next.force24Ghz)
            apply()
        }
    }
}
