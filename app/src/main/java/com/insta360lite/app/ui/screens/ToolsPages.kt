package com.insta360lite.app.ui.screens

import androidx.core.net.toUri
import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import com.insta360lite.app.core.sdk.enoughPowerForUpgrade
import com.insta360lite.app.ui.components.KAction
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.insta360lite.app.R
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.edit.VideoEditEngine
import com.insta360lite.app.core.location.GpsTracker
import com.insta360lite.app.core.media.MediaLibrary
import com.insta360lite.app.core.media.MediaStoreUtils
import com.insta360lite.app.core.sdk.CameraSdk
import com.insta360lite.app.core.sdk.DeviceTools
import com.insta360lite.app.ui.components.KAccent
import com.insta360lite.app.ui.components.KButton
import com.insta360lite.app.ui.components.KConfirmDialog
import com.insta360lite.app.ui.components.KDim
import com.insta360lite.app.ui.components.KKeyValueRow
import com.insta360lite.app.ui.components.KNavRow
import com.insta360lite.app.ui.components.KPanel
import com.insta360lite.app.ui.components.KPanelHigh
import com.insta360lite.app.ui.components.KRed
import com.insta360lite.app.ui.components.KSectionTitle
import com.insta360lite.app.ui.components.KText
import com.insta360lite.app.ui.components.KToggleRow
import com.insta360lite.app.ui.components.PageShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.insta360lite.app.core.i18n.tr
import com.insta360lite.app.core.i18n.trStatic

@Composable
fun WatermarkSettingsScreen(onBack: () -> Unit) {
    val settings by SettingsPrefs.state.collectAsState()
    val corners = listOf("TopLeft" to "Top Left", "TopRight" to "Top Right", "BottomLeft" to "Bottom Left", "BottomRight" to "Bottom Right")

    PageShell("Watermark Settings", onBack) {
        KToggleRow("Enable text watermark", "Applied to local video edit exports", settings.watermarkEnabled) { on ->
            SettingsPrefs.update { it.copy(watermarkEnabled = on) }
            VideoEditEngine.updateProject { it.copy(watermarkEnabled = on) }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = settings.watermarkText,
            onValueChange = { t ->
                SettingsPrefs.update { it.copy(watermarkText = t.take(40)) }
                VideoEditEngine.updateProject { it.copy(watermarkText = t.take(40)) }
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(tr("Watermark text"), color = KDim) },
            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = KText, unfocusedTextColor = KText),
        )
        KToggleRow("Show date/time with watermark", "Appended below custom text", settings.watermarkShowTime) { on ->
            SettingsPrefs.update { it.copy(watermarkShowTime = on) }
        }
        KSectionTitle("Position")
        corners.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (key, label) ->
                    val sel = settings.watermarkCorner == key
                    Text(tr(label), color = if (sel) Color.Black else KText, fontSize = 13.sp,
                        modifier = Modifier.weight(1f).background(if (sel) KAccent else KPanel, RoundedCornerShape(10.dp))
                            .clickable { SettingsPrefs.update { it.copy(watermarkCorner = key) } }
                            .padding(vertical = 10.dp), textAlign = TextAlign.Center,
                    )
                }
            }
        }
        KSectionTitle("Preview")
        Box(
            Modifier.fillMaxWidth().height(200.dp).background(Color(0xFF223344), RoundedCornerShape(12.dp)).border(1.dp, KPanelHigh, RoundedCornerShape(12.dp)),
        ) {
            if (settings.watermarkEnabled) {
                val align = when (settings.watermarkCorner) {
                    "TopLeft" -> Alignment.TopStart
                    "TopRight" -> Alignment.TopEnd
                    "BottomLeft" -> Alignment.BottomStart
                    else -> Alignment.BottomEnd
                }
                Column(Modifier.align(align).padding(14.dp), horizontalAlignment = if (settings.watermarkCorner.endsWith("Left")) Alignment.Start else Alignment.End) {
                    Text(settings.watermarkText.ifBlank { "Insta360 Lite" }, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    if (settings.watermarkShowTime) {
                        Text(tr(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())), color = Color(0xDDFFFFFF), fontSize = 11.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(tr("Watermarks are rendered locally into MP4 exports. The custom text and toggle also sync to the Edit page project."), color = KDim, fontSize = 12.sp)
    }
}

@Composable
internal fun gpsControls(forStats: Boolean = false): Boolean {
    val ctx = LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val settings by SettingsPrefs.state.collectAsState()
    var allowed by remember { mutableStateOf(GpsTracker.hasPermission(ctx)) }
    var locationOn by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = GpsTracker.hasPermission(ctx)
        denied = !allowed
        if (allowed && forStats) GpsTracker.startUpdates(ctx)
    }
    fun request() = permissions.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
    DisposableEffect(lifecycle, settings.gpsEnabled, forStats) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                allowed = GpsTracker.hasPermission(ctx)
                locationOn = ctx.getSystemService(android.location.LocationManager::class.java)?.isLocationEnabled == true
                if (forStats && allowed && settings.gpsEnabled) GpsTracker.startUpdates(ctx)
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (forStats && !GpsTracker.state.value.tracking) GpsTracker.stopUpdates()
        }
    }
    KToggleRow("Enable GPS data", "Embed phone GPS into recordings and enable stats", settings.gpsEnabled) { on ->
        GpsTracker.setGpsEnabled(ctx, on)
        if (on && !allowed) request()
    }
    if (settings.gpsEnabled && !allowed) {
        KButton("Grant location access", Modifier.fillMaxWidth(), primary = true) { request() }
        if (denied) KButton("Open app settings", Modifier.fillMaxWidth()) {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${ctx.packageName}".toUri())) }
        }
    } else if (settings.gpsEnabled && !locationOn) {
        KButton("Turn on phone location", Modifier.fillMaxWidth()) {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
        }
    }
    return settings.gpsEnabled && allowed && locationOn
}

