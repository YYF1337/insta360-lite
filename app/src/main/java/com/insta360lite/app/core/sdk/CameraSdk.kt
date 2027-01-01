package com.insta360lite.app.core.sdk

import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import com.arashivision.inskmp.insble.data.BleDeviceCore
import com.arashivision.sdk.camera.InstaCameraSDK
import com.arashivision.sdk.camera.api.CameraDevice
import com.arashivision.sdk.camera.api.param.listener.DisconnectListener
import com.arashivision.sdk.camera.core.callback.BleScanCallback
import com.arashivision.sdk.camera.core.model.CameraType
import com.arashivision.sdk.camera.core.model.ConnectType
import com.arashivision.sdk.camera.core.model.option.BatteryData
import com.arashivision.sdk.camera.core.model.option.StorageData
import com.arashivision.sdk.camera.core.model.option.WiFiData
import com.arashivision.sdk.media.InstaMediaSDK
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

data class DeviceStatus(
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val scanning: Boolean = false,
    val devices: List<String> = emptyList(),
    val model: String = "",
    val shortName: String = "",
    val cameraType: CameraType = CameraType.UNKNOWN,
    val serialNumber: String = "",
    val activated: String = "—",
    val firmware: String = "",
    val battery: Int = 0,
    val charging: Boolean = false,
    val storageFreeGb: Double = 0.0,
    val storageTotalGb: Double = 0.0,
    val message: String = "",
    val wifiSsid: String = "",
    val wifiPwd: String = "",
    val wifiChannel: Int = 0,
    /** Empty when fine; otherwise "bt", "wifi", or "both" indicating which radios are switched off. */
    val radioIssue: String = "",
)

/**
 * Wrapper over official Insta360 SDK:
 *  - BLE scan -> BLE connect -> fetch camera Wi-Fi credentials -> join hotspot via WifiNetworkSpecifier
 *  - bind process to that network -> release BLE -> open Wi-Fi control channel (ConnectType.WIFI)
 */
object CameraSdk {
    private var inited = false
    private var appCtx: Application? = null
    private val _state = MutableStateFlow(DeviceStatus())
    val state: StateFlow<DeviceStatus> = _state.asStateFlow()
    private var device: CameraDevice? = null
    private var scanDevice: CameraDevice? = null
    private val foundBle = mutableListOf<BleDeviceCore>()
    private var systemWifiCallback: ConnectivityManager.NetworkCallback? = null
    private var currentNetwork: Network? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var disconnectListener: DisconnectListener? = null
    private val connectedHooks = mutableListOf<() -> Unit>()

    fun init(app: Application) {
        if (inited) return
        appCtx = app
        InstaCameraSDK.init(app) {
            cacheDir = app.externalCacheDir?.absolutePath
        }
        InstaMediaSDK.init(app)
        com.insta360lite.app.core.media.AppHolderCtx.init(app)
        com.insta360lite.app.core.data.SettingsPrefs.init(app)
        com.insta360lite.app.core.location.GpsTracker.init(app)
        com.insta360lite.app.core.media.MediaLibrary.init(app)
        inited = true
    }

    fun addConnectedHook(hook: () -> Unit) {
        connectedHooks.add(hook)
    }

    private fun onConnectedEstablished(cam: CameraDevice) {
        device = cam
        registerSystemCallbacks(cam)
        CameraSessionService.start(appCtx ?: return)
        refresh()
        connectedHooks.forEach { runCatching { it() } }
    }

    private fun registerSystemCallbacks(cam: CameraDevice) {
        disconnectListener?.let { runCatching { device?.unregisterDisconnectListener(it) } }
        val dl = object : DisconnectListener {
            override fun onDisconnect(throwable: Throwable?) {
                android.util.Log.w("Insta360LiteSdk", "camera disconnected: ${throwable?.message}")
                scope.launch { handleLostConnection() }
            }
        }
        disconnectListener = dl
        runCatching { cam.registerDisconnectListener(dl) }
    }

    private suspend fun handleLostConnection() {
        PreviewController.stop()
        val old = device
        device = null
        runCatching { old?.release() }
        val ctx = appCtx
        if (ctx != null) {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            runCatching { cm.bindProcessToNetwork(null) }
            CameraSessionService.stop(ctx)
        }
        _state.value = DeviceStatus(message = "Camera disconnected")
    }

    fun disconnect() {
        scope.launch { handleLostConnection() }
    }

