package com.insta360lite.app.core.sdk

import android.os.SystemClock
import android.util.Log
import com.arashivision.sdk.camera.api.CameraCapture
import com.arashivision.sdk.camera.api.param.CameraParam
import com.arashivision.sdk.camera.api.param.listener.CaptureStatusListener
import com.arashivision.sdk.camera.core.model.FunctionMode
import com.arashivision.sdk.camera.core.model.FunctionType
import com.arashivision.sdk.camera.core.model.capture.CameraCaptureStatus
import com.arashivision.sdk.camera.core.model.option.SensorMode
import com.arashivision.sdk.camera.core.model.photography.ExposureMode
import com.arashivision.sdk.camera.core.model.photography.PhotoResolution
import com.arashivision.sdk.camera.core.model.photography.PhotoSize
import com.arashivision.sdk.camera.core.model.photography.RecordResolution
import com.insta360lite.app.core.location.GpsTracker
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import java.lang.reflect.Method

data class CaptureUiState(
    val functionMode: FunctionMode = FunctionMode.NONE,
    val supportedModes: List<FunctionMode> = emptyList(),
    val lens: SensorMode = SensorMode.UNKNOWN,
    val supportedLenses: List<SensorMode> = emptyList(),
    val isWorking: Boolean = false,
    val canStop: Boolean = false,
    val commandPending: Boolean = false,
    val recordSeconds: Long = 0L,
    val photoCount: Int = 0,
    val photoRes: PhotoResolution? = null,
    val photoResOptions: List<PhotoResolution> = emptyList(),
    val photoSize: PhotoSize? = null,
    val photoSizeOptions: List<PhotoSize> = emptyList(),
    val horizonOn: Boolean = false,
    val horizonSupported: Boolean = false,
    val videoRes: RecordResolution? = null,
    val videoResOptions: List<RecordResolution> = emptyList(),
    val remaining: Int? = null,
    val loadingParams: Boolean = false,
    val preparingPreview: Boolean = false,
    val options: List<CaptureOption> = emptyList(),
) {
    /** Progress can arrive after stop/finish, or even after a mode switch. Only status events own the shutter. */
    internal fun progress(mode: FunctionMode, seconds: Long? = null, count: Int? = null): CaptureUiState {
        if (!isWorking || mode != functionMode) return this
        return copy(
            recordSeconds = maxOf(recordSeconds, seconds ?: 0L),
            photoCount = maxOf(photoCount, count ?: 0),
        )
    }

    /** A camera event observed during a slow parameter read is newer than that snapshot. */
    internal fun withCaptureSnapshot(mode: FunctionMode, working: Boolean, statusChanged: Boolean): CaptureUiState {
        if (statusChanged) return this
        val sameTake = working && isWorking && mode == functionMode
        return copy(
            functionMode = mode,
            isWorking = working,
            canStop = working && mode.hasManualStop(),
            recordSeconds = if (sameTake) recordSeconds else 0,
            photoCount = if (sameTake) photoCount else 0,
        )
    }

    val isPhoto get() = functionMode.functionType == FunctionType.PHOTO
    val isRecording get() = isWorking && canStop && !isPhoto
    val canShoot get() = !commandPending && ((!loadingParams && !preparingPreview) || canStop) && functionMode.canCapture() && (!isWorking || canStop)
    val adjustable get() = !commandPending && !isWorking && !loadingParams && !preparingPreview
    val selfTimer get() = option("photography_self_timer")?.current as? Int ?: 0
    val exposureAuto get() = option("exposure_program")?.current != ExposureMode.MANUAL
    val hdrOn get() = option("hdr_switch")?.current == true
    fun option(key: String) = options.firstOrNull { it.key == key }
    val photoDimensions get() = photoRes?.name?.removePrefix("RES_")?.split('_')?.mapNotNull { it.toIntOrNull() }.orEmpty()
    val videoResShortLabel get() = videoRes?.takeIf { it.width > 0 && it.height > 0 && it.fps > 0 }?.let {
        // Only abbreviate unambiguous sizes. The SDK also exposes square and panoramic variants.
        val quality = when (it.width to it.height) {
            7680 to 3840 -> "8K"
            5760 to 2880 -> "5.7K"
            3840 to 2160 -> "4K"
            2720 to 1530 -> "2.7K"
            1920 to 1080 -> "1080p"
            1280 to 720 -> "720p"
            else -> "${it.width}×${it.height}"
        }
        "$quality ${it.fps}"
    } ?: "—"
}

