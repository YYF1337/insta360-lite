package com.insta360lite.app.core.sdk

import android.app.Application
import android.util.Log
import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import com.arashivision.sdk.camera.api.preview.CameraStreamListener
import com.arashivision.sdk.camera.api.preview.PreviewStreamParamsUpdate
import com.arashivision.sdk.camera.core.model.CameraType
import com.arashivision.sdk.camera.core.model.FunctionMode
import com.arashivision.sdk.camera.core.model.capture.LockScreenState
import com.arashivision.sdk.camera.core.model.option.SensorMode
import com.arashivision.sdk.common.exception.InstaException
import com.arashivision.sdk.common.exception.NativeException
import com.arashivision.sdk.media.api.common.RenderModel
import com.arashivision.sdk.media.api.listener.PlayerViewListener
import com.arashivision.sdk.media.api.params.PreviewParams
import com.arashivision.sdk.media.player.preview.InstaCapturePlayerView
import com.arashivision.sdk.media.core.model.WindowCropInfo as MediaWindowCropInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Real-time camera preview stream -> official Media SDK player pipeline. Mirrors SDK Demo timing. */
object PreviewController {
    private const val TAG = "Insta360LitePreview"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var app: Application? = null
    private var container: FrameLayout? = null
    private var gestureBox: PanoGestureBox? = null
    private var lifecycle: Lifecycle? = null
    private var playerView: InstaCapturePlayerView? = null
    private var started = false
    private var switching = false
    @Volatile private var paramsBusy = false
    private var nonce = 0L
    private var w = 1280
    private var h = 960
    private var fps = 30
    private var targetMode: FunctionMode = FunctionMode.PHOTO_NORMAL
    @Volatile private var isPanoramaLens = false
    private val switchMutex = Mutex()
    @Volatile private var switchReqSeq = 0
    @Volatile private var userDrivenSwitch = false
    private var failRetryCount = 0

    private val _firstFrame = MutableStateFlow(false)
    val firstFrame: StateFlow<Boolean> = _firstFrame

    val previewWidth: Int get() = w
    val previewHeight: Int get() = h
    val previewFps: Int get() = fps

