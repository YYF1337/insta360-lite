package com.insta360lite.app.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.insta360lite.app.core.data.NavBus
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.edit.DraftEntry
import com.insta360lite.app.core.edit.EditClip
import com.insta360lite.app.core.edit.EditProject
import com.insta360lite.app.core.edit.ExportWatermark
import com.insta360lite.app.core.edit.VideoEditEngine
import com.insta360lite.app.core.edit.frameRatio
import com.insta360lite.app.core.edit.outputEdges
import com.insta360lite.app.core.edit.projectOutputSize
import com.insta360lite.app.core.edit.watermark
import com.insta360lite.app.core.i18n.tr
import com.insta360lite.app.core.i18n.trStatic
import com.insta360lite.app.core.media.MediaLibrary
import com.insta360lite.app.core.media.MediaStoreUtils
import com.insta360lite.app.ui.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private fun editTime(ms: Long) = "%02d:%02d.%d".format(Locale.ROOT, ms / 60_000, ms / 1000 % 60, ms / 100 % 10)

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun EditorScreen(onBack: () -> Unit, onOpenDrafts: () -> Unit = {}, initialClip: String? = null) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val project by VideoEditEngine.project.collectAsState()
    val task by VideoEditEngine.exportState.collectAsState()
    val settings by SettingsPrefs.state.collectAsState()
    val ex = task.forProject(project, settings)
    val lib by MediaLibrary.state.collectAsState()
    val exo = remember { ExoPlayer.Builder(ctx).build() }
    var selectedId by rememberSaveable(project.id) { mutableStateOf(initialClip ?: project.clips.firstOrNull()?.id) }
    val selected = project.clips.find { it.id == selectedId } ?: project.clips.firstOrNull()
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var seeking by remember { mutableStateOf(false) }
    var playbackError by remember { mutableStateOf(false) }
    var showLocal by remember { mutableStateOf(false) }
    var showSave by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var replaceId by rememberSaveable(project.id) { mutableStateOf<String?>(null) }
    var activePreset by rememberSaveable { mutableStateOf(NavBus.pendingTemplate.value) }
    val timeline = rememberLazyListState()

    fun toast(text: String) = Toast.makeText(ctx, trStatic(text), Toast.LENGTH_SHORT).show()

    fun addClips(clips: List<EditClip>) {
        if (clips.isEmpty()) return
        val preset = activePreset
        VideoEditEngine.updateProject { old ->
            val added = old.copy(clips = old.clips + clips)
            if (preset != null && old.clips.isEmpty()) added.applyPreset(preset) else added
        }
        activePreset = null
        selectedId = clips.first().id
        position = 0L
    }

    suspend fun importClip(uri: Uri): EditClip? = withContext(Dispatchers.IO) {
        val dur = VideoEditEngine.probeDurationMs(ctx, uri)
        if (dur <= 0) return@withContext null
        val source = MediaStoreUtils.editSource(ctx, uri) ?: return@withContext null
        val name = MediaStoreUtils.displayName(ctx, uri)?.substringBeforeLast('.') ?: "Video"
        EditClip(UUID.randomUUID().toString(), source.toString(), name, dur)
    }

    val replaceFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = replaceId
        replaceId = null
        if (uri != null && target != null) scope.launch {
            importing = true
            try {
                val newSource = importClip(uri)
                if (newSource != null && project.clips.any { it.id == target }) {
                    VideoEditEngine.updateClip(target) { it.withSource(newSource) }
                    selectedId = target
                    position = 0L
                    playbackError = false
                    // Re-selecting the exact document can restore a revoked URI grant.
                    if (exo.currentMediaItem?.localConfiguration?.uri?.toString() == newSource.uriString) {
                        exo.seekTo(0L)
                        exo.prepare()
                    }
                } else toast("No playable video files imported")
            } finally {
                importing = false
            }
        }
    }
    fun replace(clip: EditClip) {
        exo.pause()
        replaceId = clip.id
        replaceFile.launch(arrayOf("video/*"))
    }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                importing = true
                try {
                    val added = uris.mapNotNull { importClip(it) }
                    addClips(added)
                    when {
                        added.isEmpty() -> toast("No playable video files imported")
                        added.size != uris.size -> toast("Some files could not be imported")
                    }
                } finally {
                    importing = false
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        NavBus.pendingTemplate.value = null
        if (project.clips.isNotEmpty()) {
            activePreset?.let { VideoEditEngine.applyTemplate(it) }
            activePreset = null
        }
    }

    DisposableEffect(exo, lifecycle) {
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val id = mediaItem?.mediaId ?: return
                val clip = VideoEditEngine.project.value.clips.firstOrNull { it.id == id } ?: return
                exo.setPlaybackSpeed(clip.speed)
                exo.volume = if (clip.muted) 0f else 1f
                selectedId = id
                position = exo.currentPosition.coerceAtLeast(0)
                playbackError = false
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                playing = playWhenReady
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) exo.pause()
            }

            override fun onPlayerError(error: PlaybackException) {
                playbackError = true
                exo.pause()
            }
        }
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) exo.pause() }
        lifecycle.addObserver(observer)
        exo.addListener(listener)
        onDispose {
            lifecycle.removeObserver(observer)
            exo.removeListener(listener)
            exo.release()
        }
    }

    // Rebuild the playlist only when sources, order or trim points change.
    val items = remember(project.clips) {
        project.clips.map { clip ->
            MediaItem.Builder().setMediaId(clip.id).setUri(clip.uriString.toUri())
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.trimStartMs).setEndPositionMs(clip.trimEndMs).build(),
                ).build()
        }
    }
    LaunchedEffect(items) {
        if (items.isEmpty()) {
            exo.pause()
            exo.clearMediaItems()
            position = 0L
            playbackError = false
            return@LaunchedEffect
        }
        val index = items.indexOfFirst { it.mediaId == selected?.id }.coerceAtLeast(0)
        val c = project.clips[index]
        val previous = exo.currentMediaItem
        val offset = if (previous?.mediaId == c.id && previous.localConfiguration?.uri == items[index].localConfiguration?.uri) {
            (previous.clippingConfiguration.startPositionMs + exo.currentPosition - c.trimStartMs)
                .coerceIn(0, c.lengthMs - 1)
        } else 0L
        exo.setMediaItems(items, index, offset)
        exo.prepare()
    }

    LaunchedEffect(selected?.id, selected?.speed, selected?.muted) {
        selected?.let {
            exo.setPlaybackSpeed(it.speed)
            exo.volume = if (it.muted) 0f else 1f
        }
    }
    LaunchedEffect(selected?.id, selected?.colorPreset, project.globalPreset) {
        selected?.let { exo.setVideoEffects(VideoEditEngine.colorEffects(it, project)) }
    }
    LaunchedEffect(selected?.id, items) {
        val index = project.clips.indexOfFirst { it.id == selected?.id }
        if (index >= 0) timeline.animateScrollToItem(index)
    }
    LaunchedEffect(playing, seeking, selected?.id) {
        if (seeking) return@LaunchedEffect
        do {
            position = exo.currentPosition.coerceAtLeast(0)
            delay(120)
        } while (playing)
    }

    PageShell("Edit Video", onBack, scrollable = false, right = {
        TextButton(onClick = { exo.pause(); onOpenDrafts() }, enabled = !importing) {
            Text(tr("Drafts"), color = KAction)
        }
        TextButton(onClick = { showSave = true }, enabled = project.clips.isNotEmpty() && !importing) {
            Text(tr("Save"), color = if (project.clips.isEmpty()) KDim else KAction)
        }
    }) {
        PreviewLayout(preview = {
            Box(
                Modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF111214)), contentAlignment = Alignment.Center,
            ) {
                if (selected != null) {
                    Box(Modifier.aspectRatio(frameRatio(project.ratio)).clip(RoundedCornerShape(1.dp)).background(Color.Black)) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { c -> PlayerView(c).apply { player = exo; useController = false } },
                            update = { it.resizeMode = if (project.fillCrop) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT },
                            onRelease = { it.player = null },
                        )
                        project.watermark(settings)?.let { WatermarkPreview(it) }
                    }
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Filled.PlayArrow, null, tint = KAccent, modifier = Modifier.size(38.dp))
                        Text(tr("Add MP4 clips to start editing"), color = Color.White, fontSize = 14.sp)
                        activePreset?.let { Text(tr(it), color = KAccent, fontSize = 13.sp) }
                    }
                }
                if (importing) {
                    Text(tr("Importing clips…"), color = KAccent, modifier = Modifier.background(Color.Black).padding(12.dp))
                }
            }
        }) {
            if (playbackError && selected != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Source missing or unsupported. Replace this clip."), color = KRed, fontSize = 13.sp,
                        modifier = Modifier.weight(1f))
                    TextButton(enabled = !importing, onClick = { replace(selected) }) { Text(tr("Replace"), color = KAction) }
                }
            }
            if (selected != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        if (playing) exo.pause() else {
                            if (exo.playbackState == Player.STATE_ENDED) exo.seekTo(0, 0L)
                            exo.play()
                        }
                    }) { Text(tr(if (playing) "Pause" else "Play"), color = KAction) }
                    Slider(
                        value = position.coerceIn(0L, selected.lengthMs).toFloat(),
                        valueRange = 0f..selected.lengthMs.toFloat(),
                        modifier = Modifier.weight(1f),
                        onValueChange = { seeking = true; position = it.toLong() },
                        onValueChangeFinished = { exo.seekTo(position); seeking = false },
                        colors = SliderDefaults.colors(thumbColor = KAccent, activeTrackColor = KAccent),
                    )
                    Text(editTime(position), color = KText, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp))
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KButton("Local MP4", Modifier.weight(1f), enabled = !importing, primary = selected == null) {
                    exo.pause()
                    pickFiles.launch(arrayOf("video/*"))
                }
                KButton("App Library", Modifier.weight(1f), enabled = !importing) { exo.pause(); showLocal = true }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Timeline") + "  ·  " + editTime(project.estimatedOutputMs), color = KText,
                    fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { VideoEditEngine.undo() }, enabled = VideoEditEngine.canUndo && !importing) {
                    Text(tr("Undo"), color = if (VideoEditEngine.canUndo) KAction else KDim)
                }
                TextButton(onClick = { VideoEditEngine.redo() }, enabled = VideoEditEngine.canRedo && !importing) {
                    Text(tr("Redo"), color = if (VideoEditEngine.canRedo) KAction else KDim)
                }
            }
            if (selected == null) {
                Text(tr("Pick clips from your phone or downloaded camera MP4s. Note: raw .insv files should be exported to MP4 from the detail page first."), color = KDim, fontSize = 13.sp)
            } else {
                LazyRow(state = timeline, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(project.clips, key = { it.id }) { clip ->
                        ClipThumbnail(clip, clip.id == selected.id) {
                            val index = project.clips.indexOf(clip)
                            if (index in 0 until exo.mediaItemCount) {
                                exo.seekTo(index, 0L)
                                if (playbackError) exo.prepare()
                                position = 0L
                            }
                        }
                    }
                }
                ClipControls(selected, project, position, pause = { exo.pause() })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(enabled = !importing, onClick = { replace(selected) }) {
                        Text(tr("Replace clip"), color = KAction)
                    }
                    TextButton(enabled = !importing, onClick = {
                        exo.pause()
                        VideoEditEngine.duplicateClip(selected.id)?.let { selectedId = it }
                    }) { Text(tr("Duplicate clip"), color = KAction) }
                }
            }
            KSectionTitle("Frame & Color")
            KChoiceRow(listOf("16:9", "9:16", "1:1", "4:3", "3:4"), project.ratio) { ratio ->
                VideoEditEngine.updateProject { it.copy(ratio = ratio) }
            }
            Spacer(Modifier.height(8.dp))
            KChoiceRow(listOf("Standard", "Vivid", "B&W", "Warm", "Cool"), project.globalPreset) { preset ->
                VideoEditEngine.updateProject { it.copy(globalPreset = preset) }
            }
            KToggleRow("Crop to fill frame", "Fill output aspect ratio without black bars", project.fillCrop) { on ->
                VideoEditEngine.updateProject { it.copy(fillCrop = on) }
            }
            KSectionTitle("Watermark")
            KToggleRow("Text watermark", "Burned into exported MP4", project.watermarkEnabled) { on ->
                VideoEditEngine.updateProject { it.copy(watermarkEnabled = on) }
                SettingsPrefs.update { it.copy(watermarkEnabled = on) }
            }
            if (project.watermarkEnabled) {
                OutlinedTextField(
                    value = project.watermarkText,
                    onValueChange = { t ->
                        val text = t.take(40)
                        VideoEditEngine.updateProject { it.copy(watermarkText = text) }
                        SettingsPrefs.update { it.copy(watermarkText = text) }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(tr("Watermark text"), color = KDim) },
                )
            }
            KSectionTitle("Apply Template Preset")
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("FlashCut", "3-Clip Collage", "Pano Shot", "Tiny Planet", "Beat Sync", "Slow Motion", "Doodle Pic").forEach { tpl ->
                    val label = when (tpl) {
                        "3-Clip Collage" -> "3 vertical clips"
                        "Pano Shot" -> "Wide & vivid"
                        "Tiny Planet" -> "Square crop"
                        "Beat Sync" -> "Rhythm Cut"
                        "Doodle Pic" -> "Text watermark"
                        else -> tpl
                    }
                    KButton(label, primary = activePreset == tpl) {
                        if (project.clips.isEmpty()) activePreset = tpl.takeUnless { it == activePreset } else VideoEditEngine.applyTemplate(tpl)
                    }
                }
            }
            if (project.clips.isNotEmpty() && !ex.exporting) {
                KSectionTitle("Export resolution")
                KChoiceRow(outputEdges, project.outputEdge,
                    label = { if (it == 0) "Auto" else if (it == 2160) "4K" else "${it}p" }) { edge ->
                    VideoEditEngine.updateProject { it.copy(outputEdge = edge) }
                }
                projectOutputSize(project.ratio, project.outputEdge)?.let {
                    Text("$it  ·  MP4", fontSize = 12.sp, color = KDim, modifier = Modifier.padding(top = 6.dp))
                }
            }
            Spacer(Modifier.height(18.dp))
            if (ex.exporting) {
                Column(Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(12.dp)).padding(14.dp)) {
                    Text(tr(if (ex.statusText == "Saving to gallery…") ex.statusText else "Exporting… ${(ex.progress * 100).toInt()}%"), color = KAction, fontSize = 14.sp)
                    LinearProgressIndicator(progress = { ex.progress }, color = KAccent, trackColor = KPanelHigh, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    TextButton(onClick = { VideoEditEngine.cancelExport(project) }) { Text(tr("Cancel export"), color = KRed) }
                }
            } else if (task.exporting) {
                Text(tr("Another edit is exporting."), color = KDim, fontSize = 14.sp)
                TextButton(onClick = { exo.pause(); onOpenDrafts() }, enabled = !importing) {
                    Text(tr("View export"), color = KAction)
                }
            } else {
                KButton("Export Video (${project.ratio})", Modifier.fillMaxWidth(), enabled = project.clips.isNotEmpty() && !importing, primary = true) {
                    exo.pause()
                    VideoEditEngine.startExport()
                }
                if (ex.statusText.isNotEmpty() || ex.error != null) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
                        Text(tr(ex.error ?: if (ex.resultUri != null) "Export saved to Movies/Insta360Lite" else ex.statusText),
                            color = if (ex.error != null) KRed else KAction, fontSize = 13.sp)
                        Row {
                            ex.resultUri?.let { uri ->
                                TextButton(onClick = {
                                    if (VideoEditEngine.exportState.value.forProject(VideoEditEngine.project.value).resultUri != uri) return@TextButton
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "video/mp4"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    runCatching { ctx.startActivity(Intent.createChooser(send, trStatic("Share"))) }.onFailure { toast("Cannot share video") }
                                }) { Text(tr("Share"), color = KAction) }
                            }
                            TextButton(onClick = { VideoEditEngine.resetExport() }) { Text(tr("Dismiss"), color = KDim) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showLocal) {
        val files by produceState<List<File>?>(null, lib.localItems) {
            value = withContext(Dispatchers.IO) { MediaLibrary.localMp4Files(lib.localItems) }
        }
        AlertDialog(
            onDismissRequest = { showLocal = false },
            containerColor = KPanel,
            title = { Text(tr("Add local MP4 (${files?.size ?: 0})"), color = KText) },
            text = {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    if (files == null) item { LinearProgressIndicator() }
                    if (files?.isEmpty() == true) item {
                        Text(tr("No MP4 found in the app's local media folder yet. Download camera videos from Album first, or use Local MP4."), color = KDim, fontSize = 13.sp)
                    }
                    items(files.orEmpty(), key = { it.absolutePath }) { f ->
                        Text(f.name, color = KText, fontSize = 14.sp,
                            modifier = Modifier.fillMaxWidth().clickable {
                                showLocal = false
                                scope.launch {
                                    importing = true
                                    val uri = Uri.fromFile(f)
                                    val duration = VideoEditEngine.probeDurationMs(ctx, uri)
                                    if (duration > 0) addClips(listOf(EditClip(UUID.randomUUID().toString(), uri.toString(), f.nameWithoutExtension, duration)))
                                    else toast("No playable video files imported")
                                    importing = false
                                }
                            }.padding(vertical = 14.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showLocal = false }) { Text(tr("Close"), color = KDim) } },
        )
    }

    if (showSave) {
        var name by remember { mutableStateOf(project.name) }
        AlertDialog(
            onDismissRequest = { showSave = false },
            containerColor = KPanel,
            title = { Text(tr("Save Draft"), color = KText) },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(80) }, singleLine = true,
                    supportingText = { Text(tr("A new name saves a separate copy."), color = KDim) },
                )
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val ok = VideoEditEngine.saveDraft(name)
                    if (ok) showSave = false
                    toast(if (ok) "Draft saved" else "Could not save draft")
                }) { Text(tr("Save"), color = KAction) }
            },
            dismissButton = { TextButton(onClick = { showSave = false }) { Text(tr("Cancel"), color = KDim) } },
        )
    }
}

