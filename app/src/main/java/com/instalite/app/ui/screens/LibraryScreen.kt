package com.instalite.app.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.instalite.app.R
import com.instalite.app.core.data.NavBus
import com.instalite.app.core.media.DownloadProgress
import com.instalite.app.core.media.MediaEntry
import com.instalite.app.core.media.MediaLibrary
import com.instalite.app.core.sdk.CameraSdk
import com.instalite.app.ui.components.KConfirmDialog
import com.instalite.app.ui.components.OColors
import com.instalite.app.ui.components.OImage

/**
 * 1:1 clean-room replica of official album2_* layout (v2.39.0):
 * black background, 48dp header, 40dp filter row, sharp 3-col full-bleed grid,
 * 132x48dp #E6242321 bottom view-switch pill, multi-select header & 64dp op bar.
 */
@Composable
fun LibraryScreenBody(
    onOpenDetail: (MediaEntry) -> Unit,
    onOpenCapture: () -> Unit,
) {
    val status by CameraSdk.state.collectAsState()
    val lib by MediaLibrary.state.collectAsState()
    var topTab by remember { mutableStateOf(0) }
    var viewMode by remember { mutableStateOf(0) }
    var selecting by remember { mutableStateOf(false) }
    var filterMenu by remember { mutableStateOf(false) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    val cameraTitle = if (status.connected) status.shortName.ifEmpty { "Camera" } else "Camera"
    val topTabs = listOf(cameraTitle, "Downloaded")

    LaunchedEffect(status.connected) { MediaLibrary.reload() }

    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding()) {
        // album2_main_layout_header: height 48dp, text 16sp misans_semibold
        Row(
            Modifier.fillMaxWidth().height(48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selecting) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(36.dp).clickable {
                            selecting = false
                            MediaLibrary.clearSelection()
                        },
                        contentAlignment = Alignment.CenterStart,
                    ) { OImage(R.drawable.oi_album_close, 20.dp, tint = Color.White) }
                    Text(
                        "${lib.selectedKeys.size} selected",
                        color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    Text(
                        "Select all", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { MediaLibrary.toggleSelectAllInView(topTab) }.padding(start = 12.dp),
                    )
                }
            } else {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    topTabs.forEachIndexed { i, s ->
                        Text(
                            s,
                            color = if (topTab == i) Color.White else OColors.White56,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp,
                            maxLines = 1,
                            modifier = Modifier.padding(end = 20.dp).clickable { topTab = i },
                        )
                    }
                }
                Icon(
                    Icons.Filled.Refresh, "Refresh", tint = Color.White,
                    modifier = Modifier.size(22.dp).clickable { MediaLibrary.reload() },
                )
                Spacer(Modifier.width(16.dp))
                Box(
                    Modifier.padding(end = 18.dp).size(24.dp).clickable { selecting = true },
                    contentAlignment = Alignment.Center,
                ) {
                    OImage(R.drawable.oi_album_choose, 24.dp)
                }
            }
        }

        // album2_tab_layout_container: height 40dp; tab text 14sp semibold (#66FFFFFF -> #FFFFFFFF)
        if (!selecting) {
            Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                val filters = listOf("All" to 0, "Spatial Capture" to 1, "Favorites" to 2, "Videos" to 3, "Photos" to 4)
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    filters.forEach { (label, idx) ->
                        val sel = lib.filterIndex == idx
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(end = 18.dp).clickable { MediaLibrary.setFilter(idx) },
                        ) {
                            Text(
                                label,
                                color = if (sel) Color.White else OColors.White40,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                            Spacer(Modifier.height(4.dp))
                            Box(
                                Modifier.width(18.dp).height(2.dp)
                                    .background(if (sel) OColors.Yellow else Color.Transparent),
                            )
                        }
                    }
                }
                Box {
                    Box(
                        Modifier.size(width = 40.dp, height = 40.dp).clickable { filterMenu = true },
                        contentAlignment = Alignment.Center,
                    ) { OImage(R.drawable.oi_album_filter, 20.dp, tint = Color.White) }
                    DropdownMenu(expanded = filterMenu, onDismissRequest = { filterMenu = false }, modifier = Modifier.background(Color(0xFF222222))) {
                        listOf("All" to 0, "360 / Spatial" to 1, "Favorites" to 2, "Videos" to 3, "Photos" to 4).forEach { (t, idx) ->
                            DropdownMenuItem(
                                text = { Text(t, color = Color.White, fontSize = 13.sp) },
                                onClick = { MediaLibrary.setFilter(idx); filterMenu = false },
                            )
                        }
                    }
                }
            }
        }

        val rawItems = if (topTab == 0) lib.cameraItems else lib.localItems
        val items = MediaLibrary.applyFilters(rawItems, lib.filterIndex)
        val isLoading = if (topTab == 0) lib.loadingCamera else lib.loadingLocal

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                topTab == 0 && !status.connected -> {
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        EmptyBoxOutline()
                        Spacer(Modifier.height(12.dp))
                        Text("No content available", color = OColors.White40, fontSize = 14.sp)
                        Spacer(Modifier.height(20.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(22.dp)).background(OColors.Yellow)
                                .clickable { NavBus.deviceSheetRequests.intValue++ }
                                .padding(horizontal = 22.dp, vertical = 10.dp),
                        ) {
                            Text("Connect Camera", color = OColors.TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                isLoading && rawItems.isEmpty() -> {
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = OColors.Yellow, strokeWidth = 2.dp)
                        Spacer(Modifier.height(12.dp))
                        Text("Loading media…", color = OColors.White40, fontSize = 13.sp)
                    }
                }
                items.isEmpty() -> {
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        EmptyBoxOutline()
                        Spacer(Modifier.height(12.dp))
                        Text("No content available", color = OColors.White40, fontSize = 14.sp)
                    }
                }
                viewMode == 0 -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 96.dp),
                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        items(items, key = { it.key }) { entry ->
                            MediaGridCell(
                                entry = entry,
                                progress = lib.downloads[entry.key],
                                selected = entry.key in lib.selectedKeys,
                                favorite = entry.key in lib.favorites,
                                selectionActive = selecting,
                                onClick = {
                                    if (selecting) MediaLibrary.toggleSelect(entry.key)
                                    else onOpenDetail(entry)
                                },
                                onLongClick = {
                                    selecting = true
                                    MediaLibrary.toggleSelect(entry.key)
                                },
                            )
                        }
                        item(span = { GridItemSpan(3) }) {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.width(48.dp).height(0.5.dp).background(Color(0x33FFFFFF)))
                                Spacer(Modifier.width(10.dp))
                                Text("${items.size} file(s)", color = OColors.White40, fontSize = 12.sp)
                                Spacer(Modifier.width(10.dp))
                                Box(Modifier.width(48.dp).height(0.5.dp).background(Color(0x33FFFFFF)))
                            }
                        }
                    }
                }
                else -> {
                    val grouped = items.groupBy { it.dateText.take(10) }.entries.sortedByDescending { it.key }
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
                        grouped.forEach { (day, list) ->
                            item(key = "h_$day") {
                                Text(day, color = OColors.White56, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                            }
                            items(list, key = { it.key }) { entry ->
                                Row(
                                    Modifier.fillMaxWidth().clickable {
                                        if (selecting) MediaLibrary.toggleSelect(entry.key) else onOpenDetail(entry)
                                    }.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ThumbBox(entry, Modifier.size(64.dp))
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(entry.fileName.take(28), color = Color.White, fontSize = 13.sp, maxLines = 1)
                                        Text("${entry.dateText.takeLast(5)} · ${if (entry.isVideo) entry.durationText else "${entry.width}×${entry.height}"}", color = OColors.White56, fontSize = 12.sp)
                                        val p = lib.downloads[entry.key]
                                        if (p != null) LinearProgressIndicator(progress = { p.fraction }, color = OColors.Yellow, trackColor = Color(0xFF262626), modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                                    }
                                    Text(if (entry.isLocal) "Local" else entry.sizeText, color = OColors.White56, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }

            // album2_compose_layout: 132x48dp, #E6242321, 6dp radius floating pill
            if (!selecting) {
                Row(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp)
                        .size(width = 132.dp, height = 48.dp)
                        .clip(RoundedCornerShape(6.dp)).background(Color(0xE6242321))
                        .padding(start = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(48.dp).clickable { viewMode = 0 },
                        contentAlignment = Alignment.Center,
                    ) {
                        OImage(R.drawable.oi_album_grid, 24.dp, tint = if (viewMode == 0) Color.White else Color(0x77FFFFFF))
                    }
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier.size(48.dp).clickable { viewMode = 1 },
                        contentAlignment = Alignment.Center,
                    ) {
                        OImage(R.drawable.oi_album_date, 24.dp, tint = if (viewMode == 1) Color.White else Color(0x77FFFFFF))
                    }
                    Spacer(Modifier.width(14.dp))
                }
            } else {
                // album_fragment_operation_view: 64dp batch operation bar
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(64.dp)
                        .background(Color(0xF2161616)).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "Download (${lib.selectedKeys.size})",
                        color = OColors.Yellow, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable(enabled = lib.selectedKeys.isNotEmpty()) {
                            lib.selectedKeys.forEach { MediaLibrary.download(it) }
                            MediaLibrary.clearSelection()
                            selecting = false
                        }.padding(8.dp),
                    )
                    Text(
                        "Delete",
                        color = OColors.Red, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable(enabled = lib.selectedKeys.isNotEmpty()) {
                            confirmBatchDelete = true
                        }.padding(8.dp),
                    )
                    Text(
                        "Done",
                        color = Color.White, fontSize = 14.sp,
                        modifier = Modifier.clickable {
                            selecting = false
                            MediaLibrary.clearSelection()
                        }.padding(8.dp),
                    )
                }
            }
        }
    }

    if (confirmBatchDelete) {
        val count = lib.selectedKeys.size
        val targetLabel = if (topTab == 0) "the camera SD card" else "local storage"
        KConfirmDialog(
            title = "Delete $count item(s)?",
            message = "Selected files on $targetLabel will be permanently deleted.",
            confirmText = "Delete",
            danger = true,
            onConfirm = {
                MediaLibrary.delete(lib.selectedKeys.toList())
                selecting = false
            },
            onDismiss = { confirmBatchDelete = false },
        )
    }
}

