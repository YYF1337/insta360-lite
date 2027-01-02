package com.insta360lite.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import android.os.Build
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.ui.res.painterResource
import com.insta360lite.app.ui.components.CameraImages
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import com.insta360lite.app.core.sdk.connectionPermissions
import com.insta360lite.app.core.sdk.validCountry
import com.insta360lite.app.core.sdk.canFormat
import com.insta360lite.app.core.data.NavBus
import com.arashivision.sdk.camera.core.model.ConnectType
import com.insta360lite.app.ui.components.KAction
import com.insta360lite.app.ui.components.KChoiceRow
import java.util.Locale
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arashivision.sdk.camera.core.model.option.StorageData
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.sdk.CameraSdk
import com.insta360lite.app.core.sdk.CameraIdentity
import com.insta360lite.app.core.sdk.DeviceStatus
import com.insta360lite.app.core.sdk.CaptureController
import com.arashivision.sdk.camera.core.model.FunctionMode
import com.arashivision.sdk.camera.core.model.CameraType
import com.insta360lite.app.core.sdk.DeviceTools
import com.insta360lite.app.ui.components.KButton
import com.insta360lite.app.ui.components.KConfirmDialog
import com.insta360lite.app.ui.components.KKeyValueRow
import com.insta360lite.app.ui.components.KNavRow
import com.insta360lite.app.ui.components.KSectionTitle
import com.insta360lite.app.ui.components.KToggleRow
import com.insta360lite.app.ui.components.KAccent
import com.insta360lite.app.ui.components.KBg
import com.insta360lite.app.ui.components.KDim
import com.insta360lite.app.ui.components.KPanel
import com.insta360lite.app.ui.components.KPanelHigh
import com.insta360lite.app.ui.components.KRed
import com.insta360lite.app.ui.components.KText
import com.insta360lite.app.ui.components.PageShell
import kotlinx.coroutines.launch
import com.insta360lite.app.core.i18n.tr
import com.insta360lite.app.core.i18n.trStatic
import com.insta360lite.app.core.i18n.LocalIsZh
import com.insta360lite.app.core.i18n.translate