@Composable
private fun BoxScope.WatermarkPreview(watermark: ExportWatermark) {
    val alignment = when (watermark.corner) {
        "TopLeft" -> Alignment.TopStart
        "TopRight" -> Alignment.TopEnd
        "BottomLeft" -> Alignment.BottomStart
        else -> Alignment.BottomEnd
    }
    Column(
        Modifier.align(alignment).padding(6.dp),
        horizontalAlignment = if (watermark.corner.endsWith("Left")) Alignment.Start else Alignment.End,
    ) {
        Text(watermark.text, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (watermark.showTime) {
            val date = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date()) }
            Text(date, color = Color.White, fontSize = 8.sp, maxLines = 1)
        }
    }
}

private val thumbDispatcher = Dispatchers.IO.limitedParallelism(2)

@Composable
private fun ClipThumbnail(clip: EditClip, selected: Boolean, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val frame by produceState<Bitmap?>(null, clip.uriString, clip.trimStartMs) {
        value = withContext(thumbDispatcher) {
            runCatching {
                val reader = MediaMetadataRetriever()
                try {
                    reader.setDataSource(ctx, clip.uriString.toUri())
                    reader.getScaledFrameAtTime(clip.trimStartMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 132)
                } finally {
                    reader.release()
                }
            }.getOrNull()
        }
    }
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.size(116.dp, 74.dp).clip(shape).background(Color(0xFF232427))
            .border(2.dp, if (selected) KAccent else Color.Transparent, shape).clickable(onClick = onClick),
    ) {
        frame?.let { Image(it.asImageBitmap(), null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Column(Modifier.fillMaxWidth().align(Alignment.BottomStart).background(Color(0xAA000000)).padding(7.dp)) {
            Text(clip.label, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${editTime(clip.outputMs)} · ${clip.speed}×", color = Color.White, fontSize = 10.sp, maxLines = 1)
        }
    }
}

@Composable
private fun ClipControls(clip: EditClip, project: EditProject, position: Long, pause: () -> Unit) {
    val index = project.clips.indexOf(clip)
    var range by remember(clip.id, clip.trimStartMs, clip.trimEndMs) {
        mutableStateOf(clip.trimStartMs.toFloat()..clip.trimEndMs.toFloat())
    }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("Trim"), color = KText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text("${editTime(range.start.toLong())} – ${editTime(range.endInclusive.toLong())}", color = KDim, fontSize = 13.sp)
    }
    RangeSlider(
        value = range,
        onValueChange = { value ->
            pause()
            val min = minOf(com.insta360lite.app.core.edit.MIN_CLIP_MS, clip.durationMs).toFloat()
            range = if (value.start != range.start) value.start.coerceAtMost(range.endInclusive - min)..range.endInclusive
                else range.start..value.endInclusive.coerceAtLeast(range.start + min)
        },
        onValueChangeFinished = {
            VideoEditEngine.updateClip(clip.id) { it.trimmed(range.start.toLong(), range.endInclusive.toLong()) }
        },
        valueRange = 0f..clip.durationMs.toFloat(),
        colors = SliderDefaults.colors(thumbColor = KAccent, activeTrackColor = KAccent, inactiveTrackColor = KPanelHigh),
    )
    KChoiceRow(listOf(0.5f, 1f, 1.25f, 1.5f, 2f), clip.speed, label = { "${it.toString().removeSuffix(".0")}×" }) { speed ->
        VideoEditEngine.updateClip(clip.id) { it.copy(speed = speed) }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { VideoEditEngine.moveClip(index, index - 1) }, enabled = index > 0) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Move earlier"), tint = if (index > 0) KText else KDim.copy(alpha = .45f))
        }
        KButton("Split", Modifier.weight(1f), enabled = clip.canSplit(position)) {
            pause()
            VideoEditEngine.updateProject { it.split(clip.id, position) }
        }
        KButton(if (clip.muted) "Unmute" else "Mute", Modifier.weight(1f)) {
            VideoEditEngine.updateClip(clip.id) { it.copy(muted = !it.muted) }
        }
        IconButton(onClick = { VideoEditEngine.moveClip(index, index + 1) }, enabled = index < project.clips.lastIndex) {
            Icon(Icons.AutoMirrored.Filled.ArrowForward, tr("Move later"), tint = if (index < project.clips.lastIndex) KText else KDim.copy(alpha = .45f))
        }
        IconButton(onClick = { VideoEditEngine.removeClip(clip.id) }) {
            Icon(Icons.Filled.Delete, tr("Delete"), tint = KRed)
        }
    }
}

