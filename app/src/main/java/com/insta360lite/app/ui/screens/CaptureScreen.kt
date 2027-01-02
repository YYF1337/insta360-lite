package com.insta360lite.app.ui.screens

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.arashivision.sdk.camera.core.model.ControlMode
import com.arashivision.sdk.camera.core.model.option.SensorMode
import com.arashivision.sdk.camera.core.model.photography.PhotoSize
import com.insta360lite.app.R
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.i18n.tr
import com.insta360lite.app.core.media.MediaEntry
import com.insta360lite.app.core.media.MediaLibrary
import com.insta360lite.app.core.sdk.*
import com.insta360lite.app.ui.components.OColors
import com.insta360lite.app.ui.components.OImage
import com.insta360lite.app.ui.components.PressBox
import java.util.Locale

private val C_Panel = Color(0xF51A1B1D)
private val C_PanelHigh = Color(0xFF313236)
private val C_Accent = OColors.Yellow
private val C_Dim = Color(0xFFB8BBC0)
private val glass = Color(0xA51B1C20)

@Composable
fun CaptureScreen(
    onExit: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLiveStream: () -> Unit,
    onOpenAlbum: () -> Unit,
    onOpenDetail: (MediaEntry) -> Unit,
) {
    val st by CameraSdk.state.collectAsState()
    if (!st.connected) {
        LaunchedEffect(Unit) { onExit() }
        return
    }
    val cs by CaptureController.state.collectAsState()
    val lib by MediaLibrary.state.collectAsState()
    val settings by SettingsPrefs.state.collectAsState()
    val firstFrame by PreviewController.firstFrame.collectAsState()
    val failed by PreviewController.failed.collectAsState()
    val app = LocalContext.current.applicationContext as Application
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var container by remember { mutableStateOf<FrameLayout?>(null) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    CaptureController.attach()
                    PreviewController.start(app)
                }
                Lifecycle.Event.ON_STOP -> {
                    container?.let { PreviewController.stop(it, releaseView = false) }
                    CaptureController.detach()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            container?.let { PreviewController.stop(it) }
            CaptureController.detach()
        }
    }
    val latest = remember(lib.cameraItems, lib.localItems, lib.lastCaptureNames) { lib.latestForCapture() }
    val thumb = rememberMediaThumbnail(latest)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx -> FrameLayout(ctx).also {
                container = it
                PreviewController.attach(it, lifecycle, app)
            } },
        )
        if (settings.gridOverlay) Canvas(Modifier.fillMaxSize()) {
            for (i in 1..2) {
                val x = size.width * i / 3f
                val y = size.height * i / 3f
                drawLine(Color(0x77FFFFFF), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                drawLine(Color(0x77FFFFFF), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }
        }
        if (settings.levelGauge) LevelGauge()
        CaptureControls(
            st, cs, firstFrame, failed, thumb, onExit, onOpenSettings, onOpenLiveStream,
            onOpenMedia = { if (latest != null && thumb != null) onOpenDetail(latest) else onOpenAlbum() },
        )
    }
}

@Composable
private fun LevelGauge() {
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var direction by remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(lifecycle, view) {
        val sm = view.context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val x = event.values[0]
                val y = event.values[1]
                val dir = when (view.display?.rotation) {
                    Surface.ROTATION_90 -> Offset(-x, y)
                    Surface.ROTATION_180 -> Offset(-y, -x)
                    Surface.ROTATION_270 -> Offset(x, -y)
                    else -> Offset(y, x)
                }
                val len = dir.getDistance()
                direction = if (len < 0.5f) Offset.Zero else dir / len
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START && sensor != null) {
                sm?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
            } else if (event == Lifecycle.Event.ON_STOP) sm?.unregisterListener(listener)
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            sm?.unregisterListener(listener)
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        if (direction == Offset.Zero) return@Canvas
        val dir = direction
        val color = if (kotlin.math.abs(dir.y) < 0.026f) Color(0xFF54E49F) else C_Accent
        drawLine(Color.White, center - Offset(10.dp.toPx(), 0f), center + Offset(10.dp.toPx(), 0f), 1.dp.toPx())
        for (side in listOf(-1f, 1f)) {
            drawLine(color, center + dir * (side * 14.dp.toPx()), center + dir * (side * 56.dp.toPx()), 1.5.dp.toPx())
        }
    }
}

private fun formatTime(sec: Long): String = if (sec >= 3600L) {
    "%d:%02d:%02d".format(Locale.ROOT, sec / 3600, (sec / 60) % 60, sec % 60)
} else "%02d:%02d".format(Locale.ROOT, sec / 60, sec % 60)

