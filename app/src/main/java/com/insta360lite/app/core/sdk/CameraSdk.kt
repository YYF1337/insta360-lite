package com.insta360lite.app.core.sdk

import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.Context
import android.hardware.usb.UsbManager
import android.location.LocationManager
import android.os.Build
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import com.arashivision.inskmp.insble.data.BleDeviceCore
import com.arashivision.sdk.camera.InstaCameraSDK
import com.arashivision.sdk.camera.api.CameraDevice
import com.arashivision.sdk.camera.api.param.listener.BatteryListener
import com.arashivision.sdk.camera.api.param.listener.DisconnectListener
import com.arashivision.sdk.camera.api.param.listener.StorageStateListener
import com.arashivision.sdk.camera.core.callback.BleScanCallback
import com.arashivision.sdk.camera.core.model.CameraType
import com.arashivision.sdk.camera.core.model.ConnectType
import com.arashivision.sdk.camera.core.model.option.BatteryData
import com.arashivision.sdk.camera.core.model.option.StorageData
import com.arashivision.sdk.camera.core.model.option.WiFiData
import com.arashivision.sdk.media.InstaMediaSDK
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.edit.VideoEditEngine
import com.insta360lite.app.core.location.GpsTracker
import com.insta360lite.app.core.media.AppHolderCtx
import com.insta360lite.app.core.media.MediaLibrary
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class DeviceStatus(
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val scanning: Boolean = false,
    val devices: List<String> = emptyList(),
    val model: String = "",
    val shortName: String = "",
    val cameraType: CameraType = CameraType.UNKNOWN,
    val transport: ConnectType? = null,
    val serialNumber: String = "",
    val activated: String = "—",
    val firmware: String = "",
    val battery: Int = -1,
    val charging: Boolean = false,
    val lowBattery: Boolean = false,
    val storageFreeGb: Double = 0.0,
    val storageTotalGb: Double = 0.0,
    val message: String = "",
    val wifiSsid: String = "",
    val wifiPwd: String = "",
    val wifiChannel: Int = 0,
    val radioIssue: String = "",
) {
    val batteryText: String get() = when {
        !connected -> "—"
        charging && battery <= 0 -> "External power"
        battery < 0 -> "—"
        charging -> "$battery% ⚡"
        else -> "$battery%"
    }
}

private fun DeviceStatus.withBattery(data: BatteryData?): DeviceStatus {
    if (data == null) return this
    return copy(
        battery = data.level.takeIf { it in 0..100 && (it > 0 || data.type != BatteryData.Type.NONE) } ?: -1,
        charging = data.isCharging,
        lowBattery = data.level in 1..15 && !data.isCharging,
    )
}

private fun DeviceStatus.withStorage(storage: List<StorageData>, main: StorageData.FileLocation?): DeviceStatus {
    val target = storage.firstOrNull { it.fileLocation == main } ?: storage.firstOrNull {
        it.fileLocation == StorageData.FileLocation.SD || it.fileLocation == StorageData.FileLocation.CAMERA
    } ?: storage.firstOrNull()
    return copy(
        storageFreeGb = (target?.free ?: 0L).coerceAtLeast(0L) / 1073741824.0,
        storageTotalGb = (target?.total ?: 0L).coerceAtLeast(0L) / 1073741824.0,
    )
}

/** Keep status events that arrived while a relatively slow Wi-Fi query was outstanding. */
internal fun DeviceStatus.mergeRefresh(before: DeviceStatus, info: DeviceStatus): DeviceStatus {
    val batteryChanged = battery != before.battery || charging != before.charging || lowBattery != before.lowBattery
    val storageChanged = storageFreeGb != before.storageFreeGb || storageTotalGb != before.storageTotalGb
    return info.copy(
        battery = if (batteryChanged) battery else info.battery,
        charging = if (batteryChanged) charging else info.charging,
        lowBattery = if (batteryChanged) lowBattery else info.lowBattery,
        storageFreeGb = if (storageChanged) storageFreeGb else info.storageFreeGb,
        storageTotalGb = if (storageChanged) storageTotalGb else info.storageTotalGb,
    )
}

