package com.insta360lite.app.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360lite.app.R
import com.insta360lite.app.core.data.NavBus
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.edit.VideoEditEngine
import com.insta360lite.app.core.media.MediaEntry
import com.insta360lite.app.core.media.MediaLibrary
import com.insta360lite.app.core.sdk.CameraSdk
import com.insta360lite.app.ui.components.OColors
import com.insta360lite.app.ui.components.OImage
import com.insta360lite.app.ui.components.PressBox
import com.insta360lite.app.ui.components.KThemeSelector
import com.insta360lite.app.ui.theme.LocalAppPalette
import com.insta360lite.app.core.i18n.tr

/**
 * Non-community, non-AI Home page following official light theme and card metrics.
 */
@Composable
fun HomeScreen(
    onOpenCapture: () -> Unit = {},
    onOpenDetail: (MediaEntry) -> Unit = {},
    onOpenLiveStream: () -> Unit = {},
    onOpenDrafts: () -> Unit = {},
) {
    val st by CameraSdk.state.collectAsState()
    val lib by MediaLibrary.state.collectAsState()

    LaunchedEffect(Unit) { MediaLibrary.reload() }
    val pal = LocalAppPalette.current
    val mainBg = if (pal.dark) pal.pageBg else Color.White

    Column(
        Modifier.fillMaxSize().background(mainBg).statusBarsPadding().verticalScroll(rememberScrollState()),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 22.dp).height(27.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PressBox(
                modifier = Modifier.clip(RoundedCornerShape(50.dp)).background(pal.cardAltBg)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                onClick = { if (st.connected) onOpenCapture() else NavBus.deviceSheetRequests.intValue++ },
                scaleDown = 0.95f,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(if (st.connected) st.shortName.ifEmpty { "Camera Connected" } else "Connect Camera"),
                        fontSize = 12.sp, fontWeight = FontWeight.Medium, color = pal.textPrimary,
                    )
                    Spacer(Modifier.width(5.dp))
                    OImage(R.drawable.oi_arrow_small, 11.dp, tint = pal.iconTint)
                }
            }
            Spacer(Modifier.weight(1f))
            PressBox(onClick = onOpenLiveStream) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.PlayArrow, null, tint = pal.textPrimary, modifier = Modifier.size(16.dp))
                    Text(tr("RTMP Live"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary)
                }
            }
        }

        Spacer(Modifier.height(9.33.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(119.dp)) {
            PressBox(
                modifier = Modifier.weight(177f).fillMaxSize().clip(RoundedCornerShape(12.dp)).background(OColors.Yellow),
                onClick = onOpenCapture,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CameraOutlineGlyph()
                    Spacer(Modifier.height(8.dp))
                    Text(tr("Capture"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = OColors.TextMain)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(177f).fillMaxSize()) {
                Box(
                    Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(4.dp)).background(pal.cardAltBg)
                        .clickable { onOpenLiveStream() },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(tr("Live Stream"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary, modifier = Modifier.padding(start = 20.dp))
                }
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(4.dp)).background(pal.cardAltBg)
                        .clickable { onOpenDrafts() },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(tr("Drafts"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary, modifier = Modifier.padding(start = 20.dp))
                }
            }
        }

        Text(tr("Local Works"),
            fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary,
            modifier = Modifier.padding(start = 20.dp, top = 22.dp, bottom = 12.dp),
        )

        if (lib.localItems.isEmpty()) {
            Box(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(180.dp)
                    .clip(RoundedCornerShape(12.dp)).background(pal.cardAltBg),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(tr("No local works yet"), fontSize = 14.sp, color = pal.textSecondary)
                    Spacer(Modifier.height(6.dp))
                    Text(tr("Shoot on camera or download from Album"), fontSize = 12.sp, color = pal.textSecondary)
                }
            }
        } else {
            val items = lib.localItems
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxWidth().heightIn(max = 1200.dp).padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                userScrollEnabled = false,
            ) {
                items(items.take(60), key = { it.key }) { entry ->
                    Box(
                        Modifier.aspectRatio(1f).background(pal.cardAltBg)
                            .clickable { onOpenDetail(entry) },
                    ) {
                        LocalThumb(entry)
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun LocalThumb(entry: MediaEntry) {
    var bmp by remember(entry.key) { mutableStateOf<Bitmap?>(MediaLibrary.cachedThumb(entry.key)) }
    LaunchedEffect(entry.key) { if (bmp == null) bmp = MediaLibrary.loadThumb(entry) }
    val b = bmp
    if (b != null) {
        Image(bitmap = b.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
    if (entry.isVideo) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun CameraOutlineGlyph() {
    Canvas(Modifier.size(28.dp)) {
        val w = size.width
        val h = size.height
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.085f)
        val dark = Color(0xFF0F0F0D)
        drawRoundRect(
            color = dark,
            topLeft = Offset(w * 0.08f, h * 0.28f),
            size = androidx.compose.ui.geometry.Size(w * 0.84f, h * 0.62f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.12f),
            style = stroke,
        )
        drawLine(dark, Offset(w * 0.34f, h * 0.28f), Offset(w * 0.40f, h * 0.14f), strokeWidth = w * 0.085f)
        drawLine(dark, Offset(w * 0.40f, h * 0.14f), Offset(w * 0.62f, h * 0.14f), strokeWidth = w * 0.085f)
        drawLine(dark, Offset(w * 0.62f, h * 0.14f), Offset(w * 0.66f, h * 0.28f), strokeWidth = w * 0.085f)
        drawCircle(dark, radius = w * 0.17f, center = Offset(w * 0.5f, h * 0.59f), style = stroke)
    }
}

/** Official fragment_story.xml (v2.39.0) clean-room non-AI replica. */
@Composable
fun EditScreen(
    onOpenEditor: () -> Unit = {},
    onOpenDrafts: () -> Unit = {},
    onOpenLiveStream: () -> Unit = {},
) {
    LaunchedEffect(Unit) {
        VideoEditEngine.init(com.insta360lite.app.core.media.AppHolderCtx.get())
    }
    var catIndex by remember { mutableStateOf(0) }
    val categories = listOf("FlashCut", "3-Clip Collage", "Pano Shot", "Beat Sync", "Slow Motion")
    val allTemplates = listOf(
        TplCard("Moto Trail", null, false, R.drawable.oi_tpl_0, "FlashCut", setOf(0, 2)),
        TplCard("Speed Blur", null, false, R.drawable.oi_tpl_1, "Slow Motion", setOf(0, 4)),
        TplCard("2026 Memory Wheel", "Beat Sync", true, R.drawable.oi_tpl_2, "Beat Sync", setOf(0, 3)),
        TplCard("360 Moto Flythrough", "Pano Shot", false, R.drawable.oi_tpl_3, "Pano Shot", setOf(0, 1, 2)),
        TplCard("Collage Triptych", null, true, R.drawable.oi_tpl_0, "3-Clip Collage", setOf(1)),
        TplCard("Rhythm Cut", "Beat Sync", false, R.drawable.oi_tpl_1, "Beat Sync", setOf(3)),
        TplCard("Action Slowdown", null, false, R.drawable.oi_tpl_2, "Slow Motion", setOf(4)),
        TplCard("Pano Horizon", "Pano Shot", false, R.drawable.oi_tpl_3, "Pano Shot", setOf(2)),
    )
    val visible = if (catIndex == 0) allTemplates.take(6) else allTemplates.filter { catIndex in it.cats }.ifEmpty { allTemplates.take(2) }

    val pal = LocalAppPalette.current
    val mainBg = if (pal.dark) pal.pageBg else Color.White
    Column(Modifier.fillMaxSize().background(mainBg).statusBarsPadding().verticalScroll(rememberScrollState())) {
        // Row 1: Event Center capsule (left, 20dp) + non-AI live entry (right)
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 22.dp).height(27.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PressBox(
                modifier = Modifier.clip(RoundedCornerShape(50.dp)).background(pal.cardAltBg)
                    .padding(start = 13.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                onClick = { catIndex = 0 },
                scaleDown = 0.95f,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Event Center"), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = pal.textPrimary)
                    Spacer(Modifier.width(2.dp))
                    OImage(R.drawable.oi_arrow_small, 13.dp, tint = pal.iconTint)
                }
            }
            Spacer(Modifier.weight(1f))
            PressBox(onClick = onOpenLiveStream) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = pal.textPrimary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(2.dp))
                    Text(tr("RTMP Live"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary)
                }
            }
        }

        // Hero area: left yellow card 177dp + 14dp gap + right two #F2F4F6 cards (4dp corners)
        Spacer(Modifier.height(9.33.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(119.dp)) {
            PressBox(
                modifier = Modifier.weight(177f).fillMaxSize().clip(RoundedCornerShape(12.dp)).background(OColors.Yellow),
                onClick = {
                    NavBus.pendingTemplate.value = null
                    VideoEditEngine.updateProject { it.copy(clips = emptyList()) }
                    onOpenEditor()
                },
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CameraOutlineGlyph()
                    Spacer(Modifier.height(8.dp))
                    Text(tr("Create a Video"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = OColors.TextMain)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(177f).fillMaxSize()) {
                Box(
                    Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(4.dp)).background(pal.cardAltBg)
                        .clickable {
                            NavBus.pendingTemplate.value = "FlashCut"
                            onOpenEditor()
                        },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(tr("Create a Video"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary, modifier = Modifier.padding(start = 20.dp))
                }
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(4.dp)).background(pal.cardAltBg)
                        .clickable { onOpenDrafts() },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(tr("Drafts"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = pal.textPrimary, modifier = Modifier.padding(start = 20.dp))
                }
            }
        }

        // Category tabs: v_tiny_program_tab, text 16sp, indicator 22x2dp #FFD400
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, top = 13.dp).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            categories.forEachIndexed { idx, label ->
                val sel = catIndex == idx
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(end = 20.dp).clickable { catIndex = idx },
                ) {
                    Text(tr(label),
                        fontSize = 16.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        color = if (sel) pal.textPrimary else pal.textSecondary,
                        lineHeight = 20.sp,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(5.dp))
                    Box(
                        Modifier.width(22.dp).height(2.dp)
                            .background(if (sel) OColors.Yellow else Color.Transparent, RoundedCornerShape(1.dp)),
                    )
                }
            }
        }

        Spacer(Modifier.height(15.67.dp))
        visible.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                TemplateCardItem(Modifier.weight(1f), pair[0]) {
                    NavBus.pendingTemplate.value = it.preset
                    onOpenEditor()
                }
                Spacer(Modifier.width(14.67.dp))
                if (pair.size > 1) {
                    TemplateCardItem(Modifier.weight(1f), pair[1]) {
                        NavBus.pendingTemplate.value = it.preset
                        onOpenEditor()
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(18.dp))
        }
        Spacer(Modifier.height(16.dp))
    }
}

