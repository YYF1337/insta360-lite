package com.insta360lite.app.ui.screens

import android.widget.Toast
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
import com.insta360lite.app.core.location.GpsTracker
import com.insta360lite.app.core.sdk.CameraSdk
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.insta360lite.app.core.i18n.tr
import com.insta360lite.app.core.i18n.trStatic

@Composable
fun DeviceSettingsScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val st by CameraSdk.state.collectAsState()
    val act by DeviceTools.action.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var showWifi by remember { mutableStateOf(false) }
    var showWifiPwd by remember { mutableStateOf(false) }
    var showChannel by remember { mutableStateOf(false) }
    var showCountry by remember { mutableStateOf(false) }
    var countryInput by rememberSaveable { mutableStateOf("CN") }
    var channelInput by rememberSaveable { mutableStateOf("149") }
    var confirmGyro by remember { mutableStateOf(false) }
    var confirmShutdown by remember { mutableStateOf(false) }
    var muteOn by remember { mutableStateOf(false) }
    var camGridOn by remember { mutableStateOf(false) }

    LaunchedEffect(st.connected) {
        if (st.connected) {
            muteOn = DeviceTools.fetchMute()
            camGridOn = DeviceTools.fetchAssistiveGrid()
        }
    }

    PageShell("Device Settings", onBack) {
        if (act.busy) {
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).background(KPanel, RoundedCornerShape(10.dp)).padding(12.dp)) {
                Text(tr(act.label), color = KText, fontSize = 13.sp)
                LinearProgressIndicator(color = KAccent, trackColor = KPanelHigh, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        if (!act.lastResult.isNullOrBlank()) {
            Text(tr(act.lastResult ?: ""), color = KAccent, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp))
        }

        KSectionTitle("Storage & Wi-Fi")
        KNavRow(
            "Camera Storage",
            if (st.connected) "%.1f GB free / %.1f GB".format(st.storageFreeGb, st.storageTotalGb) else "Camera not connected",
        ) { onOpen("storage") }
        KNavRow("Wi-Fi settings", if (st.wifiSsid.isNotEmpty()) st.wifiSsid else "View SSID, channel, country") { showWifi = true }
        KNavRow("Device information", st.model.ifEmpty { "" }) { onOpen("devInfo") }
        KNavRow("Firmware upgrade", "Current: ${st.firmware.ifEmpty { "—" }}") { onOpen("firmwareUpdate") }

        KSectionTitle("Camera Tools")
        KToggleRow("Mute camera beep", "Camera speaker mute", muteOn) { on ->
            muteOn = on
            scope.launch {
                val r = DeviceTools.setMute(on)
                Toast.makeText(ctx, trStatic(r.getOrElse { it.message ?: "Failed" }), Toast.LENGTH_SHORT).show()
            }
        }
        KToggleRow("Camera assistive grid", "Grid lines in the camera screen", camGridOn) { on ->
            camGridOn = on
            scope.launch {
                val r = DeviceTools.setAssistiveGrid(on)
                Toast.makeText(ctx, trStatic(r.getOrElse { it.message ?: "Failed" }), Toast.LENGTH_SHORT).show()
            }
        }
        KNavRow("Gyroscope calibration", "Keep the camera powered on and completely still") { confirmGyro = true }
        Spacer(Modifier.height(10.dp))
        KButton("Power off camera", Modifier.fillMaxWidth(), enabled = st.connected, danger = true) { confirmShutdown = true }

        if (!st.connected) {
            Spacer(Modifier.height(10.dp))
            Text(tr("Connect the camera to run hardware tools."), color = KDim, fontSize = 12.sp)
        }
    }

    if (showWifi) {
        AlertDialog(
            onDismissRequest = { showWifi = false },
            containerColor = KPanel,
            title = { Text(tr("Camera Wi-Fi"), color = KText) },
            text = {
                Column {
                    Text(tr("SSID: ${st.wifiSsid.ifEmpty { "—" }}"), color = KText, fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val pwdLabel = when {
                            st.wifiPwd.isEmpty() -> "—"
                            showWifiPwd -> st.wifiPwd
                            else -> "••••••••"
                        }
                        Text(tr("Password: $pwdLabel"), color = KText, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        if (st.wifiPwd.isNotEmpty()) {
                            TextButton(onClick = { showWifiPwd = !showWifiPwd }) {
                                Text(tr(if (showWifiPwd) "Hide" else "Show"), color = KAccent, fontSize = 12.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(tr("Channel: ${st.wifiChannel}"), color = KText, fontSize = 14.sp)
                    Spacer(Modifier.height(12.dp))
                    Text(tr("Password changes must be made on the camera screen (Settings > Wi-Fi). Channel or country changes restart Wi-Fi and reconnect automatically."), color = KDim, fontSize = 12.sp)
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { showWifi = false; channelInput = st.wifiChannel.toString(); showChannel = true }) {
                        Text(tr("Channel"), color = KAccent)
                    }
                    TextButton(onClick = { showWifi = false; showCountry = true }) {
                        Text(tr("Country"), color = KAccent)
                    }
                    TextButton(onClick = { showWifi = false }) { Text(tr("Close"), color = KDim) }
                }
            },
        )
    }

    if (showChannel) {
        AlertDialog(
            onDismissRequest = { if (!act.busy) showChannel = false },
            containerColor = KPanel,
            title = { Text(tr("Wi-Fi Channel"), color = KText) },
            text = {
                Column {
                    Text(tr("Current channel: ${st.wifiChannel}. Common 5 GHz channels: 36, 40, 44, 149, 153, 157."), color = KDim, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = channelInput,
                        onValueChange = { channelInput = it.filter { c -> c.isDigit() }.take(3) },
                        label = { Text(tr("Channel number"), color = KDim) },
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = KText, unfocusedTextColor = KText),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val ch = channelInput.toIntOrNull() ?: return@TextButton
                        showChannel = false
                        scope.launch {
                            val r = DeviceTools.setWifiChannel(ch)
                            if (r.isSuccess) {
                                Toast.makeText(ctx, trStatic("Wi-Fi restarting, reconnecting…"), Toast.LENGTH_SHORT).show()
                                delay(1000)
                                CameraSdk.reconnectWifiHotspot()
                            } else {
                                Toast.makeText(ctx, trStatic(r.exceptionOrNull()?.message ?: "Failed"), Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                ) { Text(tr("Apply"), color = KAccent) }
            },
            dismissButton = { TextButton(onClick = { showChannel = false }) { Text(tr("Cancel"), color = KDim) } },
        )
    }

    if (showCountry) {
        AlertDialog(
            onDismissRequest = { showCountry = false },
            containerColor = KPanel,
            title = { Text(tr("Wi-Fi Country Code"), color = KText) },
            text = {
                OutlinedTextField(
                    value = countryInput,
                    onValueChange = { countryInput = it.uppercase().take(2) },
                    label = { Text(tr("e.g. CN, US, JP, GB, DE"), color = KDim) },
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = KText, unfocusedTextColor = KText),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val code = countryInput.trim()
                    showCountry = false
                    if (code.length == 2) scope.launch {
                        val r = DeviceTools.setWifiCountry(code)
                        Toast.makeText(ctx, trStatic(r.getOrElse { it.message ?: "Failed" }), Toast.LENGTH_SHORT).show()
                    }
                }) { Text(tr("Apply"), color = KAccent) }
            },
            dismissButton = { TextButton(onClick = { showCountry = false }) { Text(tr("Cancel"), color = KDim) } },
        )
    }

    if (confirmGyro) {
        KConfirmDialog(
            title = "Calibrate gyroscope",
            message = "Place the camera on a flat, stable surface and do not move it during calibration. Continue?",
            confirmText = "Start",
            onConfirm = {
                scope.launch {
                    val r = DeviceTools.calibrateGyro()
                    Toast.makeText(ctx, trStatic(r.getOrElse { it.message ?: "Calibration failed" }), Toast.LENGTH_LONG).show()
                }
            },
            onDismiss = { confirmGyro = false },
        )
    }

    if (confirmShutdown) {
        KConfirmDialog(
            title = "Power off camera?",
            message = "The camera will shut down and disconnect from this phone.",
            confirmText = "Power off",
            danger = true,
            onConfirm = {
                scope.launch {
                    DeviceTools.shutdownCamera()
                    onBack()
                }
            },
            onDismiss = { confirmShutdown = false },
        )
    }
}

@Composable
fun StorageScreen(onBack: () -> Unit) {
    val st by CameraSdk.state.collectAsState()
    val act by DeviceTools.action.collectAsState()
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var storages by remember { mutableStateOf<List<StorageData>>(emptyList()) }
    var refreshKey by remember { mutableStateOf(0) }
    var confirmFormat by remember { mutableStateOf<StorageData.FileLocation?>(null) }

    LaunchedEffect(st.connected, refreshKey) {
        if (st.connected) {
            storages = DeviceTools.storageLocations()
            CameraSdk.refresh()
        }
    }

    PageShell("Camera Storage", onBack) {
        if (act.busy) {
            Text(tr(act.label), color = KAccent, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
            LinearProgressIndicator(color = KAccent, trackColor = KPanelHigh, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp))
        }
        if (!st.connected) {
            Text(tr("Camera not connected"), color = KDim, fontSize = 14.sp)
        } else if (storages.isEmpty()) {
            val total = st.storageTotalGb
            val used = (total - st.storageFreeGb).coerceAtLeast(0.0)
            StorageCard("SD card", total, st.storageFreeGb) {
                confirmFormat = StorageData.FileLocation.SD
            }
            if (total <= 0) Text(tr("Storage capacity unavailable (used %.1f GB)".format(used)), color = KDim, fontSize = 12.sp)
        } else {
            storages.forEach { s ->
                val totalGb = s.total / (1024.0 * 1024.0 * 1024.0)
                val freeGb = s.free / (1024.0 * 1024.0 * 1024.0)
                val title = when (s.fileLocation) {
                    StorageData.FileLocation.SD -> "microSD card"
                    StorageData.FileLocation.INNER -> "Internal storage"
                    StorageData.FileLocation.CAMERA -> "Camera storage"
                    else -> s.fileLocation.name
                }
                StorageCard(title, totalGb, freeGb, stateText = s.state.name) {
                    confirmFormat = s.fileLocation
                }
                if (storages.size > 1) {
                    Spacer(Modifier.height(4.dp))
                    KButton("Set as main storage (${s.fileLocation.name})", Modifier.fillMaxWidth().height(40.dp), enabled = !act.busy) {
                        scope.launch { DeviceTools.setMainStorage(s.fileLocation); refreshKey++ }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
        KButton("Refresh", Modifier.fillMaxWidth(), enabled = st.connected) { refreshKey++ }
    }

    confirmFormat?.let { loc ->
        KConfirmDialog(
            title = "Format ${loc.name}?",
            message = "All photos and videos on this storage will be permanently erased. This cannot be undone.",
            confirmText = "Format",
            danger = true,
            onConfirm = {
                scope.launch {
                    val r = DeviceTools.formatStorage(loc)
                    Toast.makeText(ctx, trStatic(r.getOrElse { it.message ?: "Format failed" }), Toast.LENGTH_LONG).show()
                    refreshKey++
                }
            },
            onDismiss = { confirmFormat = null },
        )
    }
}

@Composable
private fun StorageCard(title: String, total: Double, free: Double, stateText: String = "", onFormat: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(14.dp)).padding(18.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tr(title), color = KText, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Text(tr(if (total > 0) "%.1f GB left".format(free) else "—"), color = KText, fontSize = 14.sp)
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
            Text(tr(if (total > 0) "Used %.1f GB / %.1f GB".format((total - free).coerceAtLeast(0.0), total) + if (stateText.isNotEmpty()) " · $stateText" else ""
                else if (stateText.isNotEmpty()) stateText else "Storage info unavailable"),
                color = KDim, fontSize = 12.sp, modifier = Modifier.weight(1f),
            )
            Text(tr("Format"), color = KRed, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable { onFormat() }.padding(horizontal = 6.dp, vertical = 4.dp))
        }
    }
}

@Composable
fun DeviceInfoScreen(onBack: () -> Unit, onOpenFirmware: () -> Unit = {}) {
    val st by CameraSdk.state.collectAsState()
    var mac by remember { mutableStateOf("") }
    LaunchedEffect(st.connected) {
        if (st.connected) mac = DeviceTools.fetchWifi()?.mac ?: ""
    }
    PageShell("Device information", onBack) {
        KKeyValueRow("Device Serial Number:", st.serialNumber.ifEmpty { "—" })
        KKeyValueRow("Activation date:", st.activated)
        KKeyValueRow("Device name", st.model.ifEmpty { "—" })
        KKeyValueRow("Firmware", st.firmware.ifEmpty { "—" })
        KKeyValueRow("Wi-Fi MAC", mac.ifEmpty { "—" })
        KKeyValueRow("Battery", if (st.connected) "${st.battery}%" else "—")
        Spacer(Modifier.height(18.dp))
        KButton("Firmware Upgrade", Modifier.fillMaxWidth()) { onOpenFirmware() }
    }
}

@Composable
fun CaptureSettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by CameraSdk.state.collectAsState()
    val settings by SettingsPrefs.state.collectAsState()
    var camGrid by remember { mutableStateOf(false) }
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
        KToggleRow("Camera assistive grid", "Grid overlay on the camera body screen", camGrid, ) { on ->
            camGrid = on
            scope.launch { DeviceTools.setAssistiveGrid(on) }
        }

        KSectionTitle("Feature Settings")
        KToggleRow("GPS", "Embed phone GPS into recordings and enable stats", settings.gpsEnabled) { on ->
            SettingsPrefs.update { it.copy(gpsEnabled = on) }
            GpsTracker.setGpsEnabled(ctx, on)
        }
    }
}
