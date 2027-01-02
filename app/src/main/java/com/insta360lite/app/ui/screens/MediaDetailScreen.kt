package com.insta360lite.app.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.material3.IconButton
import androidx.compose.ui.draw.clip
import android.widget.FrameLayout
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.insta360lite.app.ui.components.PreviewLayout
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.arashivision.sdk.common.exception.InstaException
import com.insta360lite.app.core.media.ExportOptions
import com.insta360lite.app.core.media.DownloadStage
import com.insta360lite.app.core.media.exportSize
import com.insta360lite.app.ui.components.KChoiceRow
import com.insta360lite.app.ui.components.KAction
import com.insta360lite.app.ui.components.KSectionTitle
import kotlin.math.roundToInt
import com.arashivision.sdk.media.api.listener.PlayerViewListener
import com.arashivision.sdk.media.api.listener.VideoStatusListener
import com.arashivision.sdk.media.api.params.ImagePlayerParams
import com.arashivision.sdk.media.api.params.VideoPlayerParams
import com.arashivision.sdk.media.player.image.InstaImagePlayerView
import com.arashivision.sdk.media.player.video.InstaVideoPlayerView
import com.insta360lite.app.core.media.SourceAccess
import com.insta360lite.app.core.media.MediaExport
import com.insta360lite.app.core.media.MediaLibrary
import com.insta360lite.app.core.media.MediaEntry
import com.insta360lite.app.core.media.MediaLibraryState
import com.insta360lite.app.ui.components.KAccent
import com.insta360lite.app.ui.components.KButton
import com.insta360lite.app.ui.components.KConfirmDialog
import com.insta360lite.app.ui.components.KDim
import com.insta360lite.app.ui.components.KPanel
import com.insta360lite.app.ui.components.KPanelHigh
import com.insta360lite.app.ui.components.KRed
import com.insta360lite.app.ui.components.KText
import com.insta360lite.app.ui.components.KToggleRow
import com.insta360lite.app.ui.components.PageShell
import kotlinx.coroutines.launch
import com.insta360lite.app.core.i18n.tr

private class PlayerBundle(val photoIndex: Int) {
    var video: InstaVideoPlayerView? = null
    var image: InstaImagePlayerView? = null
    fun destroy() {
        val pv = video
        val iv = image
        video = null
        image = null
        runCatching { pv?.destroy() }
        runCatching { iv?.destroy() }
    }
}

@Composable
fun MediaDetailScreen(key: String, onBack: () -> Unit, onEdit: (String) -> Unit) {
    val lib by MediaLibrary.state.collectAsState()
    val available = remember(key, lib.cameraItems, lib.localItems) { MediaLibrary.findEntry(key) }
    // A routine scan creates new wrappers. Only replace the player if the underlying files changed.
    key(key, available?.complete, available?.parts) {
        val entry = remember { available }
        MediaDetailContent(key, entry, lib, onBack, onEdit)
    }
}

