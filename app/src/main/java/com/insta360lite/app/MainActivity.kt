package com.insta360lite.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.i18n.LocalIsZh
import com.insta360lite.app.core.i18n.updateCurrentIsZh
import com.insta360lite.app.core.sdk.CameraSdk
import com.insta360lite.app.core.location.GpsTracker
import com.insta360lite.app.ui.AppRoot
import com.insta360lite.app.ui.theme.Insta360LiteTheme

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        GpsTracker.setForeground(true)
    }

    override fun onStop() {
        GpsTracker.setForeground(false)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CameraSdk.init(application)
        enableEdgeToEdge()
        setContent {
            val settings by SettingsPrefs.state.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val dark = when (settings.themeMode) {
                "Light" -> false
                "Dark" -> true
                else -> systemDark
            }
            val systemLocale = LocalConfiguration.current.locales.get(0)
            val systemZh = systemLocale?.language == "zh"
            val isZh = when (settings.languageMode) {
                "Chinese" -> true
                "English" -> false
                else -> systemZh
            }
            updateCurrentIsZh(isZh)
            CompositionLocalProvider(LocalIsZh provides isZh) {
                Insta360LiteTheme(darkTheme = dark) {
                    AppRoot()
                }
            }
        }
    }
}
