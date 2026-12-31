package com.insta360lite.app.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360lite.app.R
import com.insta360lite.app.core.data.NavBus
import com.insta360lite.app.core.edit.VideoEditEngine
import com.insta360lite.app.core.media.MediaLibrary
import com.insta360lite.app.core.sdk.CameraSdk
import com.insta360lite.app.core.sdk.CaptureController
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowInsetsControllerCompat
import com.insta360lite.app.ui.components.DeviceFoundSheet
import com.insta360lite.app.ui.components.OColors
import com.insta360lite.app.ui.components.PressBox
import com.insta360lite.app.ui.theme.LocalAppPalette
import com.insta360lite.app.ui.theme.LocalIsDarkTheme
import com.insta360lite.app.ui.screens.AboutScreen
import com.insta360lite.app.ui.screens.AccessoriesScreen
import com.insta360lite.app.ui.screens.LibraryScreenBody
import com.insta360lite.app.ui.screens.AutoBackupScreen
import com.insta360lite.app.ui.screens.CaptureScreen
import com.insta360lite.app.ui.screens.CaptureSettingsScreen
import com.insta360lite.app.ui.screens.DeviceInfoScreen
import com.insta360lite.app.ui.screens.DeviceSettingsScreen
import com.insta360lite.app.ui.screens.DraftsScreen
import com.insta360lite.app.ui.screens.EditScreen
import com.insta360lite.app.ui.screens.EditorScreen
import com.insta360lite.app.ui.screens.FirmwareUpdateScreen
import com.insta360lite.app.ui.screens.GpsActivityStatsScreen
import com.insta360lite.app.ui.screens.HomeScreen
import com.insta360lite.app.ui.screens.LiveStreamScreen
import com.insta360lite.app.ui.screens.MediaDetailScreen
import com.insta360lite.app.ui.screens.MeScreen
import com.insta360lite.app.ui.screens.StorageScreen
import com.insta360lite.app.ui.screens.WatermarkSettingsScreen
import kotlinx.coroutines.launch
import com.insta360lite.app.core.i18n.tr
import com.insta360lite.app.core.i18n.trStatic

enum class Tab(val label: String) {
    Home("Home"),
    Album("Album"),
    Capture(""),
    Edit("Edit"),
    Me("Me"),
}

