package com.insta360lite.app.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360lite.app.R
import com.insta360lite.app.core.data.NavBus
import com.insta360lite.app.core.i18n.tr
import com.insta360lite.app.core.media.*
import com.insta360lite.app.core.sdk.CameraSdk
import com.insta360lite.app.core.sdk.DeviceStatus
import com.insta360lite.app.ui.components.OColors
import com.insta360lite.app.ui.components.OImage

private val albumMuted = Color(0xFFB6B8BE)
private val albumPanel = Color(0xFF1E2023)
private val albumYellow = OColors.Yellow
private val filters = listOf("All", "360°", "Favorites", "Videos", "Photos")
private val sortLabels = listOf("Newest first", "Oldest first", "Largest first", "File name")
private val localSortLabels = sortLabels + "Recently downloaded"

@Composable
fun LibraryScreenBody(
    onOpenDetail: (MediaEntry) -> Unit,
    onOpenCapture: () -> Unit,
    downloadedFirst: Boolean = false,
) {
    val status by CameraSdk.state.collectAsState()
    val lib by MediaLibrary.state.collectAsState()
    AlbumContent(status, lib, onOpenDetail, onOpenCapture, downloadedFirst)
}

/** Only an explicit confirmation may replace a local file that we could not verify. */
@Composable
internal fun downloadAction(
    lib: MediaLibraryState, onEnqueued: (Collection<String>) -> Unit = {},
): (Collection<String>) -> Unit {
    var pending by remember { mutableStateOf<List<String>?>(null) }
    fun enqueue(keys: Collection<String>, reviewed: Set<String> = emptySet()) {
        if (MediaLibrary.enqueue(keys, reviewed) > 0) onEnqueued(keys)
    }
    pending?.let { keys ->
        val conflicts = remember(keys, lib.unverified) { keys.filterTo(hashSetOf()) { it in lib.unverified } }
        if (conflicts.isEmpty() || lib.cameraItems.none { it.key in conflicts }) {
            LaunchedEffect(Unit) { pending = null }
        } else {
            val sources = remember(conflicts, lib.cameraItems, lib.localItems) {
                val names = lib.cameraItems.asSequence().filter { it.key in conflicts }
                    .flatMap { it.signature.names }.toHashSet()
                lib.localItems.replacementSources(names)
            }
            MediaChangeDialog(
                "Download again?", "Downloading may replace a file with the same name. Check your local copy first.",
                sources = sources, replace = true, onConfirm = {
                    pending = null
                    enqueue(keys, reviewed = conflicts)
                }, onDismiss = { pending = null },
            )
        }
    }
    return { keys ->
        if (keys.any { it in lib.unverified }) pending = keys.toList()
        else enqueue(keys)
    }
}

