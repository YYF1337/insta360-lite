package com.insta360lite.app.ui.screens

import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleEventObserver
import com.arashivision.sdk.camera.api.preview.CameraLiveListener
import com.arashivision.sdk.camera.api.preview.CameraLiveParams
import com.arashivision.sdk.camera.api.preview.LiveMode
import com.arashivision.sdk.common.callback.Callback
import com.insta360lite.app.core.sdk.CameraSdk
import com.insta360lite.app.core.sdk.PreviewController
import com.insta360lite.app.ui.components.KAccent
import com.insta360lite.app.ui.components.KButton
import com.insta360lite.app.ui.components.KDim
import com.insta360lite.app.ui.components.KPanel
import com.insta360lite.app.ui.components.KPanelHigh
import com.insta360lite.app.ui.components.KRed
import com.insta360lite.app.ui.components.KSectionTitle
import com.insta360lite.app.ui.components.KText
import com.insta360lite.app.ui.components.PageShell
import kotlinx.coroutines.launch
import com.insta360lite.app.core.i18n.tr

@Composable
fun LiveStreamScreen(onBack: () -> Unit) {
    val st by CameraSdk.state.collectAsState()
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var rtmpUrl by rememberSaveable { mutableStateOf("") }
    var resIdx by rememberSaveable { mutableStateOf(1) }
    val resolutions = listOf(Triple(1440, 720, "720p (1440×720)"), Triple(1920, 1080, "1080p (1920×1080)"), Triple(2560, 1280, "QHD (2560×1280)"), Triple(3840, 1920, "4K (3840×1920)"))
    var liveMode by rememberSaveable { mutableStateOf(LiveMode.PANO_STITCH) }

    var phase by remember { mutableStateOf("Idle") } // Idle / Starting / Pushing / Stopping / Failed
    var liveFps by remember { mutableStateOf(0) }
    var errText by remember { mutableStateOf<String?>(null) }
    var containerRef by remember { mutableStateOf<FrameLayout?>(null) }
    val firstFrame by PreviewController.firstFrame.collectAsState()

    // Use explicit listener object (onFps/onStopped/onFailed implemented below).
    val realListener = remember {
        object : CameraLiveListener {
            override fun onStarted() { phase = "Pushing"; errText = null }
            override fun onFps(fps: Int) { liveFps = fps }
            override fun onStopped() {
                phase = "Idle"
                liveFps = 0
            }
            override fun onFailed(errorCode: Int, message: String?) {
                phase = "Failed"
                errText = "Live error ($errorCode): ${message ?: "unknown"}"
                scope.launch { runCatching { CameraSdk.currentDevice()?.preview?.stopLive() } }
            }
        }
    }

    DisposableEffect(lifecycleOwner, st.connected) {
        val app = ctx.applicationContext as android.app.Application
        val dev = CameraSdk.currentDevice()
        if (st.connected && dev != null) {
            runCatching { dev.preview.registerCameraLiveListener(realListener) }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_START -> if (st.connected) PreviewController.start(app)
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> PreviewController.stop(containerRef)
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            val d = CameraSdk.currentDevice()
            runCatching {
                d?.preview?.unregisterCameraLiveListener(realListener)
                d?.preview?.stopLive(object : Callback<Unit> {
                    override fun onSuccess(result: Unit) {}
                    override fun onThrowable(throwable: Throwable) {}
                })
            }
            PreviewController.stop(containerRef)
        }
    }

    PageShell("RTMP Live Stream", onBack, scrollable = false) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            if (!st.connected) {
                Text(tr("Connect a camera before starting an RTMP live stream. Go to the Capture tab and connect your device first."), color = KDim, fontSize = 14.sp, modifier = Modifier.padding(vertical = 24.dp))
                return@Column
            }

            Box(Modifier.fillMaxWidth().aspectRatio(1.4f).background(Color.Black, RoundedCornerShape(12.dp))) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { c ->
                        FrameLayout(c).also { fl ->
                            containerRef = fl
                            PreviewController.attach(fl, lifecycleOwner.lifecycle, ctx.applicationContext as android.app.Application)
                        }
                    },
                )
                Text(tr("Preview ${if (firstFrame) "ready" else "starting…"}"),
                    color = if (firstFrame) KAccent else KDim, fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp).background(Color(0x88000000), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }

            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = rtmpUrl,
                onValueChange = { rtmpUrl = it.trim() },
                enabled = phase == "Idle" || phase == "Failed",
                modifier = Modifier.fillMaxWidth(),
                label = { Text(tr("RTMP URL (rtmp://host/live/streamKey)"), color = KDim) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = KText, unfocusedTextColor = KText),
            )

            KSectionTitle("Resolution")
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                resolutions.forEachIndexed { i, r ->
                    val sel = resIdx == i
                    Text(tr(r.third), color = if (sel) Color.Black else KText, fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().background(if (sel) KAccent else KPanel, RoundedCornerShape(10.dp))
                            .clickable(enabled = phase == "Idle" || phase == "Failed") { resIdx = i }
                            .padding(vertical = 10.dp), textAlign = TextAlign.Center,
                    )
                }
            }

            KSectionTitle("Live Mode")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(LiveMode.PANO_STITCH to "360 Stitch", LiveMode.PANO_CAPTURE to "Single Lens").forEach { (m, label) ->
                    val sel = liveMode == m
                    Text(tr(label), color = if (sel) Color.Black else KText, fontSize = 13.sp,
                        modifier = Modifier.weight(1f).background(if (sel) KAccent else KPanelHigh, RoundedCornerShape(10.dp))
                            .clickable(enabled = phase == "Idle" || phase == "Failed") { liveMode = m }
                            .padding(vertical = 10.dp), textAlign = TextAlign.Center,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Status: $phase"), color = when (phase) { "Pushing" -> KAccent; "Failed" -> KRed; else -> KText }, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                if (phase == "Pushing") Text(tr("$liveFps fps"), color = KAccent, fontSize = 13.sp)
            }
            if (errText != null) Text(tr(errText ?: ""), color = KRed, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))

            Spacer(Modifier.height(14.dp))
            val active = phase == "Starting" || phase == "Pushing" || phase == "Stopping"
            KButton(
                label = when (phase) {
                    "Idle", "Failed" -> "Start Live"
                    "Starting" -> "Starting… (tap to cancel)"
                    "Pushing" -> "Stop Live"
                    else -> "Stopping…"
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = phase != "Stopping" && (active || (rtmpUrl.startsWith("rtmp://") && firstFrame)),
                danger = active,
            ) {
                val dev = CameraSdk.currentDevice() ?: return@KButton
                scope.launch {
                    if (phase == "Pushing" || phase == "Starting") {
                        phase = "Stopping"
                        dev.preview.stopLive()
                    } else {
                        errText = null
                        phase = "Starting"
                        val r = resolutions[resIdx]
                        val res = runCatching {
                            dev.preview.startLive(
                                CameraLiveParams(
                                    rtmpUrl = rtmpUrl,
                                    mode = liveMode,
                                    width = r.first,
                                    height = r.second,
                                    fps = 30,
                                    bitrate = 8,
                                ),
                            )
                        }.getOrElse {
                            phase = "Failed"
                            errText = it.message
                            null
                        }
                        if (res != null && res.isFailure) {
                            phase = "Failed"
                            errText = res.exceptionOrNull()?.message ?: "Camera rejected startLive"
                            runCatching { dev.preview.stopLive() }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(tr("Keep the camera connected and this page open while streaming. Preview stream must be active before starting push."), color = KDim, fontSize = 12.sp)
            Spacer(Modifier.height(24.dp))
        }
    }
}