private fun PhotoSize.ratio() = if (name == "SIZE_27_10") "2.7:1" else name.removePrefix("SIZE_").replace('_', ':')

@Composable
internal fun CaptureControls(
    st: DeviceStatus,
    cs: CaptureUiState,
    firstFrame: Boolean,
    failed: Boolean,
    thumb: Bitmap? = null,
    onExit: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenLiveStream: () -> Unit = {},
    onOpenMedia: () -> Unit = {},
) {
    var sheet by rememberSaveable { mutableStateOf("") }
    var inline by rememberSaveable { mutableStateOf(false) }
    var selectedParam by rememberSaveable { mutableStateOf("") }
    val busy = cs.isWorking || cs.commandPending
    LaunchedEffect(busy, cs.functionMode) {
        if (busy) {
            sheet = ""
            inline = false
        }
    }
    fun dismiss() { sheet = "" }
    fun exit() {
        when {
            sheet.isNotEmpty() -> dismiss()
            inline -> inline = false
            busy -> sheet = "leave"
            else -> onExit()
        }
    }
    BackHandler { exit() }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().height(180.dp).background(Brush.verticalGradient(listOf(Color(0xC0000000), Color.Transparent))))
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(230.dp)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xED000000)))))
    }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val compact = maxHeight < 480.dp
        val shutterSize = if (compact) 58.dp else 70.dp
        LaunchedEffect(compact, inline) {
            if (compact && inline) {
                inline = false
                if (sheet.isEmpty()) sheet = "parameters"
            }
        }
        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CaptureIcon("Back", R.drawable.oi_cap_back, onClick = { exit() })
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                ) {
                    if (compact && !busy) {
                        LensSelector(cs, false)
                        LensActions(cs)
                    }
                    if (cs.option("hdr_switch") != null) {
                        CaptureIcon("HDR", R.drawable.oi_cap_pureshot, cs.adjustable, cs.hdrOn) { CaptureController.cycleOption("hdr_switch") }
                    }
                    if (cs.option("fov_type") != null) {
                        CaptureIcon("FOV", R.drawable.oi_cap_linear, cs.adjustable) { CaptureController.cycleOption("fov_type") }
                    }
                    val resolution = if (cs.isPhoto) {
                        val dims = cs.photoDimensions
                        cs.photoSize?.ratio() ?: if (dims.size >= 2) "${(dims[0].toLong() * dims[1] / 1_000_000)}MP" else "—"
                    } else cs.videoResShortLabel
                    if (cs.videoResOptions.isNotEmpty() || cs.photoSizeOptions.isNotEmpty() || cs.photoResOptions.isNotEmpty()) {
                        PressBox(Modifier.defaultMinSize(48.dp, 48.dp), enabled = cs.adjustable, onClick = { sheet = "resolution" }) {
                            Text(resolution, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.border(1.dp, Color.White, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 3.dp))
                        }
                    }
                    CaptureIcon("Capture Settings", R.drawable.oi_cap_hex_settings, !busy, onClick = onOpenSettings)
                    CaptureIcon("Camera Menu", R.drawable.oi_cap_tri_circle, !busy) { sheet = "menu" }
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                val remaining = cs.remaining?.let { if (cs.isPhoto) it.toString() else formatTime(it.toLong()) }
                    ?: if (st.storageTotalGb > 0) "%.1f GB".format(Locale.ROOT, st.storageFreeGb) else "—"
                OImage(R.drawable.oi_sd_icon, 18.dp)
                Text(remaining, color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.width(6.dp))
                OImage(R.drawable.oi_battery_icon, 18.dp)
                Text(tr(st.batteryText), color = if (st.lowBattery) Color(0xFFFF7770) else Color.White, fontSize = 13.sp)
                if (cs.selfTimer > 0) Text(tr("Timer ${cs.selfTimer}s"), color = C_Accent, fontSize = 13.sp)
                if (cs.loadingParams || cs.preparingPreview) CircularProgressIndicator(Modifier.size(15.dp), color = C_Accent, strokeWidth = 1.5.dp)
            }
            if (!compact) LensSelector(cs, busy, Modifier.align(Alignment.CenterHorizontally))
        }
        if (!compact && !busy && !inline) {
            Column(Modifier.align(Alignment.CenterEnd).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LensActions(cs)
            }
        }
        if (!firstFrame && !inline && !busy) {
            Row(Modifier.align(Alignment.Center).padding(bottom = if (compact) 32.dp else 0.dp)
                .clip(CircleShape).background(glass)
                .clickable(enabled = failed) { PreviewController.restartStream() }.padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (failed) Icon(Icons.Default.Refresh, null, tint = C_Accent)
                else CircularProgressIndicator(Modifier.size(18.dp), color = C_Accent, strokeWidth = 2.dp)
                Text(tr(if (failed) "Preview unavailable · Retry" else "Starting preview…"), color = Color.White, fontSize = 14.sp)
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (busy) {
                val status = when {
                    !cs.canStop -> if (cs.isPhoto) "Process photo, please wait..." else "Processing"
                    cs.functionMode.controlMode == ControlMode.MANUAL_START_STOP_COUNT -> "${cs.photoCount} photos"
                    else -> formatTime(cs.recordSeconds)
                }
                Row(Modifier.background(glass, CircleShape).padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (cs.canStop) Box(Modifier.size(8.dp).background(OColors.Red, CircleShape))
                    else CircularProgressIndicator(Modifier.size(14.dp), color = C_Accent, strokeWidth = 2.dp)
                    Text(tr(status), color = Color.White, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                }
            } else if (inline && sheet.isEmpty()) {
                ParamPanel(cs, selectedParam, compact = true, select = { selectedParam = it }, expand = { sheet = "parameters" })
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = if (compact) 0.dp else 10.dp)) {
                val mediaLabel = tr(if (thumb != null) "Latest media" else "Album")
                PressBox(Modifier.align(Alignment.CenterStart).size(48.dp).clip(RoundedCornerShape(12.dp))
                    .semantics { contentDescription = mediaLabel }.alpha(if (busy) .45f else 1f), onClick = onOpenMedia, enabled = !busy) {
                    if (thumb != null) Image(thumb.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else OImage(R.drawable.oi_thumb_placeholder, 46.dp)
                }
                val shutterLabel = tr(when {
                    cs.canStop -> "Stop capture"
                    cs.isPhoto -> "Take photo"
                    else -> "Start recording"
                })
                PressBox(Modifier.align(Alignment.Center).size(shutterSize).semantics { contentDescription = shutterLabel }
                    .alpha(if (cs.canShoot) 1f else 0.5f), onClick = CaptureController::shutter, enabled = cs.canShoot) {
                    Canvas(Modifier.fillMaxSize()) {
                        val stroke = 3.dp.toPx()
                        drawCircle(Color.White, radius = size.width / 2f - stroke / 2, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                        if (cs.canStop) {
                            val side = size.width * .39f
                            drawRoundRect(OColors.Red, Offset((size.width - side) / 2f, (size.height - side) / 2f),
                                androidx.compose.ui.geometry.Size(side, side), androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()))
                        } else drawCircle(if (cs.isPhoto) Color.White else OColors.Red, radius = size.width / 2f - 7.dp.toPx())
                    }
                }
                if (!busy) Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                    CaptureIcon("Adjust parameters", if (inline) R.drawable.oi_setting_arrow_down else R.drawable.oi_setting_enable,
                        background = true) {
                        if (compact) sheet = "parameters" else inline = !inline
                    }
                }
            }
            if (busy) {
                Text(tr(CaptureController.modeLabelFor(cs.functionMode)), fontSize = 14.sp, color = C_Accent,
                    modifier = Modifier.padding(vertical = 12.dp))
            } else if (cs.supportedModes.isNotEmpty()) {
                Box(Modifier.fillMaxWidth().height(48.dp)) {
                    val index = cs.supportedModes.indexOf(cs.functionMode).coerceAtLeast(0)
                    val slot = 124.dp
                    val list = rememberLazyListState(index)
                    LaunchedEffect(index, cs.supportedModes) { list.animateScrollToItem(index) }
                    LazyRow(Modifier.fillMaxSize().padding(horizontal = 48.dp), state = list,
                        verticalAlignment = Alignment.CenterVertically,
                        contentPadding = PaddingValues(horizontal = ((this@BoxWithConstraints.maxWidth - 96.dp - slot) / 2).coerceAtLeast(0.dp))) {
                        items(cs.supportedModes, key = { it.name }) { mode ->
                            val selected = mode == cs.functionMode
                            Text(tr(CaptureController.modeLabelFor(mode)), maxLines = 1,
                                color = if (selected) C_Accent else Color.White, textAlign = TextAlign.Center,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, fontSize = 14.sp,
                                modifier = Modifier.width(slot).selectable(selected, enabled = cs.adjustable, role = Role.Tab) {
                                    CaptureController.switchFunctionMode(mode)
                                }.padding(vertical = 13.dp))
                        }
                    }
                    if (cs.supportedModes.size > 1) Box(Modifier.align(Alignment.CenterEnd)) {
                        CaptureIcon("Shooting modes", R.drawable.oi_mode_menu, cs.adjustable) { sheet = "mode" }
                    }
                }
            } else if (!cs.loadingParams && !cs.preparingPreview) {
                Text(tr("Refresh camera settings"), color = C_Accent, modifier = Modifier.clickable { CaptureController.refresh() }.padding(12.dp))
            }
        }
        if (sheet.isNotEmpty()) {
            CaptureSheet(
                title = when (sheet) {
                    "mode" -> "Shooting modes"
                    "resolution" -> if (cs.isPhoto) "Photo Size & Aspect Ratio" else "Resolution & Frame Rate"
                    "parameters" -> "Adjust parameters"
                    "leave" -> "Leave capture?"
                    else -> "Camera Menu"
                },
                dismiss = ::dismiss,
            ) {
                when (sheet) {
                    "mode" -> CaptureChoices(cs.supportedModes, cs.functionMode, cs.adjustable, CaptureController::modeLabelFor) {
                        CaptureController.switchFunctionMode(it)
                        dismiss()
                    }
                    "parameters" -> ParamPanel(cs, selectedParam, compact = false, select = { selectedParam = it })
                    "resolution" -> ResolutionPanel(cs, ::dismiss)
                    "leave" -> {
                        Text(tr("Capture may continue on the camera."), color = C_Dim, modifier = Modifier.padding(bottom = 12.dp))
                        MenuItem("Stay", action = ::dismiss)
                        MenuItem("Leave capture", action = onExit)
                    }
                    "menu" -> {
                        MenuItem("Adjust parameters") { sheet = "parameters" }
                        MenuItem("RTMP Live Stream") { dismiss(); onOpenLiveStream() }
                        MenuItem("Capture Settings") { dismiss(); onOpenSettings() }
                        MenuItem("Refresh camera settings") { dismiss(); CaptureController.refresh(); CameraSdk.refresh() }
                        MenuItem("Disconnect Camera", danger = true) { dismiss(); CameraSdk.disconnect(); onExit() }
                    }
                }
            }
        }
    }
}

