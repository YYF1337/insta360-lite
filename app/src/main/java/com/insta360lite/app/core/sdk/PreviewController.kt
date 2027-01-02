package com.insta360lite.app.core.sdk

import android.app.Application
import android.util.Log
import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.os.SystemClock
import android.view.View
import java.lang.ref.WeakReference
import kotlin.reflect.KProperty
import com.arashivision.sdk.camera.api.CameraDevice
import com.arashivision.sdk.camera.core.model.ConnectType
import com.arashivision.sdk.common.callback.Callback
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
import com.arashivision.sdk.media.api.listener.PlayerViewListener
import com.arashivision.sdk.media.api.params.PreviewParams
import com.arashivision.sdk.media.player.preview.InstaCapturePlayerView
import com.arashivision.sdk.media.core.model.WindowCropInfo as MediaWindowCropInfo
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Real-time camera preview stream -> official Media SDK player pipeline. Mirrors SDK Demo timing. */
object PreviewController {
    private const val TAG = "Insta360LitePreview"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var app: Application? = null
    // Compose owns the container, which in turn owns the gesture and player views.
    // The SDK controller can outlive this Activity, especially across configuration changes.
    private class ScreenRef<T : Any> {
        private var ref = WeakReference<T>(null)
        operator fun getValue(owner: Any, property: KProperty<*>): T? = ref.get()
        operator fun setValue(owner: Any, property: KProperty<*>, value: T?) { ref = WeakReference(value) }
    }

    private var container by ScreenRef<FrameLayout>()
    private var gestureBox by ScreenRef<PanoGestureBox>()
    private var lifecycle by ScreenRef<Lifecycle>()
    private var playerView by ScreenRef<InstaCapturePlayerView>()
    private val resize = View.OnLayoutChangeListener { view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        val width = right - left
        val height = bottom - top
        if (view === container && width > 0 && height > 0 &&
            (width != oldRight - oldLeft || height != oldBottom - oldTop)) {
            runCatching { playerView?.setScreenRatio(width, height) }
        }
    }
    private var started = false
    private var switching = false
    @Volatile private var paramsBusy = false
    private var nonce = 0L
    private var w = 1280
    private var h = 960
    private var fps = 30
    private var livePreview = false
    private data class CaptureSettings(val session: Long, val mode: FunctionMode?, val lens: SensorMode?)
    private var previousCapture: CaptureSettings? = null

    internal fun rememberCaptureSettings(session: Long, mode: FunctionMode?, lens: SensorMode?) {
        if (previousCapture?.session != session) previousCapture = CaptureSettings(session, mode, lens)
    }

    private suspend fun restoreAfterLive(dev: CameraDevice) {
        val saved = previousCapture ?: return
        previousCapture = null
        if (saved.session != CameraSdk.sessionId || dev.capture.isWorking()) return
        val cap = dev.capture
        val current = cap.functionMode.getValue().getOrNull()
        if (current == FunctionMode.VIDEO_LIVE || current == FunctionMode.VIDEO_CAMERA_LIVE) {
            val modes = cap.functionMode.getSupported().getOrNull().orEmpty()
            val target = selectMode(modes, current, saved.mode) ?: return
            if (cap.functionMode.setValue(target).isFailure) return
        } else if (current != saved.mode) return
        // A failed live-mode request may already have switched a dual camera to ALL.
        val previousLens = saved.lens ?: return
        if (previousLens != SensorMode.UNKNOWN && previousLens in cap.lensType.getSupported().getOrNull().orEmpty() &&
            previousLens != cap.lensType.getValue().getOrNull()) cap.lensType.setValue(previousLens)
    }

    @Volatile private var isPanoramaLens = false
    private var failRetryCount = 0
    private var session = 0L
    private var streamListener: CameraStreamListener? = null
    private var lockRequested = false
    private var frameDeadline: Job? = null
    val isSwitching: Boolean get() = switching || paramsBusy
    private val _failed = MutableStateFlow(false)
    val failed: StateFlow<Boolean> = _failed

    private val _firstFrame = MutableStateFlow(false)
    val firstFrame: StateFlow<Boolean> = _firstFrame

