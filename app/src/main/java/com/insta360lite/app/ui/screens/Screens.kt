package com.insta360lite.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arashivision.sdk.camera.core.model.ConnectType
import com.insta360lite.app.R
import com.insta360lite.app.core.data.NavBus
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.edit.VideoEditEngine
import com.insta360lite.app.core.i18n.tr
import com.insta360lite.app.core.media.MediaEntry
import com.insta360lite.app.core.media.MediaLibrary
import com.insta360lite.app.core.sdk.CameraSdk
import com.insta360lite.app.core.sdk.DeviceStatus
import com.insta360lite.app.ui.components.*
import com.insta360lite.app.ui.theme.LocalAppPalette
import java.util.Locale

@Composable
fun HomeScreen(
    onOpenCapture: () -> Unit,
    onOpenDetail: (MediaEntry) -> Unit,
    onOpenLiveStream: () -> Unit,
    onOpenDrafts: () -> Unit,
    onOpenAlbum: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenEdit: () -> Unit,
    onOpenGps: () -> Unit,
) {
    val st by CameraSdk.state.collectAsState()
    val lib by MediaLibrary.state.collectAsState()
    val pal = LocalAppPalette.current
    val recent = remember(lib.localItems) { lib.recentDownloads() }
    Column(Modifier.fillMaxSize().background(if (pal.dark) pal.pageBg else Color.White)
        .statusBarsPadding().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 24.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 74.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Insta360", fontSize = 25.sp, letterSpacing = (-.8).sp, fontWeight = FontWeight.ExtraBold, color = KText)
                Spacer(Modifier.width(7.dp))
                Text("Lite", color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold, lineHeight = 16.sp,
                    modifier = Modifier.background(KAccent, RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 3.dp))
                Spacer(Modifier.weight(1f))
                if (st.connected) IconButton(onClick = onOpenSettings) { Icon(Icons.Default.Settings, tr("Device Settings"), tint = KText) }
            }
            CameraCard(st, onOpenCapture)
            ActiveTrack(onOpenGps)
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Shortcut(R.drawable.oi_tab_album_norm, "Open album", Modifier.weight(1f), onOpenAlbum)
                Shortcut(R.drawable.oi_tab_edit_norm, "Drafts", Modifier.weight(1f), onOpenDrafts)
                Shortcut(null, "Live Stream", Modifier.weight(1f), onOpenLiveStream)
            }
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Recent downloads"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = KText,
                    modifier = Modifier.weight(1f))
                if (lib.localItems.isNotEmpty()) Row(Modifier.clickable(role = Role.Button, onClick = onOpenAlbum)
                    .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("View all"), fontSize = 13.sp, color = KDim)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = KDim, modifier = Modifier.size(18.dp))
                }
            }
            if (recent.isEmpty()) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(KPanelHigh)
                    .padding(horizontal = 24.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (lib.loadingLocal) CircularProgressIndicator(Modifier.size(28.dp), color = KAction, strokeWidth = 2.dp)
                    else if (lib.localError || lib.localItems.isNotEmpty()) {
                        val error = lib.localError
                        Text(tr(if (error) "Could not load media" else "Incomplete downloads"), color = KText,
                            fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        TextButton(onClick = if (error) MediaLibrary::reload else onOpenAlbum) {
                            Text(tr(if (error) "Retry" else "Open album"), color = KAction)
                        }
                    } else {
                        OImage(R.drawable.oi_me_backup, 32.dp, tint = KDim)
                        Spacer(Modifier.height(10.dp))
                        Text(tr("No downloads yet"), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = KText)
                        Text(tr("Download from your camera or edit videos already on this phone."), fontSize = 13.sp,
                            lineHeight = 19.sp, color = KDim, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onOpenEdit) {
                            Text(tr("Edit phone videos"), color = KAction, fontWeight = FontWeight.SemiBold)
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = KAction, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            } else recent.chunked(3).forEach { entries ->
                Row(Modifier.fillMaxWidth().padding(bottom = 5.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    entries.forEach { entry ->
                        Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(KPanelHigh)
                            .clickable(role = Role.Button, onClickLabel = entry.fileName) { onOpenDetail(entry) }) {
                            LocalThumb(entry)
                        }
                    }
                    repeat(3 - entries.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun ActiveTrack(open: () -> Unit) {
    val gps by com.insta360lite.app.core.location.GpsTracker.state.collectAsState()
    if (!gps.tracking) return
    Row(Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(14.dp)).background(KPanelHigh)
        .clickable(role = Role.Button, onClick = open).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        OImage(R.drawable.oi_me_gps, 20.dp, tint = KAction)
        Text(tr("GPS recording"), color = KText, fontSize = 14.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
        Text("%.2f km".format(gps.distanceKm), fontSize = 13.sp, color = KAction)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = KDim)
    }
}

@Composable
internal fun CameraCard(st: DeviceStatus, open: () -> Unit) {
    val dark = LocalAppPalette.current.dark
    val colors = if (dark) listOf(Color(0xFF26282D), Color(0xFF383A3F)) else listOf(Color(0xFFF3F4F6), Color(0xFFE6E8EC))
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(colors))) {
        val narrow = maxWidth < 330.dp
        val artWidth = (maxWidth * if (narrow) .39f else .43f).coerceAtMost(240.dp)
        val artHeight = if (maxWidth < 330.dp) 168.dp else 196.dp
        Box(Modifier.align(Alignment.CenterEnd).width(artWidth).height(artHeight), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val radius = size.minDimension * .43f
                val origin = Offset(size.width * .54f, size.height * .52f)
                drawCircle(KAccent.copy(alpha = if (dark) .27f else .72f), radius, origin)
                drawCircle(KAccent.copy(alpha = if (dark) .24f else .44f), radius * 1.13f, origin, style = Stroke(1.dp.toPx()))
            }
            if (st.connected) {
                Image(painterResource(CameraImages.forModel(st.cameraType, st.model)), null, modifier = Modifier.requiredSize(artHeight))
            } else {
                Image(painterResource(R.drawable.oi_cam_ace_pro2), null,
                    modifier = Modifier.offset(x = -artWidth * .12f, y = artHeight * .11f).requiredSize(artWidth * .90f))
                Image(painterResource(R.drawable.oi_cam_x5), null,
                    modifier = Modifier.offset(x = artWidth * .17f, y = -artHeight * .045f).requiredSize(artHeight * .94f).rotate(9f))
            }
        }
        Column(Modifier.padding(start = if (narrow) 14.dp else 20.dp, top = 22.dp, end = artWidth, bottom = 22.dp).heightIn(min = 158.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(7.dp).background(if (st.connected) Color(0xFF27B27C) else KDim, CircleShape))
                val status = when {
                    st.connected -> if (st.transport == ConnectType.USB) "USB connected" else "Wi-Fi connected"
                    st.connecting -> "Connecting…"
                    else -> "Not connected"
                }
                Text(tr(status), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = KDim)
            }
            Text(if (st.connected) st.shortName.ifBlank { st.model } else tr("My camera"),
                color = KText, fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (st.connected) {
                val storage = if (st.storageTotalGb > 0) "  ·  %.1f GB".format(Locale.ROOT, st.storageFreeGb) else ""
                Text(tr(st.batteryText) + storage, color = if (st.lowBattery) KRed else KDim, fontSize = 13.sp)
            } else Text(if (narrow) "BLE  /  Wi-Fi  /  USB" else "Bluetooth  /  Wi-Fi  /  USB", color = KDim, fontSize = 12.sp, lineHeight = 17.sp)
            Box(Modifier.clip(CircleShape).background(KAccent).clickable(role = Role.Button, onClick = open)
                .heightIn(min = 48.dp).padding(horizontal = if (narrow) 10.dp else 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                Text(tr(if (st.connected) "Open camera" else "Connect Camera"), fontSize = 14.sp,
                    fontWeight = FontWeight.Bold, color = Color.Black, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun Shortcut(icon: Int?, label: String, modifier: Modifier, action: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(KPanelHigh).clickable(role = Role.Button, onClick = action)
        .heightIn(min = 92.dp).padding(vertical = 8.dp, horizontal = 3.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        if (icon != null) OImage(icon, 26.dp, tint = KText)
        else Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(26.dp), tint = KText)
        Text(tr(label), color = KText, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

@Composable
private fun LocalThumb(entry: MediaEntry) {
    val bmp = rememberMediaThumbnail(entry)
    Box(Modifier.fillMaxSize()) {
        bmp?.let { Image(it.asImageBitmap(), entry.fileName, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (entry.isVideo) Text(entry.durationText, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp).background(Color(0x99000000), RoundedCornerShape(4.dp))
                .padding(horizontal = 5.dp, vertical = 2.dp))
    }
}

@Composable
fun EditScreen(onOpenEditor: () -> Unit, onOpenDrafts: () -> Unit) {
    val project by VideoEditEngine.project.collectAsState()
    val task by VideoEditEngine.exportState.collectAsState()
    val export = task.forProject(project)
    var confirm by rememberSaveable { mutableStateOf(false) }
    val pal = LocalAppPalette.current
    val hasClips = project.clips.isNotEmpty()
    fun open(preset: String? = null) {
        NavBus.pendingTemplate.value = preset
        onOpenEditor()
    }
    fun create() {
        VideoEditEngine.newProject()
        open()
    }
    if (confirm) KConfirmDialog(
        "Start a new project?", "Unsaved edits will be replaced. Saved drafts will stay available.", "New project",
        onConfirm = { confirm = false; create() }, onDismiss = { confirm = false },
    )
    Column(Modifier.fillMaxSize().background(if (pal.dark) pal.pageBg else Color.White)
        .statusBarsPadding().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 28.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 74.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Video editor"), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = KText, modifier = Modifier.weight(1f))
                Row(Modifier.clip(CircleShape).background(KPanelHigh).clickable(role = Role.Button, onClick = onOpenDrafts)
                    .heightIn(min = 48.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Drafts"), color = KText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = KText, modifier = Modifier.size(18.dp))
                }
            }
            PressBox(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KAccent),
                scaleDown = .98f, onClick = {
                    when {
                        export.exporting -> open()
                        hasClips -> confirm = true
                        else -> create()
                    }
                }) {
                Row(Modifier.fillMaxWidth().padding(20.dp).heightIn(min = 76.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(tr(if (export.exporting) "Exporting…" else "New project"), color = Color.Black,
                            fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text(if (export.exporting) "${(export.progress * 100).toInt()}%" else tr("Trim, split and combine videos"),
                            color = Color(0xFF403600), fontSize = 13.sp, lineHeight = 18.sp)
                    }
                    Icon(if (export.exporting) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Filled.Add, null, tint = KAccent,
                        modifier = Modifier.size(54.dp).background(Color.Black, CircleShape).padding(12.dp))
                }
            }
            if (hasClips && !export.exporting) {
                Row(Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KPanelHigh)
                    .clickable(role = Role.Button) { open() }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Continue editing"), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = KText)
                        val sec = project.estimatedOutputMs / 1000
                        val name = if (project.name == "Project") tr("Project") else project.name
                        Text("$name  ·  ${project.ratio}  ·  " + "%02d:%02d".format(Locale.ROOT, sec / 60, sec % 60), color = KDim,
                            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = KDim)
                }
            }
            Spacer(Modifier.height(26.dp))
            Text(tr("Quick presets"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = KText)
            Text(tr(if (hasClips) "Apply a preset to your current project. You can undo it." else "Pick a style, then add your videos."),
                fontSize = 13.sp, lineHeight = 18.sp, color = KDim, modifier = Modifier.padding(top = 5.dp, bottom = 16.dp))
            presets.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { item ->
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(KPanelHigh)
                            .clickable(enabled = !export.exporting, role = Role.Button) { open(item.key) }) {
                            Box(Modifier.fillMaxWidth().aspectRatio(1.65f).clip(RoundedCornerShape(14.dp))) {
                                Image(painterResource(item.thumb), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            }
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
                                Text(tr(item.title), color = KText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text(tr(item.detail), color = KDim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class EditPreset(val key: String, val title: String, val detail: String, val thumb: Int)
private val presets = listOf(
    EditPreset("FlashCut", "FlashCut", "2.5s per clip · 1.25×", R.drawable.oi_tpl_0),
    EditPreset("Slow Motion", "Slow Motion", "Half speed · 0.5×", R.drawable.oi_tpl_1),
    EditPreset("Beat Sync", "Rhythm Cut", "1.5s per clip · 1.5×", R.drawable.oi_tpl_2),
    EditPreset("Pano Shot", "Wide & vivid", "16:9 · Vivid color", R.drawable.oi_tpl_3),
)

@Composable
fun MeScreen(onOpen: (String) -> Unit = {}) {
    val status by CameraSdk.state.collectAsState()
    val settings by SettingsPrefs.state.collectAsState()
    val pal = LocalAppPalette.current

    Column(
        Modifier.fillMaxSize().background(pal.groupBg).statusBarsPadding().verticalScroll(rememberScrollState()),
    ) {
        Spacer(Modifier.height(12.dp))

        // Device Management card: margin horizontal 16dp, inner padding 16dp, white rounded card
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(16.dp)).background(pal.cardBg)
                .padding(bottom = 20.dp),
        ) {
            Text(tr("Device Management"),
                fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary,
                modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 14.dp),
            )

            Box(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(64.dp)
                    .clip(RoundedCornerShape(8.dp)).background(pal.cardAltBg),
                contentAlignment = Alignment.Center,
            ) {
                if (status.connected) {
                    PressBox(
                        modifier = Modifier.fillMaxSize().padding(start = 24.dp, end = 16.dp),
                        onClick = { onOpen("devSettings") },
                        scaleDown = 0.97f,
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) {
                                Image(
                                    painter = painterResource(id = com.insta360lite.app.ui.components.CameraImages.forModel(status.cameraType, status.model.ifEmpty { status.shortName })),
                                    contentDescription = null,
                                    modifier = Modifier.height(40.dp),
                                    contentScale = ContentScale.Fit,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            val tail = status.serialNumber.takeLast(6)
                            val name = ("${status.shortName} $tail").trim().ifBlank { "Insta360 Camera" }
                            Text(tr(name), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = pal.textPrimary, modifier = Modifier.weight(1f))
                            OImage(R.drawable.oi_me_chevron, 16.dp, tint = pal.iconTint)
                        }
                    }
                } else {
                    PressBox(
                        modifier = Modifier.fillMaxSize(),
                        onClick = { NavBus.deviceSheetRequests.intValue++ },
                        scaleDown = 0.97f,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OImage(R.drawable.oi_connect_icon, 20.dp, tint = pal.iconTint)
                            Spacer(Modifier.width(8.dp))
                            Text(tr("Connect Device"), fontSize = 14.sp, color = pal.textPrimary)
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                MeFeatureCell(
                    modifier = Modifier.weight(1f),
                    icon = R.drawable.oi_me_backup,
                    title = "Auto backup",
                    badge = if (settings.autoDownloadOnConnect) "On" else null,
                ) { onOpen("autoBackup") }
                MeFeatureCell(
                    modifier = Modifier.weight(1f),
                    icon = R.drawable.oi_me_firmware,
                    title = "Firmware Version",
                    badge = null,
                ) { onOpen("firmwareUpdate") }
                MeFeatureCell(
                    modifier = Modifier.weight(1f),
                    icon = R.drawable.oi_me_dev_settings,
                    title = "Device Settings",
                    badge = null,
                ) { onOpen("devSettings") }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Appearance / Theme switch card
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        ) {
            Text(tr("Theme"),
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary,
                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
            )
            KThemeSelector()

            Text(tr("Language"),
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary,
                modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 8.dp),
            )
            com.insta360lite.app.ui.components.KLanguageSelector()
        }

        Spacer(Modifier.height(14.dp))

        // Smart Accessories card: 4 horizontally scrolling cards, 100dp pitch
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(16.dp)).background(pal.cardBg)
                .padding(vertical = 20.dp),
        ) {
            Text(tr("Smart Accessories"),
                fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary,
                modifier = Modifier.padding(start = 16.dp, bottom = 14.dp),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AccCard(R.drawable.oi_me_acc_toast, "Toast") { onOpen("accessories") }
                AccCard(R.drawable.oi_me_acc_snap, "Snap") { onOpen("accessories") }
                AccCard(R.drawable.oi_me_acc_printer, "Pocket Printer") { onOpen("accessories") }
                AccCard(R.drawable.oi_me_acc_other, "Other Accessories") { onOpen("accessories") }
            }
        }

        Spacer(Modifier.height(14.dp))

        // List rows card: continuous white card, row height 56dp
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(16.dp)).background(pal.cardBg),
        ) {
            MeListRow(R.drawable.oi_me_gps, "GPS Activity Stats", showDot = false) { onOpen("gpsStats") }
            MeListRow(R.drawable.oi_me_watermark, "Watermark Settings", showDot = false) { onOpen("watermark") }
            MeListRow(R.drawable.oi_me_firmware, "Device information", showDot = false) { onOpen("devInfo") }
            MeListRow(R.drawable.ic_me_info, "About", showDot = false) { onOpen("about") }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun MeFeatureCell(
    modifier: Modifier = Modifier,
    icon: Int,
    title: String,
    badge: String?,
    onClick: () -> Unit,
) {
    val pal = LocalAppPalette.current
    Column(modifier = modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.TopCenter) {
            OImage(icon, 24.dp, modifier = Modifier.padding(top = 10.dp), tint = pal.iconTint)
            if (badge != null) {
                Box(
                    Modifier.clip(RoundedCornerShape(50.dp)).background(OColors.Yellow)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(tr(badge), fontSize = 8.sp, color = Color(0xFF000000), fontWeight = FontWeight.Medium, lineHeight = 10.sp)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(tr(title), fontSize = 11.sp, color = pal.textPrimary, textAlign = TextAlign.Center, maxLines = 2, lineHeight = 15.sp)
    }
}

@Composable
private fun AccCard(icon: Int, label: String, onClick: () -> Unit) {
    val pal = LocalAppPalette.current
    Column(
        Modifier.width(96.dp).clip(RoundedCornerShape(8.dp)).background(pal.cardAltBg)
            .clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.height(46.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(
                painter = painterResource(id = icon),
                contentDescription = label,
                modifier = Modifier.size(width = 76.dp, height = 44.dp),
                contentScale = ContentScale.Fit,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(tr(label), fontSize = 11.sp, color = pal.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun MeListRow(icon: Int, title: String, showDot: Boolean, onClick: () -> Unit) {
    val pal = LocalAppPalette.current
    Row(
        Modifier.fillMaxWidth().height(56.dp).clickable(onClick = onClick).padding(start = 16.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OImage(icon, 20.dp, tint = pal.iconTint)
        Spacer(Modifier.width(6.dp))
        Text(tr(title), color = pal.textPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f))
        if (showDot) {
            Box(Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(OColors.NewRed))
            Spacer(Modifier.width(14.dp))
        }
        OImage(R.drawable.oi_me_chevron, 16.dp, tint = pal.iconTint)
    }
}