@Composable
private fun EmptyBoxOutline() {
    Canvas(Modifier.size(64.dp)) {
        val w = size.width
        val h = size.height
        val c = Color(0x55FFFFFF)
        val sw = w * 0.03f
        val cx = w * 0.5f
        val top = h * 0.16f
        val mid = h * 0.36f
        val bot = h * 0.80f
        drawLine(c, Offset(cx, top), Offset(w * 0.88f, mid), sw)
        drawLine(c, Offset(cx, top), Offset(w * 0.12f, mid), sw)
        drawLine(c, Offset(w * 0.12f, mid), Offset(w * 0.12f, bot - h * 0.14f), sw)
        drawLine(c, Offset(w * 0.88f, mid), Offset(w * 0.88f, bot - h * 0.14f), sw)
        drawLine(c, Offset(w * 0.12f, bot - h * 0.14f), Offset(cx, bot), sw)
        drawLine(c, Offset(w * 0.88f, bot - h * 0.14f), Offset(cx, bot), sw)
        drawLine(c, Offset(w * 0.12f, mid), Offset(cx, mid + h * 0.2f), sw)
        drawLine(c, Offset(w * 0.88f, mid), Offset(cx, mid + h * 0.2f), sw)
        drawLine(c, Offset(cx, mid + h * 0.2f), Offset(cx, bot), sw)
    }
}