@Composable
fun DraftsScreen(onBack: () -> Unit, onOpenEditor: () -> Unit = {}) {
    val ctx = LocalContext.current
    var drafts by remember { mutableStateOf(VideoEditEngine.listDrafts()) }
    var exported by remember { mutableStateOf<List<Pair<String, Uri>>>(emptyList()) }
    var deleting by remember { mutableStateOf<DraftEntry?>(null) }
    var opening by remember { mutableStateOf<DraftEntry?>(null) }
    val current by VideoEditEngine.project.collectAsState()
    val task by VideoEditEngine.exportState.collectAsState()

    LaunchedEffect(task.exporting) { exported = MediaLibrary.exportedGalleryVideos(ctx) }
    fun open(draft: DraftEntry) {
        if (VideoEditEngine.openDraft(draft.projectJson) != null) {
            NavBus.pendingTemplate.value = null
            onOpenEditor()
        } else Toast.makeText(ctx, trStatic("Cannot open this draft"), Toast.LENGTH_SHORT).show()
    }

    PageShell("Drafts & Exports", onBack, scrollable = false) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (task.exporting) item {
                val source = task.snapshot
                val name = source?.name?.takeUnless { it == "Project" } ?: tr("Project")
                KSectionTitle("Exporting…")
                Text(name, color = KText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                LinearProgressIndicator(progress = { task.progress }, color = KAccent,
                    trackColor = KPanelHigh, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                TextButton(onClick = { VideoEditEngine.cancelExport(source) }) {
                    Text(tr("Cancel export"), color = KRed)
                }
            }
            item { KSectionTitle("Saved Drafts") }
            val list = drafts
            when {
                list == null -> item {
                    Text(tr("Could not read the draft list. Your data is unchanged."), color = KRed, fontSize = 13.sp)
                }
                list.unreadableCount > 0 -> item {
                    val count = list.unreadableCount
                    val noun = if (count == 1) "draft" else "drafts"
                    Text(tr("$count $noun could not be read. Original data kept."), color = KDim, fontSize = 13.sp)
                }
                list.entries.isEmpty() -> item {
                    Text(tr("No saved drafts yet. Save a project from the editor."), color = KDim, fontSize = 13.sp)
                }
            }
            items(list?.entries.orEmpty(), key = { it.id }) { draft ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(KPanel)
                        .clickable {
                            if (current.clips.isNotEmpty() && (current.id != draft.id || current.updatedAt != draft.updatedAt)) opening = draft
                            else open(draft)
                        }.padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(draft.name, color = KText, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val date = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(draft.updatedAt))
                        Text(tr("${draft.clipCount} clip(s) · $date"), color = KDim, fontSize = 12.sp)
                    }
                    Text(tr("Open"), color = KAction, fontSize = 14.sp)
                    IconButton(onClick = { deleting = draft }) { Icon(Icons.Filled.Delete, tr("Delete"), tint = KRed) }
                }
            }
            item { KSectionTitle("Exported Videos (Movies/Insta360Lite)") }
            if (exported.isEmpty()) item { Text(tr("No exported MP4 files found."), color = KDim, fontSize = 13.sp) }
            items(exported) { (name, uri) ->
                KNavRow(name, "Tap to play", onClick = {
                    val view = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "video/mp4")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { ctx.startActivity(view) }.onFailure {
                        Toast.makeText(ctx, trStatic("Cannot open video"), Toast.LENGTH_SHORT).show()
                    }
                })
            }
        }
    }
    opening?.let { draft ->
        KConfirmDialog("Open draft?", "Unsaved changes to the current project will be replaced.", "Open",
            onConfirm = { open(draft) }, onDismiss = { opening = null })
    }
    deleting?.let { draft ->
        KConfirmDialog("Delete draft?", draft.name, "Delete", danger = true, onConfirm = {
            if (VideoEditEngine.deleteDraft(draft.id)) drafts = VideoEditEngine.listDrafts()
            else Toast.makeText(ctx, trStatic("Could not delete draft"), Toast.LENGTH_SHORT).show()
        }, onDismiss = { deleting = null })
    }
}