@Composable
private fun MediaDetailContent(
    key: String, entry: MediaEntry?, lib: MediaLibraryState,
    onBack: () -> Unit, onEdit: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    val ex by MediaExport.state.collectAsState()
    val busySources by SourceAccess.busy.collectAsState()
    val sourceInUse = entry?.isInUse(busySources) == true
    val canDelete = entry != null && !sourceInUse && !lib.busy(key) && !ex.active && lib.deleting.isEmpty()
    var confirmDelete by remember(entry?.key, entry?.complete) { mutableStateOf(false) }
    var colorPlus by remember { mutableStateOf(false) }
    var dePurple by remember { mutableStateOf(false) }
    var dynStitch by remember { mutableStateOf(true) }
    var lrvOn by remember { mutableStateOf(false) }

    val ratios = listOf(16 to 9, 9 to 16, 1 to 1, 4 to 3, 3 to 4)
    var ratio by remember { mutableStateOf(ratios.first()) }
    var cancelOnExit by remember { mutableStateOf(false) }
    var bitrate by remember { mutableIntStateOf(30) }
    var fps by remember { mutableIntStateOf(30) }
    var modePanorama by remember(entry?.key) { mutableStateOf(entry?.isPanorama == true) }
    var heightOpt by remember { mutableIntStateOf(1080) }

    var extraReady by remember(entry?.key) { mutableStateOf(false) }
    var loadAttempt by remember(entry?.key) { mutableIntStateOf(0) }
    var metadataError by remember(entry?.key) { mutableStateOf(false) }
    var metadataProgress by remember(entry?.key) { mutableStateOf("") }
    var playOnLoad by remember(entry?.key) { mutableStateOf(true) }
    var seekTarget by remember(entry?.key) { mutableStateOf<Long?>(null) }
    var posMs by remember(entry?.key) { mutableLongStateOf(0L) }
    var lenMs by remember(entry?.key) { mutableLongStateOf(entry?.durationMs ?: 0L) }
    var playing by remember(entry?.key) { mutableStateOf(false) }
    var photoIndex by remember(entry?.key) { mutableIntStateOf(0) }
    var playerErr by remember(entry?.key, photoIndex) { mutableStateOf<String?>(null) }
    var fallbackBmp by remember(entry?.key, photoIndex) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var viewModeLabel by remember { mutableStateOf("Normal") }

    val bundleHolder = remember { mutableStateListOf<PlayerBundle>() }
    val currentBundle: PlayerBundle? = bundleHolder.lastOrNull()

    LaunchedEffect(entry?.key, entry?.complete, loadAttempt) {
        MediaExport.resetResult()
        entry?.takeUnless { it.isLocal && !it.complete }?.let {
            extraReady = false
            metadataError = false
            metadataProgress = ""
            playerErr = null
            fallbackBmp = null
            metadataError = !MediaExport.ensureExtraData(it.work) { current, total ->
                metadataProgress = "  $current / $total"
            }
            extraReady = true
        }
    }

    // The gallery copy remains available, but an old result must not be shared as a new reframe.
    LaunchedEffect(modePanorama, ratio, heightOpt, fps, bitrate, colorPlus, dePurple, dynStitch) {
        MediaExport.resetResult()
    }

    val viewRatio = if (modePanorama) 1 to 1 else ratio
    LaunchedEffect(viewRatio, currentBundle) {
        val (x, y) = viewRatio
        runCatching {
            currentBundle?.video?.setScreenRatio(x, y)
            currentBundle?.image?.setScreenRatio(x, y)
        }
    }

    LaunchedEffect(playerErr, entry?.key, photoIndex) {
        if (playerErr != null && entry?.isPhoto == true) fallbackBmp = MediaLibrary.loadThumb(entry, photoIndex)
    }

    val leave = { if (ex.active) cancelOnExit = true else onBack() }
    BackHandler(enabled = ex.active) { leave() }
    if (cancelOnExit && ex.active) {
        KConfirmDialog("Cancel export", "Leave and cancel the current export?", "Cancel export", danger = true,
            onConfirm = { MediaExport.cancel(); onBack() }, onDismiss = { cancelOnExit = false })
    }
    LaunchedEffect(ex.active) { if (!ex.active) cancelOnExit = false }

    fun startExport(frame: Boolean) {
        if (entry == null || !extraReady || ex.active || sourceInUse || lib.busy(key)) return
        val b = bundleHolder.lastOrNull()?.takeIf { it.photoIndex == photoIndex } ?: return
        val pv = b.video
        val iv = b.image
        val options = ExportOptions(
            ratio = ratio, panorama = modePanorama, shortEdge = heightOpt, fps = fps, bitrateMbps = bitrate,
            fov = pv?.getFov() ?: iv?.getFov() ?: 90f,
            yaw = pv?.getYaw() ?: iv?.getYaw() ?: 0f,
            pitch = pv?.getPitch() ?: iv?.getPitch() ?: 0f,
            roll = pv?.getRoll() ?: iv?.getRoll() ?: 0f,
            distance = pv?.getDistance() ?: iv?.getDistance() ?: 1f,
            colorPlus = colorPlus, dePurple = dePurple, dynamicStitch = dynStitch,
            frameTimeMs = if (frame) pv?.getCurrentPosition() ?: posMs else null,
            photoIndex = photoIndex,
        )
        playOnLoad = false
        posMs = options.frameTimeMs ?: posMs
        b.destroy()
        bundleHolder.clear()
        playing = false
        viewModeLabel = "Normal"
        scope.launch { MediaExport.export(entry, options) }
    }

    var adding by remember { mutableStateOf(false) }
    fun addToEditor(source: android.net.Uri) {
        if (adding || entry == null || ex.active) return
        adding = true
        scope.launch {
            try {
                val id = com.insta360lite.app.core.edit.VideoEditEngine.appendLocalVideo(
                    ctx, source, entry.fileName.substringBeforeLast('.'),
                )
                if (id != null) onEdit(id)
                else android.widget.Toast.makeText(ctx, com.insta360lite.app.core.i18n.trStatic("Could not add this video. Check the file and export status."),
                    android.widget.Toast.LENGTH_SHORT).show()
            } finally {
                adding = false
            }
        }
    }
    val fav = entry?.let(lib::isFavorite) == true
    val dl = lib.downloads[key]
    val download = downloadAction(lib)

    PageShell(
        title = when {
            entry == null -> "Album"
            entry.isVideo -> "Video"
            else -> "Photo"
        },
        onBack = leave,
        right = {
            if (entry != null) {
                IconButton(onClick = { MediaLibrary.toggleFavorite(entry.key) }) {
                    Icon(
                        if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = tr(if (fav) "Remove from favorites" else "Favorite"),
                        tint = if (fav) KAction else KText,
                    )
                }
            }
        },
        scrollable = false,
    ) {
        if (entry == null) {
            val remote = key.startsWith("camera:")
            val loading = if (remote) lib.loadingCamera else lib.loadingLocal
            val error = if (remote) lib.cameraError else lib.localError
            val message = when {
                loading -> "Loading media…"
                error -> "Could not refresh media"
                remote -> "Reopen this file from the connected camera's album."
                else -> "Media item not found (it may have been deleted)."
            }
            Text(tr(message), color = KDim, fontSize = 14.sp, modifier = Modifier.padding(24.dp))
            if (error && !loading) KButton("Refresh", Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                MediaLibrary.reload()
            }
            return@PageShell
        }
        if (entry.isLocal && !entry.complete) {
            Text(tr("Incomplete download. Download the original again from the camera."),
                color = KDim, modifier = Modifier.padding(16.dp))
            KButton("Delete", Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                enabled = canDelete, danger = true) { confirmDelete = true }
            if (sourceInUse) Text(tr("File in use"), color = KDim, modifier = Modifier.padding(16.dp))
            return@PageShell
        }

        PreviewLayout(preview = {
            Box(
                Modifier.aspectRatio(if (entry.isPanorama) 1f else 16f / 9f).clip(RoundedCornerShape(16.dp)).background(Color(0xFF0A0A0A)),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    !extraReady -> {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            LinearProgressIndicator(color = KAccent, trackColor = KPanelHigh, modifier = Modifier.width(160.dp))
                            Spacer(Modifier.height(10.dp))
                            Text(tr("Loading metadata…") + metadataProgress, color = KDim, fontSize = 12.sp)
                        }
                    }
                    ex.active -> {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(tr(ex.label) + "  ${(ex.progress * 100).toInt()}%", color = KAccent, fontSize = 14.sp)
                            Spacer(Modifier.height(10.dp))
                            LinearProgressIndicator(progress = { ex.progress }, color = KAccent, trackColor = KPanelHigh, modifier = Modifier.width(180.dp))
                            Spacer(Modifier.height(10.dp))
                            TextButton(onClick = { MediaExport.cancel() }) { Text(tr("Cancel"), color = Color(0xFFFF8585)) }
                        }
                    }
                    else -> {
                        key(entry.key, lrvOn, loadAttempt, photoIndex) {
                            AndroidView(
                                modifier = Modifier.aspectRatio(viewRatio.first.toFloat() / viewRatio.second),
                                factory = { c ->
                                    val b = PlayerBundle(photoIndex)
                                    bundleHolder.add(b)
                                    FrameLayout(c).also { container ->
                                        tagBundle(container, b)
                                        if (entry.isVideo) {
                                            val pv = InstaVideoPlayerView(c)
                                            b.video = pv
                                            var resumeAt = posMs
                                            pv.setLifecycle(lifecycleOwner.lifecycle)
                                            pv.setListener(object : PlayerViewListener {
                                                override fun onLoadingStatusChanged(isLoading: Boolean) {}
                                                override fun onLoadingFinish() {
                                                    if (b.video === pv && resumeAt > 0) {
                                                        val target = resumeAt
                                                        resumeAt = 0L
                                                        runCatching { pv.seekTo(target) }
                                                    }
                                                }
                                                override fun onFail(exception: InstaException) {
                                                    if (b.video === pv) playerErr = exception.message ?: "Playback failed"
                                                }
                                                override fun onFirstFrameRendered() { if (b.video === pv) playerErr = null }
                                                override fun onReleaseCameraPipeline() {}
                                            })
                                            pv.setVideoStatusListener(object : VideoStatusListener {
                                                override fun onProgressChanged(position: Long, length: Long) {
                                                    if (b.video !== pv) return
                                                    posMs = position.coerceAtLeast(0L)
                                                    if (length > 0) lenMs = length
                                                }
                                                override fun onPlayStateChanged(isPlaying: Boolean) { if (b.video === pv) playing = isPlaying }
                                                override fun onSeekComplete() {}
                                                override fun onComplete() {}
                                            })
                                            container.addView(pv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                                            val params = VideoPlayerParams(entry.work).apply {
                                                isAutoPlayAfterPrepared = playOnLoad
                                                screenRatio = intArrayOf(viewRatio.first, viewRatio.second)
                                                isGestureEnabled = entry.isPanorama
                                                isLrvEnable = lrvOn
                                                this.colorPlusEnable = colorPlus
                                                this.isDePurpleFilterOn = dePurple
                                                this.isDynamicStitch = entry.isPanorama && dynStitch
                                            }
                                            runCatching { pv.prepare(params); pv.play() }
                                                .onFailure { playerErr = it.message ?: "Playback failed" }
                                        } else {
                                            val iv = InstaImagePlayerView(c)
                                            b.image = iv
                                            iv.setLifecycle(lifecycleOwner.lifecycle)
                                            iv.setListener(object : PlayerViewListener {
                                                override fun onLoadingStatusChanged(isLoading: Boolean) {}
                                                override fun onLoadingFinish() {}
                                                override fun onFail(exception: InstaException) {
                                                    if (b.image === iv) playerErr = exception.message ?: "Playback failed"
                                                }
                                                override fun onFirstFrameRendered() { if (b.image === iv) playerErr = null }
                                                override fun onReleaseCameraPipeline() {}
                                            })
                                            container.addView(iv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                                            val params = ImagePlayerParams(entry.work).apply {
                                                index = b.photoIndex
                                                screenRatio = intArrayOf(viewRatio.first, viewRatio.second)
                                                isGestureEnabled = entry.isPanorama
                                                colorPlusEnable = colorPlus
                                                isDePurpleFilterOn = dePurple
                                                isDynamicStitch = entry.isPanorama && dynStitch
                                            }
                                            runCatching { iv.prepare(params); iv.play() }
                                                .onFailure {
                                                    playerErr = it.message ?: "Playback failed"
                                                }
                                        }
                                    }
                                },
                                onRelease = { fl ->
                                    val b = fl.getTag(TAG_BUNDLE_KEY) as? PlayerBundle
                                    b?.destroy()
                                    bundleHolder.remove(b)
                                    fl.removeAllViews()
                                },
                            )
                        }
                    }
                }

                val fb = fallbackBmp
                if (fb != null && entry.isPhoto && playerErr != null && !ex.active) {
                    Image(bitmap = fb.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                }
            }

        }) {
            if (ex.active) return@PreviewLayout
            if (ex.galleryUri != null || ex.error != null) {
                Spacer(Modifier.height(10.dp))
                Column(Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(10.dp)).padding(12.dp)) {
                    Text(ex.error?.let { tr("Export failed") + " · " + tr(it) } ?: tr(ex.label),
                        color = if (ex.error != null) KRed else KAction, fontSize = 13.sp)
                    if (ex.mimeType == "video/mp4") ex.galleryUri?.let { uri ->
                        KButton("Edit exported video", Modifier.fillMaxWidth(), enabled = !adding && !ex.active, primary = true) { addToEditor(uri) }
                    }
                    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (ex.galleryUri != null) {
                            Text(tr("Share"), color = KText, fontSize = 13.sp, modifier = Modifier.clickable {
                                val uri = ex.galleryUri
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = ex.mimeType
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { ctx.startActivity(Intent.createChooser(send, com.insta360lite.app.core.i18n.trStatic("Share"))) }
                            }.padding(horizontal = 12.dp, vertical = 12.dp))
                        }
                        Text(tr("Dismiss"), color = KDim, fontSize = 13.sp, modifier = Modifier.clickable { MediaExport.resetResult() }.padding(horizontal = 12.dp, vertical = 12.dp))
                    }
                }
            }
            if (metadataError || !playerErr.isNullOrBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(if (metadataError) "Cannot read media information. Reconnect or download the file."
                        else "Player notice: $playerErr"), color = KDim, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { loadAttempt++ }) { Text(tr("Retry"), color = KAction) }
                }
            }

            Spacer(Modifier.height(10.dp))
            if (entry.isPhoto && entry.photoCount > 1) {
                PhotoSequenceControls(photoIndex, entry.photoCount, extraReady) { selected ->
                    if (selected != photoIndex) {
                        MediaExport.resetResult()
                        photoIndex = selected
                        viewModeLabel = "Normal"
                    }
                }
            }
            val fileName = if (entry.isPhoto && entry.photoCount == entry.localPaths.size) {
                entry.localPaths[photoIndex].substringBefore('?').substringAfterLast('/')
            } else entry.fileName
            Text("${fileName} · ${entry.width}×${entry.height} · ${entry.sizeText}", color = KDim, fontSize = 12.sp)
            if (entry.creationMs > 0L) Text(tr("Captured on") + " " + entry.dateText, color = KDim, fontSize = 12.sp)
            if (entry.savedDateText != null) Text(tr("Saved on") + " " + entry.savedDateText, color = KDim, fontSize = 12.sp)

            if (entry.isVideo) {
                val displayedTime = seekTarget ?: posMs
                Slider(
                    value = if (lenMs > 0) (displayedTime.toFloat() / lenMs).coerceIn(0f, 1f) else 0f,
                    enabled = currentBundle?.video != null && lenMs > 0L,
                    onValueChange = { f -> seekTarget = (f * lenMs).toLong() },
                    onValueChangeFinished = {
                        seekTarget?.let { target ->
                            currentBundle?.video?.seekTo(target)
                            posMs = target
                        }
                        seekTarget = null
                    },
                    colors = SliderDefaults.colors(thumbColor = KAccent, activeTrackColor = KAccent),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        val pv = currentBundle?.video ?: return@TextButton
                        if (playing) pv.pause() else pv.resume()
                    }) {
                        Text(tr(if (playing) "Pause" else "Play"), color = KAction, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    Text("${msText(displayedTime)} / ${msText(lenMs)}", color = KDim, fontSize = 12.sp)
                    if (entry.isPanorama) Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                        listOf("Normal", "Fisheye", "Pano").forEach { m ->
                            Text(tr(m), color = if (viewModeLabel == m) KAction else KDim, fontSize = 12.sp,
                                modifier = Modifier.clickable {
                                    if (!modePanorama) MediaExport.resetResult()
                                    viewModeLabel = m
                                    val pv = currentBundle?.video ?: return@clickable
                                    when (m) {
                                        "Normal" -> pv.switchNormalMode()
                                        "Fisheye" -> pv.switchFisheyeMode()
                                        else -> pv.switchPerspectiveMode()
                                    }
                                }.padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            } else if (entry.isPanorama) {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Normal", "Fisheye", "Tiny Planet").forEach { m ->
                        Text(tr(m), color = if (viewModeLabel == m) KAction else KDim, fontSize = 12.sp,
                            modifier = Modifier.background(KPanel, RoundedCornerShape(12.dp)).clickable {
                                if (!modePanorama) MediaExport.resetResult()
                                viewModeLabel = m
                                val iv = currentBundle?.image ?: return@clickable
                                when (m) {
                                    "Normal" -> iv.switchNormalMode()
                                    "Fisheye" -> iv.switchFisheyeMode()
                                    else -> iv.switchPerspectiveMode()
                                }
                            }.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!entry.isLocal) {
                    val alreadyLocal = lib.isDownloaded(entry)
                    KButton(
                        label = when {
                            dl?.stage == DownloadStage.RECEIVING -> "Cancel download"
                            dl != null -> dl.statusText()
                            key in lib.queued -> "Cancel queued"
                            alreadyLocal -> "Downloaded"
                            key in lib.failed || key in lib.unverified -> "Retry"
                            entry.photoCount > 1 -> "Download group"
                            else -> "Download"
                        },
                        modifier = Modifier.weight(1f),
                        enabled = (dl == null || dl.stage == DownloadStage.RECEIVING) && !alreadyLocal && key !in lib.deleting,
                    ) {
                        when {
                            dl != null -> MediaLibrary.cancelDownload(key)
                            key in lib.queued -> MediaLibrary.cancelPending(key)
                            else -> download(listOf(entry.key))
                        }
                    }
                }
                if (entry.isLocal && entry.complete && entry.isVideo && entry.localPaths.size == 1 &&
                    entry.fileName.endsWith(".mp4", ignoreCase = true)) {
                    KButton("Add to edit", Modifier.weight(1f), enabled = !adding && !ex.active && !sourceInUse && !lib.busy(key)) {
                        addToEditor(android.net.Uri.fromFile(com.insta360lite.app.core.media.localFile(entry.localPaths.first())))
                    }
                }
                KButton("Delete", modifier = Modifier.weight(1f), enabled = !adding && canDelete, danger = true) { confirmDelete = true }
            }
            if (sourceInUse) Text(tr("File in use"), color = KDim, fontSize = 13.sp)
            if (key in lib.unverified && !lib.busy(key)) {
                Text(tr("Backup not verified. Check the local files before deleting originals."), color = KAction, fontSize = 13.sp)
            }
            if (dl != null) {
                DownloadBar(dl, KAction, KPanelHigh, Modifier.fillMaxWidth().padding(top = 8.dp))
                if (dl.stage == DownloadStage.RECEIVING) {
                    val eta = if (dl.remainingText.isEmpty()) "" else "  ·  " + tr("Time left") + " " + dl.remainingText
                    Text(dl.label + eta, color = KDim, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                }
            }

            Spacer(Modifier.height(10.dp))
            if (!extraReady || metadataError) return@PreviewLayout
            KToggleRow("Color+", "Color enhancement (preview & export)", colorPlus) {
                colorPlus = it
                currentBundle?.video?.setColorPlusEnabled(it)
                currentBundle?.image?.setColorPlusEnabled(it)
            }
            KToggleRow("De-purple filter", "Chromatic aberration removal", dePurple) {
                dePurple = it
                currentBundle?.video?.setDePurpleFilterEnable(it)
                currentBundle?.image?.setDePurpleFilterEnable(it)
            }
            if (entry.isPanorama) {
                KToggleRow("Dynamic Stitch", "Optimize moving-object stitching", dynStitch) {
                    dynStitch = it
                    currentBundle?.video?.setDynamicStitchEnabled(it)
                    currentBundle?.image?.setDynamicStitchEnabled(it)
                }
            }
            if (entry.isVideo && remember(entry, extraReady) { runCatching { entry.work.lrvUrls.isNotEmpty() }.getOrDefault(false) }) {
                KToggleRow("LRV preview", "Use low-resolution stream for smoother playback", lrvOn) {
                    playOnLoad = playing || playerErr != null
                    viewModeLabel = "Normal"
                    lrvOn = it
                }
            }

            KSectionTitle("Export")
            if (entry.isPanorama) {
                KChoiceRow(listOf(false, true), modePanorama, label = { if (it) "360° Panorama" else "Flat (Reframed)" }) {
                    modePanorama = it
                }
            }
            if (!modePanorama) {
                KSectionTitle("Aspect ratio")
                KChoiceRow(ratios, ratio, label = { "${it.first}:${it.second}" }) { ratio = it }
            }
            if (entry.isVideo) {
                KSectionTitle("Resolution")
                KChoiceRow(listOf(720, 1080, 2160), heightOpt, label = { if (it == 2160) "4K" else "${it}p" }) { heightOpt = it }
                val sourceFps = remember(entry, extraReady) {
                    runCatching { entry.work.getFps(0).roundToInt() }.getOrDefault(0)
                }
                val frameRates = remember(sourceFps) {
                    (listOf(24, 25, 30, 50, 60) + sourceFps)
                        .filter { it in 24..maxOf(30, minOf(sourceFps, 120)) }.distinct().sorted()
                }
                KSectionTitle("Frame rate")
                KChoiceRow(frameRates, fps, label = { "$it" }) { fps = it }
                KSectionTitle("Bitrate")
                KChoiceRow(listOf(12, 30, 60), bitrate, label = { "$it Mbps" }) { bitrate = it }
            }
            val size = exportSize(ratio, modePanorama, heightOpt, !entry.isVideo)
            Text(
                if (entry.isVideo) "$size  ·  $fps fps  ·  $bitrate Mbps" else "$size  ·  JPEG",
                color = KDim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp),
            )
            val ready = extraReady && currentBundle?.photoIndex == photoIndex && !sourceInUse && !lib.busy(key) && !adding && !ex.active
            KButton(
                label = if (entry.isVideo) "Export Video to Gallery" else "Export Photo to Gallery",
                modifier = Modifier.fillMaxWidth(), enabled = ready, primary = true,
            ) { startExport(false) }
            if (entry.isVideo) {
                Spacer(Modifier.height(8.dp))
                KButton("Save current frame", Modifier.fillMaxWidth(), enabled = ready && currentBundle.video != null) {
                    startExport(true)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    LaunchedEffect(canDelete) { if (!canDelete) confirmDelete = false }
    if (confirmDelete && canDelete) {
        MediaChangeDialog(
            title = "Delete media?",
            message = if (entry.photoCount > 1) {
                if (entry.isLocal) "Delete the entire photo group from this phone? Camera files will be kept."
                else "Permanently delete the entire photo group from the camera? Phone copies will be kept."
            } else "Delete ${entry.fileName} from ${if (entry.isLocal) "local storage" else "camera"}?",
            sources = entry.sources,
            onConfirm = {
                confirmDelete = false
                if (MediaLibrary.delete(listOf(entry.key), entry.isLocal)) onBack()
            },
            onDismiss = { confirmDelete = false },
        )
    }

    val entryKeySafe = entry?.key ?: key
    DisposableEffect(entryKeySafe) {
        onDispose {
            bundleHolder.forEach { it.destroy() }
            bundleHolder.clear()
        }
    }
}

/** Scrub a burst without recreating the native player at every intermediate index. */
@Composable
internal fun PhotoSequenceControls(index: Int, count: Int, enabled: Boolean, select: (Int) -> Unit) {
    if (count < 2 || index !in 0 until count) return
    var target by remember(index, count, enabled) { mutableStateOf<Int?>(null) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { select(index - 1) }, enabled = enabled && index > 0) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, tr("Previous photo"), tint = if (enabled && index > 0) KAction else KDim)
        }
        Text("${(target ?: index) + 1} / $count", color = KText, fontSize = 13.sp)
        Slider(
            value = (target ?: index).toFloat(),
            valueRange = 0f..(count - 1).toFloat(),
            onValueChange = { target = it.roundToInt().coerceIn(0, count - 1) },
            onValueChangeFinished = { target?.let(select); target = null },
            enabled = enabled,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
            colors = SliderDefaults.colors(thumbColor = KAccent, activeTrackColor = KAccent),
        )
        IconButton(onClick = { select(index + 1) }, enabled = enabled && index < count - 1) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, tr("Next photo"), tint = if (enabled && index < count - 1) KAction else KDim)
        }
    }
    Text(tr("Export saves the selected photo. Download and delete apply to the whole group."),
        color = KDim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
}

private const val TAG_BUNDLE_KEY = 0x7F0A1201
private fun tagBundle(fl: FrameLayout, b: PlayerBundle) { fl.setTag(TAG_BUNDLE_KEY, b) }

private fun msText(ms: Long): String = "%02d:%02d".format(ms / 1000 / 60, (ms / 1000) % 60)