@Composable
private fun ThumbBox(entry: MediaEntry, modifier: Modifier) {
    var bmp by remember(entry.key) { mutableStateOf<Bitmap?>(MediaLibrary.cachedThumb(entry.key)) }
    LaunchedEffect(entry.key) { if (bmp == null) bmp = MediaLibrary.loadThumb(entry) }
    Box(modifier.background(Color(0xFF161616)), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(bitmap = b.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaGridCell(
    entry: MediaEntry,
    progress: DownloadProgress?,
    selected: Boolean,
    favorite: Boolean,
    selectionActive: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Box(
        Modifier.aspectRatio(1f).background(Color(0xFF161616))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        ThumbBoxFill(entry)

        // item_tv_duration: 12sp white bottom-end with shadow, marginEnd 5dp
        if (entry.isVideo && entry.durationMs > 0) {
            Text(
                entry.durationText,
                color = Color.White,
                fontSize = 12.sp,
                style = TextStyle(shadow = Shadow(Color.Black, blurRadius = 6f)),
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 5.dp, bottom = 3.dp),
            )
        }

        // item_favorite: bottom-start heart icon
        if (favorite) {
            OImage(
                R.drawable.oi_favorite, 16.dp,
                tint = Color.White,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 5.dp, bottom = 4.dp),
            )
        }

        if (entry.modeTag.isNotEmpty() && entry.isPanorama) {
            Text(
                "360", color = Color.White, fontSize = 9.sp,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp).background(Color(0x66000000), RoundedCornerShape(3.dp)).padding(horizontal = 3.dp),
            )
        }

        if (progress != null) {
            Box(Modifier.fillMaxSize().background(Color(0x88000000)), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { progress.fraction },
                    color = OColors.Yellow,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(36.dp),
                )
                Text("${progress.percent}%", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
        } else if (!entry.isLocal && !MediaLibrary.isDownloaded(entry)) {
            Box(
                Modifier.align(Alignment.TopStart).padding(5.dp).size(22.dp).background(Color(0x55000000), CircleShape)
                    .clickable { MediaLibrary.download(entry.key) },
                contentAlignment = Alignment.Center,
            ) {
                Text("↓", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }

        // item_select: 20dp circle marginTop/End 6dp
        if (selectionActive) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp).size(20.dp)
                    .background(if (selected) OColors.Yellow else Color(0x66000000), CircleShape)
                    .then(if (selected) Modifier else Modifier.border(1.5.dp, Color.White, CircleShape)),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Icon(Icons.Filled.Check, null, tint = Color.Black, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun ThumbBoxFill(entry: MediaEntry) {
    var bmp by remember(entry.key) { mutableStateOf<Bitmap?>(MediaLibrary.cachedThumb(entry.key)) }
    LaunchedEffect(entry.key) { if (bmp == null) bmp = MediaLibrary.loadThumb(entry) }
    val b = bmp
    if (b != null) {
        Image(bitmap = b.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    } else {
        Box(Modifier.fillMaxSize().background(Color(0xFF1A1A1A)), contentAlignment = Alignment.Center) {
            Icon(if (entry.isVideo) Icons.Filled.PlayArrow else Icons.Filled.Refresh, null, tint = Color(0xFF444444), modifier = Modifier.size(22.dp))
        }
    }
}