private data class TplCard(
    val title: String,
    val tag: String?,
    val isNew: Boolean,
    val thumb: Int,
    val preset: String,
    val cats: Set<Int>,
)

@Composable
private fun TemplateCardItem(modifier: Modifier = Modifier, item: TplCard, onClick: (TplCard) -> Unit) {
    val pal = LocalAppPalette.current
    Column(modifier.clickable { onClick(item) }) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(6.dp)).background(pal.cardAltBg),
        ) {
            Image(
                painter = painterResource(id = item.thumb),
                contentDescription = item.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            if (item.isNew) {
                Box(
                    Modifier.align(Alignment.TopStart).padding(top = 8.dp, start = 8.dp)
                        .size(width = 26.dp, height = 14.dp)
                        .clip(RoundedCornerShape(4.dp)).background(OColors.NewRed),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(tr("NEW"), color = Color.White, fontSize = 7.sp, fontWeight = FontWeight.Bold, lineHeight = 8.sp)
                }
            }
            val bakedTag = item.thumb == R.drawable.oi_tpl_2 || item.thumb == R.drawable.oi_tpl_3
            if (item.tag != null && !bakedTag) {
                Row(
                    Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 8.dp)
                        .height(20.dp).clip(RoundedCornerShape(4.dp)).background(Color(0x403D3D3D))
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(2.dp))
                    Text(tr(item.tag), color = Color.White, fontSize = 10.sp, maxLines = 1)
                }
            }
        }
        Box(Modifier.height(33.dp), contentAlignment = Alignment.TopStart) {
            Text(tr(item.title),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = pal.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** Official Me page (v2.39.0) clean-room replica: no login row, no cloud promo card. */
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
            if (status.connected) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    MeFeatureCell(
                        modifier = Modifier.weight(1f),
                        icon = R.drawable.oi_me_backup,
                        title = "Auto backup",
                        badge = if (settings.autoDownloadOnConnect) "On" else "Not set up",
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
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Spacer(Modifier.weight(0.35f))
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
                    Spacer(Modifier.weight(0.35f))
                }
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
            if (badge != null && badge != "On") {
                Box(
                    Modifier.clip(RoundedCornerShape(50.dp)).background(OColors.Yellow)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(tr(badge), fontSize = 8.sp, color = Color(0xFF000000), fontWeight = FontWeight.Medium, lineHeight = 10.sp)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(tr(title), fontSize = 11.sp, color = pal.textPrimary, textAlign = TextAlign.Center, maxLines = 1)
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