    private fun wlan0NetworkHandle(ctx: Context): Long {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.allNetworks.firstOrNull { n ->
                val caps = cm.getNetworkCapabilities(n) ?: return@firstOrNull false
                if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return@firstOrNull false
                val lp: LinkProperties = cm.getLinkProperties(n) ?: return@firstOrNull false
                lp.interfaceName == "wlan0"
            }?.networkHandle ?: -1L
        } catch (t: Throwable) {
            -1L
        }
    }

    /** True when phone Wi-Fi is currently associated with an Insta360 camera AP (e.g. "X5 77YJ8M.OSC"). */
    fun onCameraHotspot(ctx: Context): Boolean {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.allNetworks.any { n ->
                val caps = cm.getNetworkCapabilities(n) ?: return@any false
                if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return@any false
                val lp = cm.getLinkProperties(n)
                if (lp?.interfaceName != null && lp.interfaceName != "wlan0") return@any false
                val ssid = ((caps.transportInfo as? WifiInfo)?.ssid ?: "").trim('"').trim()
                isCameraSsid(ssid)
            }
        } catch (t: Throwable) {
            false
        }
    }

    private fun isCameraSsid(ssid: String): Boolean {
        if (ssid.isEmpty() || ssid == "<unknown ssid>") return false
        val up = ssid.uppercase()
        val nonCam = listOf("INSTA360 FLOW", "FLOW ", "LUNA", "INSTA360 MIC", "MIC ", "TRC", "RX", "INSTA360 LINK")
        if (nonCam.any { up.startsWith(it) }) return false
        if (up.endsWith(".OSC") || up.endsWith(".ONE")) return true
        val prefixes = listOf("INSTA360 X", "INSTA360 ONE", "INSTA360 GO", "INSTA360 ACE", "X3 ", "X4 ", "X5 ", "X6 ", "ONE ", "GO ", "GO2", "GO3", "ACE", "SPHERE")
        return prefixes.any { up.startsWith(it) }
    }

    private fun isBluetoothEnabled(ctx: Context): Boolean {
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return true
        val adapter = bm.adapter ?: return true
        return runCatching { adapter.isEnabled }.getOrDefault(true)
    }

    private fun isWifiEnabled(ctx: Context): Boolean {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return true
        return runCatching { wm.isWifiEnabled }.getOrDefault(true)
    }

    private fun radioIssueMessage(issue: String): String = when (issue) {
        "bt" -> "Bluetooth is off. Turn on Bluetooth to find and connect to the camera."
        "wifi" -> "Wi-Fi is off. Turn on Wi-Fi to connect to the camera hotspot."
        "both" -> "Wi-Fi and Bluetooth are off. Turn both on to connect to the camera."
        else -> ""
    }

    /** Returns non-empty issue key when required radios are off and blocks the connect/scan action. */
    private fun checkRadios(ctx: Context, needBt: Boolean, needWifi: Boolean): String {
        val btOff = needBt && !isBluetoothEnabled(ctx)
        val wifiOff = needWifi && !isWifiEnabled(ctx)
        val issue = when {
            btOff && wifiOff -> "both"
            btOff -> "bt"
            wifiOff -> "wifi"
            else -> ""
        }
        if (issue.isNotEmpty()) {
            _state.value = _state.value.copy(
                connecting = false,
                scanning = false,
                radioIssue = issue,
                message = radioIssueMessage(issue),
            )
        }
        return issue
    }

    /** Re-check after returning from system settings; clears the prompt once the missing radios are on. */
    fun recheckRadioIssue(ctx: Context) {
        val issue = _state.value.radioIssue
        if (issue.isEmpty()) return
        val btOk = if (issue == "bt" || issue == "both") isBluetoothEnabled(ctx) else true
        val wifiOk = if (issue == "wifi" || issue == "both") isWifiEnabled(ctx) else true
        if (btOk && wifiOk) {
            _state.value = _state.value.copy(radioIssue = "", message = "")
        }
    }

    fun clearRadioIssue() {
        if (_state.value.radioIssue.isNotEmpty()) {
            _state.value = _state.value.copy(radioIssue = "")
        }
    }

    /** Connect when the phone is already joined to the camera hotspot. */
    fun connectWifi(ctx: Context) {
        val cur = _state.value
        if (cur.connecting || cur.connected) return
        if (checkRadios(ctx, needBt = false, needWifi = true).isNotEmpty()) return
        _state.value = cur.copy(connecting = true, radioIssue = "", message = "Connecting via Wi-Fi…")
        val handle = wlan0NetworkHandle(ctx)
        if (handle == -1L) {
            _state.value = _state.value.copy(connecting = false, message = "Not on camera Wi-Fi; use Find device to scan")
            return
        }
        val cam = CameraDevice.get(ConnectType.WIFI)
        scope.launch {
            cam.connect(handle).onSuccess {
                onConnectedEstablished(cam)
            }.onFailure { e ->
                _state.value = _state.value.copy(connecting = false, message = e.message ?: "Connect failed")
            }
        }
    }

    /** BLE scan for nearby cameras. */
    fun startScan(ctx: Context) {
        if (_state.value.scanning) return
        if (checkRadios(ctx, needBt = true, needWifi = true).isNotEmpty()) return
        foundBle.clear()
        _state.value = _state.value.copy(scanning = true, radioIssue = "", devices = emptyList(), message = "Scanning…")
        scope.launch {
            val cam = CameraDevice.get(ConnectType.BLE)
            scanDevice = cam
            cam.scan(
                10_000L,
                object : BleScanCallback {
                    override fun onStarted() {
                        _state.value = _state.value.copy(scanning = true)
                    }

                    override fun onScanning(bleDevice: BleDeviceCore) {
                        if (foundBle.none { it.address == bleDevice.address }) {
                            foundBle.add(bleDevice)
                            _state.value = _state.value.copy(
                                devices = foundBle.map { "${it.name} (${it.address.takeLast(5)})" },
                            )
                        }
                    }

                    override fun onFinished(bleDeviceList: List<BleDeviceCore>) {
                        _state.value = _state.value.copy(
                            scanning = false,
                            message = if (foundBle.isEmpty()) "No devices found" else "${foundBle.size} device(s) found, tap to connect",
                        )
                    }

                    override fun onError(throwable: Throwable) {
                        _state.value = _state.value.copy(
                            scanning = false,
                            message = "Scan failed: ${throwable.message}",
                        )
                    }
                },
            )
        }
    }

    /** BLE connect -> ensure AP -> fetch Wi-Fi credentials -> system Wi-Fi join -> Wi-Fi control channel. */
    fun connectScanned(index: Int) {
        val bleDevice = foundBle.getOrNull(index) ?: return
        if (_state.value.connecting) return
        val app = appCtx ?: return
        if (checkRadios(app, needBt = true, needWifi = true).isNotEmpty()) return
        val bleLabel = bleDevice.name.orEmpty()
        val bleHint = com.insta360lite.app.ui.components.CameraImages.modelHintFromRaw(bleLabel)
        scope.launch {
            _state.value = _state.value.copy(
                connecting = true,
                radioIssue = "",
                model = if (bleHint.isNotEmpty()) "Insta360 $bleHint" else _state.value.model,
                shortName = bleHint.ifEmpty { _state.value.shortName },
                message = "Connecting Bluetooth…",
            )
            try { scanDevice?.stopScan() } catch (_: Throwable) {}
            val bleCam = CameraDevice.get(ConnectType.BLE)
            val bleRes = bleCam.connect(bleDevice, false)
            if (bleRes.isFailure) {
                _state.value = _state.value.copy(connecting = false, message = "BLE connect failed: ${bleRes.exceptionOrNull()?.message}")
                return@launch
            }
            _state.value = _state.value.copy(message = "Checking camera Wi-Fi mode…")
            var wifiData: WiFiData? = bleCam.system.fetchWifiData().getOrNull()
            if (wifiData?.mode != WiFiData.Mode.AP) {
                runCatching { bleCam.system.setWifiMode(WiFiData.Mode.AP, "") }
                repeat(10) {
                    delay(500L)
                    wifiData = bleCam.system.fetchWifiData().getOrNull()
                    if (wifiData?.mode == WiFiData.Mode.AP) return@repeat
                }
            }
            val data = bleCam.system.fetchWifiData().getOrNull()
            if (data == null || data.ssid.isEmpty()) {
                runCatching { bleCam.release() }
                _state.value = _state.value.copy(connecting = false, message = "Failed to get camera Wi-Fi info")
                return@launch
            }
            _state.value = _state.value.copy(message = "Joining camera hotspot…")
            val network = joinHotspot(app, data.ssid, data.pwd)
            if (network == null) {
                runCatching { bleCam.release() }
                _state.value = _state.value.copy(connecting = false, message = "System Wi-Fi join failed")
                return@launch
            }
            currentNetwork = network
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            runCatching { cm.bindProcessToNetwork(network) }
            runCatching { bleCam.release() }
            _state.value = _state.value.copy(message = "Connecting Wi-Fi channel…")
            val wifiCam = CameraDevice.get(ConnectType.WIFI)
            wifiCam.connect(network.networkHandle).onSuccess {
                onConnectedEstablished(wifiCam)
            }.onFailure { e ->
                _state.value = _state.value.copy(connecting = false, message = "Wi-Fi connect failed: ${e.message}")
            }
        }
    }

    /** Re-connect Wi-Fi control channel after camera Wi-Fi channel/password change. */
    fun reconnectWifiHotspot() {
        val app = appCtx ?: return
        if (_state.value.connecting) return
        scope.launch {
            PreviewController.stop()
            device?.let { runCatching { it.release() } }
            device = null
            _state.value = _state.value.copy(connected = false, connecting = true, message = "Reconnecting camera Wi-Fi…")
            val cam = CameraDevice.get(ConnectType.WIFI)
            // Give camera hotspot a moment to restart its SSID after channel switch
            delay(4000L)
            val handle = wlan0NetworkHandle(app)
            if (handle != -1L) {
                val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.allNetworks.firstOrNull { n -> n.networkHandle == handle }?.let { cm.bindProcessToNetwork(it) }
                cam.connect(handle).onSuccess {
                    onConnectedEstablished(cam)
                    return@launch
                }
            }
            _state.value = _state.value.copy(connecting = false, message = "Wi-Fi reconnected automatically or tap Find device")
        }
    }

    private suspend fun joinHotspot(app: Application, ssid: String, password: String): Network? =
        withTimeoutOrNull(45_000L) {
            suspendCancellableCoroutine { cont ->
                val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                systemWifiCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
                val specifier = WifiNetworkSpecifier.Builder()
                    .setSsid(ssid)
                    .setWpa2Passphrase(password)
                    .build()
                val request = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .setNetworkSpecifier(specifier)
                    .build()
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        if (cont.isActive) cont.resume(network)
                    }

                    override fun onUnavailable() {
                        if (cont.isActive) cont.resume(null)
                    }
                }
                systemWifiCallback = cb
                cont.invokeOnCancellation { runCatching { cm.unregisterNetworkCallback(cb) } }
                cm.requestNetwork(request, cb)
            }
        }

    fun currentDevice(): CameraDevice? = device

    fun appContext(): Application? = appCtx

    fun refresh() {
        val cam = device ?: return
        // Run blocking network queries off the main thread so UI/shutter taps never freeze.
        scope.launch(Dispatchers.IO) {
            try {
                val type = cam.system.getCameraType().getOrDefault(CameraType.UNKNOWN)
                val wifiPre = runCatching { cam.system.fetchWifiData().getOrNull() }.getOrNull()
                val rawHint = wifiPre?.ssid?.takeIf { it.isNotBlank() } ?: _state.value.shortName
                val hintName = com.insta360lite.app.ui.components.CameraImages.modelHintFromRaw(rawHint)
                val modelName = type.displayName.takeIf { it.isNotBlank() }
                    ?: (if (type != CameraType.UNKNOWN && type.type.isNotBlank() && !type.type.equals("Unknown", true)) "Insta360 ${type.type}" else null)
                    ?: (if (hintName.isNotEmpty()) "Insta360 $hintName" else "Insta360 Camera")
                val sn = cam.system.getSerialNumber().getOrDefault("")
                val actMs = cam.system.getActivateTime().getOrDefault(0L)
                val fw = cam.system.getFirmwareRevision().getOrDefault("-")
                val bat = cam.system.getBatteryData().getOrDefault(
                    BatteryData(false, 0, 0, BatteryData.Type.NONE, 0),
                )
                val storages = cam.system.getStorageDataList().getOrDefault(emptyList())
                val mainLoc = runCatching { cam.system.getMainStorage().getOrNull() }.getOrNull()
                val sd = storages.firstOrNull { it.fileLocation == mainLoc } ?: storages.firstOrNull {
                    it.fileLocation == StorageData.FileLocation.SD || it.fileLocation == StorageData.FileLocation.CAMERA
                }
                val short = modelName.removePrefix("Insta360 ").ifEmpty { modelName }
                _state.value = _state.value.copy(
                    connected = true,
                    connecting = false,
                    model = modelName,
                    shortName = short,
                    cameraType = type,
                    serialNumber = sn,
                    activated = if (actMs > 0L) java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date(actMs)) else "—",
                    firmware = fw,
                    battery = bat.level,
                    charging = bat.isCharging,
                    storageFreeGb = (sd?.free ?: 0L) / (1024.0 * 1024.0 * 1024.0),
                    storageTotalGb = (sd?.total ?: 0L) / (1024.0 * 1024.0 * 1024.0),
                    message = "Connected: $modelName",
                )
                runCatching { cam.system.fetchWifiData().getOrNull()?.let { wd ->
                    _state.value = _state.value.copy(wifiSsid = wd.ssid, wifiPwd = wd.pwd, wifiChannel = wd.channel)
                } }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(message = "Status query failed: ${t.message}")
            }
        }
    }
}
