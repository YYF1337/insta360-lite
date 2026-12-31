package com.insta360lite.app.ui.screens

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleEventObserver
import com.arashivision.sdk.camera.core.model.FunctionMode
import com.arashivision.sdk.camera.core.model.option.SensorMode
import com.arashivision.sdk.camera.core.model.photography.RecordResolution
import com.insta360lite.app.R
import androidx.compose.ui.graphics.asImageBitmap
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.media.MediaLibrary
import com.insta360lite.app.core.media.MediaEntry
import com.insta360lite.app.core.sdk.CameraSdk
import com.insta360lite.app.core.sdk.CaptureController
import com.insta360lite.app.core.sdk.CaptureUiState
import com.insta360lite.app.core.sdk.DeviceTools
import com.insta360lite.app.core.sdk.PreviewController
import com.insta360lite.app.ui.components.OColors
import com.insta360lite.app.ui.components.OImage
import com.insta360lite.app.ui.components.PressBox
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.insta360lite.app.core.i18n.tr
import com.insta360lite.app.core.i18n.trStatic

private val C_Bg = Color(0xFF000000)
private val C_Panel = Color(0xFF161616)
private val C_PanelHigh = Color(0xFF262626)
private val C_Accent = Color(0xFFFFD400)
private val C_Text = Color(0xFFFFFFFF)
private val C_Dim = Color(0xFF9A9A9A)
private val C_Red = Color(0xFFFF4040)

@Composable
fun CaptureScreen(
    onExit: (() -> Unit)? = null,
    onOpenSettings: () -> Unit = {},
    onOpenLiveStream: () -> Unit = {},
    onOpenAlbum: () -> Unit = {},
    onOpenDetail: (MediaEntry) -> Unit = {},
) {
    val st by CameraSdk.state.collectAsState()
    if (!st.connected) {
        LaunchedEffect(Unit) { onExit?.invoke() }
        Box(Modifier.fillMaxSize().background(C_Bg))
        return
    }
    CaptureLiveScreen(st.battery, st.storageFreeGb, onExit, onOpenSettings, onOpenLiveStream, onOpenAlbum)
}

/**
 * 1:1 clean-room replica of activity_capture.xml (v2.39.0, 480dpi reference metrics).
 * Preview lifecycle and all CaptureController SDK calls are unchanged.
 */
