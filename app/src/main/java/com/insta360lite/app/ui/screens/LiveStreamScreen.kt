package com.insta360lite.app.ui.screens

import android.app.Application
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.insta360lite.app.core.data.NavBus
import com.insta360lite.app.core.i18n.tr
import com.insta360lite.app.core.sdk.*
import com.insta360lite.app.ui.components.*

@Composable
fun LiveStreamScreen(onBack: () -> Unit) {
    val st by CameraSdk.state.collectAsState()
    val dev = CameraSdk.currentDevice()
    if (!st.connected || dev == null) {
        PageShell("RTMP Live Stream", onBack) {
            Text(tr("Connect a camera to preview and set up a stream."), color = KDim, fontSize = 14.sp)
            Spacer(Modifier.height(16.dp))
            KButton("Connect Camera", Modifier.fillMaxWidth(), primary = true) {
                NavBus.deviceSheetRequests.intValue++
            }
        }
        return
    }
    val id = CameraSdk.sessionId
    key(id) {
        val session = remember { LiveSession(dev, id) }
        LiveControls(session, onBack)
    }
}

@Composable
private fun LiveControls(session: LiveSession, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as Application
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by session.state.collectAsState()
    val firstFrame by PreviewController.firstFrame.collectAsState()
    val failed by PreviewController.failed.collectAsState()
    var container by remember { mutableStateOf<FrameLayout?>(null) }
    // Never put the ingest URL or stream key in the saved-state bundle.
    var url by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    var resolution by rememberSaveable { mutableStateOf(LiveResolution.FULL_HD) }
    var bitrate by rememberSaveable { mutableIntStateOf(8) }
    var stitch by rememberSaveable { mutableStateOf(true) }
    var confirm by remember { mutableStateOf(false) }
    var leaveAfterStop by remember { mutableStateOf(false) }
    val valid = remember(url) { validLiveUrl(url) }
    val unconfirmed = state.phase == LivePhase.STOPPING && state.error == "Stop unconfirmed. Check the camera."
    fun exit() { if (state.active) confirm = true else onBack() }

    BackHandler { exit() }
    DisposableEffect(lifecycle, session) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    if (!session.state.value.previewReady) session.prepare()
                    else if (!session.state.value.active) PreviewController.start(app)
                }
                Lifecycle.Event.ON_STOP -> {
                    reveal = false
                    session.stop()
                    container?.let { PreviewController.stop(it, releaseView = false) }
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.dispose()
            container?.let { PreviewController.stop(it) }
        }
    }
    LaunchedEffect(state.phase) {
        if (!state.active) {
            if (leaveAfterStop) onBack()
            else if (state.previewReady && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                PreviewController.start(app)
            }
        }
    }
    PageShell("RTMP Live Stream", ::exit, scrollable = false) {
        PreviewLayout(preview = {
            Box(Modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)).background(Color.Black),
                contentAlignment = Alignment.Center) {
                if (state.previewReady) {
                    AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
                        FrameLayout(ctx).also {
                            container = it
                            PreviewController.attach(it, lifecycle, app, live = true)
                        }
                    })
                }
                if (!firstFrame && !failed && state.phase != LivePhase.FAILED) {
                    CircularProgressIndicator(Modifier.size(26.dp), color = KAccent, strokeWidth = 2.dp)
                }
                if (failed && !state.active) TextButton(onClick = PreviewController::restartStream) {
                    Text(tr("Preview unavailable · Retry"), color = KAccent)
                }
                if (state.phase == LivePhase.LIVE) {
                    Text("LIVE  ·  ${state.fps} fps", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.TopStart).padding(10.dp).background(Color(0xFFB9241C), RoundedCornerShape(6.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp))
                }
            }
        }) {
            Spacer(Modifier.height(14.dp))
            if (!state.previewReady) {
                Text(tr(state.error ?: state.phase.label), color = if (state.error != null) KRed else KDim)
                if (state.phase == LivePhase.FAILED) KButton("Retry", Modifier.fillMaxWidth(), onClick = session::prepare)
                return@PreviewLayout
            }
            OutlinedTextField(
                value = url, onValueChange = { url = it.trim() }, enabled = !state.active, singleLine = true,
                modifier = Modifier.fillMaxWidth(), label = { Text(tr("RTMP URL")) },
                placeholder = { Text("rtmp://host/live/streamKey") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = if (reveal && !state.active) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    TextButton(onClick = { reveal = !reveal }, enabled = !state.active) {
                        Text(tr(if (reveal && !state.active) "Hide" else "Show"), color = KAction)
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = KText, unfocusedTextColor = KText,
                    focusedLabelColor = KAction, focusedBorderColor = KAction, cursorColor = KAction),
                isError = url.isNotEmpty() && !valid,
            )
            if (url.isNotEmpty() && !valid) Text(tr("Enter a complete RTMP URL with a host and stream path."), color = KRed, fontSize = 12.sp)
            if (state.canEdit) {
                if (state.dual) {
                    KSectionTitle("Live Mode")
                    KChoiceRow(listOf(true, false), stitch, label = { if (it) "360 Stitch" else "Original view" }) { stitch = it }
                }
                KSectionTitle("Resolution")
                KChoiceRow(LiveResolution.entries, resolution, label = { it.label }) { resolution = it }
                Text("${resolution.width}×${resolution.height}  ·  30 fps", fontSize = 12.sp, color = KDim, modifier = Modifier.padding(top = 6.dp))
                KSectionTitle("Bitrate")
                KChoiceRow(listOf(4, 6, 8, 12), bitrate, label = { "$it Mbps" }) { bitrate = it }
            }
            Spacer(Modifier.height(14.dp))
            Text(tr("Status: ${if (!firstFrame && !state.active && state.error == null) "Starting preview…" else state.phase.label}"),
                color = KText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            state.error?.let { Text(tr(it), color = KRed, fontSize = 13.sp) }
            Spacer(Modifier.height(10.dp))
            KButton(
                label = when (state.phase) {
                    LivePhase.STARTING -> "Starting… (tap to cancel)"
                    LivePhase.LIVE -> "Stop Live"
                    LivePhase.STOPPING -> "Stopping…"
                    else -> "Start Live"
                },
                modifier = Modifier.fillMaxWidth(), danger = state.active, primary = !state.active,
                enabled = state.phase != LivePhase.STOPPING && (state.active || (valid && firstFrame)),
            ) {
                reveal = false
                if (state.active) session.stop() else session.start(url, resolution, bitrate, stitch)
            }
            Spacer(Modifier.height(10.dp))
            Text(tr("Streaming uses your phone’s internet connection and stops when the app goes into the background."),
                color = KDim, fontSize = 12.sp)
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirm) KConfirmDialog(
        title = if (unconfirmed) "Leave live view?" else "Stop Live",
        message = if (unconfirmed) "Stop unconfirmed. Check the camera." else "Stop the stream and leave this page?",
        confirmText = if (unconfirmed) "Leave" else "Stop Live", danger = true,
        onConfirm = {
            if (unconfirmed || !state.active) onBack()
            else { leaveAfterStop = true; session.stop() }
        },
        onDismiss = { confirm = false },
    )
}
