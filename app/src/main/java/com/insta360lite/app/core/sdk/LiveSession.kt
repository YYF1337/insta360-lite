package com.insta360lite.app.core.sdk

import com.arashivision.sdk.camera.api.CameraDevice
import com.arashivision.sdk.camera.api.preview.CameraLiveListener
import com.arashivision.sdk.camera.api.preview.CameraLiveParams
import com.arashivision.sdk.camera.api.preview.LiveMode
import com.arashivision.sdk.camera.core.model.FunctionMode
import com.arashivision.sdk.camera.core.model.option.SensorMode
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.net.URI

internal fun validLiveUrl(value: String): Boolean = runCatching {
    val uri = URI(value)
    uri.scheme == "rtmp" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
        (uri.port == -1 || uri.port in 1..65535) && uri.rawFragment == null &&
        uri.rawPath.orEmpty().trim('/').isNotBlank() && uri.rawAuthority?.endsWith(':') == false
}.getOrDefault(false)

internal enum class LiveResolution(val width: Int, val height: Int, val label: String) {
    HD(1440, 720, "720p"), FULL_HD(1920, 1080, "1080p"), QHD(2560, 1280, "2K"), UHD(3840, 1920, "4K")
}

internal enum class LivePhase(val label: String) {
    PREPARING("Starting preview…"), READY("Ready"), STARTING("Starting…"),
    LIVE("Pushing"), STOPPING("Stopping…"), FAILED("Failed"),
}

internal data class LiveUiState(
    val phase: LivePhase = LivePhase.PREPARING,
    val dual: Boolean = false,
    val fps: Int = 0,
    val error: String? = null,
    val previewReady: Boolean = false,
) {
    val active get() = phase in listOf(LivePhase.STARTING, LivePhase.LIVE, LivePhase.STOPPING)
    val canEdit get() = !active && previewReady
}

