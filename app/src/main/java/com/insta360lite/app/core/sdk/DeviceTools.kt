package com.insta360lite.app.core.sdk

import com.arashivision.inskmp.insble.data.BleDeviceCore
import com.arashivision.sdk.camera.api.CameraDevice
import com.arashivision.sdk.camera.core.callback.BleScanCallback
import com.arashivision.sdk.camera.core.model.ConnectType
import com.arashivision.sdk.camera.core.model.option.StorageData
import com.arashivision.sdk.camera.core.model.option.WiFiChannel
import com.arashivision.sdk.camera.core.model.option.WiFiData
import com.insta360lite.app.core.media.MediaExport
import com.insta360lite.app.core.media.MediaLibrary
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class DeviceActionState(
    val busy: Boolean = false,
    val label: String = "",
    val progress: Float? = null,
    val lastResult: String? = null,
    val failed: Boolean = false,
)

internal fun canFormat(state: StorageData.State) = state == StorageData.State.PASS ||
    state == StorageData.State.NO_SPACE || state == StorageData.State.INVALID_FORMAT

internal fun enoughPowerForUpgrade(level: Int) = level in 51..100

internal fun validCountry(code: String) = code in Locale.getISOCountries()

object DeviceTools {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _action = MutableStateFlow(DeviceActionState())
    val action = _action.asStateFlow()

    fun clearResult() { if (!_action.value.busy) _action.value = DeviceActionState() }

    private fun checkIdle() {
        val media = MediaLibrary.state.value
        check(media.pendingCount == 0 && media.deleting.isEmpty() && !MediaExport.state.value.active) {
            "Wait for file operations to finish."
        }
    }

    private suspend fun runTask(
        label: String,
        requireIdle: Boolean = true,
        upgrade: Boolean = false,
        block: suspend (CameraDevice) -> String,
    ): Result<String> {
        val cam = CameraSdk.currentDevice() ?: return Result.failure(IllegalStateException("Camera not connected"))
        if (_action.value.busy) return Result.failure(IllegalStateException("Camera busy"))
        val session = CameraSdk.sessionId
        _action.value = DeviceActionState(true, label, if (upgrade) 0f else null)
        return try {
            if (requireIdle) {
                checkIdle()
                val working = withTimeoutOrNull(5000L) { cam.capture.isWorking() }
                    ?: error("Camera command timed out. Check the camera.")
                check(!working) { "Stop capture first" }
                check(CameraSdk.sessionId == session) { "Camera disconnected" }
            }
            val message = block(cam)
            _action.value = DeviceActionState(lastResult = message)
            Result.success(message)
        } catch (e: CancellationException) {
            _action.value = DeviceActionState()
            throw e
        } catch (e: Exception) {
            val message = when (e) {
                is SecurityException -> "Check device permissions in Settings"
                is IllegalStateException, is IllegalArgumentException -> e.message ?: "Failed"
                else -> if (upgrade) "Upgrade failed" else "Command failed. Check the camera."
            }
            _action.value = DeviceActionState(lastResult = message, failed = true)
            Result.failure(IllegalStateException(message, e))
        }
    }

    suspend fun formatStorage(location: StorageData.FileLocation, session: Long) = runTask("Formatting storage…") { cam ->
        val storage = cam.system.fetchStorageDataList().getOrThrow().singleOrNull { it.fileLocation == location }
        check(storage != null && canFormat(storage.state)) { "Storage info unavailable" }
        check(session == CameraSdk.sessionId) { "Camera disconnected" }
        checkIdle()
        cam.system.formatStorage(location).getOrThrow()
        CameraSdk.refresh()
        MediaLibrary.reload()
        "Storage formatted"
    }