    @Synchronized
    fun attach(container: FrameLayout, lifecycle: Lifecycle, app: Application, live: Boolean = false) {
        if ((this.container != null || started || paramsBusy) && (this.container !== container || livePreview != live)) stop()
        if (this.container !== container) container.addOnLayoutChangeListener(resize)
        livePreview = live
        this.app = app
        this.container = container
        this.lifecycle = lifecycle
        if (playerView == null || gestureBox == null || gestureBox?.parent != container || playerView?.parent != gestureBox) {
            destroyPlayer()
            ensurePlayer()
        }
        applyAspect()
        container.post {
            if (this.container === container && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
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
                    val gravityUp = modeCls.enumConstants.orEmpty().first { (it as Enum<*>).name == "GravityUp" }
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
        if (started || switching || paramsBusy || container == null) return
        val dev = CameraSdk.currentDevice() ?: return
        this.app = app
        val token = ++session
        paramsBusy = true
        if (!livePreview) CaptureController.setPreparingPreview(true)
        _firstFrame.value = false
        _failed.value = false
        failRetryCount = 0
        watchFrame()
        scope.launch {
            try {
                ensurePlayer() ?: return@launch
                // Only a freshly joined Wi-Fi session needs the X-series settling interval.
                if (CameraSdk.state.value.transport == ConnectType.WIFI) {
                    val elapsed = SystemClock.elapsedRealtime() - CameraSdk.connectedAtMs
                    delay((3500L - elapsed).coerceIn(0L, 3500L))
                }
                ensureActive()
                if (token != session || CameraSdk.currentDevice() !== dev) return@launch
                if (!livePreview) withTimeoutOrNull(8000L) { runCatching { restoreAfterLive(dev) } }
                ensureActive()
                dev.preview.init(app)
                val listener = Stream(token, dev)
                streamListener = listener
                dev.preview.registerCameraStreamListener(listener)
                started = true
                dev.preview.startStream()
                val cap = dev.capture
                withTimeoutOrNull(12_000L) { runCatching { cap.syncAllParams() } }
                ensureActive()
                val lens = runCatching { cap.lensType.getValue().getOrNull() }.getOrNull()
                isPanoramaLens = isPanoramaSensor(lens)
                if (!livePreview) {
                    val supported = runCatching { cap.functionMode.getSupported().getOrNull() }.getOrNull().orEmpty()
                    val current = runCatching { cap.functionMode.getValue().getOrNull() }.getOrNull()
                    val fallback = selectMode(supported, current)
                    if (fallback != null && fallback != current && !cap.isWorking()) {
                        // Some firmware remains in LIVE after streaming. Only request an advertised mode.
                        val result = cap.functionMode.setValue(fallback)
                        if (result.isSuccess) withTimeoutOrNull(8000L) { cap.syncAllParams() }
                    }
                }
                ensureActive()
                syncDimsFromDevice(dev)
                lockRequested = true
                runCatching { dev.system.setLockScreenState(LockScreenState.LOCK, lockCallback) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Exception) {
                Log.w(TAG, "Could not start camera preview", t)
                if (token == session) _failed.value = true
            } finally {
                if (token == session) {
                    paramsBusy = false
                    if (!livePreview) {
                        CaptureController.setPreparingPreview(false)
                        CaptureController.refreshParams(sync = false)
                    }
                }
            }
        }
    }

    private fun watchFrame() {
        frameDeadline?.cancel()
        frameDeadline = scope.launch {
            delay(20_000L)
            if (!_firstFrame.value) _failed.value = true
        }
    }

    private val lockCallback = object : Callback<Unit> {
        override fun onSuccess(result: Unit) = Unit
        override fun onThrowable(throwable: Throwable) {
            Log.w(TAG, "Camera screen lock unavailable")
        }
    }

    private fun restartPlayerRender(pv: InstaCapturePlayerView) {
        val expect = ++nonce
        failRetryCount = 0
        _firstFrame.value = false
        _failed.value = false
        watchFrame()
        pv.post {
            if (!started || expect != nonce || playerView !== pv) return@post
            pv.destroyRender()
            prepareAndPlay(pv, expect)
        }
    }

    private fun prepareAndPlay(pv: InstaCapturePlayerView, expect: Long) {
        runCatching { preparePlayer(pv, expect) }.onFailure {
            if (started && expect == nonce && playerView === pv) _failed.value = true
        }
    }

    private fun preparePlayer(pv: InstaCapturePlayerView, expect: Long) {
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
                if (expect != nonce || !started || playerView !== pv) return
                val pipeline = pv.getPipeline() ?: return
                Log.d(TAG, "onLoadingFinish pipeline=$pipeline")
                runCatching {
                    dev.preview.setPipeline(pipeline)
                    dev.preview.requestStreamIframe()
                }.onFailure { _failed.value = true }
            }

            override fun onFail(exception: InstaException) {
                val code = (exception as? NativeException)?.nativeErrorCode
                Log.e(TAG, "onFail nativeCode=$code msg=${exception.message}", exception)
                if (expect != nonce || !started || playerView !== pv) return
                if (failRetryCount < 3) {
                    failRetryCount++
                    pv.postDelayed({
                        if (expect == nonce && started && playerView === pv) {
                            pv.destroyRender()
                            prepareAndPlay(pv, expect)
                        }
                    }, 600L * failRetryCount)
                } else _failed.value = true
            }

            override fun onFirstFrameRendered() {
                if (expect != nonce || !started || playerView !== pv) return
                _failed.value = false
                frameDeadline?.cancel()
                failRetryCount = 0
                syncGestureFlags(isPanoramaLens)
                _firstFrame.value = true
            }

            override fun onReleaseCameraPipeline() {
                Log.d(TAG, "onReleaseCameraPipeline nonce=$expect")
                if (expect == nonce && playerView === pv && started) {
                    runCatching { dev.preview.setPipeline(null) }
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
        pv.postDelayed({ if (playerView === pv && started && expect == nonce) syncGestureFlags(isPanoramaLens) }, 1500L)
    }

    private class Stream(val token: Long, val dev: CameraDevice) : CameraStreamListener {
        private fun current() = token == session && started && streamListener === this
        override fun onOpening() = Unit

        override fun onOpened() {
            scope.launch {
                if (!current()) return@launch
                runCatching { dev.preview.requestStreamIframe() }
                val expect = ++nonce
                while (current() && paramsBusy && expect == nonce) delay(80L)
                if (!current() || expect != nonce || switching) return@launch
                val pv = playerView ?: return@launch
                runCatching { pv.destroyRender() }
                prepareAndPlay(pv, expect)
            }
        }

        override fun onIdle() {
            scope.launch {
                if (current() && !switching && _firstFrame.value) {
                    _firstFrame.value = false
                    _failed.value = true
                }
            }
        }

        override fun onParamsChanged(paramsUpdate: PreviewStreamParamsUpdate) {
            scope.launch {
                if (current()) applyParams(paramsUpdate)
            }
        }

        private fun applyParams(paramsUpdate: PreviewStreamParamsUpdate) {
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

    internal fun switchMode(fm: FunctionMode) = switch { dev ->
        dev.capture.functionMode.setValue(fm)
    }

    internal fun switchLensSensor(sensorMode: SensorMode) = switch { dev ->
        dev.capture.lensType.setValue(sensorMode)
    }

    private fun isPanoramaSensor(sensorMode: SensorMode?): Boolean {
        val type = CameraSdk.state.value.cameraType
        return when (sensorMode) {
            SensorMode.ALL -> type == CameraType.UNKNOWN || type.isPanoramaCamera()
            SensorMode.UNKNOWN, null -> type.isPanoramaCamera()
            else -> false
        }
    }

    private fun switch(change: suspend (CameraDevice) -> Result<Unit>) {
        val dev = CameraSdk.currentDevice()
        val pv = playerView
        if (dev == null || pv == null || !started || isSwitching || livePreview) {
            CaptureController.switchFinished(false)
            return
        }
        switching = true
        val token = session
        scope.launch {
            var success = false
            try {
                if (withTimeout(5000L) { dev.capture.isWorking() }) return@launch
                nonce++
                runCatching { dev.preview.setPipeline(null) }
                withTimeout(12_000L) {
                    change(dev).getOrThrow()
                    dev.capture.syncAllParams()
                    val lens = runCatching { dev.capture.lensType.getValue().getOrNull() }.getOrNull()
                    ensureActive()
                    isPanoramaLens = isPanoramaSensor(lens)
                    success = true
                }
            } catch (_: TimeoutCancellationException) {
                Log.w(TAG, "Camera mode switch timed out")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Log.w(TAG, "Camera mode switch rejected")
            } finally {
                if (token == session) {
                    switching = false
                    if (started && playerView === pv) {
                        syncDimsFromDevice(dev)
                        restartPlayerRender(pv)
                    }
                    CaptureController.switchFinished(success)
                }
            }
        }
    }

    fun rebuildPlayer() {
        val pv = playerView ?: return
        val device = CameraSdk.currentDevice() ?: return
        if (!started || isSwitching) return
        runCatching { device.preview.setPipeline(null) }
        syncDimsFromDevice(device)
        restartPlayerRender(pv)
    }

    fun restartStream() {
        val application = app ?: return
        stop(releaseView = false)
        start(application)
    }

    @Synchronized
    fun stop(container: FrameLayout? = null, releaseView: Boolean = true) {
        if (container != null && container !== this.container) return
        session++
        nonce++
        scope.coroutineContext.cancelChildren()
        switching = false
        paramsBusy = false
        val dev = CameraSdk.currentDevice()
        if (dev != null) {
            streamListener?.let { listener ->
                runCatching { dev.preview.unregisterCameraStreamListener(listener) }
                runCatching { dev.preview.setPipeline(null) }
                runCatching { dev.preview.stopStream() }
            }
            if (lockRequested) runCatching { dev.system.setLockScreenState(LockScreenState.IDLE, lockCallback) }
        }
        streamListener = null
        lockRequested = false
        started = false
        _firstFrame.value = false
        _failed.value = false
        isPanoramaLens = false
        destroyPlayer()
        if (releaseView) {
            this.container?.removeOnLayoutChangeListener(resize)
            this.container = null
            lifecycle = null
            app = null
            livePreview = false
            w = 1280
            h = 960
            fps = 30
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