/** One instance per connected camera and live screen. A successful request is not a started stream. */
internal class LiveSession(private val device: CameraDevice, private val session: Long) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(LiveUiState())
    val state = _state.asStateFlow()
    private var prepareJob: Job? = null
    private var command: Job? = null
    private var deadline: Job? = null
    private var listener: CameraLiveListener? = null
    private var disposed = false
    private fun current() = !disposed && CameraSdk.sessionId == session && CameraSdk.currentDevice() === device

    fun prepare() {
        if (!current() || prepareJob?.isActive == true || state.value.active) return
        _state.value = LiveUiState()
        prepareJob = scope.launch {
            try {
                withTimeout(25_000L) {
                    val cap = device.capture
                    check(!cap.isWorking()) { "Stop capture first" }
                    cap.syncAllParams()
                    val supported = cap.lensType.getSupported().getOrNull().orEmpty()
                    val lens = cap.lensType.getValue().getOrNull()
                    val type = CameraSdk.state.value.cameraType
                    val dual = SensorMode.ALL in supported || lens == SensorMode.ALL
                    if (!dual && type.isPanoramaCamera() && supported.isEmpty()) error("Could not read camera settings")
                    val original = cap.functionMode.getValue().getOrNull()
                    ensureActive()
                    if (!current()) return@withTimeout
                    PreviewController.rememberCaptureSettings(session, original, lens)
                    // A panoramic camera in single-lens mode must switch back to ALL before VIDEO_LIVE.
                    if (dual && lens != SensorMode.ALL) {
                        check(cap.lensType.setValue(SensorMode.ALL).isSuccess) { "Unable to switch to the dual lens" }
                    }
                    ensureActive()
                    if (!current()) return@withTimeout
                    if (original != FunctionMode.VIDEO_LIVE) {
                        check(cap.functionMode.setValue(FunctionMode.VIDEO_LIVE).isSuccess) { "Live streaming unavailable on this camera" }
                    }
                    ensureActive()
                    if (current()) _state.value = LiveUiState(phase = LivePhase.READY, dual = dual, previewReady = true)
                }
            } catch (_: TimeoutCancellationException) {
                _state.value = LiveUiState(phase = LivePhase.FAILED, error = "Camera command timed out. Check the camera.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = e.message?.takeIf { it in setOf("Stop capture first", "Unable to switch to the dual lens", "Could not read camera settings") }
                _state.value = LiveUiState(phase = LivePhase.FAILED, error = reason ?: "Live streaming unavailable on this camera")
            }
        }
    }

    private inner class Events : CameraLiveListener {
        private fun dispatch(block: () -> Unit) {
            scope.launch { if (current() && listener === this@Events) block() }
        }
        override fun onStarted() = dispatch {
            if (state.value.phase == LivePhase.STARTING) {
                deadline?.cancel()
                _state.update { it.copy(phase = LivePhase.LIVE) }
            }
        }
        override fun onFps(fps: Int) = dispatch {
            if (state.value.phase == LivePhase.LIVE) _state.update { it.copy(fps = fps.coerceAtLeast(0)) }
        }
        override fun onStopped() = dispatch {
            deadline?.cancel()
            unregister()
            _state.update { it.copy(phase = if (it.error == null) LivePhase.READY else LivePhase.FAILED, fps = 0) }
        }
        override fun onFailed(errorCode: Int, message: String?) = dispatch {
            // SDK exception strings can contain the complete ingest URL and stream key.
            stop("Live error ($errorCode)")
        }
    }

    fun start(url: String, resolution: LiveResolution, bitrate: Int, stitch: Boolean) {
        if (!current() || !state.value.canEdit || !PreviewController.firstFrame.value || !validLiveUrl(url) ||
            listener != null || bitrate !in listOf(4, 6, 8, 12)) return
        val mode = if (state.value.dual && stitch) LiveMode.PANO_STITCH else LiveMode.PANO_CAPTURE
        val net = CameraSdk.liveNetworkHandle()
        val params = if (net == null) CameraLiveParams(url, mode, resolution.width, resolution.height, 30, bitrate)
            else CameraLiveParams(url, mode, resolution.width, resolution.height, 30, bitrate, net)
        _state.update { it.copy(phase = LivePhase.STARTING, error = null, fps = 0) }
        val events = Events()
        listener = events
        deadline = scope.launch {
            delay(25_000)
            if (listener === events && state.value.phase == LivePhase.STARTING) stop("Live start timed out")
        }
        command = scope.launch {
            try {
                device.preview.registerCameraLiveListener(events)
                if (device.preview.startLive(params).isFailure && listener === events) stop("Camera rejected startLive")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (listener === events) stop("Camera rejected startLive")
            }
        }
    }

    fun stop(error: String? = null) {
        if (!current() || !state.value.active || state.value.phase == LivePhase.STOPPING) return
        _state.update { it.copy(phase = LivePhase.STOPPING, error = error) }
        command?.cancel()
        deadline?.cancel()
        deadline = scope.launch {
            delay(12_000)
            if (state.value.phase == LivePhase.STOPPING) _state.update { it.copy(error = "Stop unconfirmed. Check the camera.") }
        }
        command = scope.launch {
            try {
                if (device.preview.stopLive().isFailure && state.value.phase == LivePhase.STOPPING) {
                    _state.update { it.copy(error = "Stop unconfirmed. Check the camera.") }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(error = "Stop unconfirmed. Check the camera.") }
            }
        }
    }

    private fun unregister() {
        val events = listener ?: return
        listener = null
        runCatching { device.preview.unregisterCameraLiveListener(events) }
    }

    fun dispose() {
        if (disposed) return
        if (current() && state.value.active && state.value.phase != LivePhase.STOPPING) {
            runCatching { device.preview.stopLive(releaseCallback) }
        }
        disposed = true
        unregister()
        scope.cancel()
    }

    private val releaseCallback = object : com.arashivision.sdk.common.callback.Callback<Unit> {
        override fun onSuccess(result: Unit) = Unit
        override fun onThrowable(throwable: Throwable) = Unit
    }
}