@Composable
private fun LensSelector(cs: CaptureUiState, busy: Boolean, modifier: Modifier = Modifier) {
    if (busy || SensorMode.ALL !in cs.supportedLenses) return
    val single = cs.supportedLenses.firstOrNull { it == SensorMode.REAR || it == SensorMode.FRONT } ?: return
    Row(modifier.background(glass, CircleShape).padding(4.dp)) {
        listOf("360°" to SensorMode.ALL, "Single-Lens" to single).forEach { (label, target) ->
            val selected = if (target == SensorMode.ALL) cs.lens == target else cs.lens == SensorMode.REAR || cs.lens == SensorMode.FRONT
            CaptureChip(label, selected, cs.adjustable) { if (!selected) CaptureController.selectLens(target) }
        }
    }
}

@Composable
private fun LensActions(cs: CaptureUiState) {
    if (cs.lens != SensorMode.ALL && SensorMode.FRONT in cs.supportedLenses && SensorMode.REAR in cs.supportedLenses) {
        CaptureIcon("Flip lens", R.drawable.oi_lens_flip, cs.adjustable, background = true) { CaptureController.flipLens() }
    }
    if (cs.horizonSupported) {
        CaptureIcon("Horizon Lock", if (cs.horizonOn) R.drawable.oi_stab_on else R.drawable.oi_stab_off,
            cs.adjustable, cs.horizonOn, background = true) { CaptureController.toggleHorizon() }
    }
}