@Composable
fun AppRoot() {
    val ctx = LocalContext.current
    val st by CameraSdk.state.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var lastMainTab by remember { mutableStateOf(Tab.Home) }
    var stackRaw by rememberSaveable { mutableStateOf("") }
    val stack = remember(stackRaw) { stackRaw.split(">").filter { it.isNotBlank() } }
    val sub = stack.lastOrNull() ?: ""

    var captureOpen by rememberSaveable { mutableStateOf(false) }
    var showDeviceSheet by remember { mutableStateOf(false) }
    var sheetFromShutter by remember { mutableStateOf(false) }

    fun push(route: String) {
        stackRaw = (stack + route).joinToString(">")
    }
    fun pop() {
        stackRaw = stack.dropLast(1).joinToString(">")
    }
    fun openCapture() {
        if (st.connected) {
            if (tab != Tab.Capture) lastMainTab = tab
            tab = lastMainTab
            captureOpen = true
        } else {
            sheetFromShutter = true
            showDeviceSheet = true
        }
    }

    LaunchedEffect(NavBus.deviceSheetRequests.intValue) {
        if (NavBus.deviceSheetRequests.intValue > 0) {
            sheetFromShutter = false
            showDeviceSheet = true
        }
    }
    LaunchedEffect(tab) {
        if (tab == Tab.Capture) openCapture()
    }
    LaunchedEffect(st.connected) {
        if (!st.connected && captureOpen) captureOpen = false
    }

    VideoEditEngine.init(ctx)
    CameraSdk.appContext()?.let { com.insta360lite.app.core.location.GpsTracker.init(it) }

    LaunchedEffect(Unit) {
        val lastToastAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
        val showOnce: (String) -> Unit = { raw ->
            val msg = raw.trim()
            val now = System.currentTimeMillis()
            if (msg.isNotBlank() && !msg.contains("cancelled", ignoreCase = true) && !msg.contains("Canceled", ignoreCase = true)) {
                val prev = lastToastAt[msg] ?: 0L
                if (now - prev > 4_000L) {
                    lastToastAt[msg] = now
                    Toast.makeText(ctx, trStatic(msg), Toast.LENGTH_SHORT).show()
                }
            }
        }
        kotlinx.coroutines.coroutineScope {
            launch { CaptureController.events.collect { msg -> showOnce(msg) } }
            launch { MediaLibrary.messages.collect { msg -> showOnce(msg) } }
        }
    }

    BackHandler(enabled = captureOpen || showDeviceSheet || stack.isNotEmpty() || tab != Tab.Home) {
        when {
            showDeviceSheet -> showDeviceSheet = false
            stack.isNotEmpty() -> pop()
            captureOpen -> captureOpen = false
            tab != Tab.Home -> tab = Tab.Home
        }
    }

    val showBottomBar = !captureOpen && stack.isEmpty()
    val pal = LocalAppPalette.current
    val isDark = LocalIsDarkTheme.current
    val rootBg = when {
        captureOpen -> Color.Black
        stack.isNotEmpty() -> pal.pageBg
        tab == Tab.Album -> Color.Black
        tab == Tab.Me -> pal.groupBg
        else -> if (isDark) pal.pageBg else Color.White
    }

    Box(Modifier.fillMaxSize().background(rootBg)) {
        // main_fragment_container: marginBottom = 70dp when bottom bar is visible
        Box(Modifier.fillMaxSize().then(if (showBottomBar) Modifier.padding(bottom = 70.dp) else Modifier)) {
            when (tab) {
                Tab.Home -> HomeScreen(
                    onOpenCapture = { openCapture() },
                    onOpenDetail = { entry -> NavBus.selectedMediaKey.value = entry.key; push("mediaDetail") },
                    onOpenLiveStream = { push("liveStream") },
                    onOpenDrafts = { push("drafts") },
                )
                Tab.Album -> LibraryScreenBody(
                    onOpenDetail = { entry -> NavBus.selectedMediaKey.value = entry.key; push("mediaDetail") },
                    onOpenCapture = { openCapture() },
                )
                Tab.Edit -> EditScreen(
                    onOpenEditor = { push("editor") },
                    onOpenDrafts = { push("drafts") },
                    onOpenLiveStream = { push("liveStream") },
                )
                Tab.Me -> MeScreen(onOpen = { route -> if (route == "capture") openCapture() else push(route) })
                Tab.Capture -> Box(Modifier.fillMaxSize())
            }
        }

        // main_bottom_bar: 70dp, exact weight + 16dp gap geometry from activity_main.xml
        if (showBottomBar) {
            OfficialBottomBar(
                current = tab,
                connected = st.connected,
                modifier = Modifier.align(Alignment.BottomCenter),
                onSelect = { t -> tab = t },
                onCenterShutter = { openCapture() },
            )
        }

        // Equivalent of official CaptureActivity launched above MainActivity
        if (captureOpen) {
            CaptureScreen(
                onExit = { captureOpen = false; tab = lastMainTab },
                onOpenSettings = { push("captureSettings") },
                onOpenLiveStream = { push("liveStream") },
                onOpenAlbum = { captureOpen = false; tab = Tab.Album },
                onOpenDetail = { entry -> NavBus.selectedMediaKey.value = entry.key; push("mediaDetail") },
            )
        }

        // Sub-route layer sits above CaptureScreen when opened from capture top bar / menu
        if (stack.isNotEmpty()) {
            Box(Modifier.fillMaxSize().background(pal.pageBg).statusBarsPadding().navigationBarsPadding()) {
                when (sub) {
                    "devSettings" -> DeviceSettingsScreen(onBack = { pop() }, onOpen = { push(it) })
                    "storage" -> StorageScreen(onBack = { pop() })
                    "devInfo" -> DeviceInfoScreen(onBack = { pop() }, onOpenFirmware = { push("firmwareUpdate") })
                    "about" -> AboutScreen(onBack = { pop() })
                    "captureSettings" -> CaptureSettingsScreen(onBack = { pop() })
                    "watermark" -> WatermarkSettingsScreen(onBack = { pop() })
                    "gpsStats" -> GpsActivityStatsScreen(onBack = { pop() })
                    "accessories" -> AccessoriesScreen(onBack = { pop() })
                    "firmwareUpdate" -> FirmwareUpdateScreen(onBack = { pop() })
                    "autoBackup" -> AutoBackupScreen(onBack = { pop() })
                    "liveStream" -> LiveStreamScreen(onBack = { pop() })
                    "mediaDetail" -> MediaDetailScreen(onBack = { pop() })
                    "editor" -> EditorScreen(onBack = { pop() }, onOpenDrafts = { push("drafts") })
                    "drafts" -> DraftsScreen(onBack = { pop() }, onOpenEditor = { pop(); push("editor") })
                    else -> pop()
                }
            }
        }

        if (showDeviceSheet) {
            DeviceFoundSheet(
                onDismiss = { showDeviceSheet = false },
                onConnectedOpenCapture = if (sheetFromShutter) ({ captureOpen = true }) else null,
            )
        }
    }

    // Keep status/navigation bar icons legible over light vs dark page tops.
    val activityWindow = remember(ctx) { (ctx as? android.app.Activity)?.window }
    SideEffect {
        activityWindow?.let { w ->
            val ctl = WindowInsetsControllerCompat(w, w.decorView)
            val darkSurfaceTop = captureOpen || (showBottomBar && tab == Tab.Album) || isDark
            ctl.isAppearanceLightStatusBars = !darkSurfaceTop
            ctl.isAppearanceLightNavigationBars = !(captureOpen || isDark || (showBottomBar && tab == Tab.Album))
        }
    }
}

