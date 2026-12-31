package com.insta360lite.app.core.sdk

import android.util.Log
import com.arashivision.sdk.camera.api.param.CameraParam
import com.arashivision.sdk.camera.api.param.listener.CaptureStatusListener
import com.arashivision.sdk.camera.core.model.FunctionMode
import com.arashivision.sdk.camera.core.model.capture.CameraCaptureStatus
import com.arashivision.sdk.camera.core.model.option.SensorMode
import com.arashivision.sdk.camera.core.model.photography.ExposureMode
import com.arashivision.sdk.camera.core.model.photography.FlowStateLevel
import com.arashivision.sdk.camera.core.model.photography.FovType
import com.arashivision.sdk.camera.core.model.photography.PhotoResolution
import com.arashivision.sdk.camera.core.model.photography.PhotoSize
import com.arashivision.sdk.camera.core.model.photography.RecordResolution
import com.arashivision.sdk.camera.core.model.photography.VideoGammaMode
import com.insta360lite.app.core.location.GpsTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import java.lang.reflect.Method
import kotlin.math.roundToInt

data class CaptureUiState(
    val modeLabel: String = "Photo",
    val functionMode: FunctionMode = FunctionMode.PHOTO_NORMAL,
    val supportedModes: List<FunctionMode> = emptyList(),
    val lens: SensorMode = SensorMode.REAR,
    val supportedLenses: List<SensorMode> = emptyList(),
    val isRecording: Boolean = false,
    val isWorking: Boolean = false,
    val recordSeconds: Long = 0L,
    val photoCount: Int = 0,
    val selfTimer: Int = 0,
    val selfTimerOptions: List<Int> = listOf(0, 3, 5, 10),
    val exposureAuto: Boolean = true,
    val ev: Double = 0.0,
    val evOptions: List<Double> = emptyList(),
    val wb: Int = 5500,
    val wbOptions: List<Int> = emptyList(),
    val iso: Int = 100,
    val isoOptions: List<Int> = emptyList(),
    val shutterLabel: String = "",
    val fov: FovType = FovType.LINEAR,
    val fovOptions: List<FovType> = emptyList(),
    val colorMode: VideoGammaMode = VideoGammaMode.STANDARD,
    val colorOptions: List<VideoGammaMode> = emptyList(),
    val stabLevel: FlowStateLevel = FlowStateLevel.STANDARD,
    val stabOptions: List<FlowStateLevel> = emptyList(),
    val splicingOn: Boolean? = null,
    val photoRes: PhotoResolution? = null,
    val photoResOptions: List<PhotoResolution> = emptyList(),
    val photoResW: Int = 0,
    val photoResH: Int = 0,
    val photoSize: PhotoSize? = null,
    val photoSizeOptions: List<PhotoSize> = emptyList(),
    val stabUsesCv5: Boolean = false,
    val horizonOn: Boolean = false,
    val horizonSupported: Boolean = false,
    val videoRes: RecordResolution? = null,
    val videoResOptions: List<RecordResolution> = emptyList(),
    val photoResLabel: String = "",
    val hdrOn: Boolean = false,
    val remaining: Int? = null,
    val loadingParams: Boolean = false,
) {
    val isPhoto: Boolean get() = functionMode.name.startsWith("PHOTO")

    val fovLabel: String get() = if (lens == SensorMode.ALL) "360°" else when (fov) {
        FovType.LINEAR -> "LINEAR"
        FovType.WIDE -> "WIDE"
        FovType.ULTRAWIDE -> "ULTRA"
        FovType.NARROW -> "NARROW"
        FovType.MEGA_VIEW -> "MEGA"
        FovType.DE_WARP -> "DEWARP"
        FovType.LINEAR_PLUS -> "LIN+"
        else -> fov.name.replace('_', ' ').take(8)
    }

    val videoResShortLabel: String get() {
        val r = videoRes ?: return "4K 60"
        val kLabel = when {
            r.height >= 3600 || r.width >= 7000 -> "8K"
            r.height >= 2100 || r.width >= 3800 -> "4K"
            r.height >= 1400 || r.width >= 2700 -> "2.7K"
            r.height >= 1000 || r.width >= 1900 -> "2K"
            else -> "${r.height}P"
        }
        return "$kLabel ${r.fps}"
    }
}