@Composable
private fun CaptureIcon(
    label: String, res: Int, enabled: Boolean = true, selected: Boolean = false,
    background: Boolean = false, onClick: () -> Unit,
) {
    val description = tr(label)
    PressBox(Modifier.size(48.dp).clip(CircleShape).background(if (background) glass else Color.Transparent)
        .semantics { contentDescription = description }.alpha(if (enabled) 1f else .42f), onClick, enabled = enabled) {
        OImage(res, if (background) 32.dp else 24.dp)
        if (selected) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(5.dp).background(C_Accent, CircleShape))
    }
}

@Composable
private fun CaptureChip(label: String, selected: Boolean, enabled: Boolean, modifier: Modifier = Modifier, action: () -> Unit) {
    Box(modifier.heightIn(min = 42.dp).clip(RoundedCornerShape(24.dp))
        .background(if (selected) C_Accent else C_PanelHigh)
        .selectable(selected, enabled, role = Role.RadioButton, onClick = action)
        .padding(horizontal = 14.dp, vertical = 9.dp), contentAlignment = Alignment.Center) {
        Text(tr(label), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center, color = if (selected) Color.Black else Color.White)
    }
}

@Composable
private fun <T> CaptureChoices(items: List<T>, current: T?, enabled: Boolean, label: (T) -> String, pick: (T) -> Unit) {
    items.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pair.forEach { value ->
                CaptureChip(label(value), value == current, enabled, Modifier.weight(1f)) { pick(value) }
            }
            if (pair.size < 2) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun CaptureSheet(title: String, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0x66000000))
        .clickable(remember { MutableInteractionSource() }, indication = null, onClick = dismiss)) {
        Column(Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight(.72f)
            .background(C_Panel, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .clickable(remember { MutableInteractionSource() }, indication = null) {}.padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tr(title), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = dismiss) { Icon(Icons.Default.Close, tr("Close"), tint = Color.White) }
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp), content = content)
        }
    }
}