@Composable
fun DeviceSettingsScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val st by CameraSdk.state.collectAsState()
    val act by DeviceTools.action.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    val session = CameraSdk.sessionId
    var dialog by remember(session) { mutableStateOf("") }
    var showWifiPwd by remember(dialog) { mutableStateOf(false) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle, dialog) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) showWifiPwd = false
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    var country by remember(session) { mutableStateOf("") }
    var currentCountry by remember(session) { mutableStateOf("") }
    var channels by remember(session) { mutableStateOf(emptyList<Int>()) }
    var channel by remember(session) { mutableIntStateOf(0) }
    var mute by remember(session) { mutableStateOf<Boolean?>(null) }
    var grid by remember(session) { mutableStateOf<Boolean?>(null) }
    val required = connectionPermissions(Build.VERSION.SDK_INT)
    fun granted() = required.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (!granted()) Toast.makeText(ctx, trStatic("Check device permissions in Settings"), Toast.LENGTH_LONG).show()
    }

    LaunchedEffect(session, st.connected) {
        if (st.connected) {
            DeviceTools.clearResult()
            CameraSdk.refresh()
            mute = DeviceTools.fetchMute()
            grid = DeviceTools.fetchAssistiveGrid()
            if (st.transport == ConnectType.WIFI) {
                val settings = DeviceTools.wifiChannels()
                channels = settings?.channelList.orEmpty().filter { it > 0 }.distinct().sorted()
                currentCountry = settings?.country.orEmpty()
            }
        }
    }
    BackHandler(enabled = act.busy) {}
    PageShell("Device Settings", { if (!act.busy) onBack() }) {
        if (act.busy) {
            Text(tr(act.label), color = KText, fontSize = 13.sp, modifier = Modifier.padding(vertical = 10.dp))
            LinearProgressIndicator(color = KAccent, trackColor = KPanelHigh, modifier = Modifier.fillMaxWidth())
        }
        if (!act.lastResult.isNullOrBlank()) Text(tr(act.lastResult.orEmpty()), color = if (act.failed) KRed else KAction,
            fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
        if (!st.connected) {
            KSectionTitle(if (st.connecting) "Connecting…" else "Camera not connected")
            if (st.message.isNotBlank()) Text(tr(st.message), color = KDim, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            KButton("Connect Camera", Modifier.fillMaxWidth(), primary = true, enabled = !act.busy && !st.connecting) {
                NavBus.deviceSheetRequests.intValue++
            }
            return@PageShell
        }
        KSectionTitle(st.model)
        KKeyValueRow("Battery", st.batteryText)
        KNavRow("Camera Storage", if (st.storageTotalGb > 0) "%.1f GB free / %.1f GB".format(Locale.ROOT, st.storageFreeGb, st.storageTotalGb)
            else "Storage info unavailable") { if (!act.busy) onOpen("storage") }
        if (st.transport == ConnectType.WIFI) KNavRow("Wi-Fi settings", st.wifiSsid.ifBlank { "Camera Wi-Fi" }) {
            if (!act.busy) dialog = "wifi"
        }
        KNavRow("Device information", st.serialNumber.takeLast(6)) { if (!act.busy) onOpen("devInfo") }
        KNavRow("Firmware upgrade", "Current: ${st.firmware.ifEmpty { "—" }}") { if (!act.busy) onOpen("firmwareUpdate") }
        KSectionTitle("Camera Tools")
        mute?.let { enabled ->
            KToggleRow("Mute camera beep", "Camera speaker mute", enabled) { value ->
                if (!act.busy) scope.launch { if (DeviceTools.setMute(value).isSuccess) mute = value }
            }
        }
        grid?.let { enabled ->
            KToggleRow("Camera assistive grid", "Grid lines in the camera screen", enabled) { value ->
                if (!act.busy) scope.launch { if (DeviceTools.setAssistiveGrid(value).isSuccess) grid = value }
            }
        }
        KNavRow("Gyroscope calibration", "Keep the camera powered on and completely still") {
            if (!act.busy) dialog = "gyro"
        }
        Spacer(Modifier.height(10.dp))
        KButton("Power off camera", Modifier.fillMaxWidth(), enabled = !act.busy, danger = true) { dialog = "shutdown" }
    }
    fun dismiss() { dialog = "" }
    when (dialog) {
        "wifi" -> AlertDialog(
            onDismissRequest = ::dismiss, containerColor = KPanel,
            title = { Text(tr("Camera Wi-Fi"), color = KText) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(tr("SSID: ${st.wifiSsid.ifEmpty { "—" }}"), color = KText, fontSize = 14.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val pwd = when {
                            st.wifiPwd.isEmpty() -> "—"
                            showWifiPwd -> st.wifiPwd
                            else -> "••••••••"
                        }
                        Text(tr("Password: $pwd"), color = KText, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        if (st.wifiPwd.isNotEmpty()) TextButton(onClick = { showWifiPwd = !showWifiPwd }) {
                            Text(tr(if (showWifiPwd) "Hide" else "Show"), color = KAction)
                        }
                    }
                    if (channels.isNotEmpty()) KNavRow("Channel", st.wifiChannel.takeIf { it > 0 }?.toString() ?: "—") {
                        if (!granted()) permission.launch(required.toTypedArray())
                        else { channel = st.wifiChannel; dialog = "channel" }
                    }
                    if (currentCountry.isNotBlank()) KNavRow("Country", currentCountry) {
                        if (!granted()) permission.launch(required.toTypedArray())
                        else { country = currentCountry; dialog = "country" }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(tr("Password changes must be made on the camera screen (Settings > Wi-Fi). Channel or country changes restart Wi-Fi and reconnect automatically."), color = KDim, fontSize = 13.sp)
                }
            },
            confirmButton = { TextButton(onClick = ::dismiss) { Text(tr("Close"), color = KAction) } },
        )
        "channel", "country" -> {
            val selectingChannel = dialog == "channel"
            val valid = if (selectingChannel) channel in channels && channel != st.wifiChannel
                else validCountry(country) && currentCountry != country
            AlertDialog(
                onDismissRequest = ::dismiss, containerColor = KPanel,
                title = { Text(tr(if (selectingChannel) "Wi-Fi Channel" else "Wi-Fi Country Code"), color = KText) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        if (selectingChannel) {
                            Text(tr("Channel: ${st.wifiChannel}"), color = KDim)
                            channels.chunked(4).forEach { group ->
                                KChoiceRow(group, channel, Modifier.padding(top = 4.dp)) { channel = it }
                            }
                        } else OutlinedTextField(
                            value = country, onValueChange = { text -> country = text.uppercase(Locale.ROOT).filter { it in 'A'..'Z' }.take(2) },
                            singleLine = true, label = { Text(tr("e.g. CN, US, JP, GB, DE"), color = KDim) },
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = KText, unfocusedTextColor = KText),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(tr("Use the region where you are filming. The camera will restart Wi-Fi."), color = KDim, fontSize = 13.sp)
                    }
                },
                confirmButton = {
                    TextButton(enabled = valid && !act.busy && st.wifiSsid.isNotBlank(), onClick = {
                        dismiss()
                        scope.launch {
                            if (selectingChannel) DeviceTools.setWifiChannel(channel) else DeviceTools.setWifiCountry(country)
                        }
                    }) { Text(tr("Apply"), color = if (valid) KAction else KDim) }
                },
                dismissButton = { TextButton(onClick = ::dismiss) { Text(tr("Cancel"), color = KDim) } },
            )
        }
        "gyro" -> KConfirmDialog(
            "Calibrate gyroscope", "Place the camera on a flat, stable surface and do not move it during calibration. Continue?",
            "Start", onConfirm = { scope.launch { DeviceTools.calibrateGyro() } }, onDismiss = ::dismiss,
        )
        "shutdown" -> KConfirmDialog(
            "Power off camera?", "The camera will shut down and disconnect from this phone.", "Power off", danger = true,
            onConfirm = { scope.launch { if (DeviceTools.shutdownCamera().isSuccess) onBack() } }, onDismiss = ::dismiss,
        )
    }
}

@Composable
fun StorageScreen(onBack: () -> Unit) {
    val st by CameraSdk.state.collectAsState()
    val act by DeviceTools.action.collectAsState()
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val session = CameraSdk.sessionId
    var main by remember(session) { mutableStateOf<StorageData.FileLocation?>(null) }
    var loading by remember(session) { mutableStateOf(false) }
    var storages by remember(session) { mutableStateOf<List<StorageData>>(emptyList()) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var confirmFormat by remember(session) { mutableStateOf<StorageData.FileLocation?>(null) }

    LaunchedEffect(session, st.connected, refreshKey) {
        if (st.connected) {
            loading = true
            storages = DeviceTools.storageLocations()
            main = DeviceTools.mainStorage()
            loading = false
            CameraSdk.refresh()
        }
    }

    BackHandler(enabled = act.busy) {}
    PageShell("Camera Storage", { if (!act.busy) onBack() }) {
        if (act.busy) {
            Text(tr(act.label), color = KAccent, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
            LinearProgressIndicator(color = KAccent, trackColor = KPanelHigh, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp))
        }
        if (!st.connected) {
            Text(tr("Camera not connected"), color = KDim, fontSize = 14.sp)
        } else if (loading || storages.isEmpty()) {
            Text(tr(if (loading) "Loading…" else "Storage info unavailable"), color = KDim, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
        } else {
            storages.forEach { s ->
                val totalGb = s.total / (1024.0 * 1024.0 * 1024.0)
                val freeGb = s.free / (1024.0 * 1024.0 * 1024.0)
                val title = when (s.fileLocation) {
                    StorageData.FileLocation.SD -> "microSD card"
                    StorageData.FileLocation.INNER -> "Internal storage"
                    StorageData.FileLocation.CAMERA -> "Camera storage"
                    StorageData.FileLocation.READER -> "Card reader"
                }
                StorageCard(title, totalGb, freeGb, stateText = s.state.name, main = main == s.fileLocation, enabled = !act.busy && canFormat(s.state)) {
                    confirmFormat = s.fileLocation
                }
                if (storages.size > 1 && main != null && main != s.fileLocation && s.state == StorageData.State.PASS) {
                    Spacer(Modifier.height(4.dp))
                    KButton("Set as main storage (${s.fileLocation.name})", Modifier.fillMaxWidth(), enabled = !act.busy) {
                        scope.launch {
                            val result = DeviceTools.setMainStorage(s.fileLocation)
                            Toast.makeText(ctx, trStatic(result.getOrElse { it.message ?: "Failed" }), Toast.LENGTH_LONG).show()
                            refreshKey++
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
        KButton("Refresh", Modifier.fillMaxWidth(), enabled = st.connected && !act.busy && !loading) { refreshKey++ }
    }

    confirmFormat?.let { loc ->
        KConfirmDialog(
            title = "Format ${loc.name}?",
            message = "All photos and videos on this storage will be permanently erased. This cannot be undone.",
            confirmText = "Format",
            danger = true,
            onConfirm = {
                scope.launch {
                    val r = DeviceTools.formatStorage(loc, session)
                    Toast.makeText(ctx, trStatic(r.getOrElse { it.message ?: "Format failed" }), Toast.LENGTH_LONG).show()
                    refreshKey++
                }
            },
            onDismiss = { confirmFormat = null },
        )
    }
}

@Composable
private fun StorageCard(title: String, total: Double, free: Double, stateText: String, main: Boolean, enabled: Boolean, onFormat: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(14.dp)).padding(18.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr(title), color = KText, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                if (main) Text(tr("Main storage"), color = KAction, fontSize = 12.sp)
            }
            Text(tr(if (total > 0) "%.1f GB left".format(Locale.ROOT, free.coerceIn(0.0, total)) else "—"), color = KText, fontSize = 14.sp)
        }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF2A2A2A))) {
            if (total > 0) {
                Box(
                    Modifier.fillMaxWidth(((total - free) / total).toFloat().coerceIn(0f, 1f)).height(8.dp).background(KAccent),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val capacity = if (total > 0) tr("Used %.1f GB / %.1f GB".format(Locale.ROOT, (total - free).coerceIn(0.0, total), total)) else ""
            Text(listOf(capacity, tr(stateText)).filter(String::isNotEmpty).joinToString(" · "),
                color = KDim, fontSize = 12.sp, modifier = Modifier.weight(1f),
            )
            if (enabled) Text(tr("Format"), color = KRed, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable { onFormat() }.padding(horizontal = 8.dp, vertical = 14.dp))
        }
    }
}

/** Use only public model names. BLE names, SSIDs and raw device status can contain unique identifiers. */
internal fun deviceSummary(
    status: DeviceStatus, modes: List<FunctionMode>, version: String, phone: String, zh: Boolean,
): String = buildString {
    fun label(key: String) = translate(key, zh)
    appendLine("Insta360 Lite $version")
    appendLine("${label("Phone")} · $phone")
    if (status.connected) {
        appendLine("${label("Camera")} · ${CameraIdentity.labels[status.cameraType] ?: label("Unknown model")}")
        val link = when (status.transport) {
            ConnectType.USB -> "USB"
            ConnectType.WIFI -> "Wi-Fi"
            else -> "—"
        }
        appendLine("${label("Connection")} · $link")
        append("${label("Firmware")} · ${status.firmware.ifBlank { "—" }}")
        if (modes.isNotEmpty()) {
            append("\n${label("Shooting modes")} · ")
            append(modes.distinct().joinToString(" / ") { label(CaptureController.modeLabelFor(it)) })
        }
    } else append(label("Camera not connected"))
}

@Composable
private fun CopyDeviceSummary(status: DeviceStatus, modes: List<FunctionMode>, enabled: Boolean = true) {
    val ctx = LocalContext.current
    val zh = LocalIsZh.current
    Spacer(Modifier.height(12.dp))
    KButton("Copy device summary", Modifier.fillMaxWidth(), enabled = enabled) {
        val copied = runCatching {
            val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            val version = "${info.versionName ?: "—"} (${info.longVersionCode})"
            val phone = "${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
            val data = deviceSummary(status, modes, version, phone, zh)
            ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Insta360 Lite", data))
        }.isSuccess
        // Android 13 and later already show a confirmation when writing to the clipboard.
        if (!copied || Build.VERSION.SDK_INT < 33) {
            val message = if (copied) "Device summary copied" else "Could not copy device summary"
            Toast.makeText(ctx, translate(message, zh), Toast.LENGTH_SHORT).show()
        }
    }
    Text(tr("Excludes serial numbers and Wi-Fi credentials."), color = KDim, fontSize = 12.sp,
        modifier = Modifier.padding(top = 6.dp))
}

@Composable
fun DeviceInfoScreen(onBack: () -> Unit, onOpenFirmware: () -> Unit = {}) {
    val st by CameraSdk.state.collectAsState()
    val session = CameraSdk.sessionId
    var mac by remember(session) { mutableStateOf("") }
    var modes by remember(session) { mutableStateOf(emptyList<FunctionMode>()) }
    var refreshing by remember(session) { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(session, st.connected, refresh) {
        if (!st.connected) return@LaunchedEffect
        refreshing = true
        try {
            if (refresh > 0) CameraSdk.refresh()
            modes = DeviceTools.supportedModes()
            if (st.transport == ConnectType.WIFI) mac = DeviceTools.fetchWifi()?.mac.orEmpty()
        } finally {
            refreshing = false
        }
    }
    PageShell("Device information", onBack) {
        if (!st.connected) {
            Text(tr("Connect a camera to see its firmware and available shooting modes."), color = KDim, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            KButton("Connect Camera", Modifier.fillMaxWidth(), primary = true, enabled = !st.connecting) {
                NavBus.deviceSheetRequests.intValue++
            }
            KSectionTitle("Models recognized by the SDK")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CameraIdentity.families.forEach { (family, models) ->
                    Row(
                        Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(14.dp)).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Image(
                            painterResource(CameraImages.forType(models.keys.first())),
                            contentDescription = null,
                            modifier = Modifier.size(56.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(tr(family), color = KText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                models.values.forEach { Text(it, color = KDim, fontSize = 13.sp, lineHeight = 20.sp) }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(tr("Available features depend on the connected camera, lens and firmware."), color = KDim, fontSize = 13.sp)
            CopyDeviceSummary(st, emptyList())
            return@PageShell
        }
        KKeyValueRow("Connection", if (st.transport == ConnectType.USB) "USB" else "Wi-Fi")
        if (st.cameraType == CameraType.UNKNOWN) {
            Text(tr("Model not identified. Only settings reported by this camera are shown."), color = KDim, fontSize = 13.sp)
        }
        KKeyValueRow("Device Serial Number:", st.serialNumber.ifEmpty { "—" })
        KKeyValueRow("Activation date:", st.activated)
        KKeyValueRow("Device name", st.model.ifEmpty { "—" })
        KKeyValueRow("Firmware", st.firmware.ifEmpty { "—" })
        if (mac.isNotEmpty()) KKeyValueRow("Wi-Fi MAC", mac)
        KKeyValueRow("Battery", st.batteryText)
        KSectionTitle("Shooting modes")
        if (refreshing) LinearProgressIndicator(Modifier.fillMaxWidth(), color = KAccent, trackColor = KPanelHigh)
        else Text(
            if (modes.isEmpty()) tr("Open the camera preview to read shooting modes.")
            else modes.map { tr(CaptureController.modeLabelFor(it)) }.joinToString("  ·  "),
            color = KText, fontSize = 14.sp, lineHeight = 23.sp,
        )
        Spacer(Modifier.height(18.dp))
        KButton("Refresh", Modifier.fillMaxWidth(), enabled = !refreshing) { refresh++ }
        CopyDeviceSummary(st, modes, enabled = !refreshing)
        Spacer(Modifier.height(10.dp))
        KButton("Firmware Upgrade", Modifier.fillMaxWidth(), enabled = st.connected) { onOpenFirmware() }
    }
}

@Composable
fun CaptureSettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by CameraSdk.state.collectAsState()
    val settings by SettingsPrefs.state.collectAsState()
    var camGrid by remember(st.connected) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(st.connected) { if (st.connected) camGrid = DeviceTools.fetchAssistiveGrid() }

    PageShell("Settings", onBack) {
        KSectionTitle("Theme")
        com.insta360lite.app.ui.components.KThemeSelector()

        KSectionTitle("Language")
        com.insta360lite.app.ui.components.KLanguageSelector()

        KSectionTitle("Display Settings")
        KToggleRow("Grid", "3×3 composition grid on preview", settings.gridOverlay) { on ->
            SettingsPrefs.update { it.copy(gridOverlay = on) }
        }
        KToggleRow("Level gauge", "Horizon crosshair on preview", settings.levelGauge) { on ->
            SettingsPrefs.update { it.copy(levelGauge = on) }
        }
        camGrid?.let { enabled ->
            KToggleRow("Camera assistive grid", "Grid overlay on the camera body screen", enabled) { on ->
                scope.launch {
                    val result = DeviceTools.setAssistiveGrid(on)
                    if (result.isSuccess) camGrid = on
                    else Toast.makeText(ctx, trStatic(result.exceptionOrNull()?.message ?: "Failed"), Toast.LENGTH_SHORT).show()
                }
            }
        }

        KSectionTitle("Feature Settings")
        gpsControls()
    }
}