object CaptureController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(CaptureUiState())
    val state = _state.asStateFlow()
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()
    private val paramMutex = Mutex()
    private var registered: CameraCapture? = null
    private var listener: CaptureStatusListener? = null
    private var gpsJob: Job? = null
    private var refreshJob: Job? = null
    private var statusRevision = 0L
    private var lastSwitchAt = 0L
    private var lastShutterAt = 0L

    fun modeLabelFor(fm: FunctionMode): String = when (fm) {
        FunctionMode.PHOTO_NORMAL -> "Photo"
        FunctionMode.VIDEO_NORMAL -> "Video"
        FunctionMode.VIDEO_PURE -> "PureVideo"
        FunctionMode.VIDEO_SUPER -> "Super video"
        FunctionMode.VIDEO_MOSQUITO -> "Invisible stick"
        FunctionMode.VIDEO_LOOP_RECORDING -> "Loop Recording"
        FunctionMode.PHOTO_HDR -> "HDR Photo"
        FunctionMode.PHOTO_BURST -> "Burst"
        FunctionMode.PHOTO_INTERVAL -> "Interval"
        FunctionMode.PHOTO_STARLAPSE -> "Starlapse"
        FunctionMode.PHOTO_NIGHT -> "Night Photo"
        FunctionMode.PHOTO_PANO -> "Pano Photo"
        FunctionMode.VIDEO_TIMELAPSE -> "Timelapse"
        FunctionMode.VIDEO_TIMESHIFT -> "TimeShift"
        FunctionMode.VIDEO_BULLET_TIME -> "Bullet Time"
        FunctionMode.VIDEO_SLOW_MOTION -> "Slow Motion"
        FunctionMode.VIDEO_HDR -> "HDR Video"
        FunctionMode.VIDEO_FPV -> "FPV"
        FunctionMode.PHOTO_PANO_HDR -> "HDR Pano Photo"
        FunctionMode.VIDEO_SELFIE -> "Selfie"
        FunctionMode.VIDEO_DASHCAM -> "Dashcam"
        FunctionMode.VIDEO_MOVIE -> "Movie"
        else -> fm.name.lowercase().split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }
    }

    private class Status : CaptureStatusListener {
        private fun dispatch(block: () -> Unit) {
            scope.launch { if (listener === this@Status) block() }
        }

        override fun onCaptureStarting(functionMode: FunctionMode) = dispatch {
            statusRevision++
            _state.update { it.copy(functionMode = functionMode, isWorking = true, canStop = false, recordSeconds = 0, photoCount = 0) }
        }

        override fun onCaptureWorking(functionMode: FunctionMode) = dispatch {
            statusRevision++
            _state.update { it.copy(functionMode = functionMode, isWorking = true, canStop = functionMode.hasManualStop()) }
            if (functionMode.hasManualStop()) startGpsUpdates()
        }

        override fun onCaptureStopping(functionMode: FunctionMode) = dispatch {
            if (_state.value.functionMode != functionMode || !_state.value.isWorking) return@dispatch
            statusRevision++
            _state.update { it.copy(canStop = false) }
        }

        override fun onCaptureFinish(functionMode: FunctionMode, filePaths: List<String>) = dispatch {
            if (_state.value.functionMode == functionMode) finished()
            com.insta360lite.app.core.media.MediaLibrary.onCaptured(filePaths)
            emitSync(if (filePaths.isEmpty()) "Capture finished" else "Saved ${filePaths.size} file(s) to camera")
            scope.launch {
                delay(1200)
                if (listener === this@Status) refreshRemaining()
            }
        }

        override fun onCaptureError(functionMode: FunctionMode, throwable: Throwable) = dispatch {
            if (_state.value.isWorking && _state.value.functionMode != functionMode) return@dispatch
            // Ignore teardown noise only when no shutter request or active capture can be affected.
            if (SystemClock.elapsedRealtime() - lastSwitchAt < 2500 && lastShutterAt < lastSwitchAt &&
                !_state.value.isWorking && !_state.value.commandPending) return@dispatch
            finished()
            emitSync("Capture error: ${cleanErr(throwable.message)}")
        }

        override fun onCaptureTimeChanged(functionMode: FunctionMode, captureTime: Long) = dispatch {
            _state.update { it.progress(functionMode, seconds = captureTime) }
        }

        override fun onCaptureCountChanged(functionMode: FunctionMode, captureCount: Int) = dispatch {
            _state.update { it.progress(functionMode, count = captureCount) }
        }

        override fun onCaptureSubStatusChanged(functionMode: FunctionMode, subStatus: CameraCaptureStatus.SubStatus) = Unit
    }

    private fun finished() {
        statusRevision++
        _state.update { it.copy(isWorking = false, canStop = false, recordSeconds = 0, photoCount = 0) }
        gpsJob?.cancel()
    }

    fun attach() {
        val cap = CameraSdk.currentDevice()?.capture ?: return
        if (registered === cap) return
        detach()
        registered = cap
        setPreparingPreview(true)
        val next = Status()
        listener = next
        runCatching { cap.registerCaptureStatusListener(next) }
        scope.launch { refreshParams(sync = false) }
        CameraSdk.appContext()?.let { GpsTracker.startUpdates(it) }
    }

    internal fun setPreparingPreview(busy: Boolean) {
        if (registered != null) _state.update { it.copy(preparingPreview = busy) }
    }

    fun detach() {
        val previous = listener
        listener = null
        if (previous != null) runCatching { registered?.unregisterCaptureStatusListener(previous) }
        registered = null
        scope.coroutineContext.cancelChildren()
        lastSwitchAt = 0L
        lastShutterAt = 0L
        gpsJob = null
        refreshJob = null
        _state.value = CaptureUiState()
        if (!GpsTracker.state.value.tracking) GpsTracker.stopUpdates()
    }

    private fun startGpsUpdates() {
        if (gpsJob?.isActive == true) return
        gpsJob = scope.launch {
            while (isActive) {
                val info = GpsTracker.currentGpsInfo()
                if (info != null) runCatching { registered?.setGpsInfo(info) }
                delay(1000L)
            }
        }
    }

    private fun cleanErr(msg: String?): String {
        val s = msg.orEmpty().replace(Regex("[A-Za-z0-9_.]+Exception:?\\s*"), "").trim()
        return if (s.length > 80) s.take(80) else s.ifBlank { "please retry" }
    }

    private fun emitSync(msg: String) { _events.tryEmit(msg) }

    fun shutter() {
        val cap = registered ?: return
        val state = _state.value
        if (!state.canShoot) return
        if (!state.loadingParams) refreshJob?.cancel()
        val beforeCheck = ++statusRevision
        _state.update { it.copy(commandPending = true) }
        scope.launch {
            try {
                val since = SystemClock.elapsedRealtime() - lastSwitchAt
                if (lastSwitchAt > 0 && since < 2500L && !state.canStop) delay(2500L - since)
                ensureActive()
                if (registered !== cap || state.functionMode != _state.value.functionMode || (!state.canStop && PreviewController.isSwitching)) {
                    emitSync("Camera is switching modes. Try again.")
                    return@launch
                }
                if (statusRevision != beforeCheck) return@launch
                val working = withTimeout(5000L) { cap.isWorking() }
                if (registered !== cap || state.functionMode != _state.value.functionMode || statusRevision != beforeCheck) return@launch
                if (state.canStop && !working) {
                    finished()
                    return@launch
                }
                // Never turn a delayed start tap into a stop command (or vice versa).
                if (!state.canStop && working) {
                    _state.update { it.copy(isWorking = true, canStop = it.functionMode.hasManualStop()) }
                    return@launch
                }
                lastShutterAt = SystemClock.elapsedRealtime()
                withTimeout(15_000) {
                    if (state.canStop) cap.stopCapture(GpsTracker.currentGpsInfo())
                    else cap.startCapture(GpsTracker.currentGpsInfo())
                }
                if (state.functionMode.hasManualStop()) {
                    val revision = statusRevision
                    val stillWorking = withTimeout(5000L) { cap.isWorking() }
                    if (registered !== cap || state.functionMode != _state.value.functionMode || statusRevision != revision) return@launch
                    if (!stillWorking && state.canStop) finished()
                    else if (stillWorking && !state.canStop) {
                        _state.update { it.copy(isWorking = true, canStop = true) }
                        startGpsUpdates()
                    }
                    if (stillWorking == state.canStop) scheduleParamRefresh(1200L)
                }
            } catch (_: TimeoutCancellationException) {
                emitSync("Camera command timed out. Check the camera.")
                scheduleParamRefresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emitSync("Capture error: ${cleanErr(e.message)}")
                scheduleParamRefresh()
            } finally {
                if (registered === cap) _state.update { it.copy(commandPending = false) }
            }
        }
    }

    private fun scheduleParamRefresh(delayMs: Long = 500L) {
        refreshJob?.cancel()
        refreshJob = scope.launch { delay(delayMs); refreshParams() }
    }

    fun switchFunctionMode(fm: FunctionMode) {
        val state = _state.value
        if (fm == state.functionMode || fm !in state.supportedModes || !state.adjustable) return
        refreshJob?.cancel()
        lastSwitchAt = SystemClock.elapsedRealtime()
        _state.value = state.copy(loadingParams = true)
        PreviewController.switchMode(fm)
    }

    fun selectLens(sensor: SensorMode) {
        val state = _state.value
        if (sensor == state.lens || sensor !in state.supportedLenses || !state.adjustable) return
        refreshJob?.cancel()
        lastSwitchAt = SystemClock.elapsedRealtime()
        _state.value = state.copy(loadingParams = true)
        PreviewController.switchLensSensor(sensor)
    }

    internal fun switchFinished(success: Boolean) {
        if (registered == null) return
        if (!success) emitSync("Not available in current mode")
        scheduleParamRefresh(100L)
    }

    fun flipLens() {
        val state = _state.value
        val target = when (state.lens) {
            SensorMode.REAR -> SensorMode.FRONT
            SensorMode.FRONT -> SensorMode.REAR
            else -> SensorMode.REAR
        }
        val next = target.takeIf { it in state.supportedLenses } ?: state.supportedLenses.firstOrNull { it != state.lens }
        next?.let(::selectLens)
    }

    fun selectOption(row: CaptureOption, value: Any) {
        if (row !in _state.value.options || value !in row.values || row.current == value) return
        writeParam { cap ->
            @Suppress("UNCHECKED_CAST")
            val param = cap.availableParams().firstOrNull { it.getName() == row.key } as? CameraParam<Any>
            if (param == null || value !in param.getSupported().getOrNull().orEmpty()) {
                Result.failure(IllegalArgumentException(row.key))
            } else param.setValue(value)
        }
    }

    fun cycleOption(key: String) {
        val row = _state.value.option(key) ?: return
        selectOption(row, row.values[(row.values.indexOf(row.current) + 1) % row.values.size])
    }

    private fun deviceCoreOf(cap: Any): com.arashivision.sdk.camera.core.DeviceCore? = runCatching {
        val svc = cap.javaClass.superclass ?: return@runCatching null
        val m = svc.declaredMethods.firstOrNull { it.name == "getCamera" }
            ?: cap.javaClass.methods.firstOrNull { it.name == "getCamera" }
        m?.isAccessible = true
        m?.invoke(cap) as? com.arashivision.sdk.camera.core.DeviceCore
    }.getOrNull()

    private class HorizonApi(
        val core: Any,
        val optType: Any,
        val onVal: Any,
        val offVal: Any,
        val getMethod: Method,
        val getTarget: Any,
        val setMethod: Method,
    )

    private fun findHorizonApi(): HorizonApi? = runCatching {
        val cam = CameraSdk.currentDevice() ?: return null
        val core = deviceCoreOf(cam.capture) ?: return null
        val optCls = Class.forName("insta360.messages.PhotographyOptionType")
        val enumCls = Class.forName("insta360.messages.PhotographyOptions\$FlowStateHorizonType")
        val optType = optCls.enumConstants.orEmpty().first { (it as Enum<*>).name == "FLOWSTATE_HORIZON_ENABLE" }
        val onVal = enumCls.enumConstants.orEmpty().first { (it as Enum<*>).name == "FLOW_STATE_HORIZON_ENABLE" }
        val offVal = enumCls.enumConstants.orEmpty().first { (it as Enum<*>).name == "FLOW_STATE_HORIZON_DISABLE" }

        val field = core.javaClass.declaredFields.firstOrNull { it.name == "photographyOptionDelegate" }
        val target: Any = if (field != null) {
            field.isAccessible = true
            field.get(core) ?: core
        } else core
        val getM = (target.javaClass.declaredMethods + target.javaClass.methods).first {
            it.name == "getPhotographyOption" && it.parameterTypes.size == 2
        }.apply { isAccessible = true }
        val setM = core.javaClass.methods.first {
            it.name.startsWith("setPhotographyOptions") && it.parameterTypes.size == 3
        }.apply { isAccessible = true }
        HorizonApi(core, optType, onVal, offVal, getM, target, setM)
    }.getOrElse {
        Log.w("CaptureStab", "horizon API init failed: ${it.message}")
        null
    }

    private suspend fun callSuspend(m: Method, target: Any, vararg args: Any?): Any? =
        suspendCoroutineUninterceptedOrReturn { cont -> m.invoke(target, *args, cont) }

    private fun readHorizonFromCache(api: HorizonApi, fm: FunctionMode): Boolean? = runCatching {
        when (api.getMethod.invoke(api.getTarget, fm, api.optType)) {
            api.onVal -> true
            api.offVal -> false
            else -> null
        }
    }.getOrNull()

    fun toggleHorizon() {
        setHorizonOn(!_state.value.horizonOn)
    }

    private fun setHorizonOn(targetOn: Boolean) {
        val state = _state.value
        if (!state.horizonSupported || targetOn == state.horizonOn) return
        writeParam {
            val api = findHorizonApi() ?: error("Horizon lock unavailable")
            val desired = if (targetOn) api.onVal else api.offVal
            val result = callSuspend(api.setMethod, api.core, state.functionMode, mapOf(api.optType to desired))
            (result as? Result<*>)?.getOrThrow()
            Result.success(Unit)
        }
    }

    fun setPhotoSize(size: PhotoSize) {
        if (size in _state.value.photoSizeOptions && size != _state.value.photoSize) {
            writeParam { it.photoSizeId.setValue(size) }
        }
    }

    fun setPhotoResolution(res: PhotoResolution) {
        if (res in _state.value.photoResOptions && res != _state.value.photoRes) {
            writeParam { it.photoResolution.setValue(res) }
        }
    }

    fun setVideoResolution(res: RecordResolution) {
        if (res in _state.value.videoResOptions && res != _state.value.videoRes) {
            writeParam(rebuild = true) { it.videoResolution.setValue(res) }
        }
    }

    private fun writeParam(rebuild: Boolean = false, block: suspend (CameraCapture) -> Result<Unit>) {
        val cap = registered ?: return
        if (!_state.value.adjustable || PreviewController.isSwitching) return
        refreshJob?.cancel()
        _state.update { it.copy(loadingParams = true) }
        scope.launch {
            try {
                paramMutex.withLock {
                    if (registered !== cap || _state.value.isWorking) return@launch
                    val revision = statusRevision
                    if (withTimeout(5000L) { cap.isWorking() } || revision != statusRevision || registered !== cap) return@launch
                    withTimeout(12_000) {
                        block(cap).getOrThrow()
                        delay(if (rebuild) 700L else 450L)
                    }
                    if (rebuild) PreviewController.rebuildPlayer()
                }
            } catch (_: TimeoutCancellationException) {
                emitSync("Camera command timed out. Check the camera.")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emitSync("Not available in current mode")
            } finally {
                if (registered === cap && isActive) refreshParams()
            }
        }
    }

    fun refreshRemaining() {
        val cap = registered ?: return
        val mode = _state.value.functionMode
        if (!mode.canCapture()) return
        scope.launch {
            val count = withTimeoutOrNull(4000L) { optional { cap.fetchRemaining(mode).getOrNull() } }
                ?: optional { cap.getRemaining(mode).getOrNull() }
            if (registered === cap && mode == _state.value.functionMode) {
                _state.update { it.copy(remaining = count?.takeIf { n -> n >= 0 }) }
            }
        }
    }

    fun refresh() {
        if (_state.value.adjustable && !PreviewController.isSwitching) scheduleParamRefresh(0)
    }

    // Some camera/firmware combinations implement only a subset of the typed parameters.
    private suspend fun <T> optional(read: suspend () -> T?): T? = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    internal suspend fun refreshParams(sync: Boolean = true) {
        val cap = registered ?: return
        paramMutex.withLock {
            if (registered !== cap) return
            val revision = statusRevision
            _state.update { it.copy(loadingParams = true) }
            try {
                if (sync) withTimeoutOrNull(10_000L) { optional { cap.syncAllParams() } }
                withTimeout(12_000L) {
                    val current = optional { cap.functionMode.getValue().getOrNull() } ?: FunctionMode.NONE
                    val modes = optional { cap.functionMode.getSupported().getOrNull() }.orEmpty()
                        .filter { it.canCapture() }.distinct()
                    val lenses = optional { cap.lensType.getSupported().getOrNull() }.orEmpty()
                        .filter { it != SensorMode.UNKNOWN }.distinct()
                    val lens = optional { cap.lensType.getValue().getOrNull() } ?: SensorMode.UNKNOWN
                    val photo = current.functionType == FunctionType.PHOTO
                    val photoRes = if (photo) optional { cap.photoResolution.getValue().getOrNull() } else null
                    val photoOpts = if (photo) optional { cap.photoResolution.getSupported().getOrNull() } else null
                    val size = if (photo) optional { cap.photoSizeId.getValue().getOrNull() } else null
                    val sizeOpts = if (photo) optional { cap.photoSizeId.getSupported().getOrNull() } else null
                    val videoRes = if (!photo) optional { cap.videoResolution.getValue().getOrNull() } else null
                    val videoOpts = if (!photo) optional { cap.videoResolution.getSupported().getOrNull() } else null
                    val horizon = if (!photo) findHorizonApi()?.let { readHorizonFromCache(it, current) } else null
                    val options = optional { cap.readOptions() }.orEmpty()
                    val remaining = optional { cap.getRemaining(current).getOrNull() }
                    val working = optional { cap.isWorking() } ?: _state.value.isWorking
                    ensureActive()
                    if (registered !== cap) return@withTimeout
                    val statusChanged = revision != statusRevision
                    if (statusChanged && current != _state.value.functionMode) return@withTimeout
                    _state.update { it.withCaptureSnapshot(current, working, statusChanged).copy(
                        supportedModes = modes,
                        lens = lens,
                        supportedLenses = lenses,
                        options = options,
                        photoRes = photoRes?.takeUnless { r -> r == PhotoResolution.UNKNOWN },
                        photoResOptions = photoOpts.orEmpty().filter { r -> r != PhotoResolution.UNKNOWN }.distinct(),
                        photoSize = size?.takeUnless { s -> s == PhotoSize.UNKNOWN },
                        photoSizeOptions = sizeOpts.orEmpty().filter { s -> s != PhotoSize.UNKNOWN }.distinct(),
                        horizonOn = horizon == true,
                        horizonSupported = horizon != null,
                        videoRes = videoRes?.takeUnless { r -> r == RecordResolution.UNKNOWN },
                        videoResOptions = videoOpts.orEmpty().filter { r -> r.width > 0 && r.height > 0 && r.fps > 0 }.distinct(),
                        remaining = remaining?.takeIf { n -> n >= 0 },
                    ) }
                    if (_state.value.canStop) startGpsUpdates() else gpsJob?.cancel()
                }
            } catch (_: TimeoutCancellationException) {
                emitSync("Could not read camera settings")
            } finally {
                if (registered === cap) _state.update { it.copy(loadingParams = false) }
            }
        }
    }
}