@Composable
internal fun AlbumContent(
    status: DeviceStatus,
    lib: MediaLibraryState,
    onOpenDetail: (MediaEntry) -> Unit,
    onOpenCapture: () -> Unit,
    downloadedFirst: Boolean = false,
) {
    // A cold start can show the album before the asynchronous local scan finishes.
    // Follow the available source until the user explicitly chooses one.
    var preferredLocal by rememberSaveable { mutableStateOf<Boolean?>(if (downloadedFirst) true else null) }
    val local = preferredLocal ?: (!status.connected && lib.localItems.isNotEmpty())
    var listMode by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var cameraSort by rememberSaveable { mutableIntStateOf(0) }
    var localSort by rememberSaveable { mutableIntStateOf(localSortLabels.lastIndex) }
    val sort = if (local) localSort else cameraSort
    var sortMenu by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var excludeDownloaded by rememberSaveable { mutableStateOf(false) }
    var selecting by remember(local) { mutableStateOf(false) }
    var selection by remember(local) { mutableStateOf(emptySet<String>()) }
    var pendingDelete by remember(local) { mutableStateOf<List<String>?>(null) }

    val source = if (local) lib.localItems else lib.cameraItems
    val busySources by SourceAccess.busy.collectAsState()
    val nativeExport by MediaExport.state.collectAsState()
    val loading = if (local) lib.loadingLocal else lib.loadingCamera
    val error = if (local) lib.localError else lib.cameraError
    val offline = !local && !status.connected
    val hidden = if (!local && excludeDownloaded) lib.downloaded else emptySet()
    val favorites = if (filter == 2) lib.favorites else emptySet()
    val items = remember(local, source, filter, sort, query, favorites, hidden) {
        val q = query.trim()
        val result = source.filter {
            it.matches(q) && it.key !in hidden && when (filter) {
                1 -> it.isPanorama
                2 -> it.favoriteId in favorites
                3 -> it.isVideo
                4 -> it.isPhoto
                else -> true
            }
        }
        when (sort) {
            0 -> if (local) result.sortedByDescending { it.creationMs } else result
            1 -> if (local) result.sortedBy { it.creationMs } else result.asReversed()
            2 -> result.sortedByDescending { it.sizeBytes }
            3 -> result.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.fileName })
            else -> result
        }
    }
    val visible = remember(items) { items.mapTo(linkedSetOf()) { it.key } }
    val selected = remember(selection, visible) { selection.intersect(visible) }
    val selectedDownloads = remember(visible, selected, lib.queued, lib.downloads.keys, lib.downloaded, lib.deleting) {
        if (selected.isEmpty()) emptyList() else visible.filter { it in selected && !lib.busy(it) && it !in lib.downloaded }
    }
    val sourceInUse = remember(source, selected, busySources) {
        busySources.isNotEmpty() && source.any { it.key in selected && it.isInUse(busySources) }
    }
    val canDelete = selected.isNotEmpty() && selected.none(lib::busy) && lib.deleting.isEmpty() &&
        !sourceInUse && !nativeExport.active
    LaunchedEffect(canDelete, selected) {
        if (!canDelete || pendingDelete?.toSet() != selected) pendingDelete = null
    }
    fun finishSelection() { selecting = false; selection = emptySet(); pendingDelete = null }
    val download = downloadAction(lib) { keys ->
        if (selecting && keys == selectedDownloads) finishSelection()
    }
    fun closeSearch() { search = false; query = "" }
    fun toggle(key: String) {
        selecting = true
        selection = if (key in selected) selected - key else selected + key
    }
    fun resetFilters() { closeSearch(); filter = 0; excludeDownloaded = false }
    BackHandler(enabled = selecting || search) { if (selecting) finishSelection() else closeSearch() }
    LaunchedEffect(offline) {
        if (offline) {
            finishSelection()
            pendingDelete = null
        }
    }
    LaunchedEffect(visible) {
        selection = selected
        if (visible.isEmpty()) finishSelection()
    }

    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (selecting) {
                IconButton(onClick = ::finishSelection) { Icon(Icons.Default.Close, tr("Done"), tint = Color.White) }
                Text(tr("${selected.size} selected"), color = Color.White, fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                TextButton(onClick = { selection = nextSelection(visible, selected) }) {
                    Text(tr(if (selected.size == visible.size) "Deselect all" else "Select all"), color = albumYellow)
                }
            } else if (search) {
                val focus = remember { FocusRequester() }
                val hint = tr("File name or date")
                LaunchedEffect(focus) { focus.requestFocus() }
                BasicTextField(
                    value = query, onValueChange = { query = it.take(128) }, singleLine = true,
                    modifier = Modifier.focusRequester(focus).semantics { contentDescription = hint }.weight(1f).padding(start = 8.dp).background(albumPanel, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                    cursorBrush = SolidColor(albumYellow),
                    decorationBox = { field ->
                        if (query.isEmpty()) Text(hint, fontSize = 15.sp, color = albumMuted)
                        field()
                    },
                )
                IconButton(onClick = ::closeSearch) { Icon(Icons.Default.Close, tr("Close"), tint = Color.White) }
            } else {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    listOf(if (status.connected) status.shortName.ifBlank { "Camera" } else "Camera", "Downloaded")
                        .forEachIndexed { i, label ->
                            val active = (i == 1) == local
                            Text(tr(label), color = if (active) Color.White else albumMuted, fontWeight = FontWeight.Bold, fontSize = 17.sp,
                                modifier = Modifier.selectable(active, role = Role.Tab) { preferredLocal = i == 1; finishSelection() }
                                    .padding(horizontal = 10.dp, vertical = 14.dp))
                        }
                }
                if (!offline && source.isNotEmpty()) IconButton(onClick = { search = true }) {
                    Icon(Icons.Default.Search, tr("Search media"), tint = Color.White)
                }
                IconButton(onClick = MediaLibrary::reload, enabled = !loading && !offline) {
                    Icon(Icons.Default.Refresh, tr("Refresh"), tint = if (loading || offline) Color.Gray else Color.White)
                }
                if (items.isNotEmpty()) IconButton(onClick = { selecting = true }) {
                    Icon(Icons.Default.CheckCircle, tr("Select items"), tint = Color.White)
                }
            }
        }
        if (!selecting && !offline && source.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    filters.forEachIndexed { i, label ->
                        val active = filter == i
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.selectable(active, role = Role.Tab) { filter = i }
                                .padding(horizontal = 10.dp, vertical = 10.dp)) {
                            Text(tr(label), color = if (active) Color.White else albumMuted, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(5.dp))
                            Box(Modifier.size(18.dp, 2.dp).background(if (active) albumYellow else Color.Transparent))
                        }
                    }
                }
                Box {
                    IconButton(onClick = { sortMenu = true }) {
                        val desc = tr("Sort and filter")
                        val filtered = if (local) sort != localSortLabels.lastIndex else sort != 0 || excludeDownloaded
                        OImage(R.drawable.oi_album_filter, 21.dp, tint = if (filtered) albumYellow else Color.White,
                            modifier = Modifier.semantics { contentDescription = desc })
                    }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }, containerColor = albumPanel) {
                        (if (local) localSortLabels else sortLabels).forEachIndexed { index, label ->
                            DropdownMenuItem(text = { Text(tr(label), color = if (sort == index) albumYellow else Color.White) },
                                modifier = Modifier.semantics { this.selected = sort == index },
                                trailingIcon = { if (sort == index) Icon(Icons.Filled.Check, null, tint = albumYellow) },
                                onClick = {
                                    if (local) localSort = index else cameraSort = index
                                    sortMenu = false
                                })
                        }
                        if (!local) DropdownMenuItem(
                            text = { Text(tr("Hide downloaded"), color = Color.White) },
                            trailingIcon = { if (excludeDownloaded) Icon(Icons.Filled.Check, null, tint = albumYellow) },
                            onClick = { excludeDownloaded = !excludeDownloaded; sortMenu = false },
                        )
                    }
                }
            }
        }
        if (loading && source.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth(), color = albumYellow, trackColor = albumPanel)
        if (error && source.isNotEmpty()) AlbumNotice("Could not refresh media", "Retry", MediaLibrary::reload)
        if (lib.pendingCount > 0) {
            val progress = lib.downloads.values.firstOrNull()
            val label = tr("Downloads (${lib.pendingCount})") + (progress?.let { "  ·  ${it.statusText()}" } ?: "")
            AlbumNotice(label, "View queue") { showQueue = true }
        }
        if (!local && lib.failed.isNotEmpty()) AlbumNotice("Failed (${lib.failed.size})", "Retry", { download(lib.failed) })

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                offline -> EmptyAlbum("Connect to view camera files", "Connect Camera") { NavBus.deviceSheetRequests.intValue++ }
                loading && source.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = albumYellow)
                error && source.isEmpty() -> EmptyAlbum("Could not load media", "Retry", MediaLibrary::reload)
                source.isEmpty() && local -> EmptyAlbum("No downloads yet", "Camera") { preferredLocal = false }
                source.isEmpty() -> EmptyAlbum("No files on the camera", "Capture", onOpenCapture)
                items.isEmpty() -> EmptyAlbum("No matching media", "Clear filters", ::resetFilters)
                else -> {
                    val open: (MediaEntry) -> Unit = { entry ->
                        if (selecting) toggle(entry.key) else if (entry.key !in lib.deleting) onOpenDetail(entry)
                    }
                    key(local, filter, sort, query) {
                        if (listMode) LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 84.dp)) {
                            items(items, key = { it.key }) { entry ->
                                MediaCell(entry, lib, selecting, entry.key in selected, true, { open(entry) }, { toggle(entry.key) },
                                    download, showDownloadTime = local && sort == localSortLabels.lastIndex)
                            }
                        } else LazyVerticalGrid(
                            columns = GridCells.Adaptive(104.dp),
                            modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 84.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            items(items, key = { it.key }) { entry ->
                                MediaCell(entry, lib, selecting, entry.key in selected, false, { open(entry) }, { toggle(entry.key) }, download)
                            }
                        }
                    }
                    if (!selecting) Row(
                        Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp).clip(CircleShape)
                            .background(Color(0xEA242529)).padding(horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { listMode = false }) {
                            val desc = tr("Grid view")
                            OImage(R.drawable.oi_album_grid, 22.dp, tint = if (listMode) albumMuted else albumYellow,
                                modifier = Modifier.semantics { contentDescription = desc })
                        }
                        Text(items.size.toString(), color = Color.White, fontSize = 12.sp)
                        IconButton(onClick = { listMode = true }) {
                            val desc = tr("List view")
                            OImage(R.drawable.oi_album_date, 22.dp, tint = if (listMode) albumYellow else albumMuted,
                                modifier = Modifier.semantics { contentDescription = desc })
                        }
                    }
                }
            }
        }
        if (selecting) {
            if (sourceInUse) AlbumNotice("File in use", null) {}
            Row(Modifier.fillMaxWidth().background(albumPanel).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                if (!local) TextButton(enabled = selectedDownloads.isNotEmpty(), onClick = {
                    download(selectedDownloads)
                }) {
                    Text(tr("Download (${selectedDownloads.size})"), color = if (selectedDownloads.isEmpty()) Color.Gray else albumYellow)
                }
                TextButton(enabled = canDelete, onClick = { pendingDelete = selected.toList() }) {
                    Text(tr("Delete"), color = if (canDelete) Color(0xFFFF817A) else Color.Gray)
                }
                TextButton(onClick = ::finishSelection) { Text(tr("Done"), color = Color.White) }
            }
        }
    }
    LaunchedEffect(lib.pendingCount) { if (lib.pendingCount == 0) showQueue = false }
    if (showQueue && lib.pendingCount > 0) DownloadQueueSheet(lib, onDismiss = { showQueue = false })
    pendingDelete?.takeIf { canDelete && it.toSet() == selected }?.let { keys ->
        val sources = remember(local, source, selected) {
            if (!local) emptySet() else source.asSequence().filter { it.key in selected }.flatMap { it.sources }.toHashSet()
        }
        MediaChangeDialog(
            title = if (keys.size == 1) "Delete 1 item?" else "Delete ${keys.size} items?",
            message = if (local) "Delete these downloads from this phone? Camera files will be kept."
                else "Permanently delete these files from the camera? Phone copies will be kept.",
            sources = sources,
            onConfirm = { if (MediaLibrary.delete(keys, local)) finishSelection() else pendingDelete = null },
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
private fun AlbumNotice(message: String, button: String?, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(albumPanel).heightIn(min = 44.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(tr(message), color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
        if (button != null) TextButton(onClick = action) { Text(tr(button), color = albumYellow) }
    }
}

@Composable
private fun EmptyAlbum(label: String, action: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        OImage(R.drawable.oi_tab_album_norm_dark, 50.dp, tint = albumMuted)
        Text(tr(label), color = albumMuted, fontSize = 15.sp, textAlign = TextAlign.Center)
        Button(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = albumYellow, contentColor = Color.Black)) {
            Text(tr(action), fontWeight = FontWeight.Bold)
        }
    }
}

/** A download can replace a local file in place. Drop the old bitmap with its file revision. */
@Composable
internal fun rememberMediaThumbnail(entry: MediaEntry?): Bitmap? {
    if (entry == null || (entry.isLocal && !entry.complete)) return null
    val bitmap by key(entry.key, entry.parts) {
        produceState(MediaLibrary.cachedThumb(entry)) { value = MediaLibrary.loadThumb(entry) }
    }
    return bitmap
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaCell(
    entry: MediaEntry, lib: MediaLibraryState, selecting: Boolean, selected: Boolean, list: Boolean,
    click: () -> Unit, longClick: () -> Unit, download: (Collection<String>) -> Unit, showDownloadTime: Boolean = false,
) {
    val key = entry.key
    val progress = lib.downloads[key]
    val downloaded = lib.isDownloaded(entry)
    val status = when {
        key in lib.deleting -> "Deleting…"
        key in lib.queued -> "Queued"
        key in lib.failed -> "Failed"
        progress != null && progress.stage != DownloadStage.RECEIVING -> progress.statusText()
        progress != null -> if (progress.total > 0) "${progress.percent}%" else "Downloading…"
        !entry.isLocal && downloaded -> "Downloaded"
        key in lib.unverified -> "Unverified"
        entry.isLocal && !entry.complete -> "Incomplete"
        else -> ""
    }
    val shape = RoundedCornerShape(if (list) 10.dp else 0.dp)
    Row(Modifier.fillMaxWidth().semantics {
        if (!list) contentDescription = entry.fileName
        if (selecting) this.selected = selected
    }.combinedClickable(onClick = click, onLongClick = longClick)
        .then(if (list) Modifier.padding(horizontal = 12.dp, vertical = 6.dp) else Modifier),
        verticalAlignment = Alignment.CenterVertically) {
        Box((if (list) Modifier.size(78.dp) else Modifier.fillMaxWidth().aspectRatio(1f)).clip(shape).background(albumPanel)) {
            val bmp = rememberMediaThumbnail(entry)
            if (bmp != null) {
                Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else if (status.isEmpty() || list) {
                OImage(R.drawable.oi_thumb_placeholder, 36.dp, modifier = Modifier.align(Alignment.Center))
            }
            if (!list) {
                if (entry.isVideo) Text(entry.durationText, color = Color.White, fontSize = 12.sp, modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(4.dp).background(Color(0xA0000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp))
                if (entry.isPanorama) Text("360°", fontSize = 11.sp, color = Color.White, modifier = Modifier.padding(4.dp)
                    .background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp))
            }
            if (lib.isFavorite(entry)) OImage(R.drawable.oi_favorite, 16.dp, tint = albumYellow,
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
            if (!list && status.isNotEmpty() && !selecting) {
                Text(tr(status), color = if (key in lib.failed) Color(0xFFFF918A) else Color.White, fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.Center).background(Color(0xB3000000), CircleShape).padding(horizontal = 9.dp, vertical = 4.dp))
            }
            if (progress != null) DownloadBar(progress, albumYellow, albumPanel, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
            if (selecting) {
                if (selected) Box(Modifier.fillMaxSize().background(Color(0x44000000)))
                Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp)
                    .background(if (selected) albumYellow else Color(0x66000000), CircleShape)
                    .then(if (selected) Modifier else Modifier.border(1.5.dp, Color.White, CircleShape)), contentAlignment = Alignment.Center) {
                    if (selected) Icon(Icons.Filled.Check, tr("Selected"), tint = Color.Black, modifier = Modifier.size(16.dp))
                }
            } else if (!entry.isLocal && !downloaded && !lib.busy(key)) {
                val desc = tr(if (key in lib.failed) "Retry" else "Download")
                Box(Modifier.align(Alignment.TopEnd).size(44.dp).clickable(role = Role.Button) { download(listOf(key)) }
                    .semantics { contentDescription = desc }, contentAlignment = Alignment.Center) {
                    Text("↓", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Color.White,
                        modifier = Modifier.background(Color(0xA0000000), CircleShape).padding(horizontal = 8.dp, vertical = 2.dp))
                }
            }
        }
        if (list) {
            Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(entry.fileName, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val date = if (showDownloadTime && entry.savedDateText != null) {
                    tr("Saved on") + " " + entry.savedDateText
                } else entry.dateText
                Text(date + "  ·  " + entry.sizeText, color = albumMuted, fontSize = 12.sp)
                val detail = if (entry.isVideo) entry.durationText else "${entry.width}×${entry.height}"
                Text(listOf(detail, tr(entry.modeTag), tr(status)).filter(String::isNotBlank).joinToString("  ·  "),
                    color = if (status.isNotBlank()) albumYellow else albumMuted, fontSize = 12.sp)
            }
        }
    }
}