object CameraSdk {
    private var app: Application? = null
    private val _state = MutableStateFlow(DeviceStatus())
    val state: StateFlow<DeviceStatus> = _state.asStateFlow()
    private var device: CameraDevice? = null
    private var scanner: CameraDevice? = null
    private var scanFinished = CompletableDeferred(Unit)
    private var scanDeadline: Job? = null
    private var attempt: Job? = null
    private var refreshJob: Job? = null
    private val foundBle = mutableListOf<BleDeviceCore>()
    private var systemWifiCallback: ConnectivityManager.NetworkCallback? = null
    private val wifiRoute = CameraWifiRoute { cm.bindProcessToNetwork(it) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connectedHooks = mutableListOf<() -> Unit>()
    private var listeners: SessionListeners? = null
    internal var sessionId = 0L
        private set
    internal var connectedAtMs = 0L
        private set
    internal var connectedBleAddress: String? = null
        private set
    private val cm get() = checkNotNull(app).getSystemService(ConnectivityManager::class.java)

    fun init(application: Application) {
        if (app != null) return
        app = application
        SettingsPrefs.init(application)
        VideoEditEngine.init(application)
        GpsTracker.init(application)
        AppHolderCtx.init(application)
        InstaCameraSDK.init(application) { cacheDir = (application.externalCacheDir ?: application.cacheDir).absolutePath }
        InstaMediaSDK.init(application)
        MediaLibrary.init(application)
    }

    fun addConnectedHook(hook: () -> Unit) { connectedHooks.add(hook) }
    fun currentDevice(): CameraDevice? = device
    fun appContext(): Application? = app

    // A camera's local-only hotspot is not an Internet uplink. Keep control sockets on Wi-Fi
    // and pass the system default network (which may be a VPN) to the live SDK when available.
    internal fun liveNetworkHandle(): Long? = runCatching {
        val network = cm.activeNetwork ?: return@runCatching null
        val caps = cm.getNetworkCapabilities(network) ?: return@runCatching null
        network.networkHandle.takeIf {
            network != wifiRoute.network && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }.getOrNull()

    // SDK objects may be reused after reconnect. A listener belongs to exactly one session.
    private class SessionListeners(val camera: CameraDevice) : DisconnectListener, BatteryListener, StorageStateListener {
        fun register() {
            runCatching { camera.registerDisconnectListener(this) }
            runCatching { camera.system.registerBatteryListener(this) }
            runCatching { camera.system.registerStorageStatusListener(this) }
        }

        fun unregister() {
            runCatching { camera.unregisterDisconnectListener(this) }
            runCatching { camera.system.unregisterBatteryListener(this) }
            runCatching { camera.system.unregisterStorageStatusListener(this) }
        }

        override fun onDisconnect(throwable: Throwable?) {
            scope.launch { if (listeners === this@SessionListeners) disconnect() }
        }

        override fun onBatteryLevelChange(batteryData: BatteryData) {
            scope.launch { if (listeners === this@SessionListeners) _state.update { it.withBattery(batteryData) } }
        }

        override fun onLowBatteryWarning() {
            scope.launch { if (listeners === this@SessionListeners) _state.update { it.copy(lowBattery = true) } }
        }

        override fun onStorageStateListChanged(storageDataList: List<StorageData>) {
            scope.launch {
                if (listeners !== this@SessionListeners) return@launch
                val main = runCatching { camera.system.getMainStorage().getOrNull() }.getOrNull()
                if (listeners === this@SessionListeners) _state.update { it.withStorage(storageDataList, main) }
            }
        }
    }

    private fun connected(cam: CameraDevice, transport: ConnectType) {
        device = cam
        connectedAtMs = android.os.SystemClock.elapsedRealtime()
        val type = runCatching { cam.system.getCameraType().getOrNull() }.getOrNull() ?: CameraType.UNKNOWN
        val model = CameraIdentity.displayName(type, _state.value.shortName)
        _state.update { it.copy(
            connected = true, connecting = false, scanning = false, radioIssue = "", devices = emptyList(),
            transport = transport, cameraType = type, model = model, shortName = model.removePrefix("Insta360 "),
            message = "Connected: $model",
        ) }
        val session = SessionListeners(cam)
        listeners = session
        session.register()
        if (listeners !== session) return
        CameraSessionService.start(checkNotNull(app))
        refresh()
        connectedHooks.forEach { runCatching { it() } }
    }

    private fun unbind() {
        wifiRoute.release()
        systemWifiCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        systemWifiCallback = null
    }

    private fun releaseSession() {
        ++sessionId
        attempt?.cancel()
        attempt = null
        refreshJob?.cancel()
        stopScan()
        listeners?.let { listeners = null; it.unregister() }
        if (device != null) {
            CaptureController.detach()
            PreviewController.stop()
            val old = device
            device = null
            runCatching { old?.release() }
        }
        connectedBleAddress = null
        unbind()
        app?.let(CameraSessionService::stop)
    }

    fun disconnect() {
        releaseSession()
        foundBle.clear()
        _state.value = DeviceStatus(message = "Camera disconnected")
    }

    fun cancelConnection() {
        if (_state.value.connected) return
        stopScan()
        if (_state.value.connecting) releaseSession()
        foundBle.clear()
        _state.value = DeviceStatus()
    }

    @Suppress("DEPRECATION") // A camera access point is often a non-default, local-only network.
    private fun wifiNetwork(ctx: Context, allowManual: Boolean, expected: String? = null): Network? = runCatching {
        val manager = ctx.getSystemService(ConnectivityManager::class.java)
        val networks = manager.allNetworks.mapNotNull { network ->
            val caps = manager.getNetworkCapabilities(network) ?: return@mapNotNull null
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                return@mapNotNull null
            }
            val ssid = (caps.transportInfo as? WifiInfo)?.ssid.orEmpty().trim('"')
            val cameraAddress = manager.getLinkProperties(network)?.routes?.any { it.gateway?.hostAddress == "192.168.42.1" } == true
            Triple(network, ssid, cameraAddress)
        }
        if (!expected.isNullOrBlank()) return@runCatching networks.firstOrNull { it.second == expected }?.first
        val matches = networks.filter { it.third || CameraIdentity.isCameraHotspot(it.second) }
        matches.singleOrNull()?.first ?: networks.singleOrNull()?.first?.takeIf { allowManual }
    }.getOrNull()

    fun onCameraHotspot(ctx: Context) = wifiNetwork(ctx, false) != null

    fun hasUsbCamera(ctx: Context): Boolean = runCatching {
        ctx.getSystemService(UsbManager::class.java)?.deviceList?.values.orEmpty()
            .any { it.vendorId == 0x4255 || it.vendorId == 0x2e1a }
    }.getOrDefault(false)

    private fun isBluetoothEnabled(ctx: Context) = runCatching {
        ctx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
    }.getOrDefault(false)

    private fun isWifiEnabled(ctx: Context) = runCatching {
        ctx.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled == true
    }.getOrDefault(false)

    private fun locationDisabled(ctx: Context) = runCatching {
        ctx.getSystemService(LocationManager::class.java)?.isLocationEnabled == false
    }.getOrDefault(false)

    private fun radiosReady(ctx: Context, needBt: Boolean): Boolean {
        val btOff = needBt && !isBluetoothEnabled(ctx)
        val wifiOff = !isWifiEnabled(ctx)
        val issue = when {
            btOff && wifiOff -> "both"
            btOff -> "bt"
            wifiOff -> "wifi"
            needsLocationServices(Build.VERSION.SDK_INT, needBt) && locationDisabled(ctx) -> "location"
            else -> ""
        }
        val message = when (issue) {
            "bt" -> "Bluetooth is off"
            "wifi" -> "Wi-Fi is off"
            "both" -> "Wi-Fi and Bluetooth are off"
            "location" -> "Location services are off"
            else -> ""
        }
        _state.update { it.copy(radioIssue = issue, message = message) }
        return issue.isEmpty()
    }

    fun recheckRadioIssue(ctx: Context) {
        val issue = _state.value.radioIssue
        if (issue.isNotEmpty()) radiosReady(ctx, issue != "wifi")
    }

    fun clearRadioIssue() { _state.update { it.copy(radioIssue = "") } }

    fun startScan(ctx: Context) {
        val status = _state.value
        if (status.scanning || status.connected || status.connecting || !radiosReady(ctx, true)) return
        foundBle.clear()
        val done = CompletableDeferred<Unit>()
        scanFinished = done
        _state.update { it.copy(scanning = true, devices = emptyList(), message = "Scanning…") }
        fun addDevice(peer: BleDeviceCore) {
            if (scanFinished !== done || done.isCompleted || !_state.value.scanning) return
            if (foundBle.none { it.address == peer.address }) {
                foundBle.add(peer)
                _state.update { it.copy(devices = foundBle.map { d ->
                    "${d.name.orEmpty().ifBlank { "Insta360 Camera" }} (${d.address.takeLast(5)})"
                }) }
            }
        }
        fun finish(failed: Boolean) {
            if (!done.complete(Unit) || scanFinished !== done) return
            scanDeadline?.cancel()
            scanner = null
            if (!_state.value.scanning) return
            val message = when {
                failed -> "Scan failed. Check Bluetooth and permissions."
                foundBle.isEmpty() -> "No devices found"
                else -> ""
            }
            _state.update { it.copy(scanning = false, message = message) }
        }
        try {
            val camera = CameraDevice.get(ConnectType.BLE)
            scanner = camera
            scanDeadline = scope.launch {
                delay(12_000)
                if (scanFinished === done && !done.isCompleted) {
                    runCatching { camera.stopScan() }
                    finish(false)
                }
            }
            camera.scan(10_000, object : BleScanCallback {
                override fun onStarted() = Unit
                override fun onScanning(bleDevice: BleDeviceCore) { scope.launch { addDevice(bleDevice) } }
                override fun onFinished(bleDeviceList: List<BleDeviceCore>) {
                    scope.launch {
                        bleDeviceList.forEach(::addDevice)
                        finish(false)
                    }
                }
                override fun onError(throwable: Throwable) { scope.launch { finish(true) } }
            })
        } catch (_: Exception) {
            finish(true)
        }
    }

    private fun stopScan() {
        scanDeadline?.cancel()
        _state.update { it.copy(scanning = false) }
        val camera = scanner
        scanner = null
        runCatching { camera?.stopScan() }
    }

    private fun beginConnection(
        transport: ConnectType,
        status: String,
        awaitScan: Boolean = false,
        getNetwork: suspend () -> Network? = { null },
    ) {
        if (_state.value.connecting || _state.value.connected) return
        val token = ++sessionId
        val done = scanFinished
        stopScan()
        _state.update { it.copy(connecting = true, message = status, radioIssue = "") }
        attempt = scope.launch {
            var target: CameraDevice? = null
            var success = false
            var problem = "Connect failed"
            try {
                if (awaitScan && !done.isCompleted) {
                    withTimeoutOrNull(1000L) { done.await() }
                    yield()
                }
                val network = getNetwork()
                ensureActive()
                if (transport == ConnectType.WIFI) {
                    if (network == null) {
                        val locationOff = needsLocationServices(Build.VERSION.SDK_INT, scan = false, joinFailed = true) &&
                            app?.let(::locationDisabled) == true
                        if (locationOff && token == sessionId) _state.update { it.copy(radioIssue = "location") }
                        problem = if (locationOff) "Location services are off" else "System Wi-Fi join failed"
                        return@launch
                    }
                    _state.update { it.copy(message = "Connecting Wi-Fi channel…") }
                }
                val handle = network?.let(wifiRoute::attach)
                val camera = CameraDevice.get(transport)
                target = camera
                val result = withTimeoutOrNull(30_000L) {
                    if (handle != null) camera.connect(handle) else camera.connect()
                }
                ensureActive()
                if (token != sessionId) return@launch
                if (result == null) {
                    problem = "Connection timed out. Check your camera and try again."
                    return@launch
                }
                if (result.isFailure) {
                    problem = if (transport == ConnectType.USB) "USB connection failed" else "Camera Wi-Fi connection failed"
                    return@launch
                }
                connected(camera, transport)
                success = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: ConnectFailure) {
                problem = e.message ?: problem
            } catch (_: SecurityException) {
                problem = "Check device permissions in Settings"
            } catch (_: Exception) {
                problem = "Connect failed"
            } finally {
                if (!success && target != null && device !== target) runCatching { target.release() }
                if (!success && token == sessionId) {
                    if (transport == ConnectType.WIFI && target != null) {
                        problem = wifiRoute.connectionFailure(problem) {
                            cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                        }
                    }
                    connectedBleAddress = null
                    unbind()
                    _state.update { it.copy(connected = false, connecting = false, message = problem) }
                }
                if (token == sessionId) attempt = null
            }
        }
    }

    private class ConnectFailure(message: String) : Exception(message)

    fun connectUsb(ctx: Context) {
        if (!hasUsbCamera(ctx)) {
            _state.update { it.copy(message = "No USB camera detected. Check the cable and camera USB mode.") }
            return
        }
        beginConnection(ConnectType.USB, "Connecting via USB…")
    }

    fun connectWifi(ctx: Context, manual: Boolean = false) {
        if (_state.value.connecting || _state.value.connected || !radiosReady(ctx, false)) return
        val network = wifiNetwork(ctx, manual)
        if (network == null) {
            _state.update { it.copy(message = "Join the camera Wi-Fi in system settings first") }
            return
        }
        beginConnection(ConnectType.WIFI, "Connecting via Wi-Fi…") { network }
    }

    /** Select an access point using the Wi-Fi data actually reported by this camera. */
    private suspend fun activateAp(camera: CameraDevice): WiFiData {
        fun WiFiData.ready() = mode == WiFiData.Mode.AP && ssid.isNotBlank()
        val original = camera.system.fetchWifiData().getOrNull() ?: camera.system.getWifiData().getOrNull()
        if (original != null && original.ready()) return original
        if (original?.mode != WiFiData.Mode.AP && camera.system.setWifiMode(WiFiData.Mode.AP, "").isFailure) {
            throw ConnectFailure("Cannot enable camera Wi-Fi. Try connecting manually.")
        }
        repeat(10) {
            delay(500)
            val data = camera.system.fetchWifiData().getOrNull()
            if (data != null && data.ready()) return data
        }
        throw ConnectFailure("Failed to get camera Wi-Fi info")
    }

    fun connectScanned(index: Int) {
        val peer = foundBle.getOrNull(index) ?: return
        val application = app ?: return
        if (_state.value.connecting || _state.value.connected || !radiosReady(application, true)) return
        val hint = CameraIdentity.modelHint(peer.name.orEmpty())
        _state.update { it.copy(model = CameraIdentity.displayName(CameraType.UNKNOWN, hint), shortName = hint) }
        beginConnection(ConnectType.WIFI, "Connecting Bluetooth…", awaitScan = true) {
            val ble = CameraDevice.get(ConnectType.BLE)
            try {
                val result = withTimeoutOrNull(20_000) { ble.connect(peer, false) }
                    ?: throw ConnectFailure("BLE connect timed out")
                if (result.isFailure) throw ConnectFailure("BLE connect failed")
                connectedBleAddress = peer.address
                _state.update { it.copy(message = "Checking camera Wi-Fi mode…") }
                val data = withTimeoutOrNull(15_000) { activateAp(ble) }
                    ?: throw ConnectFailure("Failed to get camera Wi-Fi info")
                _state.update { it.copy(message = "Joining camera hotspot…") }
                wifiNetwork(application, false, data.ssid) ?: joinHotspot(data.ssid, data.pwd)
            } finally {
                runCatching { ble.release() }
            }
        }
    }

    /** A channel change may restart the AP and invalidate the old Android Network handle. */
    fun reconnectWifiHotspot(ssid: String = state.value.wifiSsid, password: String = state.value.wifiPwd) {
        val application = app ?: return
        if (_state.value.connecting || _state.value.transport == ConnectType.USB) return
        val oldAddress = connectedBleAddress
        val hint = _state.value.shortName
        releaseSession()
        _state.value = DeviceStatus(shortName = hint)
        beginConnection(ConnectType.WIFI, "Reconnecting camera Wi-Fi…") {
            delay(4000)
            connectedBleAddress = oldAddress
            wifiNetwork(application, false, ssid) ?: if (ssid.isNotBlank()) joinHotspot(ssid, password) else null
        }
    }

    private suspend fun joinHotspot(ssid: String, password: String): Network? = withTimeoutOrNull(45_000L) {
        suspendCancellableCoroutine { continuation ->
            val specifier = WifiNetworkSpecifier.Builder().setSsid(ssid).apply {
                if (password.isNotEmpty()) setWpa2Passphrase(password)
            }.build()
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specifier)
                .build()
            val answered = AtomicBoolean(false)
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (answered.compareAndSet(false, true)) continuation.resume(network)
                }
                override fun onUnavailable() {
                    if (answered.compareAndSet(false, true)) continuation.resume(null)
                }
                override fun onLost(network: Network) {
                    val source = this
                    scope.launch {
                        if (systemWifiCallback === source && wifiRoute.network == network) disconnect()
                    }
                }
            }
            systemWifiCallback = callback
            continuation.invokeOnCancellation { runCatching { cm.unregisterNetworkCallback(callback) } }
            cm.requestNetwork(request, callback)
        }
    }

    fun refresh() {
        val cam = device ?: return
        val token = sessionId
        refreshJob?.cancel()
        refreshJob = scope.launch {
            val current = _state.value
            val info = withContext(Dispatchers.IO) {
                val system = cam.system
                val type = runCatching { system.getCameraType().getOrNull() }.getOrNull() ?: current.cameraType
                val wifi = if (current.transport == ConnectType.WIFI) {
                    withTimeoutOrNull(5000) {
                        runCatching { system.fetchWifiData().getOrNull() }.getOrNull()
                    } ?: runCatching { system.getWifiData().getOrNull() }.getOrNull()
                } else null
                val raw = wifi?.ssid?.takeIf { it.isNotBlank() } ?: current.shortName
                val name = CameraIdentity.displayName(type, raw)
                val activation = runCatching { system.getActivateTime().getOrNull() }.getOrNull() ?: 0
                val battery = runCatching { system.getBatteryData().getOrNull() }.getOrNull()
                val storage = runCatching { system.getStorageDataList().getOrNull() }.getOrNull()
                val location = runCatching { system.getMainStorage().getOrNull() }.getOrNull()
                val details = current.copy(
                    cameraType = type, model = name, shortName = name.removePrefix("Insta360 "),
                    serialNumber = runCatching { system.getSerialNumber().getOrNull() }.getOrNull() ?: current.serialNumber,
                    activated = if (activation > 0) java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
                        .format(java.util.Date(activation)) else current.activated,
                    firmware = runCatching { system.getFirmwareRevision().getOrNull() }.getOrNull() ?: current.firmware,
                    wifiSsid = wifi?.ssid ?: current.wifiSsid,
                    wifiPwd = wifi?.pwd ?: current.wifiPwd,
                    wifiChannel = wifi?.channel ?: current.wifiChannel,
                ).withBattery(battery)
                if (storage != null) details.withStorage(storage, location) else details
            }
            if (token == sessionId && cam === device && _state.value.connected) {
                _state.update { it.mergeRefresh(current, info) }
            }
        }
    }
}
