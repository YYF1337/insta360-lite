package com.insta360lite.app.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalView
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

enum class Tab(val label: String, val normal: Int, val active: Int, val darkNormal: Int, val darkActive: Int) {
    Home("Home", R.drawable.oi_tab_home_norm, R.drawable.oi_tab_home_sel,
        R.drawable.oi_tab_home_norm_dark, R.drawable.oi_tab_home_sel_dark),
    Album("Album", R.drawable.oi_tab_album_norm, R.drawable.oi_tab_album_sel,
        R.drawable.oi_tab_album_norm_dark, R.drawable.oi_tab_album_sel_dark),
    Edit("Edit", R.drawable.oi_tab_edit_norm, R.drawable.oi_tab_edit_sel,
        R.drawable.oi_tab_edit_norm_dark, R.drawable.oi_tab_edit_sel_dark),
    Me("Me", R.drawable.oi_tab_me_norm, R.drawable.oi_tab_me_sel,
        R.drawable.oi_tab_me_norm, R.drawable.oi_tab_me_sel),
}

@Composable
fun AppRoot() {
    val ctx = LocalContext.current
    val st by CameraSdk.state.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var stack by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    val sub = stack.lastOrNull().orEmpty()
    val tabState = rememberSaveableStateHolder()
    var captureOpen by rememberSaveable { mutableStateOf(false) }
    var showDeviceSheet by rememberSaveable { mutableStateOf(false) }
    var sheetFromShutter by rememberSaveable { mutableStateOf(false) }
    var detailKey by rememberSaveable { mutableStateOf("") }
    var editClip by rememberSaveable { mutableStateOf<String?>(null) }
    var downloadedFirst by rememberSaveable { mutableStateOf(false) }
    val mainVisible = !captureOpen && stack.isEmpty()
    val captureVisible = captureOpen && stack.isEmpty()
    val pal = LocalAppPalette.current
    val isDark = LocalIsDarkTheme.current
    val view = LocalView.current
    val keepAwake = captureVisible || sub == "liveStream" || sub == "firmwareUpdate"
    DisposableEffect(view, keepAwake) {
        val wasOn = view.keepScreenOn
        view.keepScreenOn = wasOn || keepAwake
        onDispose { view.keepScreenOn = wasOn }
    }

    fun push(route: String) {
        if (stack.lastOrNull() != route) stack = stack + route
    }
    fun pop() {
        if (stack.lastOrNull() == "editor") editClip = null
        if (stack.lastOrNull() == "mediaDetail") detailKey = ""
        stack = stack.dropLast(1)
    }
    fun openCapture() {
        if (st.connected) captureOpen = true
        else {
            sheetFromShutter = true
            showDeviceSheet = true
        }
    }
    fun openDetail(entry: com.insta360lite.app.core.media.MediaEntry) {
        detailKey = entry.key
        push("mediaDetail")
    }
    fun openAlbum(local: Boolean) {
        downloadedFirst = local
        if (tab != Tab.Album) tabState.removeState(Tab.Album.name)
        captureOpen = false
        tab = Tab.Album
    }

    LaunchedEffect(NavBus.deviceSheetRequests.intValue) {
        if (NavBus.deviceSheetRequests.intValue > 0) {
            NavBus.deviceSheetRequests.intValue = 0
            sheetFromShutter = false
            showDeviceSheet = true
        }
    }
    LaunchedEffect(st.connected) {
        if (!st.connected && captureOpen) captureOpen = false
    }

    LaunchedEffect(Unit) {
        val lastToastAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
        val showOnce: (String) -> Unit = { raw ->
            val msg = raw.trim()
            val now = android.os.SystemClock.elapsedRealtime()
            if (msg.isNotBlank()) {
                lastToastAt.entries.removeAll { now - it.value > 4_000L }
                val prev = lastToastAt[msg] ?: -4001L
                if (now - prev > 4_000L) {
                    lastToastAt[msg] = now
                    Toast.makeText(ctx, trStatic(msg), Toast.LENGTH_SHORT).show()
                }
            }
        }
        kotlinx.coroutines.coroutineScope {
            // The SDK emits routine cancellation noise on disconnect. Keep user-requested download feedback.
            launch {
                CaptureController.events.collect { msg ->
                    if (!msg.contains("cancelled", ignoreCase = true) && !msg.contains("canceled", ignoreCase = true)) {
                        showOnce(msg)
                    }
                }
            }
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

    val darkSurface = isDark || captureVisible || (mainVisible && tab == Tab.Album)
    val rootBg = if (darkSurface) Color.Black else if (mainVisible && tab != Tab.Me) Color.White else pal.pageBg
    BoxWithConstraints(Modifier.fillMaxSize().background(rootBg)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        if (mainVisible) {
            val rail = maxWidth >= 600.dp && (maxWidth > maxHeight || maxWidth >= 840.dp)
            val navigation: @Composable () -> Unit = {
                MainNavigation(tab, st.connected, rail, { tab = it }, ::openCapture)
            }
            Row(Modifier.fillMaxSize()) {
                if (rail) navigation()
                Column(Modifier.weight(1f).fillMaxHeight().then(if (rail) Modifier.navigationBarsPadding() else Modifier)) {
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        tabState.SaveableStateProvider(tab.name) {
                            when (tab) {
                                Tab.Home -> HomeScreen(
                                    onOpenCapture = ::openCapture,
                                    onOpenDetail = ::openDetail,
                                    onOpenLiveStream = { push("liveStream") },
                                    onOpenDrafts = { push("drafts") },
                                    onOpenAlbum = { openAlbum(true) },
                                    onOpenSettings = { push("devSettings") },
                                    onOpenEdit = { tab = Tab.Edit },
                                    onOpenGps = { push("gpsStats") },
                                )
                                Tab.Album -> LibraryScreenBody(
                                    onOpenDetail = ::openDetail,
                                    onOpenCapture = ::openCapture,
                                    downloadedFirst = downloadedFirst,
                                )
                                Tab.Edit -> EditScreen(
                                    onOpenEditor = { push("editor") },
                                    onOpenDrafts = { push("drafts") },
                                )
                                Tab.Me -> MeScreen(onOpen = { route -> if (route == "capture") openCapture() else push(route) })
                            }
                        }
                    }
                    if (!rail) navigation()
                }
            }
        } else if (captureVisible) {
            CaptureScreen(
                onExit = { captureOpen = false },
                onOpenSettings = { push("captureSettings") },
                onOpenLiveStream = { push("liveStream") },
                onOpenAlbum = { openAlbum(false) },
                onOpenDetail = ::openDetail,
            )
        } else {
            Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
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
                    "mediaDetail" -> MediaDetailScreen(key = detailKey, onBack = ::pop, onEdit = { id -> editClip = id; push("editor") })
                    "editor" -> EditorScreen(onBack = ::pop, onOpenDrafts = { push("drafts") }, initialClip = editClip)
                    "drafts" -> DraftsScreen(onBack = { pop() }, onOpenEditor = {
                        pop()
                        push("editor")
                    })
                    else -> LaunchedEffect(sub) { pop() }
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
            ctl.isAppearanceLightStatusBars = !darkSurface
            ctl.isAppearanceLightNavigationBars = !darkSurface
        }
    }
}

@Composable
private fun MainNavigation(
    current: Tab,
    connected: Boolean,
    rail: Boolean,
    onSelect: (Tab) -> Unit,
    onCenterShutter: () -> Unit,
) {
    val dark = current == Tab.Album || LocalIsDarkTheme.current
    val bg = if (dark) Color.Black else Color.White
    val shutter: @Composable () -> Unit = {
        PressBox(Modifier.size(50.dp), onClick = onCenterShutter, scaleDown = 0.92f) {
            Image(
                painter = painterResource(if (connected) R.drawable.oi_main_shutter_conn else R.drawable.oi_main_shutter_unconn),
                contentDescription = tr("Capture"), modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
            )
        }
    }
    if (rail) {
        Column(
            Modifier.width(76.dp).fillMaxHeight().background(bg).statusBarsPadding().navigationBarsPadding()
                .verticalScroll(rememberScrollState()).selectableGroup(),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            for (tab in Tab.entries) {
                if (tab == Tab.Edit) shutter()
                TabItemSlot(tab, tab == current, dark, Modifier.fillMaxWidth().height(54.dp)) { onSelect(tab) }
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().background(bg).navigationBarsPadding().height(66.dp)
                .padding(horizontal = 6.dp).selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (tab in Tab.entries) {
                if (tab == Tab.Edit) Box(Modifier.width(78.dp), contentAlignment = Alignment.Center) { shutter() }
                TabItemSlot(tab, tab == current, dark, Modifier.weight(1f).fillMaxHeight()) { onSelect(tab) }
            }
        }
    }
}

@Composable
private fun TabItemSlot(tab: Tab, selected: Boolean, dark: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val label = tab.label
    val labelColor = if (dark) Color.White else Color.Black
    val res = if (dark) (if (selected) tab.darkActive else tab.darkNormal) else (if (selected) tab.active else tab.normal)
    Column(
        modifier = modifier.selectable(
            selected = selected, role = Role.Tab,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
        ) { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(
            painter = painterResource(id = res),
            contentDescription = null,
            modifier = Modifier.size(26.dp),
            contentScale = ContentScale.Fit,
            colorFilter = if (dark && label == "Me") {
                androidx.compose.ui.graphics.ColorFilter.tint(if (selected) OColors.Yellow else Color.White)
            } else null,
        )
        Text(
            text = tr(label),
            color = if (!selected) LocalAppPalette.current.let { if (dark) Color(0xFFB5B5BA) else it.textSecondary } else labelColor,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            lineHeight = 14.sp,
            maxLines = 1,
        )
    }
}
