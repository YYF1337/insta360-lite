package com.insta360lite.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.i18n.LocalIsZh
import com.insta360lite.app.core.i18n.updateCurrentIsZh
import com.insta360lite.app.core.sdk.CameraSdk
import com.insta360lite.app.ui.AppRoot
import com.insta360lite.app.ui.theme.Insta360LiteTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CameraSdk.init(application)
        enableEdgeToEdge()
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            val permLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions(),
            ) {}
            LaunchedEffect(Unit) {
                val perms = mutableListOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    perms.add(Manifest.permission.NEARBY_WIFI_DEVICES)
                    perms.add(Manifest.permission.POST_NOTIFICATIONS)
                    perms.add(Manifest.permission.READ_MEDIA_IMAGES)
                    perms.add(Manifest.permission.READ_MEDIA_VIDEO)
                }
                permLauncher.launch(perms.toTypedArray())
            }
            SettingsPrefs.init(applicationContext)
            val settings by SettingsPrefs.state.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val dark = when (settings.themeMode) {
                "Light" -> false
                "Dark" -> true
                else -> systemDark
            }
            val window = window
            val decorView = window.decorView
            SideEffect {
                WindowCompat.setDecorFitsSystemWindows(window, false)
                WindowInsetsControllerCompat(window, decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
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