@Composable
private fun MenuItem(label: String, danger: Boolean = false, action: () -> Unit) {
    Text(tr(label), color = if (danger) Color(0xFFFF8277) else Color.White, fontSize = 15.sp,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(14.dp)).background(C_PanelHigh)
            .clickable(onClick = action).padding(16.dp))
}

@Composable
private fun ParamPanel(cs: CaptureUiState, selected: String, compact: Boolean, select: (String) -> Unit, expand: () -> Unit = {}) {
    val row = cs.option(selected) ?: cs.options.firstOrNull()
    Column(Modifier.fillMaxWidth().background(C_Panel, RoundedCornerShape(16.dp)).padding(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (row == null) Text(tr(if (cs.loadingParams) "Loading…" else "No adjustable parameters"),
                color = C_Dim, fontSize = 14.sp, modifier = Modifier.weight(1f))
            else Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                cs.options.forEach { option ->
                    val active = row.key == option.key
                    Column(Modifier.clip(RoundedCornerShape(10.dp)).background(if (active) C_PanelHigh else Color.Transparent)
                        .selectable(active, role = Role.Tab) { select(option.key) }.padding(horizontal = 11.dp, vertical = 7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(tr(option.label), color = if (active) C_Accent else C_Dim, fontSize = 12.sp)
                        Text(tr(option.display(option.current)), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            if (compact && row != null) IconButton(onClick = expand) {
                Icon(Icons.Default.KeyboardArrowUp, tr("More options"), tint = C_Accent)
            } else IconButton(enabled = cs.adjustable, onClick = CaptureController::refresh) {
                Icon(Icons.Default.Refresh, tr("Refresh camera settings"), tint = C_Accent)
            }
        }
        if (row != null) {
            Spacer(Modifier.height(10.dp))
            if (compact) key(row.key, row.values) {
                val list = rememberLazyListState()
                LaunchedEffect(row.current) { list.scrollToItem((row.values.indexOf(row.current) - 1).coerceAtLeast(0)) }
                LazyRow(Modifier.fillMaxWidth(), state = list, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(row.values) { choice ->
                        CaptureChip(row.display(choice), choice == row.current, cs.adjustable) { CaptureController.selectOption(row, choice) }
                    }
                }
            } else CaptureChoices(row.values, row.current, cs.adjustable, row::display) { CaptureController.selectOption(row, it) }
        }
    }
}

@Composable
private fun ResolutionPanel(cs: CaptureUiState, dismiss: () -> Unit) {
    if (cs.isPhoto) {
        if (cs.photoSizeOptions.isNotEmpty()) {
            Text(tr("Aspect Ratio"), color = C_Dim, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
            CaptureChoices(cs.photoSizeOptions, cs.photoSize, cs.adjustable, { it.ratio() }, CaptureController::setPhotoSize)
        }
        if (cs.photoResOptions.isNotEmpty()) {
            Text(tr("Resolution"), color = C_Dim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
            CaptureChoices(cs.photoResOptions, cs.photoRes, cs.adjustable, { res ->
                val dims = res.name.removePrefix("RES_").split('_').mapNotNull { it.toIntOrNull() }
                if (dims.size >= 2) "${dims[0].toLong() * dims[1] / 1_000_000} MP\n${dims[0]}×${dims[1]}" else res.name
            }) { CaptureController.setPhotoResolution(it); dismiss() }
        }
    } else {
        val groups = cs.videoResOptions.sortedByDescending { it.width.toLong() * it.height }.groupBy { it.width to it.height }
        groups.forEach { (dimensions, options) ->
            Text("${dimensions.first}×${dimensions.second}", color = C_Dim, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                options.sortedBy { it.fps }.forEach { res ->
                    CaptureChip("${res.fps} fps", cs.videoRes == res, cs.adjustable) {
                        CaptureController.setVideoResolution(res)
                        dismiss()
                    }
                }
            }
        }
    }
}