@Composable
fun GpsActivityStatsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val gps by GpsTracker.state.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(GpsTracker.historySnapshot()) }

    LaunchedEffect(Unit) {
        GpsTracker.init(ctx)
        while (true) {
            GpsTracker.tickDuration()
            delay(1000)
        }
    }
    LaunchedEffect(gps.tracking) {
        history = GpsTracker.historySnapshot()
    }

    PageShell("GPS Activity Stats", onBack) {
        val enabled = gpsControls(forStats = true)
        Text(tr("Recording time and location updates pause while the app is in the background."),
            color = KDim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
        KSectionTitle("Current Motion")
        Box(Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(14.dp)).padding(20.dp)) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (gps.hasFix) "%.1f".format(gps.speedKmh) else "—", color = KText, fontSize = 42.sp, fontWeight = FontWeight.Bold)
                Text(tr("km/h · Max %.1f km/h".format(gps.maxSpeedKmh)), color = KDim, fontSize = 12.sp)
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(tr("%.2f km".format(gps.distanceKm)), color = KAction, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Text(tr("Distance"), color = KDim, fontSize = 11.sp)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(tr("%02d:%02d:%02d".format(gps.durationSec / 3600, gps.durationSec % 3600 / 60, gps.durationSec % 60)), color = KText, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Text(tr("Duration"), color = KDim, fontSize = 11.sp)
                    }
                }
            }
        }
        KKeyValueRow("Coordinates", if (gps.hasFix) "%.5f, %.5f".format(gps.latitude, gps.longitude) else if (enabled) "Waiting for GPS fix…" else "—")
        KKeyValueRow("Altitude", if (gps.hasFix && gps.hasAltitude) "%.1f m".format(gps.altitude) else "—")
        KKeyValueRow("Accuracy", if (gps.accuracyM > 0) "±%.0f m".format(gps.accuracyM) else "—")

        if (gps.hasFix && gps.accuracyM > 50f) Text(tr("Waiting for accuracy within 50 m. Enable precise location for better results."),
            color = KDim, fontSize = 12.sp)
        Spacer(Modifier.height(14.dp))
        KButton(
            label = if (gps.tracking) "Stop & Save Session" else "Start Track Recording",
            modifier = Modifier.fillMaxWidth(),
            primary = !gps.tracking,
            enabled = gps.tracking || (enabled && gps.hasFix && gps.accuracyM <= 50f),
        ) {
            if (gps.tracking) {
                GpsTracker.stopSession()
                history = GpsTracker.historySnapshot()
            } else {
                GpsTracker.startSession()
            }
        }

        KSectionTitle("History (${history.size})")
        if (history.isEmpty()) Text(tr("No recorded GPS sessions yet. Start track recording during an activity."), color = KDim, fontSize = 12.sp)
        history.forEach { s ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).background(KPanel, RoundedCornerShape(10.dp)).padding(14.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(tr(s.dateText), color = KText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(tr("%.2f km · %d min · avg %.1f km/h · max %.1f km/h".format(s.distanceKm, s.durationSec / 60, s.avgSpeedKmh, s.maxSpeedKmh)), color = KDim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
        if (history.isNotEmpty()) KButton("Clear history", Modifier.fillMaxWidth(), danger = true) { confirmClear = true }
    }
    if (confirmClear) KConfirmDialog("Clear history?", "All saved activity summaries will be deleted.", "Delete",
        danger = true, onConfirm = { GpsTracker.clearHistory(); history = emptyList() }, onDismiss = { confirmClear = false })
}

private data class BlePeer(val address: String, val name: String, val rssi: Int, val device: BluetoothDevice)

@SuppressLint("MissingPermission")
@Composable
fun AccessoriesScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var scanning by remember { mutableStateOf(false) }
    var peers by remember { mutableStateOf<Map<String, BlePeer>>(emptyMap()) }
    var bondTick by remember { mutableIntStateOf(0) }
    var statusMsg by remember { mutableStateOf("Scan for nearby Bluetooth accessories (printers, remote mics, Snap/Toast devices).") }

    fun hasBlePerms(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    val btManager = remember { ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager }
    val callback = remember {
        object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                runCatching {
                    if (!scanning) return
                    val addr = result.device.address ?: return
                    val name = result.device.name ?: result.scanRecord?.deviceName ?: "Unknown BLE"
                    peers = peers + (addr to BlePeer(addr, name, result.rssi, result.device))
                }
            }
            override fun onScanFailed(errorCode: Int) {
                scanning = false
                statusMsg = "BLE scan failed (code $errorCode). Check that Bluetooth is turned on."
            }
        }
    }

    fun startScanSafe() {
        if (!hasBlePerms()) {
            statusMsg = "Bluetooth permissions not granted. Tap Grant Permissions below."
            return
        }
        val activeScanner = runCatching { btManager?.adapter?.bluetoothLeScanner }.getOrNull()
        if (activeScanner == null) {
            statusMsg = "Bluetooth Low Energy scanner unavailable (check Bluetooth is ON)."
            return
        }
        runCatching {
            peers = emptyMap()
            val settings = android.bluetooth.le.ScanSettings.Builder()
                .setScanMode(android.bluetooth.le.ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            activeScanner.startScan(emptyList(), settings, callback)
            scanning = true
            statusMsg = "Scanning… tap Pair on an accessory to open system pairing."
        }.onFailure {
            statusMsg = "Cannot start scan: ${it.message}"
        }
    }

    fun stopScanSafe() {
        runCatching { btManager?.adapter?.bluetoothLeScanner?.stopScan(callback) }
        scanning = false
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { map ->
        if (map.isNotEmpty() && hasBlePerms()) startScanSafe() else statusMsg = "Bluetooth permission denied."
    }

    LaunchedEffect(Unit) {
        if (hasBlePerms()) startScanSafe()
    }
    LaunchedEffect(scanning) {
        if (scanning) {
            delay(20_000L)
            if (scanning) {
                stopScanSafe()
                statusMsg = "Scan finished (${peers.size} nearby BLE devices found)."
            }
        }
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) stopScanSafe()
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) bondTick++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); stopScanSafe() }
    }

    PageShell("Smart Accessories", onBack, right = {
        Text(tr(if (scanning) "Stop" else "Scan"), color = KAction, fontSize = 14.sp, modifier = Modifier.clickable {
            if (scanning) stopScanSafe() else startScanSafe()
        })
    }) {
        Text(tr(statusMsg), color = KDim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
        KNavRow("System Bluetooth settings", "Camera connects via Find device in Capture; accessories pair in system Bluetooth") {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        }
        if (!hasBlePerms()) {
            Spacer(Modifier.height(8.dp))
            KButton("Grant Bluetooth Permissions", Modifier.fillMaxWidth()) {
                val req = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
                } else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                permLauncher.launch(req)
            }
        }
        KSectionTitle("Nearby BLE Devices (${peers.size})")
        peers.values.sortedByDescending { it.rssi }.forEach { p ->
            val bonded = runCatching {
                @Suppress("UNUSED_VARIABLE") val t = bondTick
                if (hasBlePerms()) p.device.bondState == BluetoothDevice.BOND_BONDED else false
            }.getOrDefault(false)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp).background(KPanel, RoundedCornerShape(12.dp)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, color = KText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(tr("${p.address} · ${p.rssi} dBm · ${if (bonded) "Paired" else "Not paired"}"), color = KDim, fontSize = 11.sp)
                }
                if (!bonded) {
                    Text(tr("Pair"), color = KAction, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable {
                            runCatching {
                                val ok = p.device.createBond()
                                Toast.makeText(ctx, trStatic(if (ok) "Pairing request sent for ${p.name}" else "Pairing request failed"), Toast.LENGTH_SHORT).show()
                            }
                        }.padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun AutoBackupScreen(onBack: () -> Unit) {
    val settings by SettingsPrefs.state.collectAsState()
    val lib by MediaLibrary.state.collectAsState()

    val camera by CameraSdk.state.collectAsState()
    val download = downloadAction(lib)
    var showQueue by remember { mutableStateOf(false) }
    LaunchedEffect(lib.pendingCount) { if (lib.pendingCount == 0) showQueue = false }
    if (showQueue && lib.pendingCount > 0) DownloadQueueSheet(lib, onDismiss = { showQueue = false })
    val pending = remember(lib.cameraItems, lib.downloaded, lib.deleting, lib.downloads.keys, lib.queued) {
        lib.cameraItems.filter { !lib.busy(it.key) && !lib.isDownloaded(it) }
    }
    PageShell("Auto Backup", onBack) {
        KToggleRow(
            "Auto download on connect",
            "Automatically download new media when you connect a camera",
            settings.autoDownloadOnConnect,
        ) { on -> SettingsPrefs.update { it.copy(autoDownloadOnConnect = on) } }
        KToggleRow(
            "Copy to phone gallery",
            "Save an extra copy of downloaded MP4 and JPEG files. Turn this off to save space.",
            settings.copyDownloadsToGallery,
        ) { on -> SettingsPrefs.update { it.copy(copyDownloadsToGallery = on) } }

        Spacer(Modifier.height(14.dp))
        KKeyValueRow("Camera files", "${lib.cameraItems.size}")
        KKeyValueRow("Local library items", "${lib.localItems.size}")
        KKeyValueRow("Active downloads", lib.downloads.size.toString())
        KKeyValueRow("Queued", lib.queued.size.toString())
        if (lib.unverified.isNotEmpty()) {
            KKeyValueRow("Unverified", lib.unverified.size.toString())
            Text(tr("Backup not verified. Check the local files before deleting originals."), color = KAction, fontSize = 13.sp)
        }
        if (lib.failed.isNotEmpty()) KButton("Retry", Modifier.fillMaxWidth()) { download(lib.failed) }
        if (lib.pendingCount > 0) KButton("View queue", Modifier.fillMaxWidth()) { showQueue = true }

        Spacer(Modifier.height(18.dp))
        if (camera.connected) {
            if (lib.cameraError || lib.localError) {
                Text(tr("Could not refresh media"), color = KRed, fontSize = 13.sp)
                KButton("Refresh", Modifier.fillMaxWidth(), enabled = !lib.loadingCamera && !lib.loadingLocal) {
                    MediaLibrary.reload()
                }
            } else if (!lib.loadingCamera && !lib.loadingLocal && pending.isEmpty() && lib.pendingCount == 0) {
                Text(tr("No new camera files to download"), color = KDim, fontSize = 13.sp)
            }
            KButton("Download (${pending.size})", Modifier.fillMaxWidth(), primary = true,
                enabled = pending.isNotEmpty() && !lib.loadingCamera && !lib.loadingLocal &&
                    !lib.cameraError && !lib.localError) { download(pending.map { it.key }) }
        } else {
            KButton("Connect Camera", Modifier.fillMaxWidth(), primary = true) {
                com.insta360lite.app.core.data.NavBus.deviceSheetRequests.intValue++
            }
        }

        if (lib.downloads.isNotEmpty()) {
            KSectionTitle("In progress")
            lib.downloads.entries.forEach { (k, p) ->
                val e = MediaLibrary.findEntry(k)
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).background(KPanel, RoundedCornerShape(10.dp)).padding(12.dp)) {
                    Text(e?.fileName.orEmpty(), color = KText, fontSize = 12.sp, maxLines = 1)
                    DownloadBar(p, KAction, KPanelHigh, Modifier.fillMaxWidth().padding(top = 6.dp))
                    Text(p.statusText(), color = KDim, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(tr(if (settings.copyDownloadsToGallery) "Downloads stay in the app. MP4 and JPEG copies are also saved to the phone gallery."
            else "Downloads stay in the app. Export to save a copy to the phone gallery."), color = KDim, fontSize = 12.sp)
    }
}

@Composable
fun FirmwareUpdateScreen(onBack: () -> Unit) {
    val st by CameraSdk.state.collectAsState()
    val act by DeviceTools.action.collectAsState()
    val media by MediaLibrary.state.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = CameraSdk.sessionId
    var fwFile by remember(session) { mutableStateOf<File?>(null) }
    var sourceName by remember(session) { mutableStateOf("") }
    var copying by remember { mutableStateOf(false) }
    var confirm by remember(session) { mutableStateOf(false) }
    var selectedSession by remember { mutableStateOf<Long?>(null) }
    val uploading = act.busy && act.progress != null
    val pending = media.pendingCount != 0 || media.deleting.isNotEmpty()
    val ready = !pending && !act.busy && st.connected && enoughPowerForUpgrade(st.battery) && !copying

    LaunchedEffect(Unit) { if (!act.busy) DeviceTools.clearResult() }
    val pickFw = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && selectedSession == session && st.connected) scope.launch {
            copying = true
            fwFile?.delete()
            fwFile = null
            try {
                val (label, file) = withContext(Dispatchers.IO) {
                    val label = MediaStoreUtils.displayName(ctx, uri).orEmpty()
                    label to MediaStoreUtils.copyUriToCache(ctx, uri, "fw_pkg_", ".bin")
                }
                if (session != CameraSdk.sessionId) file?.delete()
                else if (file != null) {
                    fwFile = file
                    sourceName = label
                } else Toast.makeText(ctx, trStatic("Could not read selected firmware file"), Toast.LENGTH_SHORT).show()
            } finally {
                copying = false
            }
        }
    }

    DisposableEffect(session) { onDispose { fwFile?.delete() } }
    BackHandler(enabled = uploading || copying) {}
    PageShell("Firmware Upgrade", { if (!uploading && !copying) onBack() }) {
        KKeyValueRow("Camera model", st.model.ifEmpty { "—" })
        KKeyValueRow("Current firmware", st.firmware.ifEmpty { "—" })
        KKeyValueRow("Battery", st.batteryText)
        Spacer(Modifier.height(14.dp))
        Text(tr("Choose an official .bin file for this exact model. The app cannot verify the package signature."),
            color = KDim, fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))
        if (!uploading) {
            val reason = when {
                !st.connected -> "Camera not connected"
                st.battery < 0 -> "Battery level unavailable"
                !enoughPowerForUpgrade(st.battery) -> "Charge the camera above 50% first."
                pending -> "Wait for file operations to finish."
                else -> null
            }
            if (reason != null) {
                Text(tr(reason), color = KRed, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
            }
            if (!st.connected) KButton("Connect Camera", Modifier.fillMaxWidth(), primary = true) {
                com.insta360lite.app.core.data.NavBus.deviceSheetRequests.intValue++
            } else KButton(if (copying) "Copying package…" else "Select Firmware Package (.bin)", Modifier.fillMaxWidth(), enabled = !act.busy && !copying) {
                selectedSession = session
                pickFw.launch("*/*")
            }
            fwFile?.let { file ->
                Spacer(Modifier.height(12.dp))
                KKeyValueRow("Selected file", sourceName)
                KKeyValueRow("Size", "%.1f MB".format(file.length() / 1048576.0))
                Spacer(Modifier.height(8.dp))
                KButton("Start Firmware Upgrade", Modifier.fillMaxWidth(), enabled = ready && file.isFile && file.length() > 0) {
                    confirm = true
                }
            }
        } else {
            Column(Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(12.dp)).padding(14.dp)) {
                Text(tr(act.label), color = KText, fontSize = 13.sp)
                LinearProgressIndicator(progress = { act.progress ?: 0f }, color = KAccent, trackColor = KPanelHigh,
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
                Text("${((act.progress ?: 0f) * 100).toInt()}%", color = KDim, fontSize = 12.sp)
            }
        }
        act.lastResult?.let { message ->
            Text(tr(message), color = if (act.failed) KRed else KAction, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
        }
    }
    if (confirm && ready) KConfirmDialog(
        title = "Upgrade camera firmware?",
        message = "Make sure the camera battery is above 50% and keep your phone close. Do not close the app or turn off the camera during the upgrade. File: $sourceName",
        confirmText = "Upgrade", danger = true,
        onConfirm = {
            fwFile?.let { file ->
                fwFile = null
                DeviceTools.upgradeFirmware(file, session)
            }
        },
        onDismiss = { confirm = false },
    )
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val pkgInfo = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
    }
    val versionName = pkgInfo?.versionName ?: "—"
    val versionCode = pkgInfo?.longVersionCode?.toString() ?: "—"
    val appLabel = remember {
        runCatching { ctx.packageManager.getApplicationLabel(ctx.applicationInfo).toString() }.getOrDefault("Insta360 Lite")
    }

    PageShell("About", onBack) {
        Column(
            Modifier.fillMaxWidth().padding(top = 4.dp).background(KPanel, RoundedCornerShape(16.dp)).padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_launcher),
                contentDescription = tr("App icon"),
                modifier = Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)),
                contentScale = ContentScale.Fit,
            )
            Spacer(Modifier.height(12.dp))
            Text(tr(appLabel), color = KText, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Text(tr("Version $versionName ($versionCode)"), color = KDim, fontSize = 13.sp, textAlign = TextAlign.Center)
        }

        KSectionTitle("APP")
        KKeyValueRow("Version:", "$versionName ($versionCode)")
        KKeyValueRow("Package:", ctx.packageName)
        KKeyValueRow("ABI:", Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a")
        KKeyValueRow("System:", "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        KKeyValueRow("License:", "MITNC-1.0")

        KSectionTitle("Author")
        Row(
            Modifier.fillMaxWidth().padding(vertical = 5.dp).background(KPanel, RoundedCornerShape(12.dp))
                .clickable { runCatching { uriHandler.openUri("https://github.com/YYF1337") } }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.avatar_author),
                contentDescription = "Author avatar",
                modifier = Modifier.size(44.dp).clip(CircleShape),
                contentScale = ContentScale.Crop,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(tr("L3YF (@YYF1337)"), color = KText, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(tr("Author · github.com/YYF1337"), color = KDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = KDim)
        }

        KSectionTitle("Project")
        KNavRow(label = "Project Repository", subtitle = "github.com/YYF1337/insta360-lite") {
            runCatching { uriHandler.openUri("https://github.com/YYF1337/insta360-lite") }
        }
        KNavRow(label = "License", subtitle = "MIT + NO CLAUDE License (MITNC-1.0)") {
            runCatching { uriHandler.openUri("https://github.com/YYF1337/insta360-lite/blob/main/LICENSE") }
        }
    }
}
