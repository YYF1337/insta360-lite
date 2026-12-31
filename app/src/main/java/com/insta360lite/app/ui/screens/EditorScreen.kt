package com.insta360lite.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.insta360lite.app.core.data.NavBus
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.edit.EditClip
import com.insta360lite.app.core.edit.VideoEditEngine
import com.insta360lite.app.core.media.MediaLibrary
import com.insta360lite.app.core.media.MediaStoreUtils
import com.insta360lite.app.ui.components.KAccent
import com.insta360lite.app.ui.components.KBg
import com.insta360lite.app.ui.components.KButton
import com.insta360lite.app.ui.components.KDim
import com.insta360lite.app.ui.components.KNavRow
import com.insta360lite.app.ui.components.KPanel
import com.insta360lite.app.ui.components.KPanelHigh
import com.insta360lite.app.ui.components.KRed
import com.insta360lite.app.ui.components.KSectionTitle
import com.insta360lite.app.ui.components.KText
import com.insta360lite.app.ui.components.KToggleRow
import com.insta360lite.app.ui.components.PageShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.insta360lite.app.core.i18n.tr
import com.insta360lite.app.core.i18n.trStatic

@OptIn(UnstableApi::class)
@Composable
fun EditorScreen(onBack: () -> Unit, onOpenDrafts: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val project by VideoEditEngine.project.collectAsState()
    val ex by VideoEditEngine.exportState.collectAsState()
    val appSettings by SettingsPrefs.state.collectAsState()
    val lib by MediaLibrary.state.collectAsState()

    var selectedClipId by remember { mutableStateOf<String?>(null) }
    val selectedClip = project.clips.firstOrNull { it.id == selectedClipId } ?: project.clips.firstOrNull()
    var playing by remember { mutableStateOf(false) }
    var playPosMs by remember { mutableStateOf(0L) }
    var showLocalPicker by remember { mutableStateOf(false) }
    var showDraftDialog by remember { mutableStateOf(false) }
    var draftName by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var draftTick by remember { mutableStateOf(0) }

    val exo = remember { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(Unit) {
        onDispose {
            exo.release()
        }
    }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                importing = true
                val added = mutableListOf<EditClip>()
                withContext(Dispatchers.IO) {
                    uris.forEach { uri ->
                        val f = MediaStoreUtils.copyUriToCache(ctx, uri, "edit_src_", ".mp4")
                        if (f != null) {
                            val dur = VideoEditEngine.probeDurationMs(ctx, Uri.fromFile(f))
                            if (dur > 0) {
                                added.add(
                                    EditClip(
                                        id = "c_${System.currentTimeMillis()}_${added.size}",
                                        uriString = Uri.fromFile(f).toString(),
                                        label = f.nameWithoutExtension.take(14),
                                        durationMs = dur,
                                        trimEndMs = dur,
                                    ),
                                )
                            }
                        }
                    }
                }
                VideoEditEngine.updateProject { p -> p.copy(clips = p.clips + added) }
                if (selectedClipId == null) selectedClipId = added.firstOrNull()?.id
                importing = false
                if (added.isEmpty()) Toast.makeText(ctx, trStatic("No playable video files imported"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(Unit) {
        VideoEditEngine.init(ctx)
        VideoEditEngine.resetExport()
        val tpl = NavBus.pendingTemplate.value
        if (tpl != null) {
            NavBus.pendingTemplate.value = null
            VideoEditEngine.applyTemplate(tpl)
        }
    }

    DisposableEffect(exo) {
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val id = mediaItem?.mediaId ?: return
                val c = VideoEditEngine.project.value.clips.firstOrNull { it.id == id } ?: return
                exo.setPlaybackParameters(PlaybackParameters(c.speed.coerceIn(0.25f, 4f), 1f))
                exo.volume = if (c.muted) 0f else 1f
                if (selectedClipId != id) selectedClipId = id
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                playing = playWhenReady
            }
        }
        exo.addListener(listener)
        onDispose { exo.removeListener(listener) }
    }

    LaunchedEffect(project.clips) {
        val clips = project.clips
        if (clips.isEmpty()) {
            exo.clearMediaItems()
            playing = false
            return@LaunchedEffect
        }
        val items = clips.map { c ->
            val end = c.trimEndMs.coerceAtMost(c.durationMs).coerceAtLeast(c.trimStartMs + 200)
            MediaItem.Builder().setMediaId(c.id).setUri(Uri.parse(c.uriString))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(c.trimStartMs).setEndPositionMs(end).build(),
                ).build()
        }
        val idx = exo.currentMediaItemIndex.coerceIn(0, items.lastIndex)
        val pos = if (exo.mediaItemCount > 0) exo.currentPosition.coerceAtLeast(0L) else 0L
        exo.setMediaItems(items, idx, pos)
        exo.setPlaybackParameters(PlaybackParameters(clips[idx].speed.coerceIn(0.25f, 4f), 1f))
        exo.volume = if (clips[idx].muted) 0f else 1f
        exo.prepare()
        exo.playWhenReady = true
        playing = true
    }

    LaunchedEffect(selectedClip?.speed, selectedClip?.muted) {
        val c = selectedClip ?: return@LaunchedEffect
        exo.setPlaybackParameters(PlaybackParameters(c.speed.coerceIn(0.25f, 4f), 1f))
        exo.volume = if (c.muted) 0f else 1f
    }

    LaunchedEffect(Unit) {
        while (true) {
            playPosMs = exo.currentPosition.coerceAtLeast(0L)
            kotlinx.coroutines.delay(300)
        }
    }

    PageShell(
        title = "Edit Video",
        onBack = onBack,
        scrollable = false,
        right = {
            Text(tr("Drafts"), color = KAccent, fontSize = 14.sp,
                modifier = Modifier.clickable { onOpenDrafts() }.padding(horizontal = 6.dp),
            )
        },
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black, RoundedCornerShape(12.dp))) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { c -> PlayerView(c).apply { player = exo; useController = false } },
                )
                if (project.clips.isEmpty()) {
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(tr(if (importing) "Importing clips…" else "Add MP4 clips to start editing"), color = KDim, fontSize = 14.sp)
                    }
                }
                if (project.watermarkEnabled && project.watermarkText.isNotBlank()) {
                    val corner = appSettings.watermarkCorner
                    val align = when (corner) {
                        "TopLeft" -> Alignment.TopStart
                        "TopRight" -> Alignment.TopEnd
                        "BottomLeft" -> Alignment.BottomStart
                        else -> Alignment.BottomEnd
                    }
                    Column(
                        Modifier.align(align).padding(10.dp),
                        horizontalAlignment = if (corner.endsWith("Left")) Alignment.Start else Alignment.End,
                    ) {
                        Text(tr(project.watermarkText), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        if (appSettings.watermarkShowTime) {
                            Text(tr(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())), color = Color(0xDDFFFFFF), fontSize = 9.sp)
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KButton("Local MP4", Modifier.weight(1f), enabled = !importing) { pickFiles.launch(arrayOf("video/*")) }
                KButton("App Library", Modifier.weight(1f), enabled = !importing) { showLocalPicker = true }
                KButton(if (playing) "Pause" else "Play", Modifier.width(76.dp)) {
                    playing = !playing
                    exo.playWhenReady = playing
                }
            }

            KSectionTitle("Timeline (${project.clips.size} clips · est. ${(project.estimatedOutputMs / 1000)}s)")
            if (project.clips.isEmpty()) {
                Text(tr("Pick clips from your phone or downloaded camera MP4s. Note: raw .insv files should be exported to MP4 from the detail page first."), color = KDim, fontSize = 12.sp)
            } else {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    project.clips.forEach { c ->
                        val sel = c.id == selectedClip?.id
                        Column(
                            Modifier.width(120.dp).background(KPanel, RoundedCornerShape(10.dp))
                                .border(2.dp, if (sel) KAccent else Color.Transparent, RoundedCornerShape(10.dp))
                                .clickable {
                                selectedClipId = c.id
                                val idx = project.clips.indexOfFirst { it.id == c.id }
                                if (idx >= 0) {
                                    exo.seekTo(idx, 0L)
                                    exo.setPlaybackParameters(PlaybackParameters(c.speed.coerceIn(0.25f, 4f), 1f))
                                    exo.volume = if (c.muted) 0f else 1f
                                    exo.playWhenReady = true
                                }
                            }.padding(10.dp),
                        ) {
                            Text(tr(c.label), color = KText, fontSize = 12.sp, maxLines = 1)
                            Spacer(Modifier.height(4.dp))
                            Text(tr("${((c.trimEndMs - c.trimStartMs) / 1000)}s · ${c.speed}x"), color = KDim, fontSize = 11.sp)
                        }
                    }
                }
            }

            if (selectedClip != null) {
                val c = selectedClip
                KSectionTitle("Clip Settings — ${c.label}")
                Text(tr("Trim start: ${(c.trimStartMs / 1000)}s"), color = KDim, fontSize = 12.sp)
                Slider(
                    value = c.trimStartMs.toFloat(),
                    onValueChange = { v ->
                        val nv = v.toLong().coerceAtMost(c.trimEndMs - 500).coerceAtLeast(0L)
                        VideoEditEngine.updateClip(c.id) { it.copy(trimStartMs = nv) }
                    },
                    valueRange = 0f..c.durationMs.toFloat().coerceAtLeast(1000f),
                    colors = SliderDefaults.colors(thumbColor = KAccent, activeTrackColor = KAccent),
                )
                Text(tr("Trim end: ${(c.trimEndMs / 1000)}s (source ${(c.durationMs / 1000)}s)"), color = KDim, fontSize = 12.sp)
                Slider(
                    value = c.trimEndMs.toFloat().coerceIn(0f, c.durationMs.toFloat().coerceAtLeast(1000f)),
                    onValueChange = { v ->
                        val nv = v.toLong().coerceIn(c.trimStartMs + 500, c.durationMs)
                        VideoEditEngine.updateClip(c.id) { it.copy(trimEndMs = nv) }
                    },
                    valueRange = 0f..c.durationMs.toFloat().coerceAtLeast(1000f),
                    colors = SliderDefaults.colors(thumbColor = KAccent, activeTrackColor = KAccent),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0.5f, 1f, 1.5f, 2f).forEach { sp ->
                        Text(tr("${sp}x"), color = if (c.speed == sp) Color.Black else KText, fontSize = 12.sp,
                            modifier = Modifier.weight(1f).background(if (c.speed == sp) KAccent else KPanelHigh, RoundedCornerShape(10.dp))
                                .clickable { VideoEditEngine.updateClip(c.id) { it.copy(speed = sp) } }
                                .padding(vertical = 8.dp), textAlign = TextAlign.Center,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KButton(if (c.muted) "Unmute" else "Mute", Modifier.weight(1f)) {
                        VideoEditEngine.updateClip(c.id) { it.copy(muted = !it.muted) }
                    }
                    val idx = project.clips.indexOfFirst { it.id == c.id }
                    KButton("←", Modifier.weight(1f), enabled = idx > 0) {
                        VideoEditEngine.moveClip(idx, idx - 1)
                    }
                    KButton("→", Modifier.weight(1f), enabled = idx in 0 until project.clips.size - 1) {
                        VideoEditEngine.moveClip(idx, idx + 1)
                    }
                    KButton("Del", Modifier.weight(1f), danger = true) {
                        VideoEditEngine.removeClip(c.id)
                    }
                }
            }

            KSectionTitle("Frame & Color")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("16:9", "9:16", "1:1", "4:3").forEach { r ->
                    Text(tr(r), color = if (project.ratio == r) Color.Black else KText, fontSize = 13.sp,
                        modifier = Modifier.weight(1f).background(if (project.ratio == r) KAccent else KPanelHigh, RoundedCornerShape(10.dp))
                            .clickable { VideoEditEngine.updateProject { it.copy(ratio = r) } }
                            .padding(vertical = 9.dp), textAlign = TextAlign.Center,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Standard", "Vivid", "B&W", "Warm", "Cool").forEach { preset ->
                    Text(tr(preset), color = if (project.globalPreset == preset) Color.Black else KText, fontSize = 12.sp,
                        modifier = Modifier.weight(1f).background(if (project.globalPreset == preset) KAccent else KPanelHigh, RoundedCornerShape(10.dp))
                            .clickable { VideoEditEngine.updateProject { it.copy(globalPreset = preset) } }
                            .padding(vertical = 9.dp), textAlign = TextAlign.Center,
                    )
                }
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
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(tr("Watermark text"), color = KDim) },
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = KText, unfocusedTextColor = KText),
                )
            }

            KSectionTitle("Apply Template Preset")
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("FlashCut", "3-Clip Collage", "Pano Shot", "Tiny Planet", "Beat Sync", "Slow Motion", "Doodle Pic").forEach { tpl ->
                    Text(tr(tpl), color = KText, fontSize = 12.sp,
                        modifier = Modifier.background(KPanelHigh, RoundedCornerShape(12.dp))
                            .clickable { VideoEditEngine.applyTemplate(tpl) }.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            if (ex.exporting) {
                Column(Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(12.dp)).padding(14.dp)) {
                    Text(tr("Exporting… ${(ex.progress * 100).toInt()}%"), color = KAccent, fontSize = 14.sp)
                    LinearProgressIndicator(progress = { ex.progress }, color = KAccent, trackColor = KPanelHigh, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    TextButton(onClick = { VideoEditEngine.cancelExport() }) { Text(tr("Cancel export"), color = KRed) }
                }
            } else {
                KButton("Export Video (${project.ratio})", Modifier.fillMaxWidth(), enabled = project.clips.isNotEmpty() && !importing) {
                    VideoEditEngine.startExport()
                }
            }
            Spacer(Modifier.height(10.dp))
            KButton("Save Draft", Modifier.fillMaxWidth(), enabled = project.clips.isNotEmpty()) {
                draftName = project.name
                showDraftDialog = true
            }

            if (!ex.exporting && (ex.statusText.isNotEmpty() || ex.resultUri != null || ex.error != null)) {
                Spacer(Modifier.height(12.dp))
                Column(Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(12.dp)).padding(14.dp)) {
                    Text(tr(ex.error ?: if (ex.resultUri != null) "Export saved to Movies/Insta360Lite" else ex.statusText),
                        color = if (ex.error != null) KRed else KAccent, fontSize = 13.sp,
                    )
                    Row(Modifier.padding(top = 8.dp)) {
                        if (ex.resultUri != null) {
                            Text(tr("Share / Open"), color = KText, fontSize = 13.sp, modifier = Modifier.clickable {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "video/mp4"
                                    putExtra(Intent.EXTRA_STREAM, ex.resultUri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                ctx.startActivity(Intent.createChooser(send, "Share video"))
                            }.padding(end = 20.dp))
                        }
                        Text(tr("Dismiss"), color = KDim, fontSize = 13.sp, modifier = Modifier.clickable { VideoEditEngine.resetExport() })
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showLocalPicker) {
        val files = remember(lib.localItems, lib.cameraItems) { MediaLibrary.localMp4Files(lib.localItems + lib.cameraItems) }
        AlertDialog(
            onDismissRequest = { showLocalPicker = false },
            containerColor = KPanel,
            title = { Text(tr("Add local MP4 (${files.size})"), color = KText) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (files.isEmpty()) {
                        Text(tr("No MP4 found in the app's local media folder yet. Download camera videos from Album first, or use Local MP4."), color = KDim, fontSize = 12.sp)
                    }
                    files.take(60).forEach { f ->
                        Text(tr("${f.name} (${f.length() / 1024 / 1024}MB)"), color = KText, fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth().clickable {
                                val uri = Uri.fromFile(f)
                                scope.launch {
                                    val dur = VideoEditEngine.probeDurationMs(ctx, uri)
                                    if (dur > 0) {
                                        val clip = EditClip("c_${System.currentTimeMillis()}", uri.toString(), f.nameWithoutExtension.take(14), dur, 0L, dur)
                                        VideoEditEngine.updateProject { p -> p.copy(clips = p.clips + clip) }
                                        selectedClipId = clip.id
                                    }
                                }
                                showLocalPicker = false
                            }.padding(vertical = 10.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showLocalPicker = false }) { Text(tr("Close"), color = KDim) } },
        )
    }

    if (showDraftDialog) {
        AlertDialog(
            onDismissRequest = { showDraftDialog = false },
            containerColor = KPanel,
            title = { Text(tr("Save Draft"), color = KText) },
            text = {
                OutlinedTextField(
                    value = draftName, onValueChange = { draftName = it },
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = KText, unfocusedTextColor = KText),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    VideoEditEngine.saveDraft(draftName)
                    draftTick++
                    showDraftDialog = false
                    Toast.makeText(ctx, trStatic("Draft saved"), Toast.LENGTH_SHORT).show()
                }) { Text(tr("Save"), color = KAccent) }
            },
            dismissButton = { TextButton(onClick = { showDraftDialog = false }) { Text(tr("Cancel"), color = KDim) } },
        )
    }
}

@Composable
fun DraftsScreen(onBack: () -> Unit, onOpenEditor: () -> Unit = {}) {
    val ctx = LocalContext.current
    var drafts by remember { mutableStateOf(VideoEditEngine.listDrafts()) }
    var exported by remember { mutableStateOf<List<Pair<String, Uri>>>(emptyList()) }

    LaunchedEffect(Unit) {
        VideoEditEngine.init(ctx)
        drafts = VideoEditEngine.listDrafts()
        exported = MediaLibrary.exportedGalleryVideos(ctx)
    }

    PageShell("Drafts & Exports", onBack) {
        KSectionTitle("Saved Drafts")
        if (drafts.isEmpty()) Text(tr("No saved drafts yet. Save a project from the editor."), color = KDim, fontSize = 13.sp)
        drafts.forEach { d ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp).background(KPanel, RoundedCornerShape(12.dp)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).clickable {
                    VideoEditEngine.openDraft(d.projectJson)?.let { VideoEditEngine.loadProject(it) }
                    onOpenEditor()
                }) {
                    Text(tr(d.name), color = KText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(tr("${d.clipCount} clip(s) · ${SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(d.updatedAt))}"),
                        color = KDim, fontSize = 12.sp,
                    )
                }
                Text(tr("Open"), color = KAccent, fontSize = 13.sp, modifier = Modifier.clickable {
                    VideoEditEngine.openDraft(d.projectJson)?.let { VideoEditEngine.loadProject(it) }
                    onOpenEditor()
                }.padding(horizontal = 10.dp))
                Text(tr("Delete"), color = KRed, fontSize = 13.sp, modifier = Modifier.clickable {
                    VideoEditEngine.deleteDraft(d.id)
                    drafts = VideoEditEngine.listDrafts()
                }.padding(horizontal = 4.dp))
            }
        }

        KSectionTitle("Exported Videos (Movies/Insta360Lite)")
        if (exported.isEmpty()) Text(tr("No exported MP4 files found."), color = KDim, fontSize = 13.sp)
        exported.forEach { (name, uri) ->
            KNavRow(name, "Tap to play", onClick = {
                val view = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "video/mp4")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runCatching { ctx.startActivity(view) }
            })
        }
    }
}
