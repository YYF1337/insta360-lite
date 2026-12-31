package com.insta360lite.app.core.sdk

import android.util.Log
import com.arashivision.sdk.camera.core.model.option.StorageData
import com.arashivision.sdk.camera.core.model.option.WiFiData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DeviceActionState(
    val busy: Boolean = false,
    val label: String = "",
    val progress: Float? = null,
    val lastResult: String? = null,
)

object DeviceTools {
    private val _action = MutableStateFlow(DeviceActionState())
    val action: StateFlow<DeviceActionState> = _action.asStateFlow()

    fun clearResult() { _action.value = DeviceActionState() }

    private suspend fun runTask(label: String, block: suspend () -> Result<String>): Result<String> {
        _action.value = DeviceActionState(busy = true, label = label, progress = null)
        return try {
            val r = block()
            _action.value = DeviceActionState(busy = false, lastResult = r.getOrElse { it.message ?: "Failed" })
            r
        } catch (t: Throwable) {
            val msg = t.message ?: t.javaClass.simpleName
            _action.value = DeviceActionState(busy = false, lastResult = msg)
            Result.failure(t)
        }
    }

    suspend fun formatSdCard(): Result<String> = runTask("Formatting SD card…") {
        val cam = CameraSdk.currentDevice() ?: return@runTask Result.failure(Throwable("Camera not connected"))
        val res = cam.system.formatSdCard()
        res.onSuccess { CameraSdk.refresh() }
        res.map { "SD card formatted" }
    }

    suspend fun formatStorage(location: StorageData.FileLocation): Result<String> = runTask("Formatting storage…") {
        val cam = CameraSdk.currentDevice() ?: return@runTask Result.failure(Throwable("Camera not connected"))
        val res = cam.system.formatStorage(location)
        res.onSuccess { CameraSdk.refresh() }
        res.map { "Storage formatted" }
    }

    suspend fun setMainStorage(location: StorageData.FileLocation): Result<String> = runTask("Switching main storage…") {
        val cam = CameraSdk.currentDevice() ?: return@runTask Result.failure(Throwable("Camera not connected"))
        cam.system.setMainStorage(location).map { "Main storage updated" }
    }

    suspend fun setMute(mute: Boolean): Result<String> {
        val cam = CameraSdk.currentDevice() ?: return Result.failure(Throwable("Camera not connected"))
        return cam.system.setMute(mute).map { "Mute ${if (mute) "on" else "off"}" }
    }

    suspend fun fetchMute(): Boolean {
        val cam = CameraSdk.currentDevice() ?: return false
        return cam.system.fetchMute().getOrDefault(false)
    }

    suspend fun fetchAssistiveGrid(): Boolean {
        val cam = CameraSdk.currentDevice() ?: return false
        return cam.system.fetchAssistiveGridEnable().getOrDefault(cam.system.getAssistiveGridEnable().getOrDefault(false))
    }

    suspend fun setAssistiveGrid(on: Boolean): Result<String> {
        val cam = CameraSdk.currentDevice() ?: return Result.failure(Throwable("Camera not connected"))
        return cam.system.setAssistiveGridEnable(on).map { "Camera grid ${if (on) "on" else "off"}" }
    }

    suspend fun fetchWifi(): WiFiData? {
        val cam = CameraSdk.currentDevice() ?: return null
        return cam.system.fetchWifiData().getOrNull()
    }

    suspend fun setWifiCountry(code: String): Result<String> = runTask("Setting Wi-Fi country…") {
        val cam = CameraSdk.currentDevice() ?: return@runTask Result.failure(Throwable("Camera not connected"))
        cam.system.setWiFiCountry(code.uppercase()).map { "Wi-Fi country set to $code" }
    }

    suspend fun setWifiChannel(channel: Int): Result<String> = runTask("Changing Wi-Fi channel…") {
        val cam = CameraSdk.currentDevice() ?: return@runTask Result.failure(Throwable("Camera not connected"))
        cam.system.resetCameraWiFi(channel).map { "Wi-Fi channel set to $channel" }
    }

    suspend fun calibrateGyro(): Result<String> = runTask("Calibrating gyro… keep camera still") {
        val cam = CameraSdk.currentDevice() ?: return@runTask Result.failure(Throwable("Camera not connected"))
        cam.system.calibrateGyro().map { "Gyro calibration finished" }
    }

    suspend fun shutdownCamera(): Result<String> = runTask("Shutting down camera…") {
        val cam = CameraSdk.currentDevice() ?: return@runTask Result.failure(Throwable("Camera not connected"))
        try {
            cam.system.shutdown()
            CameraSdk.disconnect()
            Result.success("Shutdown command sent")
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun upgradeFirmware(filePath: String, onProgress: (Float) -> Unit): Result<String> {
        val cam = CameraSdk.currentDevice() ?: return Result.failure(Throwable("Camera not connected"))
        _action.value = DeviceActionState(busy = true, label = "Upgrading firmware… keep phone near camera", progress = 0f)
        return try {
            val res = cam.firmware.upgradeFirmware(filePath) { fraction: Double ->
                val f = fraction.toFloat().let { if (it <= 1.01f) it else it / 100f }.coerceIn(0f, 1f)
                onProgress(f)
                _action.value = DeviceActionState(busy = true, label = "Upgrading firmware…", progress = f)
            }
            _action.value = DeviceActionState(
                busy = false,
                lastResult = if (res.isSuccess) "Firmware upgrade completed. Camera will restart." else res.exceptionOrNull()?.message ?: "Upgrade failed",
            )
            if (res.isSuccess) Result.success("Firmware upgrade completed") else Result.failure(res.exceptionOrNull() ?: Throwable("Upgrade failed"))
        } catch (t: Throwable) {
            Log.e("DeviceTools", "upgradeFirmware error", t)
            _action.value = DeviceActionState(busy = false, lastResult = t.message ?: "Upgrade failed")
            Result.failure(t)
        }
    }

    suspend fun storageLocations(): List<StorageData> {
        val cam = CameraSdk.currentDevice() ?: return emptyList()
        return cam.system.fetchStorageDataList().getOrDefault(cam.system.getStorageDataList().getOrDefault(emptyList()))
    }
}