    suspend fun setMainStorage(location: StorageData.FileLocation) = runTask("Switching main storage…") { cam ->
        val session = CameraSdk.sessionId
        val target = cam.system.fetchStorageDataList().getOrThrow().singleOrNull { it.fileLocation == location }
        check(target?.state == StorageData.State.PASS) { "Storage info unavailable" }
        check(session == CameraSdk.sessionId) { "Camera disconnected" }
        cam.system.setMainStorage(location).getOrThrow()
        CameraSdk.refresh()
        "Main storage updated"
    }

    private suspend fun <T> read(block: suspend (CameraDevice) -> T?): T? {
        val dev = CameraSdk.currentDevice() ?: return null
        val session = CameraSdk.sessionId
        return try {
            withTimeoutOrNull(6500L) { block(dev) }?.takeIf { CameraSdk.sessionId == session }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    suspend fun setMute(mute: Boolean) = runTask("Updating…", requireIdle = false) { cam ->
        cam.system.setMute(mute).getOrThrow()
        if (mute) "Mute on" else "Mute off"
    }

    suspend fun fetchMute() = read { it.system.fetchMute().getOrNull() }

    suspend fun supportedModes() = read { device ->
        device.capture.functionMode.getSupported().getOrNull()?.filter { it.canCapture() }?.distinct()
    }.orEmpty()

    suspend fun fetchAssistiveGrid() = read {
        it.system.fetchAssistiveGridEnable().getOrNull() ?: it.system.getAssistiveGridEnable().getOrNull()
    }

    suspend fun setAssistiveGrid(on: Boolean) = runTask("Updating…", requireIdle = false) { cam ->
        cam.system.setAssistiveGridEnable(on).getOrThrow()
        if (on) "Camera grid on" else "Camera grid off"
    }

    suspend fun storageLocations(): List<StorageData> = read {
        it.system.fetchStorageDataList().getOrNull() ?: it.system.getStorageDataList().getOrNull()
    }.orEmpty()

    suspend fun mainStorage() = read { it.system.fetchMainStorage().getOrNull() ?: it.system.getMainStorage().getOrNull() }

    suspend fun fetchWifi(): WiFiData? = read { it.system.fetchWifiData().getOrNull() }
    suspend fun wifiChannels(): WiFiChannel? = read {
        it.system.fetchWifiChannelList().getOrNull() ?: it.system.getWifiChannelList().getOrNull()
    }

    suspend fun setWifiCountry(code: String) = runTask("Setting Wi-Fi country…") {
        require(validCountry(code)) { "Invalid country code" }
        withBleControl { it.system.setWiFiCountry(code) }
        "Wi-Fi restarting, reconnecting…"
    }

    suspend fun setWifiChannel(channel: Int) = runTask("Changing Wi-Fi channel…") {
        check(channel in wifiChannels()?.channelList.orEmpty()) { "Channel unavailable" }
        withBleControl { it.system.resetCameraWiFi(channel) }
        "Wi-Fi restarting, reconnecting…"
    }

    // Run AP restart commands over BLE so a dropped Wi-Fi socket is not mistaken for an ACK.
    private suspend fun withBleControl(block: suspend (CameraDevice) -> Result<*>) {
        val status = CameraSdk.state.value
        val session = CameraSdk.sessionId
        val address = CameraSdk.connectedBleAddress
        check(status.connected && status.transport == ConnectType.WIFI && status.wifiSsid.isNotBlank()) {
            "Connect the camera over Wi-Fi first"
        }
        val scanner = CameraDevice.get(ConnectType.BLE)
        try {
            val found = withTimeoutOrNull(12_000L) {
                suspendCancellableCoroutine<List<BleDeviceCore>> { cont ->
                    val done = AtomicBoolean(false)
                    val devices = java.util.concurrent.ConcurrentHashMap<String, BleDeviceCore>()
                    fun finish() {
                        if (done.compareAndSet(false, true)) cont.resume(devices.values.toList())
                    }
                    cont.invokeOnCancellation {
                        if (done.compareAndSet(false, true)) runCatching { scanner.stopScan() }
                    }
                    scanner.scan(9000L, object : BleScanCallback {
                        override fun onStarted() = Unit
                        override fun onScanning(bleDevice: BleDeviceCore) {
                            if (bleDevice.address.isNotBlank()) devices[bleDevice.address] = bleDevice
                        }
                        override fun onFinished(bleDeviceList: List<BleDeviceCore>) {
                            bleDeviceList.forEach(::onScanning)
                            finish()
                        }
                        override fun onError(throwable: Throwable) = finish()
                    })
                }
            }.orEmpty()
            val target = found.singleOrNull { peer ->
                if (!address.isNullOrBlank()) address.equals(peer.address, true)
                else CameraIdentity.matchesDevice(status.wifiSsid, peer.name.orEmpty())
            } ?: error("Camera Bluetooth not found for Wi-Fi switch")
            check(CameraSdk.sessionId == session) { "Camera disconnected" }
            val result = withTimeoutOrNull(20_000L) { scanner.connect(target, true) }
                ?: error("BLE connect timed out")
            check(result.isSuccess) { "BLE connect failed" }
            // resetCameraWiFi reads cached firmware revision. Check the identity again on the control link.
            withTimeoutOrNull(6000L) { scanner.system.fetchFirmwareRevision() }
            val actualSsid = withTimeoutOrNull(5000L) { scanner.system.fetchWifiData().getOrNull()?.ssid }
            val serial = scanner.system.getSerialNumber().getOrNull()
            check((actualSsid.isNullOrBlank() || actualSsid == status.wifiSsid) &&
                (serial.isNullOrBlank() || status.serialNumber.isBlank() || serial == status.serialNumber) &&
                (!address.isNullOrBlank() || actualSsid == status.wifiSsid || (!serial.isNullOrBlank() && serial == status.serialNumber))) {
                "Could not verify camera identity"
            }
            check(CameraSdk.sessionId == session) { "Camera disconnected" }
            checkIdle()
            val res = withTimeoutOrNull(15_000L) { block(scanner) } ?: error("BLE Wi-Fi command timed out")
            check(res.isSuccess) { "Wi-Fi switch failed" }
        } finally {
            runCatching { scanner.release() }
        }
        val now = CameraSdk.state.value
        if (session == CameraSdk.sessionId || (session + 1 == CameraSdk.sessionId && !now.connected && !now.connecting)) {
            CameraSdk.reconnectWifiHotspot(status.wifiSsid, status.wifiPwd)
        }
    }

    suspend fun calibrateGyro() = runTask("Calibrating gyro… keep camera still") {
        it.system.calibrateGyro().getOrThrow()
        "Gyro calibration finished"
    }

    suspend fun shutdownCamera() = runTask("Shutting down camera…") {
        it.system.shutdown()
        CameraSdk.disconnect()
        "Shutdown command sent"
    }

    /** Application scope keeps the one SDK transfer alive across screen re-creation. */
    fun upgradeFirmware(file: File, session: Long) {
        if (_action.value.busy) return
        scope.launch {
            try {
                runTask("Upgrading firmware… keep phone near camera", upgrade = true) { cam ->
                    check(file.isFile && file.canRead() && file.length() > 0 && file.extension.equals("bin", true)) {
                        "Could not read selected firmware file"
                    }
                    val battery = cam.system.fetchBatteryData().getOrNull()
                    check(battery != null && enoughPowerForUpgrade(battery.level)) { "Charge the camera above 50% first." }
                    check(CameraSdk.sessionId == session) { "Camera disconnected" }
                    checkIdle()
                    cam.firmware.upgradeFirmware(file.absolutePath) { fraction ->
                        val progress = fraction.takeIf(Double::isFinite)?.toFloat()?.coerceIn(0f, 1f)
                        _action.update { current ->
                            if (!current.busy || current.progress == null || progress == null || progress <= current.progress) current
                            else current.copy(progress = progress)
                        }
                    }.getOrThrow()
                    "Firmware package sent. Check the camera for the update result."
                }
            } finally {
                file.delete()
            }
        }
    }
}