object CaptureController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(CaptureUiState())
    val state: StateFlow<CaptureUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events

    private var attached = false
    private var gpsJob: Job? = null
    private var tickJob: Job? = null
    private var registeredCap: Any? = null

    fun modeLabelFor(fm: FunctionMode): String = when (fm) {
        FunctionMode.PHOTO_NORMAL -> "Photo"
        FunctionMode.VIDEO_NORMAL -> "Video"
        FunctionMode.VIDEO_PURE -> "PureVideo"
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
        else -> fm.name.lowercase().split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }
    }

    private val statusListener = object : CaptureStatusListener {
        override fun onCaptureStarting(functionMode: FunctionMode) {
            _state.value = _state.value.copy(isWorking = true)
        }

        override fun onCaptureWorking(functionMode: FunctionMode) {
            _state.value = _state.value.copy(isWorking = true, isRecording = functionMode.name.startsWith("VIDEO"), recordSeconds = 0L)
            startRecordingTickers()
        }

        override fun onCaptureStopping(functionMode: FunctionMode) {}

        override fun onCaptureFinish(functionMode: FunctionMode, files: List<String>) {
            _state.value = _state.value.copy(isWorking = false, isRecording = false, recordSeconds = 0L, photoCount = 0)
            stopRecordingTickers()
            scope.launch { emitMsg("Saved ${files.size} file(s) to camera") }
            scope.launch { delay(1500); refreshRemaining() }
        }

        override fun onCaptureError(functionMode: FunctionMode, throwable: Throwable) {
            _state.value = _state.value.copy(isWorking = false, isRecording = false)
            stopRecordingTickers()
            android.util.Log.w("CaptureController", "onCaptureError mode=$functionMode msg=${throwable.message}")
            // Switching lens/mode tears down pipelines and often triggers transient SDK errors; suppress those.
            if (System.currentTimeMillis() - lastSwitchAt < 8_000L) return
            emitThrottledError("Capture error: ${cleanErr(throwable.message)}")
        }

        override fun onCaptureTimeChanged(functionMode: FunctionMode, captureTime: Long) {
            _state.value = _state.value.copy(recordSeconds = captureTime, isRecording = true, isWorking = true)
        }

        override fun onCaptureCountChanged(functionMode: FunctionMode, count: Int) {
            _state.value = _state.value.copy(photoCount = count)
        }

        override fun onCaptureSubStatusChanged(functionMode: FunctionMode, subStatus: CameraCaptureStatus.SubStatus) {}
    }

    fun attach() {
        if (attached) return
        attached = true
        val cam = CameraSdk.currentDevice() ?: return
        runCatching { cam.capture.registerCaptureStatusListener(statusListener) }
        registeredCap = cam.capture
        scope.launch { refreshParams() }
        CameraSdk.appContext()?.let { GpsTracker.startUpdates(it) }
    }

    fun detach() {
        if (!attached) return
        attached = false
        runCatching { (registeredCap as? com.arashivision.sdk.camera.api.CameraCapture)?.unregisterCaptureStatusListener(statusListener) }
        registeredCap = null
        stopRecordingTickers()
    }

    private fun startRecordingTickers() {
        gpsJob?.cancel()
        tickJob?.cancel()
        gpsJob = scope.launch {
            while (true) {
                val cam = CameraSdk.currentDevice()
                val g = GpsTracker.currentGpsInfo()
                if (cam != null && g != null) runCatching { cam.capture.setGpsInfo(g) }
                delay(1000L)
            }
        }
        tickJob = scope.launch {
            while (true) {
                GpsTracker.tickDuration()
                delay(500L)
            }
        }
    }

    private fun stopRecordingTickers() {
        gpsJob?.cancel(); gpsJob = null
        tickJob?.cancel(); tickJob = null
    }

    private suspend fun emitMsg(msg: String) { _events.emit(msg) }

    private fun cleanErr(msg: String?): String {
        val s = msg.orEmpty().replace(Regex("[A-Za-z0-9_.]+Exception:?\\s*"), "").trim()
        return if (s.length > 80) s.take(80) else s.ifBlank { "please retry" }
    }

    private fun emitThrottledError(msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastErrToastAt.get() < 5_000L) return
        lastErrToastAt.set(now)
        emitSync(msg)
    }

    fun shutter() {
        val cam = CameraSdk.currentDevice() ?: run { emitSync("Connect a camera first"); return }
        val st = _state.value
        if (!shutterInFlight.compareAndSet(false, true)) return
        scope.launch {
            try {
                // Give an in-progress lens/mode switch a moment to settle before firing.
                val sinceSwitch = System.currentTimeMillis() - lastSwitchAt
                if (sinceSwitch < 2_500L) delay(2_500L - sinceSwitch)
                val working = runCatching { cam.capture.isWorking() }.getOrDefault(st.isRecording)
                if (st.isPhoto) {
                    if (st.isWorking || runCatching { cam.capture.isWorking() }.getOrDefault(false)) return@launch
                    var res = runCatching { cam.capture.startCapture(GpsTracker.currentGpsInfo()) }
                    if (res.isFailure) {
                        delay(800L)
                        if (!runCatching { cam.capture.isWorking() }.getOrDefault(false)) {
                            res = runCatching { cam.capture.startCapture(GpsTracker.currentGpsInfo()) }
                        } else return@launch
                    }
                    res.onFailure {
                        android.util.Log.w("CaptureController", "photo start failed: ${it.message}")
                        emitThrottledError("Photo failed: ${cleanErr(it.message)}")
                    }
                } else {
                    if (working || st.isRecording) {
                        runCatching { cam.capture.stopCapture(GpsTracker.currentGpsInfo()) }
                            .onFailure {
                                android.util.Log.w("CaptureController", "stop failed: ${it.message}")
                                emitThrottledError("Stop failed: ${cleanErr(it.message)}")
                            }
                    } else {
                        runCatching { cam.capture.startCapture(GpsTracker.currentGpsInfo()) }
                            .onFailure {
                                android.util.Log.w("CaptureController", "record start failed: ${it.message}")
                                emitThrottledError("Record failed: ${cleanErr(it.message)}")
                            }
                    }
                }
            } catch (t: Throwable) {
                android.util.Log.w("CaptureController", "shutter error: ${t.message}")
            } finally {
                shutterInFlight.set(false)
            }
        }
    }

    private fun emitSync(msg: String) { scope.launch { _events.emit(msg) } }

    fun switchModeLabel(label: String) {
        val fm = when (label) {
            "Photo" -> FunctionMode.PHOTO_NORMAL
            "Video" -> FunctionMode.VIDEO_NORMAL
            "PureVideo" -> FunctionMode.VIDEO_PURE
            "Loop Recording" -> FunctionMode.VIDEO_LOOP_RECORDING
            "HDR Photo" -> FunctionMode.PHOTO_HDR
            "Burst" -> FunctionMode.PHOTO_BURST
            "Interval" -> FunctionMode.PHOTO_INTERVAL
            "Timelapse" -> FunctionMode.VIDEO_TIMELAPSE
            "TimeShift" -> FunctionMode.VIDEO_TIMESHIFT
            "Bullet Time" -> FunctionMode.VIDEO_BULLET_TIME
            "Slow Motion" -> FunctionMode.VIDEO_SLOW_MOTION
            "Starlapse" -> FunctionMode.PHOTO_STARLAPSE
            "Night Photo" -> FunctionMode.PHOTO_NIGHT
            else -> FunctionMode.PHOTO_NORMAL
        }
        switchFunctionMode(fm)
    }

    private var delayedRefreshJob: kotlinx.coroutines.Job? = null
    private val refreshMutex = kotlinx.coroutines.sync.Mutex()
    @Volatile private var lastSwitchAt = 0L
    private val shutterInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    private val lastErrToastAt = java.util.concurrent.atomic.AtomicLong(0L)

    private fun scheduleParamRefresh(delayMs: Long = 1800L) {
        delayedRefreshJob?.cancel()
        delayedRefreshJob = scope.launch {
            delay(delayMs)
            refreshParams()
        }
    }

    fun switchFunctionMode(fm: FunctionMode) {
        if (fm == _state.value.functionMode) return
        lastSwitchAt = System.currentTimeMillis()
        _state.value = _state.value.copy(functionMode = fm, modeLabel = modeLabelFor(fm), isRecording = false, isWorking = false)
        PreviewController.switchMode(fm)
        scheduleParamRefresh()
    }

    fun selectLens(sensor: SensorMode) {
        if (sensor == _state.value.lens) return
        val supported = _state.value.supportedLenses.filter { it != SensorMode.UNKNOWN }
        if (supported.isNotEmpty() && sensor !in supported) return
        lastSwitchAt = System.currentTimeMillis()
        _state.value = _state.value.copy(lens = sensor)
        PreviewController.switchLensSensor(sensor)
        scheduleParamRefresh()
    }

    fun flipLens() {
        val st = _state.value
        val opts = st.supportedLenses.filter { it != SensorMode.UNKNOWN }.distinct()
        if (opts.size < 2) return
        val target = when (st.lens) {
            SensorMode.REAR -> opts.firstOrNull { it == SensorMode.FRONT }
                ?: opts.firstOrNull { it == SensorMode.ALL }
                ?: opts.first { it != st.lens }
            SensorMode.FRONT -> opts.firstOrNull { it == SensorMode.REAR }
                ?: opts.firstOrNull { it == SensorMode.ALL }
                ?: opts.first { it != st.lens }
            else -> opts.firstOrNull { it == SensorMode.REAR }
                ?: opts.firstOrNull { it == SensorMode.FRONT }
                ?: opts.first { it != st.lens }
        }
        selectLens(target)
    }

    fun setSelfTimer(sec: Int) {
        _state.value = _state.value.copy(selfTimer = sec)
        writeParam { it.photographySelfTimer.setValue(sec) }
    }

    fun setExposureAuto(auto: Boolean) {
        _state.value = _state.value.copy(exposureAuto = auto)
        scope.launch {
            val cam = CameraSdk.currentDevice() ?: return@launch
            runCatching { cam.capture.exposureProgram.setValue(if (auto) ExposureMode.AUTO else ExposureMode.MANUAL) }
            delay(600L)
            refreshParams()
        }
    }

    fun setEv(v: Double) {
        _state.value = _state.value.copy(ev = v)
        writeParam { it.exposureBias.setValue(v) }
    }

    fun setWb(v: Int) {
        _state.value = _state.value.copy(wb = v)
        writeParam { it.whiteBalance.setValue(v) }
    }

    fun setIso(v: Int) {
        _state.value = _state.value.copy(iso = v)
        writeParam { it.exposureISO.setValue(v) }
    }

    fun setFov(fov: FovType) {
        _state.value = _state.value.copy(fov = fov)
        writeParam { it.fovType.setValue(fov) }
    }

    fun cycleFov() {
        val opts = _state.value.fovOptions
        if (opts.isEmpty()) {
            scope.launch { emitMsg("FOV unavailable in current mode") }
            return
        }
        val next = opts[(opts.indexOf(_state.value.fov) + 1).floorMod(opts.size)]
        setFov(next)
    }

    private fun Int.floorMod(m: Int) = ((this % m) + m) % m

    fun setColorMode(mode: VideoGammaMode) {
        _state.value = _state.value.copy(colorMode = mode)
        writeParam { it.colorMode.setValue(mode) }
    }

    fun setStabLevel(lvl: FlowStateLevel) {
        val cam = CameraSdk.currentDevice() ?: return
        _state.value = _state.value.copy(stabLevel = lvl)
        scope.launch {
            val r = runCatching { cam.capture.flowStateLevel.setValue(lvl) }.getOrNull()
            if (r == null || r.isFailure) emitMsg("Stabilization level unavailable in current mode")
            delay(500L)
            refreshParams()
        }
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
        val fetchMethod: Method,
    )

    private fun findHorizonApi(): HorizonApi? = runCatching {
        val cam = CameraSdk.currentDevice() ?: return null
        val core = deviceCoreOf(cam.capture) ?: return null
        val optCls = Class.forName("insta360.messages.PhotographyOptionType")
        val enumCls = Class.forName("insta360.messages.PhotographyOptions\$FlowStateHorizonType")
        val optType = optCls.enumConstants.first { (it as Enum<*>).name == "FLOWSTATE_HORIZON_ENABLE" }
        val onVal = enumCls.enumConstants.first { (it as Enum<*>).name == "FLOW_STATE_HORIZON_ENABLE" }
        val offVal = enumCls.enumConstants.first { (it as Enum<*>).name == "FLOW_STATE_HORIZON_DISABLE" }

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
        val fetchM = core.javaClass.methods.first {
            it.name.startsWith("fetchPhotographyOptions") && it.parameterTypes.size == 3
        }.apply { isAccessible = true }
        HorizonApi(core, optType, onVal, offVal, getM, target, setM, fetchM)
    }.getOrElse {
        Log.w("CaptureStab", "horizon API init failed: ${it.message}")
        null
    }

    private suspend fun callSuspend(m: Method, target: Any, vararg args: Any?): Any? =
        suspendCoroutineUninterceptedOrReturn { cont -> m.invoke(target, *args, cont) }

    private fun readHorizonFromCache(api: HorizonApi, fm: FunctionMode): Boolean? = runCatching {
        api.getMethod.invoke(api.getTarget, fm, api.optType)?.let { (it as Enum<*>).name == "FLOW_STATE_HORIZON_ENABLE" }
    }.getOrNull()

    fun toggleHorizon() {
        setHorizonOn(!_state.value.horizonOn)
    }

    fun setHorizonOn(targetOn: Boolean) {
        if (targetOn == _state.value.horizonOn) return
        val fm = _state.value.functionMode
        _state.value = _state.value.copy(horizonOn = targetOn)
        scope.launch {
            val api = findHorizonApi()
            if (api == null) {
                _state.value = _state.value.copy(horizonOn = !targetOn)
                emitMsg("Horizon lock unavailable")
                return@launch
            }
            runCatching {
                val enumVal = if (targetOn) api.onVal else api.offVal
                val res = callSuspend(api.setMethod, api.core, fm, mapOf(api.optType to enumVal)) as? Result<*>
                val ok = res?.isSuccess == true
                Log.d("CaptureStab", "setFlowStateHorizon(${if (targetOn) "ENABLE" else "DISABLE"}) success=$ok err=${res?.exceptionOrNull()?.message}")
                if (!ok) emitMsg("Horizon lock unavailable in current mode")
                delay(450L)
            }.onFailure {
                Log.w("CaptureStab", "setFlowStateHorizon exception: ${it.message}")
                emitMsg("Horizon lock unavailable in current mode")
            }
            refreshParams()
        }
    }

    fun setPhotoSize(ps: PhotoSize) {
        _state.value = _state.value.copy(photoSize = ps)
        scope.launch {
            val cam = CameraSdk.currentDevice() ?: return@launch
            val r = runCatching { cam.capture.photoSizeId.setValue(ps) }.getOrNull()
            Log.d("CaptureParam", "setPhotoSize($ps) ok=${r?.isSuccess}")
            if (r == null || r.isFailure) emitMsg("Aspect ratio unavailable in current mode")
            delay(500L)
            refreshParams()
        }
    }

    fun setHdrOn(on: Boolean) {
        _state.value = _state.value.copy(hdrOn = on)
        writeParam { it.hdrSwitch.setValue(on) }
    }

    fun setVideoResolution(res: RecordResolution, restartStream: Boolean = false) {
        _state.value = _state.value.copy(videoRes = res)
        scope.launch {
            val cam = CameraSdk.currentDevice() ?: return@launch
            val r = runCatching { cam.capture.videoResolution.setValue(res) }
            if (r.isFailure) emitMsg("Resolution failed: ${r.exceptionOrNull()?.message}")
            delay(700L)
            refreshParams()
            if (restartStream) PreviewController.restartStream() else PreviewController.rebuildPlayer()
        }
    }

    fun setPhotoResolution(res: PhotoResolution) {
        val m = Regex("""RES_(\d+)_(\d+)""").find(res.name)
        _state.value = _state.value.copy(
            photoRes = res,
            photoResLabel = photoResLabel(res.name),
            photoResW = m?.groupValues?.get(1)?.toIntOrNull() ?: 0,
            photoResH = m?.groupValues?.get(2)?.toIntOrNull() ?: 0,
        )
        scope.launch {
            val cam = CameraSdk.currentDevice() ?: return@launch
            val r = runCatching { cam.capture.photoResolution.setValue(res) }.getOrNull()
            Log.d("CaptureParam", "setPhotoResolution($res) ok=${r?.isSuccess}")
            if (r == null || r.isFailure) emitMsg("Photo size unavailable in current mode")
            delay(500L)
            refreshParams()
        }
    }

    private fun writeParam(block: suspend (com.arashivision.sdk.camera.api.CameraCapture) -> Result<Unit>) {
        val cam = CameraSdk.currentDevice() ?: return
        scope.launch {
            val res = runCatching { block(cam.capture) }.getOrNull()
            if (res == null || res.isFailure) {
                Log.w("CaptureParam", "writeParam failed: ${res?.exceptionOrNull()?.message ?: res?.exceptionOrNull()}")
                emitMsg("Not available in current mode")
                scheduleParamRefresh(500L)
            }
        }
    }

    fun refreshRemaining() {
        val cam = CameraSdk.currentDevice() ?: return
        scope.launch {
            val fm = _state.value.functionMode
            val rem = runCatching { cam.capture.getRemaining(fm).getOrNull() }.getOrNull()
            if (rem != null) _state.value = _state.value.copy(remaining = rem)
        }
    }

    suspend fun refreshParams() {
        refreshMutex.lock()
        try {
        val cam = CameraSdk.currentDevice() ?: return
        _state.value = _state.value.copy(loadingParams = true)
        try {
            withTimeoutOrNull(10_000L) { cam.capture.syncAllParams() }
            val cap = cam.capture
            val fm = cap.functionMode.getValue().getOrNull() ?: FunctionMode.PHOTO_NORMAL
            val supportedModes = cap.functionMode.getSupported().getOrNull().orEmpty().filter { it != FunctionMode.NONE && it != FunctionMode.VIDEO_LIVE }
            val lens = cap.lensType.getValue().getOrNull() ?: SensorMode.REAR
            val supportedLenses = cap.lensType.getSupported().getOrNull().orEmpty().filter { it != SensorMode.UNKNOWN }
            val timer = cap.photographySelfTimer.getValue().getOrNull() ?: 0
            val timerOpts = cap.photographySelfTimer.getSupported().getOrNull().orEmpty().distinct().sorted()
            val expMode = cap.exposureProgram.getValue().getOrNull() ?: ExposureMode.AUTO
            val ev = cap.exposureBias.getValue().getOrNull() ?: 0.0
            val evOpts = cap.exposureBias.getSupported().getOrNull().orEmpty().distinct().sorted()
            val wb = cap.whiteBalance.getValue().getOrNull() ?: 5500
            val wbOpts = cap.whiteBalance.getSupported().getOrNull().orEmpty().distinct().sorted()
            val iso = cap.exposureISO.getValue().getOrNull() ?: 100
            val isoOpts = cap.exposureISO.getSupported().getOrNull().orEmpty().distinct().sorted()
            val shutterPair = cap.exposureShutterSpeed.getValue().getOrNull()
            val shutter = if (shutterPair != null) formatShutter(shutterPair.first, shutterPair.second) else ""
            val fov = cap.fovType.getValue().getOrNull() ?: FovType.LINEAR
            val fovOpts = cap.fovType.getSupported().getOrNull().orEmpty()
            val color = cap.colorMode.getValue().getOrNull() ?: VideoGammaMode.STANDARD
            val colorOpts = cap.colorMode.getSupported().getOrNull().orEmpty()
            val stab = cap.flowStateLevel.getValue().getOrNull() ?: _state.value.stabLevel
            val stabOpts = cap.flowStateLevel.getSupported().getOrNull().orEmpty()
            val splicOn = runCatching { cap.splicingBaseEnable.getValue().getOrNull() }.getOrNull()
            val hApi = findHorizonApi()
            val hOn = if (hApi != null) readHorizonFromCache(hApi, fm) else null
            Log.d("CaptureStab", "fm=$fm lens=$lens stab=$stab rawOpts=$stabOpts splicOn=$splicOn horizonOn=$hOn")
            val vres = cap.videoResolution.getValue().getOrNull()
            val vresOpts = cap.videoResolution.getSupported().getOrNull().orEmpty()
            val photoResObj = runCatching { cap.photoResolution.getValue().getOrNull() }.getOrNull()
            val photoResOpts = runCatching { cap.photoResolution.getSupported().getOrNull().orEmpty() }.getOrDefault(emptyList())
            val pres = photoResObj?.let { photoResLabel(it.name) } ?: ""
            val pm = photoResObj?.let { Regex("""RES_(\d+)_(\d+)""").find(it.name) }
            val photoSizeObj = runCatching { cap.photoSizeId.getValue().getOrNull() }.getOrNull()
            val photoSizeOpts = runCatching { cap.photoSizeId.getSupported().getOrNull().orEmpty() }.getOrDefault(emptyList()).filter { it != PhotoSize.UNKNOWN }
            val hdr = cap.hdrSwitch.getValue().getOrNull() ?: false
            val working = runCatching { cap.isWorking() }.getOrDefault(false)
            val rem = runCatching { cap.getRemaining(fm).getOrNull() }.getOrNull()

            _state.value = _state.value.copy(
                functionMode = fm,
                modeLabel = modeLabelFor(fm),
                supportedModes = supportedModes,
                lens = lens,
                supportedLenses = supportedLenses,
                selfTimer = timer,
                selfTimerOptions = if (timerOpts.isNotEmpty()) timerOpts else _state.value.selfTimerOptions,
                exposureAuto = expMode == ExposureMode.AUTO,
                ev = ev,
                evOptions = evOpts,
                wb = wb,
                wbOptions = wbOpts,
                iso = iso,
                isoOptions = isoOpts,
                shutterLabel = shutter,
                fov = fov,
                fovOptions = fovOpts,
                colorMode = color,
                colorOptions = colorOpts,
                stabLevel = stab,
                stabOptions = stabOpts,
                splicingOn = splicOn,
                photoRes = photoResObj,
                photoResOptions = photoResOpts,
                photoResW = pm?.groupValues?.get(1)?.toIntOrNull() ?: _state.value.photoResW,
                photoResH = pm?.groupValues?.get(2)?.toIntOrNull() ?: _state.value.photoResH,
                photoSize = photoSizeObj ?: _state.value.photoSize,
                photoSizeOptions = photoSizeOpts.ifEmpty { _state.value.photoSizeOptions },
                stabUsesCv5 = false,
                horizonOn = hOn ?: _state.value.horizonOn,
                horizonSupported = hApi != null && hOn != null,
                videoRes = vres,
                videoResOptions = vresOpts,
                photoResLabel = pres,
                hdrOn = hdr,
                isRecording = working && fm.name.startsWith("VIDEO"),
                isWorking = working,
                remaining = rem,
                loadingParams = false,
            )
            CameraSdk.refresh()
        } catch (t: Throwable) {
            _state.value = _state.value.copy(loadingParams = false)
        }
        } finally {
            refreshMutex.unlock()
        }
    }

    private fun formatShutter(a: Double, b: Double): String {
        return when {
            a <= 0 || b <= 0 -> ""
            a == 1.0 -> "1/${b.roundToInt()}"
            b == 1.0 -> "${a.roundToInt()}s"
            b / a >= 1 -> "1/${(b / a).roundToInt()}"
            else -> "%.1fs".format(a / b)
        }
    }

    private fun photoResLabel(raw: String): String {
        val m = Regex("""RES_(\d+)_(\d+)""").find(raw)
        return if (m != null) {
            val w = m.groupValues[1].toInt()
            val h = m.groupValues[2].toInt()
            "${w}×${h} (${(w * h / 1_000_000.0).toInt()}MP)"
        } else raw
    }
}