@Composable
private fun CaptureLiveScreen(
    battery: Int,
    storageFreeGb: Double,
    onExit: (() -> Unit)?,
    onOpenSettings: () -> Unit,
    onOpenLiveStream: () -> Unit,
    onOpenAlbum: () -> Unit,
) {
    var sheet by rememberSaveable { mutableStateOf("") }
    var inlineOpen by rememberSaveable { mutableStateOf(false) }
    val cs by CaptureController.state.collectAsState()
    val lib by MediaLibrary.state.collectAsState()
    val settings by SettingsPrefs.state.collectAsState()
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var containerRef by remember { mutableStateOf<android.widget.FrameLayout?>(null) }

    LaunchedEffect(Unit) {
        CaptureController.attach()
        CaptureController.refreshRemaining()
        delay(5000)
        CameraSdk.refresh()
        CaptureController.refreshRemaining()
    }

    LaunchedEffect(Unit) {
        MediaLibrary.reload()
        CaptureController.events.collect { msg ->
            if (msg.startsWith("Saved")) {
                delay(1200)
                MediaLibrary.reload()
                CaptureController.refreshRemaining()
            }
        }
    }

    val latestEntry = lib.cameraItems.firstOrNull() ?: lib.localItems.firstOrNull()
    var thumbBmp by remember(latestEntry?.key) { mutableStateOf<android.graphics.Bitmap?>(latestEntry?.let { MediaLibrary.cachedThumb(it.key) }) }
    LaunchedEffect(latestEntry?.key) {
        thumbBmp = if (latestEntry != null) MediaLibrary.loadThumb(latestEntry) else null
    }

    DisposableEffect(lifecycleOwner) {
        val app = ctx.applicationContext as android.app.Application
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_START -> PreviewController.start(app)
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> PreviewController.stop(containerRef)
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            PreviewController.stop(containerRef)
            CaptureController.detach()
        }
    }

    val lens360 = cs.lens == SensorMode.ALL
    val ratioLabel = cs.videoRes?.let { aspectLabel(it.width, it.height) } ?: if (lens360) "2:1" else "16:9"
    val photoRatioLabel = when (cs.photoSize?.name) {
        "SIZE_16_9" -> "16:9"
        "SIZE_1_1" -> "1:1"
        "SIZE_9_16" -> "9:16"
        "SIZE_4_3" -> "4:3"
        "SIZE_27_10" -> "2.7:1"
        else -> if (cs.photoResW > 0 && cs.photoResH > 0) aspectLabel(cs.photoResW, cs.photoResH) else if (lens360) "2:1" else "4:3"
    }

    Box(Modifier.fillMaxSize().background(C_Bg)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                android.widget.FrameLayout(c).also { fl ->
                    containerRef = fl
                    PreviewController.attach(fl, lifecycleOwner.lifecycle, ctx.applicationContext as android.app.Application)
                }
            },
        )

        if (settings.gridOverlay) {
            Canvas(Modifier.fillMaxSize()) {
                val col = Color(0x55FFFFFF)
                for (i in 1..2) {
                    val x = size.width * i / 3f
                    val y = size.height * i / 3f
                    drawLine(col, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5f)
                    drawLine(col, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5f)
                }
            }
        }
        if (settings.levelGauge) {
            var hx by remember { mutableStateOf(1f) }
            var hy by remember { mutableStateOf(0f) }
            DisposableEffect(Unit) {
                val sm = ctx.getSystemService(android.content.Context.SENSOR_SERVICE) as? SensorManager
                val sensor = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        val gx = event.values[0]
                        val gy = event.values[1]
                        // Horizon direction in screen coords is perpendicular to the gravity up-vector (gx, -gy).
                        val dx = gy
                        val dy = gx
                        val len = kotlin.math.sqrt(dx * dx + dy * dy)
                        if (len > 0.001f) {
                            hx = dx / len
                            hy = dy / len
                        }
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
                }
                if (sm != null && sensor != null) sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
                onDispose { sm?.unregisterListener(listener) }
            }
            Canvas(Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val fixedCol = Color(0x99FFFFFF)
                drawLine(fixedCol, Offset(cx - 12f, cy - 70f), Offset(cx - 12f, cy - 36f), strokeWidth = 2f)
                drawLine(fixedCol, Offset(cx + 12f, cy + 36f), Offset(cx + 12f, cy + 70f), strokeWidth = 2f)
                val col = Color(0xCCFFD400)
                drawLine(col, Offset(cx - hx * 150f, cy - hy * 150f), Offset(cx - hx * 30f, cy - hy * 30f), strokeWidth = 3f)
                drawLine(col, Offset(cx + hx * 30f, cy + hy * 30f), Offset(cx + hx * 150f, cy + hy * 150f), strokeWidth = 3f)
            }
        }

        // bg_capture_top_shadow: 160dp linear #80000000 -> #00141313
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(160.dp)
                .background(Brush.verticalGradient(listOf(Color(0x80000000), Color(0x00141313)))),
        )
        // bg_capture_bottom_shadow: 260dp
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(260.dp)
                .background(Brush.verticalGradient(listOf(Color(0x00141313), Color(0x80000000)))),
        )

        // capture_btn_back: 40x40dp marginStart 15dp, centered at y=66.67dp
        PressBox(
            modifier = Modifier.align(Alignment.TopStart).padding(start = 15.dp, top = 46.67.dp).size(40.dp),
            onClick = { onExit?.invoke() },
        ) {
            OImage(R.drawable.oi_cap_back, 24.dp)
        }

        // capture_setting_top_bar (starts at x=55dp, 48dp height): 24dp icons at measured centers
        Row(
            Modifier.fillMaxWidth().padding(start = 55.dp, top = 42.67.dp).height(48.dp)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.width(42.67.dp))
            TopIconSlot(onClick = { onOpenSettings() }) {
                OImage(R.drawable.oi_cap_hex_settings, 24.dp)
            }
            TopIconSlot(onClick = { sheet = "menu"; inlineOpen = false }) {
                OImage(R.drawable.oi_cap_tri_circle, 24.dp)
            }
            TopIconSlot(onClick = { CaptureController.setHdrOn(!cs.hdrOn) }) {
                Box(contentAlignment = Alignment.Center) {
                    OImage(R.drawable.oi_cap_pureshot, 24.dp)
                    if (cs.hdrOn) {
                        Box(
                            Modifier.align(Alignment.BottomCenter).offset(y = 5.dp)
                                .size(4.dp).clip(CircleShape).background(OColors.Yellow),
                        )
                    }
                }
            }
            TopIconSlot(onClick = { CaptureController.cycleFov() }) {
                OImage(R.drawable.oi_cap_linear, 24.dp)
            }
            TopIconSlot(onClick = { sheet = if (cs.isPhoto) "ratio" else "fps" }) {
                if (!cs.isPhoto) {
                    val parts = cs.videoResShortLabel.trim().split(" ")
                    val topT = parts.firstOrNull()?.ifBlank { null } ?: "4K"
                    val botT = parts.getOrNull(1) ?: (cs.videoRes?.fps?.toString() ?: "60")
                    Box(
                        Modifier.border(1.4.dp, Color.White, RoundedCornerShape(3.dp))
                            .padding(horizontal = 4.dp, vertical = 1.5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(tr(topT), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White, lineHeight = 10.sp)
                            Text(tr(botT), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White, lineHeight = 10.sp)
                        }
                    }
                } else {
                    Box(
                        Modifier.border(1.4.dp, Color.White, RoundedCornerShape(3.dp))
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(tr(photoRatioLabel), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White, lineHeight = 12.sp)
                    }
                }
            }
        }

        // cpv_sensor_mode_tab: 176x44dp capsule, marginTop 20dp below top_bar (y=110.67dp)
        val lensChips = buildList {
            if (SensorMode.ALL in cs.supportedLenses) add("360°" to SensorMode.ALL)
            if (SensorMode.REAR in cs.supportedLenses) add("Single-Lens" to SensorMode.REAR)
            else if (SensorMode.FRONT in cs.supportedLenses) add("Single-Lens" to SensorMode.FRONT)
        }
        fun isChipSelected(target: SensorMode): Boolean =
            if (target == SensorMode.ALL) cs.lens == SensorMode.ALL
            else cs.lens == SensorMode.REAR || cs.lens == SensorMode.FRONT
        if (lensChips.size > 1) {
            val selIdx = lensChips.indexOfFirst { isChipSelected(it.second) }.coerceAtLeast(0)
            val pillOffset by animateDpAsState(
                targetValue = (selIdx * 84).dp,
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                label = "lens_pill",
            )
            Box(
                Modifier.align(Alignment.TopCenter).padding(top = 110.67.dp)
                    .size(width = 176.dp, height = 44.dp)
                    .clip(RoundedCornerShape(22.dp)).background(OColors.CapsuleGrey),
            ) {
                Box(
                    Modifier.padding(start = 4.dp, top = 4.dp)
                        .offset(x = pillOffset)
                        .size(width = 84.dp, height = 36.dp)
                        .clip(RoundedCornerShape(18.dp)).background(Color.White),
                )
                Row(Modifier.fillMaxSize()) {
                    lensChips.forEach { (label, sm) ->
                        val sel = isChipSelected(sm)
                        Box(
                            Modifier.weight(1f).fillMaxHeight().clickable {
                                if (!sel) CaptureController.selectLens(sm)
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(tr(label),
                                color = if (sel) Color.Black else Color.White,
                                fontSize = if (label == "Single-Lens") 13.sp else 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // layout_camera_state: marginStart 20dp, top y=166.67dp; 20dp icons + 14sp #CCFFFFFF
        val storageLabel = if (cs.isPhoto) {
            val est = cs.remaining ?: (storageFreeGb * 1024 / 18).toInt()
            if (est >= 9999 || (storageFreeGb <= 0 && cs.remaining == null)) "9999+" else est.toString()
        } else {
            val secs = cs.remaining?.takeIf { it > 0 } ?: (storageFreeGb * 1024 * 5 / 3).toInt()
            when {
                secs <= 0 -> "--"
                secs >= 3600 -> "${secs / 3600}h${(secs % 3600) / 60}m"
                secs >= 60 -> "${secs / 60}m"
                else -> "${secs}s"
            }
        }
        Column(Modifier.align(Alignment.TopStart).padding(start = 20.dp, top = 166.67.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OImage(R.drawable.oi_sd_icon, 20.dp)
                Spacer(Modifier.width(4.dp))
                Text(tr(storageLabel), color = Color(0xCCFFFFFF), fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OImage(R.drawable.oi_battery_icon, 20.dp)
                Spacer(Modifier.width(4.dp))
                Text(tr("$battery%"), color = Color(0xCCFFFFFF), fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            if (cs.selfTimer > 0) {
                Text(tr("Timer ${cs.selfTimer}s"), color = OColors.Yellow, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }

        // capture_tip_low_resolution: 16sp centered white
        Text(tr("Preview is compressed"),
            color = Color.White,
            fontSize = 16.sp,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 249.67.dp),
        )

        // ll_right_icon_btn_list: 44dp buttons, marginEnd 16dp, vertical pitch 52dp (8dp bottom margin)
        Column(
            Modifier.align(Alignment.TopEnd).padding(top = 396.dp, end = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (cs.supportedLenses.count { it != SensorMode.UNKNOWN } >= 2) {
                PressBox(modifier = Modifier.size(44.dp), onClick = { CaptureController.flipLens() }) {
                    Image(
                        painter = painterResource(id = R.drawable.oi_lens_flip),
                        contentDescription = "Flip lens",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val hOn = cs.horizonOn
                PressBox(
                    modifier = Modifier.size(44.dp),
                    onClick = { CaptureController.toggleHorizon() },
                ) {
                    Image(
                        painter = painterResource(id = if (hOn) R.drawable.oi_stab_on else R.drawable.oi_stab_off),
                        contentDescription = "Horizon Lock",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                }
                Text(tr(if (hOn) "ON" else "OFF"),
                    color = if (hOn) OColors.Yellow else Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(Color(0x66000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }

        // capture_time_layout: 28dp height pill above shutter (marginBottom 22dp above shutter top)
        if (cs.isRecording) {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 164.dp)
                    .height(28.dp).clip(RoundedCornerShape(90.dp)).background(Color(0x99333740))
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(Color.White))
                Spacer(Modifier.width(6.dp))
                Text(tr(formatSec(cs.recordSeconds)), color = Color.White, fontSize = 16.sp)
            }
        } else if (cs.isWorking && !cs.isPhoto) {
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 164.dp)
                    .clip(RoundedCornerShape(90.dp)).background(OColors.CircleBtn).padding(horizontal = 14.dp, vertical = 5.dp),
            ) {
                Text(tr("Processing"), color = Color.White, fontSize = 13.sp)
            }
        }

        // Photo processing mask (official: dark scrim + center white circle + "Process photo, please wait...")
        if (cs.isWorking && !cs.isRecording && cs.isPhoto) {
            Box(Modifier.fillMaxSize().background(Color(0x33000000))) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(64.dp).clip(CircleShape).background(Color.White),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Star, null, tint = Color(0xFF333333), modifier = Modifier.size(28.dp))
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(tr("Process photo, please wait..."), color = Color.White, fontSize = 14.sp)
                }
            }
        }

        // Inline parameter strip (popup_horizontal_capture_setting: item 104dp, 18sp bold #80FFFFFF/#FFFFFF)
        AnimatedVisibility(
            visible = inlineOpen && sheet.isEmpty(),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 150.dp),
            enter = fadeIn(tween(200)) + expandVertically(tween(250, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(180)) + shrinkVertically(tween(220, easing = FastOutSlowInEasing)),
        ) {
            InlineParamPanel(state = cs)
        }

        // layout_shutter_area: marginBottom 78dp, height 132dp
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 78.dp).height(132.dp)) {
            // capture_btn_thumbnail: 44x44dp, marginStart 32dp, center aligned with shutter center
            PressBox(
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 32.dp, bottom = 10.dp)
                    .size(44.dp).clip(CircleShape),
                onClick = { onOpenAlbum() },
            ) {
                val bmp = thumbBmp
                if (bmp != null) {
                    Image(bitmap = bmp.asImageBitmap(), contentDescription = "Latest media", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    OImage(R.drawable.oi_thumb_placeholder, 44.dp)
                }
            }

            // capture_btn_shutter: 64x64dp centered
            OfficialShutterButton(
                state = cs,
                onClick = { if (!cs.isWorking || cs.isRecording) CaptureController.shutter() },
                modifier = Modifier.align(Alignment.BottomCenter),
            )

            // capture_btn_setting (44dp, marginEnd to AAA = 16dp) + capture_btn_aaa (44dp, marginEnd 32dp)
            Row(
                Modifier.align(Alignment.BottomEnd).height(64.dp).padding(end = 32.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PressBox(
                    modifier = Modifier.size(44.dp).clip(CircleShape)
                        .background(if (inlineOpen && sheet.isEmpty()) Color(0x1AFFFFFF) else Color.Transparent),
                    onClick = {
                        if (sheet.isNotEmpty()) sheet = ""
                        inlineOpen = !inlineOpen
                    },
                ) {
                    OImage(
                        if (inlineOpen && sheet.isEmpty()) R.drawable.oi_setting_arrow_down else R.drawable.oi_setting_enable,
                        if (inlineOpen && sheet.isEmpty()) 32.dp else 29.dp,
                    )
                }
                Spacer(Modifier.width(16.dp))
                PressBox(
                    modifier = Modifier.size(44.dp).clip(CircleShape).background(OColors.CircleBtn),
                    onClick = { inlineOpen = false; sheet = "ev" },
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(tr(if (cs.exposureAuto) "AUTO" else "MAN"), color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold, lineHeight = 9.sp)
                        Box(Modifier.background(Color.White, RoundedCornerShape(1.dp)).padding(horizontal = 2.dp)) {
                            Text(tr("MODE"), color = Color.Black, fontSize = 6.sp, fontWeight = FontWeight.Bold, lineHeight = 7.sp)
                        }
                    }
                }
            }
        }

        // capture_wheel_view: 28dp height, marginBottom 34dp, active item centered at x = screenCenter
        BoxWithConstraints(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 34.dp).height(28.dp)) {
            val density = LocalDensity.current
            val slotDp = 132.dp
            val slotPx = with(density) { slotDp.toPx() }.toInt().coerceAtLeast(1)
            val halfPadDp = ((maxWidth - slotDp) / 2).coerceAtLeast(0.dp)
            val fmList = buildList {
                if (cs.supportedModes.isNotEmpty()) addAll(cs.supportedModes.distinct())
                else addAll(listOf(FunctionMode.PHOTO_NORMAL, FunctionMode.VIDEO_NORMAL))
            }
            var selectedIdx = fmList.indexOf(cs.functionMode)
            if (selectedIdx < 0) selectedIdx = fmList.indexOfFirst { CaptureController.modeLabelFor(it) == cs.modeLabel }
            if (selectedIdx < 0) selectedIdx = 0
            val scrollState = rememberScrollState()

            LaunchedEffect(selectedIdx, slotPx) {
                scrollState.animateScrollTo(selectedIdx * slotPx, tween(220, easing = FastOutSlowInEasing))
            }

            Row(
                Modifier.fillMaxWidth().horizontalScroll(scrollState),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.width(halfPadDp))
                fmList.forEach { fm ->
                    val label = CaptureController.modeLabelFor(fm)
                    val sel = fmList[selectedIdx] == fm
                    Box(
                        Modifier.width(slotDp).height(28.dp).clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { CaptureController.switchFunctionMode(fm) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(tr(label),
                            color = if (sel) OColors.Yellow else Color.White,
                            fontSize = if (sel) 16.sp else 14.sp,
                            fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Spacer(Modifier.width(halfPadDp))
            }
        }

        // icon_menu_choose_sub_mode: 48x48dp, marginEnd 9dp, aligned with wheel center
        PressBox(
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 9.dp, bottom = 24.dp).size(48.dp),
            onClick = { inlineOpen = false; sheet = "mode" },
        ) {
            OImage(R.drawable.oi_mode_menu, 26.dp, tint = Color.White)
        }

        when (sheet) {
            "mode" -> ModeSheet(current = cs.functionMode, supported = cs.supportedModes, onDismiss = { sheet = "" }) { fm ->
                CaptureController.switchFunctionMode(fm)
                sheet = ""
            }
            "ev" -> ExposurePanel(state = cs, onDismiss = { sheet = "" })
            "ratio" -> if (cs.isPhoto) {
                PhotoSizePanel(state = cs, onDismiss = { sheet = "" }) { r ->
                    CaptureController.setPhotoResolution(r)
                    sheet = ""
                }
            } else ResolutionPanel(state = cs, ratioOnly = false, onDismiss = { sheet = "" }) { res ->
                CaptureController.setVideoResolution(res)
                sheet = ""
            }
            "fps" -> ResolutionPanel(state = cs, ratioOnly = false, onDismiss = { sheet = "" }) { res ->
                CaptureController.setVideoResolution(res)
                sheet = ""
            }
            "menu" -> MenuPanel(
                onDismiss = { sheet = "" },
                onOpenLiveStream = { sheet = ""; onOpenLiveStream() },
                onOpenWifi = { sheet = ""; onOpenSettings() },
                onDisconnect = { sheet = ""; CameraSdk.disconnect(); onExit?.invoke() },
            )
        }
    }
}

@Composable
private fun TopIconSlot(onClick: () -> Unit, content: @Composable () -> Unit) {
    PressBox(
        modifier = Modifier.width(67.25.dp).fillMaxHeight(),
        onClick = onClick,
        contentAlignment = Alignment.CenterStart,
    ) {
        content()
    }
}

@Composable
private fun OfficialShutterButton(state: CaptureUiState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PressBox(modifier = modifier.size(64.dp), onClick = onClick, scaleDown = 0.92f) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            // White outer ring 64dp outer diameter, ~2.67dp stroke; inner solid circle ~54.3dp diameter
            val strokePx = 2.67.dp.toPx()
            val ringRadius = w / 2f - strokePx / 2f
            drawCircle(Color.White, radius = ringRadius, style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokePx))
            val innerRadius = 27.15.dp.toPx()
            if (state.isRecording || (state.isWorking && !state.isPhoto)) {
                val side = 23.dp.toPx()
                drawRoundRect(
                    color = OColors.Red,
                    topLeft = Offset((w - side) / 2f, (w - side) / 2f),
                    size = androidx.compose.ui.geometry.Size(side, side),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
                )
            } else {
                drawCircle(if (state.isPhoto) Color.White else OColors.Red, radius = innerRadius)
            }
        }
    }
}

@Composable
private fun InlineParamPanel(state: CaptureUiState) {
    var tab by rememberSaveable { mutableStateOf("EV") }
    val tabs = listOf("EV", "WB", "ISO", "FOV", "Timer", "Stab", "Color")
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(12.dp)).background(Color(0xD9202228))
            .padding(vertical = 8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            tabs.forEach { t ->
                val sel = tab == t
                Text(tr(if (t == "Stab" && state.stabOptions.isEmpty()) "Horizon" else t),
                    color = if (sel) OColors.Yellow else OColors.White80,
                    fontSize = 12.sp,
                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.clickable { tab = t }.padding(vertical = 2.dp),
                )
            }
            if (tab in listOf("EV", "WB", "ISO")) {
                Text(tr(if (state.exposureAuto) "Auto ✓" else "Auto"),
                    color = if (state.exposureAuto) OColors.Yellow else OColors.White80,
                    fontSize = 12.sp,
                    modifier = Modifier.clickable { CaptureController.setExposureAuto(true) }.padding(vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        val options: List<Triple<String, Boolean, () -> Unit>> = when (tab) {
            "EV" -> state.evOptions.map { v ->
                val txt = if (v > 0) "+%.1f".format(v) else "%.1f".format(v)
                Triple(txt, kotlin.math.abs(state.ev - v) < 0.01, { CaptureController.setEv(v) })
            }
            "WB" -> state.wbOptions.map { v -> Triple("${v}K", state.wb == v, { CaptureController.setWb(v) }) }
            "ISO" -> state.isoOptions.map { v -> Triple("ISO $v", state.iso == v, { CaptureController.setIso(v) }) }
            "FOV" -> state.fovOptions.map { f -> Triple(state.fovLabelOf(f), state.fov == f, { CaptureController.setFov(f) }) }
            "Timer" -> state.selfTimerOptions.map { v -> Triple(if (v == 0) "Off" else "${v}s", state.selfTimer == v, { CaptureController.setSelfTimer(v) }) }
            "Stab" -> if (state.stabOptions.isNotEmpty()) {
                state.stabOptions.map { s -> Triple(s.name.replace('_', ' '), state.stabLevel == s, { CaptureController.setStabLevel(s) }) }
            } else listOf(
                Triple("Horizon OFF", !state.horizonOn, { CaptureController.setHorizonOn(false) }),
                Triple("Horizon ON", state.horizonOn, { CaptureController.setHorizonOn(true) }),
            )
            else -> state.colorOptions.map { c -> Triple(c.name, state.colorMode == c, { CaptureController.setColorMode(c) }) }
        }

        if (options.isEmpty()) {
            Text(tr("Options unavailable in current mode"), color = OColors.White40, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
        } else {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                options.forEach { (label, sel, act) ->
                    Box(
                        Modifier.width(104.dp).height(32.dp).clickable { act() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(tr(label),
                            color = if (sel) Color.White else OColors.White80,
                            fontSize = if (label.length > 8) 13.sp else 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            // Tick ruler: 1.5dp wide white marks, 12dp minor / 16dp major
            Canvas(Modifier.fillMaxWidth().height(16.dp).padding(horizontal = 12.dp)) {
                val step = 16.dp.toPx()
                val minorH = 12.dp.toPx()
                val majorH = 16.dp.toPx()
                val sw = 1.5.dp.toPx()
                var x = 0f
                var i = 0
                while (x < size.width) {
                    val h = if (i % 4 == 0) majorH else minorH
                    drawLine(Color(0x88FFFFFF), Offset(x, size.height - h), Offset(x, size.height), strokeWidth = sw)
                    x += step
                    i++
                }
            }
        }
    }
}

private fun CaptureUiState.fovLabelOf(f: com.arashivision.sdk.camera.core.model.photography.FovType): String = when (f) {
    com.arashivision.sdk.camera.core.model.photography.FovType.LINEAR -> "LINEAR"
    com.arashivision.sdk.camera.core.model.photography.FovType.WIDE -> "WIDE"
    com.arashivision.sdk.camera.core.model.photography.FovType.ULTRAWIDE -> "ULTRA"
    com.arashivision.sdk.camera.core.model.photography.FovType.NARROW -> "NARROW"
    com.arashivision.sdk.camera.core.model.photography.FovType.MEGA_VIEW -> "MEGA"
    com.arashivision.sdk.camera.core.model.photography.FovType.DE_WARP -> "DEWARP"
    com.arashivision.sdk.camera.core.model.photography.FovType.LINEAR_PLUS -> "LIN+"
    else -> f.name
}

private fun formatSec(s: Long): String = "%02d:%02d".format(s / 60, s % 60)

private fun aspectLabel(w: Int, h: Int): String {
    if (w <= 0 || h <= 0) return "16:9"
    val r = w.toFloat() / h
    return when {
        kotlin.math.abs(r - 16f / 9f) < 0.08f -> "16:9"
        kotlin.math.abs(r - 9f / 16f) < 0.08f -> "9:16"
        kotlin.math.abs(r - 1f) < 0.05f -> "1:1"
        kotlin.math.abs(r - 4f / 3f) < 0.06f -> "4:3"
        kotlin.math.abs(r - 3f / 4f) < 0.06f -> "3:4"
        kotlin.math.abs(r - 2f) < 0.06f -> "2:1"
        else -> "%.2f:1".format(r)
    }
}

private fun modeIcon(fm: FunctionMode): ImageVector = when (fm) {
    FunctionMode.PHOTO_NORMAL -> Icons.Filled.Star
    FunctionMode.VIDEO_NORMAL -> Icons.Filled.PlayArrow
    FunctionMode.VIDEO_PURE -> Icons.Filled.Check
    FunctionMode.PHOTO_BURST -> Icons.Filled.Add
    FunctionMode.VIDEO_LOOP_RECORDING -> Icons.Filled.Refresh
    FunctionMode.VIDEO_TIMELAPSE, FunctionMode.VIDEO_TIMESHIFT -> Icons.Filled.Edit
    else -> Icons.Filled.Build
}

private val LensChipShape = RoundedCornerShape(16.dp)

@Composable
private fun SmallLensChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(tr(text),
        color = if (selected) Color.Black else C_Text,
        fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        modifier = Modifier
            .background(if (selected) Color.White else Color.Transparent, LensChipShape)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 7.dp),
    )
}

@Composable
private fun SheetScrim(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier.weight(1f).fillMaxWidth().background(Color(0x99000000)).clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onDismiss() },
        )
        // Sibling of the dismiss scrim (no clickable ancestor): taps inside the panel can never dismiss it.
        Column(
            Modifier.fillMaxWidth().height(460.dp).background(C_Panel, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 16.dp),
        ) { content() }
    }
}

private fun stabShortLabel(l: com.arashivision.sdk.camera.core.model.photography.FlowStateLevel): String = when (l.name.uppercase()) {
    "CLOSE", "CLOSED", "OFF", "NONE", "DISABLE" -> "OFF"
    "STANDARD" -> "STD"
    else -> l.name.uppercase().take(5)
}

@Composable
private fun ModeSheet(current: FunctionMode, supported: List<FunctionMode>, onDismiss: () -> Unit, onPick: (FunctionMode) -> Unit) {
    val modes = if (supported.isNotEmpty()) supported else listOf(
        FunctionMode.PHOTO_NORMAL, FunctionMode.VIDEO_NORMAL, FunctionMode.VIDEO_PURE,
        FunctionMode.PHOTO_HDR, FunctionMode.PHOTO_INTERVAL, FunctionMode.VIDEO_TIMELAPSE,
        FunctionMode.VIDEO_SLOW_MOTION, FunctionMode.VIDEO_BULLET_TIME, FunctionMode.VIDEO_LOOP_RECORDING,
    )
    SheetScrim(onDismiss) {
        Box(Modifier.fillMaxWidth().padding(bottom = 14.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(C_PanelHigh))
        }
        modes.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                row.forEach { fm ->
                    val label = CaptureController.modeLabelFor(fm)
                    val sel = current == fm
                    Column(
                        Modifier.weight(1f).clickable { onPick(fm) }.padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(58.dp).clip(CircleShape).background(if (sel) C_Accent else C_PanelHigh),
                            contentAlignment = Alignment.Center,
                        ) { Icon(modeIcon(fm), label, tint = if (sel) Color.Black else C_Text) }
                        Spacer(Modifier.height(8.dp))
                        Text(tr(label), color = if (sel) C_Accent else C_Text, fontSize = 12.sp, textAlign = TextAlign.Center)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ExposurePanel(state: CaptureUiState, onDismiss: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf("EV") }
    var auto by remember { mutableStateOf(state.exposureAuto) }
    val tabs = listOf("EV", "WB", "ISO", "Timer", "FOV", "Stab", "Color")
    SheetScrim(onDismiss) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                tabs.forEach { t ->
                    val sel = tab == t
                    Text(tr((if (t == "Stab" && state.stabOptions.isEmpty()) "Horizon" else t)), color = if (sel) Color.Black else C_Text, fontSize = 12.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.background(if (sel) C_Accent else C_PanelHigh, RoundedCornerShape(14.dp))
                            .clickable { tab = t }.padding(horizontal = 9.dp, vertical = 7.dp),
                    )
                }
            }
            PressBox(modifier = Modifier.padding(start = 8.dp).size(34.dp).clip(CircleShape).background(C_PanelHigh), onClick = onDismiss) {
                Icon(Icons.Filled.Check, contentDescription = "OK", tint = C_Text)
            }
        }
        Spacer(Modifier.height(14.dp))
        if (tab == "EV" || tab == "WB" || tab == "ISO") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                Row(Modifier.background(C_PanelHigh, RoundedCornerShape(20.dp)).padding(3.dp)) {
                    SmallLensChip("Auto", selected = auto) { auto = true; CaptureController.setExposureAuto(true) }
                    SmallLensChip("Manual", selected = !auto) { auto = false; CaptureController.setExposureAuto(false) }
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        val values: List<Pair<String, () -> Unit>> = when (tab) {
            "EV" -> state.evOptions.map { v ->
                val txt = if (v > 0) "+%.1f".format(v) else "%.1f".format(v)
                txt to { CaptureController.setEv(v) }
            }
            "WB" -> state.wbOptions.map { v -> "${v}K" to { CaptureController.setWb(v) } }
            "ISO" -> state.isoOptions.map { v -> "ISO $v" to { CaptureController.setIso(v) } }
            "Timer" -> state.selfTimerOptions.map { v -> (if (v == 0) "Off" else "${v}s") to { CaptureController.setSelfTimer(v) } }
            "FOV" -> state.fovOptions.map { f -> f.name to { CaptureController.setFov(f) } }
            "Stab" -> if (state.stabOptions.isNotEmpty()) {
                state.stabOptions.map { s -> stabShortLabel(s) to { CaptureController.setStabLevel(s) } }
            } else listOf(
                "OFF" to { CaptureController.setHorizonOn(false) },
                "ON" to { CaptureController.setHorizonOn(true) },
            )
            else -> state.colorOptions.map { c -> c.name to { CaptureController.setColorMode(c) } }
        }
        val currentText = when (tab) {
            "EV" -> if (state.ev > 0) "+%.1f".format(state.ev) else "%.1f".format(state.ev)
            "WB" -> "${state.wb}K"
            "ISO" -> "ISO ${state.iso}"
            "Timer" -> if (state.selfTimer == 0) "Off" else "${state.selfTimer}s"
            "FOV" -> state.fov.name
            "Stab" -> if (state.stabOptions.isNotEmpty()) stabShortLabel(state.stabLevel) else if (state.horizonOn) "ON" else "OFF"
            else -> state.colorMode.name
        }
        Text(tr("Current: $currentText"), color = C_Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 12.dp))
        if (values.isEmpty()) {
            Text(tr("Options not available for this mode yet — switch mode or pull to refresh."), color = C_Dim, fontSize = 13.sp)
        } else {
            values.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (label, act) ->
                        val isSelChip = currentText == label || (tab == "Timer" && label.replace("s", "") == state.selfTimer.toString())
                        Box(
                            Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(20.dp))
                                .background(if (isSelChip) C_Accent else C_PanelHigh)
                                .clickable { act() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(tr(label), color = if (isSelChip) Color.Black else C_Text, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun PhotoSizePanel(state: CaptureUiState, onDismiss: () -> Unit, onPick: (com.arashivision.sdk.camera.core.model.photography.PhotoResolution) -> Unit) {
    val list = remember(state.photoResOptions) {
        state.photoResOptions.distinct().sortedWith(compareByDescending { it.name })
    }
    SheetScrim(onDismiss) {
        Text(tr("Photo Size & Aspect Ratio"), color = C_Text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp), textAlign = TextAlign.Center)
        if (state.photoSizeOptions.isNotEmpty()) {
            Text(tr("Aspect Ratio"), color = C_Dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.photoSizeOptions.forEach { ps ->
                    val label = when (ps.name) {
                        "SIZE_16_9" -> "16:9"
                        "SIZE_1_1" -> "1:1"
                        "SIZE_9_16" -> "9:16"
                        "SIZE_4_3" -> "4:3"
                        "SIZE_27_10" -> "2.7:1"
                        else -> ps.name.removePrefix("SIZE_")
                    }
                    val sel = state.photoSize == ps
                    Text(tr(label),
                        color = if (sel) Color.Black else C_Text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.background(if (sel) C_Accent else C_PanelHigh, RoundedCornerShape(18.dp))
                            .clickable { CaptureController.setPhotoSize(ps) }
                            .padding(horizontal = 18.dp, vertical = 9.dp),
                    )
                }
            }
        }
        if (list.isNotEmpty()) {
            Text(tr("Resolution"), color = C_Dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
        }
        if (list.isEmpty() && state.photoSizeOptions.isEmpty()) {
            Text(tr("Photo size options are not available in current lens/mode."), color = C_Dim, fontSize = 13.sp)
        }
        list.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { r ->
                    val m = Regex("""RES_(\d+)_(\d+)""").find(r.name)
                    val w = m?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    val h = m?.groupValues?.get(2)?.toIntOrNull() ?: 0
                    val mp = if (w > 0 && h > 0) "${(w.toLong() * h / 1_000_000L)}MP" else r.name
                    val sub = if (w > 0 && h > 0) "${w}×${h}" else r.name
                    val sel = state.photoRes == r
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(if (sel) C_Accent else C_PanelHigh).clickable { onPick(r) }
                            .padding(vertical = 10.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(tr(mp), color = if (sel) Color.Black else C_Text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(tr(sub), color = if (sel) Color.Black else C_Dim, fontSize = 10.sp, maxLines = 1)
                    }
                }
                repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun ResolutionPanel(state: CaptureUiState, ratioOnly: Boolean, onDismiss: () -> Unit, onPick: (RecordResolution) -> Unit) {
    val list = remember(state.videoResOptions, ratioOnly) {
        val filtered = if (ratioOnly) {
            val cur = state.videoRes
            val curAspect = if (cur != null && cur.height > 0) cur.width.toFloat() / cur.height else 16f / 9f
            state.videoResOptions.filter { it.height > 0 && kotlin.math.abs(it.width.toFloat() / it.height - curAspect) < 0.08f }
        } else state.videoResOptions
        filtered.distinctBy { "${it.width}x${it.height}@${it.fps}" }.sortedWith(compareByDescending<RecordResolution> { it.height }.thenByDescending { it.fps })
    }
    SheetScrim(onDismiss) {
        Text(tr(if (ratioOnly) "Resolution (current ratio)" else "Resolution & Frame Rate"), color = C_Text, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp), textAlign = TextAlign.Center)
        if (list.isEmpty()) {
            Text(tr("Switch to Video mode to load supported video resolutions."), color = C_Dim, fontSize = 13.sp)
        }
        list.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { r ->
                    val sel = state.videoRes?.width == r.width && state.videoRes.height == r.height && state.videoRes.fps == r.fps
                    Box(
                        Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(22.dp))
                            .background(if (sel) Color.White else C_PanelHigh).clickable { onPick(r) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(tr("${r.width}×${r.height} ${r.fps}fps"), color = if (sel) Color.Black else C_Text, fontSize = 12.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun MenuPanel(onDismiss: () -> Unit, onOpenLiveStream: () -> Unit, onOpenWifi: () -> Unit, onDisconnect: () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val ctx = LocalContext.current
    SheetScrim(onDismiss) {
        Text(tr("Camera Menu"), color = C_Text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 12.dp))
        listOf(
            "RTMP Live Stream" to { onOpenLiveStream() },
            "Wi-Fi / Camera Settings" to { onOpenWifi() },
            "Calibrate Gyroscope (keep camera still)" to {
                scope.launch {
                    val r = DeviceTools.calibrateGyro()
                    android.widget.Toast.makeText(ctx, trStatic(r.getOrElse { it.message ?: "Failed" }), android.widget.Toast.LENGTH_SHORT).show()
                }
                onDismiss()
            },
            "Disconnect Camera" to { onDisconnect() },
        ).forEach { (label, action) ->
            Text(tr(label), color = if (label.startsWith("Disconnect")) C_Red else C_Text, fontSize = 14.sp,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).background(C_PanelHigh, RoundedCornerShape(10.dp))
                    .clickable { action() }.padding(horizontal = 14.dp, vertical = 14.dp),
            )
        }
    }
}