/**
 * 1:1 replica of activity_main.xml main_bottom_bar + widget_main_tab_item.xml:
 * height 70dp, horizontal padding 8dp, tabs weight=1 separated by 16dp gaps around 46dp shutter.
 */
@Composable
private fun OfficialBottomBar(
    current: Tab,
    connected: Boolean,
    modifier: Modifier = Modifier,
    onSelect: (Tab) -> Unit,
    onCenterShutter: () -> Unit,
) {
    val dark = current == Tab.Album || LocalIsDarkTheme.current
    val barBg = if (dark) Color.Black else Color.White
    val labelColor = if (dark) Color.White else Color(0xFF000000)
    val noIndication = remember { MutableInteractionSource() }

    Box(modifier.fillMaxWidth().height(70.dp).background(barBg)) {
        Row(
            Modifier.fillMaxWidth().height(70.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            TabItemSlot(
                label = "Home",
                selRes = R.drawable.oi_tab_home_sel,
                normRes = R.drawable.oi_tab_home_norm,
                darkSelRes = R.drawable.oi_tab_home_sel_dark,
                darkNormRes = R.drawable.oi_tab_home_norm_dark,
                selected = current == Tab.Home,
                dark = dark,
                labelColor = labelColor,
                onClick = { onSelect(Tab.Home) },
                modifier = Modifier.weight(1f),
            )
            TabItemSlot(
                label = "Album",
                selRes = R.drawable.oi_tab_album_sel,
                normRes = R.drawable.oi_tab_album_norm,
                darkSelRes = R.drawable.oi_tab_album_sel_dark,
                darkNormRes = R.drawable.oi_tab_album_norm_dark,
                selected = current == Tab.Album,
                dark = dark,
                labelColor = labelColor,
                onClick = { onSelect(Tab.Album) },
                modifier = Modifier.weight(1f),
            )
            // marginEnd=16dp + 46dp main_capture + marginStart=16dp
            Spacer(Modifier.width(78.dp))
            TabItemSlot(
                label = "Edit",
                selRes = R.drawable.oi_tab_edit_sel,
                normRes = R.drawable.oi_tab_edit_norm,
                darkSelRes = R.drawable.oi_tab_edit_sel_dark,
                darkNormRes = R.drawable.oi_tab_edit_norm_dark,
                selected = current == Tab.Edit,
                dark = dark,
                labelColor = labelColor,
                onClick = { onSelect(Tab.Edit) },
                modifier = Modifier.weight(1f),
            )
            TabItemSlot(
                label = "Me",
                selRes = R.drawable.oi_tab_me_sel,
                normRes = R.drawable.oi_tab_me_norm,
                darkSelRes = R.drawable.oi_tab_me_norm,
                darkNormRes = R.drawable.oi_tab_me_norm,
                selected = current == Tab.Me,
                dark = dark,
                labelColor = labelColor,
                onClick = { onSelect(Tab.Me) },
                modifier = Modifier.weight(1f),
            )
        }

        // main_capture: 46x46dp, marginTop=10dp, centered horizontally
        PressBox(
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp).size(46.dp),
            onClick = onCenterShutter,
            scaleDown = 0.92f,
        ) {
            Image(
                painter = painterResource(id = if (connected) R.drawable.oi_main_shutter_conn else R.drawable.oi_main_shutter_unconn),
                contentDescription = "Capture",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

@Composable
private fun TabItemSlot(
    label: String,
    selRes: Int,
    normRes: Int,
    darkSelRes: Int,
    darkNormRes: Int,
    selected: Boolean,
    dark: Boolean,
    labelColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val res = if (dark) (if (selected) darkSelRes else darkNormRes) else (if (selected) selRes else normRes)
    Column(
        modifier = modifier.height(56.dp).clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
        ) { onClick() }.padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(id = res),
            contentDescription = label,
            modifier = Modifier.size(26.dp),
            contentScale = ContentScale.Fit,
            colorFilter = if (dark && label == "Me") {
                androidx.compose.ui.graphics.ColorFilter.tint(if (selected) OColors.Yellow else Color.White)
            } else null,
        )
        Text(
            text =tr(label),
            color = labelColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Normal,
            lineHeight = 14.sp,
            maxLines = 1,
        )
    }
}