    @Synchronized
    fun attach(container: FrameLayout, lifecycle: Lifecycle, app: Application) {
        this.app = app
        this.container = container
        this.lifecycle = lifecycle
        if (playerView == null || gestureBox == null || gestureBox?.parent != container || playerView?.parent != gestureBox) {
            destroyPlayer()
            ensurePlayer()
        }
        applyAspect()
        container.post {
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                start(app)
            }
        }
    }

    private fun ensurePlayer(): InstaCapturePlayerView? {
        val c = container ?: return null
        val existing = playerView
        if (existing != null && gestureBox != null && existing.parent === gestureBox && gestureBox?.parent === c) return existing

        gestureBox?.let { gb ->
            (gb.parent as? android.view.ViewGroup)?.removeView(gb)
        }
        val box = PanoGestureBox(c.context)
        box.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.CENTER,
        )
        c.addView(box)
        gestureBox = box

        val pv = InstaCapturePlayerView(c.context)
        box.addView(
            pv,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER,
            ),
        )
        lifecycle?.let { pv.setLifecycle(it) }
        playerView = pv
        applyAspect()
        return pv
    }

    private var cachedOnUpdate: java.lang.reflect.Method? = null
    private var cachedCpvField: java.lang.reflect.Field? = null
    private var cachedGcField: java.lang.reflect.Field? = null
    private var cachedDetField: java.lang.reflect.Field? = null

    private fun gestureControllerOf(pv: InstaCapturePlayerView): Pair<Any, java.lang.reflect.Method>? {
        return runCatching {
            val cpvField = cachedCpvField ?: pv.javaClass.getDeclaredField("capturePlayerView").apply { isAccessible = true }.also { cachedCpvField = it }
            val cpv = cpvField.get(pv) ?: return null
            val gcField = cachedGcField ?: cpv.javaClass.getDeclaredField("mGestureController").apply { isAccessible = true }.also { cachedGcField = it }
            var gc = gcField.get(cpv)
            val gcCls = Class.forName("com.arashivision.insta360.basemedia.ui.player.gesture.GestureController")
            val detField = cachedDetField ?: gcCls.getDeclaredField("mGestureDetector").apply { isAccessible = true }.also { cachedDetField = it }
            // destroyRender() -> GestureController.destroy() nulls mGestureDetector and mGestureChangeListener;
            // CapturePlayerView does not recreate it on next prepare(). Rebuild via SDK's own factory methods.
            if (gc == null || detField.get(gc) == null) {
                runCatching {
                    cpv.javaClass.getDeclaredMethod("createController").apply { isAccessible = true }.invoke(cpv)
                    cpv.javaClass.getDeclaredMethod("bindController").apply { isAccessible = true }.invoke(cpv)
                    gc = gcField.get(cpv)
                    Log.d(TAG, "rebuilt SDK GestureController via createController+bindController")
                }.onFailure { Log.w(TAG, "rebuild GestureController failed: ${it.message}") }
                if (gc == null || detField.get(gc) == null) return null
            }
            val m = cachedOnUpdate ?: gcCls.getMethod("onUpdate", MotionEvent::class.java, android.view.View::class.java).also { cachedOnUpdate = it }
            Pair(gc, m)
        }.onFailure { Log.w(TAG, "gestureController lookup failed: ${it.message}") }.getOrNull()
    }

    private fun syncGestureFlags(pano: Boolean) {
        val pv = playerView ?: return
        runCatching {
            pv.setGestureEnabled(pano)
            pv.setGestureHorizontalEnabled(pano)
            pv.setGestureVerticalEnabled(pano)
            pv.setGestureZoomEnabled(pano)
        }
        val (gc, _) = gestureControllerOf(pv) ?: return
        runCatching {
            val cls = gc.javaClass
            val boolType = Boolean::class.javaPrimitiveType
            cls.getMethod("setEnabled", boolType).invoke(gc, pano)
            cls.getMethod("setHorizontalEnabled", boolType).invoke(gc, pano)
            cls.getMethod("setVerticalEnabled", boolType).invoke(gc, pano)
            cls.getMethod("setZoomEnabled", boolType).invoke(gc, pano)
            // Use relative World-mode scrollXY (moveHorizontal/moveVertical) instead of cumulative Euler yaw/pitch/roll sync.
            val cpvField = pv.javaClass.getDeclaredField("capturePlayerView").apply { isAccessible = true }
            val cpv = cpvField.get(pv)
            if (cpv != null) {
                cpv.javaClass.getMethod("setSyncUpdateEuler", boolType).invoke(cpv, false)
                if (pano) {
                    val modeCls = Class.forName("com.arashivision.insta360.basemedia.model.GestureControlMode")
                    val gravityUp = modeCls.enumConstants.first { (it as Enum<*>).name == "GravityUp" }
                    cpv.javaClass.getMethod("setGestureControlMode", modeCls).invoke(cpv, gravityUp)
                }
            }
            Log.d(TAG, "native GestureController synced pano=$pano syncEuler=false gravityUp=$pano")
        }.onFailure { Log.w(TAG, "sync native gesture flags failed: ${it.message}") }
    }

    /**
     * Full-screen touch surface for 360° live preview. Routes touch events straight into the SDK's own
     * GestureController so single-finger drag (World-mode moveHorizontal/moveVertical + fling inertia) and
     * two-finger pinch zoom follow the exact official live-preview pipeline.
     */
    private class PanoGestureBox(context: Context) : FrameLayout(context) {
        private var pinching = false
        private var pinchPrevSpan = 0f
        private var pinchFovRad = 1.15f

        override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
            if (isPanoramaLens) super.requestDisallowInterceptTouchEvent(true)
            else super.requestDisallowInterceptTouchEvent(disallowIntercept)
        }

        private fun span(ev: MotionEvent): Float {
            if (ev.pointerCount < 2) return 0f
            val dx = ev.getX(0) - ev.getX(1)
            val dy = ev.getY(0) - ev.getY(1)
            return kotlin.math.sqrt(dx * dx + dy * dy)
        }

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (!isPanoramaLens) return super.dispatchTouchEvent(ev)
            val pv = playerView ?: return true
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pinching = false
                    syncGestureFlags(true)
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    val pair = gestureControllerOf(pv)
                    if (!pinching && pair != null) {
                        runCatching {
                            val cancel = MotionEvent.obtain(ev.downTime, ev.eventTime, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
                            try { pair.second.invoke(pair.first, cancel, pv) } finally { cancel.recycle() }
                        }
                    }
                    pinching = true
                    pinchPrevSpan = span(ev)
                    val f = runCatching { pv.getFov() }.getOrDefault(1.15f)
                    pinchFovRad = if (f in 0.2f..6.28f) f else 1.15f
                    Log.d(TAG, "pinch start fovRad=$pinchFovRad span=$pinchPrevSpan")
                    return true
                }
            }
            if (pinching) {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_MOVE -> {
                        val cur = span(ev)
                        if (ev.pointerCount >= 2 && cur > 10f && pinchPrevSpan > 10f) {
                            val nf = (pinchFovRad * (pinchPrevSpan / cur)).coerceIn(0.35f, 2.05f)
                            runCatching { pv.setFov(nf) }
                            pinchFovRad = nf
                            pinchPrevSpan = cur
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        pinching = false
                    }
                }
                return true
            }
            val (gc, onUpdate) = gestureControllerOf(pv) ?: return true
            return try {
                onUpdate.invoke(gc, ev, pv)
                true
            } catch (t: Throwable) {
                Log.w(TAG, "gesture onUpdate failed: ${t.cause?.message ?: t.message}")
                true
            }
        }
    }

    private fun screenRatioPair(): Pair<Int, Int> {
        val c = container
        val cw = c?.width?.takeIf { it > 0 } ?: c?.measuredWidth ?: 0
        val ch = c?.height?.takeIf { it > 0 } ?: c?.measuredHeight ?: 0
        return if (cw > 0 && ch > 0) Pair(cw, ch) else Pair(9, 16)
    }

    /** Official activity_capture.xml uses MATCH_PARENT preview container (full-bleed behind UI). */
    private fun applyAspect() {
        val pv = playerView ?: return
        val lp = (pv.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER)
        lp.width = FrameLayout.LayoutParams.MATCH_PARENT
        lp.height = FrameLayout.LayoutParams.MATCH_PARENT
        lp.gravity = Gravity.CENTER
        pv.layoutParams = lp
        val (rw, rh) = screenRatioPair()
        runCatching { pv.setScreenRatio(rw, rh) }
    }

    private fun syncDimsFromDevice(dev: com.arashivision.sdk.camera.api.CameraDevice) {
        val params = runCatching { dev.preview.getPreviewParams().getOrNull() }.getOrNull()
        params?.firstStream?.let { s ->
            if (s.width > 0 && s.height > 0 && s.fps > 0) {
                w = s.width
                h = s.height
                fps = s.fps
            }
        }
    }

    @Synchronized
    fun start(app: Application) {
        this.app = app
        if (started || switching) return
        val dev = CameraSdk.currentDevice() ?: run {
            Log.w(TAG, "start: no current device")
            return
        }
        ensurePlayer() ?: return
        _firstFrame.value = false
        paramsBusy = true
        val startT = System.currentTimeMillis()
        scope.launch {
            try {
                // Proven fix: let Wi-Fi control session settle >=3.5s after connect before opening stream.
                val curMode = runCatching { dev.capture.functionMode.getValue().getOrNull() }.getOrNull()
                if (curMode != null && curMode != targetMode && targetMode == FunctionMode.PHOTO_NORMAL && curMode != FunctionMode.VIDEO_NORMAL) {
                    targetMode = curMode
                }
                delay(3500L)
                synchronized(this@PreviewController) {
                    if (started || !paramsBusy) return@launch
                    dev.preview.init(app)
                    dev.preview.registerCameraStreamListener(streamListener)
                    started = true
                    dev.preview.startStream()
                }
                Log.d(TAG, "SDK startStream requested after settle, then refreshAll concurrently")
            } catch (t: Throwable) {
                Log.e(TAG, "startStream failed", t)
                started = false
                paramsBusy = false
                return@launch
            }

            switchMutex.lock()
            try {
                    val cap = dev.capture
                    val supportNewFlow = runCatching {
                        dev.system.getSupportConfig().getOrNull()?.supportNewCaptureControlFlow() == true
                    }.getOrDefault(false)
                    withTimeoutOrNull(12_000L) { cap.syncAllParams() }

                    val supportedLenses = runCatching {
                        cap.lensType.getSupported().getOrNull().orEmpty().filter { it != SensorMode.UNKNOWN }
                    }.getOrDefault(emptyList())
                    val currentLens = runCatching { cap.lensType.getValue().getOrNull() }.getOrNull()
                    val selLens = currentLens?.takeIf { supportedLenses.contains(it) } ?: supportedLenses.firstOrNull()
                    if (!userDrivenSwitch) isPanoramaLens = isPanoramaSensor(selLens ?: currentLens)

                    val supportedModes = runCatching {
                        cap.functionMode.getSupported().getOrNull().orEmpty()
                            .filter { it != FunctionMode.NONE && it != FunctionMode.VIDEO_LIVE }
                    }.getOrDefault(emptyList())
                    val curModeNow = runCatching { cap.functionMode.getValue().getOrNull() }.getOrNull()
                    val selMode = if (!userDrivenSwitch && curModeNow != null && supportedModes.contains(curModeNow)) curModeNow
                        else if (supportedModes.contains(targetMode)) targetMode else FunctionMode.PHOTO_NORMAL

                    // Never overwrite user's lens/mode choice made after entering capture.
                    if (supportNewFlow && !userDrivenSwitch) {
                        if (selLens != null && selLens != currentLens) {
                            runCatching { cap.lensType.setValue(selLens) }
                                .onFailure { Log.w(TAG, "push lensType failed: ${it.message}") }
                        }
                        if (selMode != curModeNow) {
                            runCatching { cap.functionMode.setValue(selMode) }
                                .onFailure { Log.w(TAG, "push functionMode failed: ${it.message}") }
                        }
                        withTimeoutOrNull(12_000L) { cap.syncAllParams() }
                    }
                    Log.d(TAG, "refreshAll done lens=$selLens mode=$selMode supportNewFlow=$supportNewFlow userDriven=$userDrivenSwitch")
            } catch (t: Throwable) {
                Log.w(TAG, "refreshAll error: ${t.message}")
            } finally {
                switchMutex.unlock()
                runCatching { dev.system.setLockScreenState(LockScreenState.LOCK) }
                paramsBusy = false
                val elapsed = System.currentTimeMillis() - startT
                Log.d(TAG, "refreshAll done (paramsBusy=false) after ${elapsed}ms")
            }
        }
    }

    private fun restartPlayerRender(pv: InstaCapturePlayerView) {
        val expect = ++nonce
        failRetryCount = 0
        _firstFrame.value = false
        pv.post {
            if (!started || expect != nonce || playerView !== pv) return@post
            pv.destroyRender()
            prepareAndPlay(pv, expect)
        }
    }

    private fun prepareAndPlay(pv: InstaCapturePlayerView, expect: Long) {
        if (!started || expect != nonce || playerView !== pv) {
            Log.w(TAG, "prepareAndPlay abort started=$started nonce=$nonce expect=$expect")
            return
        }
        val dev = CameraSdk.currentDevice() ?: return
        applyAspect()
        val pano = isPanoramaLens
        val (rw, rh) = screenRatioPair()
        Log.d(TAG, "prepareAndPlay ${w}x$h fps=$fps pano=$pano ratio=$rw:$rh nonce=$expect")
        pv.setListener(object : PlayerViewListener {
            override fun onLoadingStatusChanged(isLoading: Boolean) {}

            override fun onLoadingFinish() {
                if (expect != nonce || !started) return
                val pipeline = pv.getPipeline() ?: return
                Log.d(TAG, "onLoadingFinish pipeline=$pipeline")
                dev.preview.setPipeline(pipeline)
                dev.preview.requestStreamIframe()
            }

            override fun onFail(exception: InstaException) {
                val code = (exception as? NativeException)?.nativeErrorCode
                Log.e(TAG, "onFail nativeCode=$code msg=${exception.message}", exception)
                if (expect != nonce || !started) return
                if (failRetryCount < 3) {
                    failRetryCount++
                    pv.postDelayed({
                        if (expect == nonce && started && playerView === pv) {
                            pv.destroyRender()
                            prepareAndPlay(pv, expect)
                        }
                    }, 600L * failRetryCount)
                }
            }

            override fun onFirstFrameRendered() {
                Log.d(TAG, "onFirstFrameRendered nonce=$expect")
                failRetryCount = 0
                syncGestureFlags(isPanoramaLens)
                if (expect == nonce) _firstFrame.value = true
            }

            override fun onReleaseCameraPipeline() {
                Log.d(TAG, "onReleaseCameraPipeline nonce=$expect")
                if (expect == nonce) {
                    CameraSdk.currentDevice()?.preview?.setPipeline(null)
                }
            }
        })
        runCatching { pv.setScreenRatio(rw, rh) }
        pv.prepare(
            PreviewParams(
                width = w,
                height = h,
                fps = fps,
                screenRatio = Pair(rw, rh),
                isGestureEnabled = pano,
                renderModel = null, // use device ICaptureSupportConfig.getPreviewRenderModelType()
            ),
        )
        syncGestureFlags(pano)
        pv.play()
        pv.postDelayed({ if (playerView === pv) syncGestureFlags(isPanoramaLens) }, 1500L)
    }

    private val streamListener = object : CameraStreamListener {
        override fun onOpening() {}

        override fun onOpened() {
            Log.d(TAG, "stream onOpened (waiting for paramsBusy=false)")
            val dev = CameraSdk.currentDevice() ?: return
            dev.preview.requestStreamIframe()
            val expect = ++nonce
            playerView?.post {
                scope.launch {
                    val deadline = System.currentTimeMillis() + 20_000L
                    while (paramsBusy && System.currentTimeMillis() < deadline) {
                        if (!started || expect != nonce) return@launch
                        delay(80)
                    }
                    if (!started || expect != nonce || playerView == null) return@launch
                    val pv = playerView ?: return@launch
                    Log.d(TAG, "onOpened proceed to prepare after params settled")
                    pv.destroyRender()
                    prepareAndPlay(pv, expect)
                }
            }
        }

        override fun onIdle() {
            Log.w(TAG, "stream onIdle")
        }

        override fun onParamsChanged(paramsUpdate: PreviewStreamParamsUpdate) {
            Log.d(TAG, "onParamsChanged ${paramsUpdate.previewWidth}x${paramsUpdate.previewHeight} fps=${paramsUpdate.previewFps}")
            val pv = playerView ?: return
            if (paramsUpdate.previewWidth > 0 && paramsUpdate.previewHeight > 0 && paramsUpdate.previewFps > 0) {
                val resChanged = w != paramsUpdate.previewWidth || h != paramsUpdate.previewHeight
                val fpsChanged = fps != paramsUpdate.previewFps
                w = paramsUpdate.previewWidth
                h = paramsUpdate.previewHeight
                fps = paramsUpdate.previewFps
                if (resChanged) {
                    runCatching { pv.setPreviewResolution(w, h) }
                    applyAspect()
                }
                if (fpsChanged) runCatching { pv.setFps(fps) }
            }
            paramsUpdate.windowCropInfo?.let { wc ->
                runCatching {
                    pv.setWindowCropInfo(
                        MediaWindowCropInfo(
                            srcWidth = wc.src_width,
                            srcHeight = wc.src_height,
                            dstWidth = wc.dst_width,
                            dstHeight = wc.dst_height,
                            offsetX = wc.crop_offset_x,
                            offsetY = wc.crop_offset_y,
                        ),
                    )
                }
            }
        }
    }

    fun switchModeByLabel(label: String) {
        val fm = when (label) {
            "Video" -> FunctionMode.VIDEO_NORMAL
            "PureVideo" -> FunctionMode.VIDEO_PURE
            "Loop Recording" -> FunctionMode.VIDEO_LOOP_RECORDING
            else -> FunctionMode.PHOTO_NORMAL
        }
        switchMode(fm)
    }

    fun switchMode(fm: FunctionMode) {
        targetMode = fm
        userDrivenSwitch = true
        val req = ++switchReqSeq
        Log.d(TAG, "switchMode queued $fm req=$req")
        scope.launch {
            val dev = CameraSdk.currentDevice() ?: return@launch
            switchMutex.lock()
            try {
                if (req != switchReqSeq) {
                    Log.d(TAG, "switchMode req=$req superseded, skip")
                    return@launch
                }
                val pv = playerView ?: return@launch
                switching = true
                try {
                    nonce++
                    if (started) runCatching { dev.preview.setPipeline(null) }
                    dev.capture.functionMode.setValue(fm)
                    withTimeoutOrNull(10_000L) { dev.capture.syncAllParams() }
                    syncDimsFromDevice(dev)
                    if (started) restartPlayerRender(pv)
                } catch (t: Throwable) {
                    Log.e(TAG, "switchMode failed", t)
                } finally {
                    switching = false
                }
            } finally {
                switchMutex.unlock()
            }
        }
    }

    private fun isPanoramaSensor(sensorMode: SensorMode?): Boolean {
        if (sensorMode != SensorMode.ALL) return false
        val ct = CameraSdk.state.value.cameraType
        return ct == CameraType.UNKNOWN || ct.isPanoramaCamera()
    }

    fun switchLens(panorama: Boolean) {
        if (panorama) {
            switchLensSensor(SensorMode.ALL)
        } else {
            val supported = CaptureController.state.value.supportedLenses.filter { it != SensorMode.UNKNOWN }
            val target = when {
                SensorMode.REAR in supported || supported.isEmpty() -> SensorMode.REAR
                SensorMode.FRONT in supported -> SensorMode.FRONT
                else -> supported.firstOrNull { it != SensorMode.ALL } ?: SensorMode.REAR
            }
            switchLensSensor(target)
        }
    }

    fun switchLensSensor(sensorMode: SensorMode) {
        val supported = CaptureController.state.value.supportedLenses.filter { it != SensorMode.UNKNOWN }
        if (supported.isNotEmpty() && sensorMode !in supported) {
            Log.w(TAG, "switchLensSensor ignore unsupported $sensorMode supported=$supported")
            return
        }
        userDrivenSwitch = true
        isPanoramaLens = isPanoramaSensor(sensorMode)
        val req = ++switchReqSeq
        Log.d(TAG, "switchLensSensor queued $sensorMode req=$req")
        scope.launch {
            val dev = CameraSdk.currentDevice() ?: return@launch
            switchMutex.lock()
            try {
                if (req != switchReqSeq) {
                    Log.d(TAG, "switchLensSensor req=$req superseded, skip")
                    return@launch
                }
                val pv = playerView ?: return@launch
                switching = true
                try {
                    nonce++
                    runCatching { dev.preview.setPipeline(null) }
                    runCatching { dev.capture.lensType.setValue(sensorMode) }
                        .onFailure { Log.w(TAG, "set lensType failed: ${it.message}") }
                    withTimeoutOrNull(10_000L) { dev.capture.syncAllParams() }
                    syncDimsFromDevice(dev)
                    if (started) restartPlayerRender(pv)
                } catch (t: Throwable) {
                    Log.e(TAG, "switchLensSensor failed", t)
                } finally {
                    switching = false
                }
            } finally {
                switchMutex.unlock()
            }
        }
    }

    /** Rebuild player render (used after capture params like resolution change). */
    fun rebuildPlayer() {
        val pv = playerView ?: return
        if (!started) return
        runCatching { CameraSdk.currentDevice()?.preview?.setPipeline(null) }
        restartPlayerRender(pv)
    }

    /** Full stream restart for settings that renegotiate camera encoding. */
    fun restartStream() {
        val app = this.app ?: return
        val dev = CameraSdk.currentDevice() ?: return
        if (switching) return
        switching = true
        Log.d(TAG, "restartStream")
        scope.launch {
            try {
                nonce++
                started = false
                runCatching { dev.preview.setPipeline(null) }
                runCatching { dev.preview.unregisterCameraStreamListener(streamListener) }
                runCatching { dev.preview.stopStream() }
                withTimeoutOrNull(10_000L) { dev.capture.syncAllParams() }
                paramsBusy = false
                dev.preview.init(app)
                dev.preview.registerCameraStreamListener(streamListener)
                started = true
                dev.preview.startStream()
            } catch (t: Throwable) {
                Log.e(TAG, "restartStream failed", t)
            } finally {
                switching = false
            }
        }
    }

    fun stop(container: FrameLayout? = null) {
        synchronized(this) {
            if (container != null && this.container != null && container !== this.container) {
                Log.d(TAG, "stop ignored for stale container")
                return
            }
            Log.d(TAG, "stop preview started=$started")
            nonce++
            switching = false
            paramsBusy = false
            val dev = CameraSdk.currentDevice()
            if (dev != null) {
                if (started) {
                    runCatching { dev.preview.unregisterCameraStreamListener(streamListener) }
                    runCatching { dev.preview.setPipeline(null) }
                    runCatching { dev.preview.stopStream() }
                } else {
                    runCatching { dev.preview.setPipeline(null) }
                }
            }
            started = false
            userDrivenSwitch = false
            _firstFrame.value = false
            destroyPlayer()
        }
        if (CameraSdk.currentDevice() != null && !CameraSdk.state.value.connected) {
            // only unlock if explicitly leaving capture and camera not starting live
        }
    }

    private fun destroyPlayer() {
        val pv = playerView
        playerView = null
        if (pv != null) {
            runCatching { pv.setListener(null) }
            runCatching { pv.destroy() }
            (pv.parent as? android.view.ViewGroup)?.removeView(pv)
        }
        gestureBox?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        gestureBox = null
    }
}
