package com.insta360lite.app.core.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val gridOverlay: Boolean = false,
    val levelGauge: Boolean = false,
    val gpsEnabled: Boolean = false,
    val watermarkEnabled: Boolean = true,
    val watermarkText: String = "Insta360 Lite",
    val watermarkShowTime: Boolean = true,
    val watermarkCorner: String = "BottomRight",
    val autoDownloadOnConnect: Boolean = false,
    val copyDownloadsToGallery: Boolean = true,
    val themeMode: String = "System", // "System" / "Light" / "Dark"
    val languageMode: String = "System", // "System" / "Chinese" / "English"
)

object SettingsPrefs {
    private val _state = MutableStateFlow(AppSettings())
    val state: StateFlow<AppSettings> = _state.asStateFlow()
    private var appCtx: android.app.Application? = null
    private var loaded = false

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext as android.app.Application
        if (loaded) return
        loaded = true
        val p = ctx.getSharedPreferences("insta_lite_settings", Context.MODE_PRIVATE)
        _state.value = AppSettings(
            gridOverlay = p.getBoolean("grid", false),
            levelGauge = p.getBoolean("level", false),
            gpsEnabled = p.getBoolean("gps", ctx.getSharedPreferences("insta_lite_gps", Context.MODE_PRIVATE).getBoolean("gps_enabled", false)),
            watermarkEnabled = p.getBoolean("wm_enabled", true),
            watermarkText = p.getString("wm_text", "Insta360 Lite") ?: "Insta360 Lite",
            watermarkShowTime = p.getBoolean("wm_time", true),
            watermarkCorner = p.getString("wm_corner", "BottomRight") ?: "BottomRight",
            autoDownloadOnConnect = p.getBoolean("auto_dl", false),
            copyDownloadsToGallery = p.getBoolean("download_gallery", true),
            themeMode = p.getString("theme_mode", "System") ?: "System",
            languageMode = p.getString("language_mode", "System") ?: "System",
        )
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_state.value)
        _state.value = next
        val ctx = appCtx ?: return
        ctx.getSharedPreferences("insta_lite_settings", Context.MODE_PRIVATE).edit().apply {
            putBoolean("grid", next.gridOverlay)
            putBoolean("level", next.levelGauge)
            putBoolean("gps", next.gpsEnabled)
            putBoolean("wm_enabled", next.watermarkEnabled)
            putString("wm_text", next.watermarkText)
            putBoolean("wm_time", next.watermarkShowTime)
            putString("wm_corner", next.watermarkCorner)
            putBoolean("auto_dl", next.autoDownloadOnConnect)
            putBoolean("download_gallery", next.copyDownloadsToGallery)
            putString("theme_mode", next.themeMode)
            putString("language_mode", next.languageMode)
            apply()
        }
    }
}
