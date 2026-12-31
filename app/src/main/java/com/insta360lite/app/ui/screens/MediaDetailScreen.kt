package com.insta360lite.app.ui.screens

import android.content.Intent
import android.graphics.BitmapFactory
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.arashivision.sdk.common.exception.InstaException
import com.arashivision.sdk.media.api.common.ExportMode
import com.arashivision.sdk.media.api.listener.PlayerViewListener
import com.arashivision.sdk.media.api.listener.VideoStatusListener
import com.arashivision.sdk.media.api.params.ImagePlayerParams
import com.arashivision.sdk.media.api.params.VideoPlayerParams
import com.arashivision.sdk.media.player.image.InstaImagePlayerView
import com.arashivision.sdk.media.player.video.InstaVideoPlayerView
import com.insta360lite.app.core.data.NavBus
import com.insta360lite.app.core.media.MediaExport
import com.insta360lite.app.core.media.MediaLibrary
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.insta360lite.app.core.i18n.tr

private class PlayerBundle {
    var video: InstaVideoPlayerView? = null
    var image: InstaImagePlayerView? = null
    fun destroy() {
        runCatching { video?.destroy() }
        runCatching { image?.destroy() }
        video = null
        image = null
    }
}

@Composable
fun MediaDetailScreen(onBack: () -> Unit) {
    val key = NavBus.selectedMediaKey.value ?: ""
    val lib by MediaLibrary.state.collectAsState()
    val entry = remember(key, lib.cameraItems, lib.localItems) { MediaLibrary.findEntry(key) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    val ex by MediaExport.state.collectAsState()
    var confirmDelete by remember { mutableStateOf(false) }
    var colorPlus by remember { mutableStateOf(false) }
    var dePurple by remember { mutableStateOf(false) }
    var dynStitch by remember { mutableStateOf(true) }
    var lrvOn by remember { mutableStateOf(false) }

    var ratioIdx by remember { mutableStateOf(0) }
    val ratios = listOf(16 to 9, 9 to 16, 1 to 1, 4 to 3)
    var modePanorama by remember(entry?.key) { mutableStateOf(entry?.isPanorama == true) }
    var heightOpt by remember { mutableStateOf(1080) }

    var epoch by remember { mutableStateOf(0) }
    var extraReady by remember(entry?.key) { mutableStateOf(false) }
    var posMs by remember(entry?.key) { mutableStateOf(0L) }
    var lenMs by remember(entry?.key) { mutableStateOf(entry?.durationMs ?: 0L) }
    var playing by remember(entry?.key) { mutableStateOf(false) }
    var playerErr by remember(entry?.key) { mutableStateOf<String?>(null) }
    var fallbackBmp by remember(entry?.key) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var viewModeLabel by remember { mutableStateOf("Normal") }

    val bundleHolder = remember { mutableListOf<PlayerBundle>() }
    val currentBundle: PlayerBundle? = bundleHolder.lastOrNull()

    LaunchedEffect(key) {
        MediaExport.resetResult()
        entry?.let {
            MediaExport.ensureExtraData(it.work)
            extraReady = true
        }
    }

    // Clean player bundle when export starts or composable leaves composition
    LaunchedEffect(ex.active) {
        if (ex.active && bundleHolder.isNotEmpty()) {
            bundleHolder.lastOrNull()?.destroy()
            epoch++
        }
    }

    val fav = key in lib.favorites
    val dl = lib.downloads[key]

    PageShell(
        title = if (entry?.isVideo == true) "Video" else "Photo",
        onBack = onBack,
        right = {
            if (entry != null) {
                Icon(
                    if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = "Favorite",
                    tint = if (fav) KAccent else KText,
                    modifier = Modifier.padding(end = 6.dp).clickable { MediaLibrary.toggleFavorite(entry.key) },
                )
            }
        },
        scrollable = false,
    ) {
        if (entry == null) {
            Text(tr("Media item not found (it may have been deleted)."), color = KDim, fontSize = 14.sp, modifier = Modifier.padding(24.dp))
            return@PageShell
        }

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f).background(Color(0xFF0A0A0A), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    !extraReady -> {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            LinearProgressIndicator(color = KAccent, trackColor = KPanelHigh, modifier = Modifier.width(160.dp))
                            Spacer(Modifier.height(10.dp))
                            Text(tr("Loading metadata…"), color = KDim, fontSize = 12.sp)
                        }
                    }
                    ex.active -> {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(tr("Exporting… ${(ex.progress * 100).toInt()}%"), color = KAccent, fontSize = 14.sp)
                            Spacer(Modifier.height(10.dp))
                            LinearProgressIndicator(progress = { ex.progress }, color = KAccent, trackColor = KPanelHigh, modifier = Modifier.width(180.dp))
                            Spacer(Modifier.height(10.dp))
                            Text(tr("Cancel"), color = KRed, fontSize = 13.sp, modifier = Modifier.clickable { MediaExport.cancel() }.padding(6.dp))
                        }
                    }
                    else -> {
                        key(epoch, entry.key, lrvOn) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { c ->
                                    val b = PlayerBundle()
                                    bundleHolder.add(b)
                                    FrameLayout(c).also { container ->
                                        tagBundle(container, b)
                                        if (entry.isVideo) {
                                            val pv = InstaVideoPlayerView(c)
                                            pv.setLifecycle(lifecycleOwner.lifecycle)
                                            pv.setListener(object : PlayerViewListener {
                                                override fun onLoadingStatusChanged(isLoading: Boolean) {}
                                                override fun onLoadingFinish() {}
                                                override fun onFail(exception: InstaException) {
                                                    playerErr = exception.message ?: "Playback failed"
                                                }
                                                override fun onFirstFrameRendered() { playerErr = null }
                                                override fun onReleaseCameraPipeline() {}
                                            })
                                            pv.setVideoStatusListener(object : VideoStatusListener {
                                                override fun onProgressChanged(position: Long, length: Long) {
                                                    posMs = position
                                                    if (length > 0) lenMs = length
                                                }
                                                override fun onPlayStateChanged(isPlaying: Boolean) { playing = isPlaying }
                                                override fun onSeekComplete() {}
                                                override fun onComplete() {}
                                            })
                                            container.addView(pv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                                            val params = VideoPlayerParams(entry.work).apply {
                                                isAutoPlayAfterPrepared = true
                                                isGestureEnabled = entry.isPanorama
                                                isLrvEnable = lrvOn
                                                this.colorPlusEnable = colorPlus
                                                this.isDePurpleFilterOn = dePurple
                                                this.isDynamicStitch = dynStitch
                                            }
                                            runCatching { pv.prepare(params); pv.play() }
                                                .onFailure { playerErr = it.message }
                                            b.video = pv
                                        } else {
                                            val iv = InstaImagePlayerView(c)
                                            iv.setLifecycle(lifecycleOwner.lifecycle)
                                            iv.setListener(object : PlayerViewListener {
                                                override fun onLoadingStatusChanged(isLoading: Boolean) {}
                                                override fun onLoadingFinish() {}
                                                override fun onFail(exception: InstaException) {
                                                    val path = entry.localPaths.firstOrNull()?.removePrefix("file://")
                                                    if (path != null) {
                                                        fallbackBmp = BitmapFactory.decodeFile(path)
                                                    }
                                                    playerErr = exception.message
                                                }
                                                override fun onFirstFrameRendered() { playerErr = null }
                                                override fun onReleaseCameraPipeline() {}
                                            })
                                            container.addView(iv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                                            val params = ImagePlayerParams(entry.work).apply { isGestureEnabled = entry.isPanorama }
                                            runCatching { iv.prepare(params); iv.play() }
                                                .onFailure {
                                                    val path = entry.localPaths.firstOrNull()?.removePrefix("file://")
                                                    if (path != null) fallbackBmp = BitmapFactory.decodeFile(path)
                                                    playerErr = it.message
                                                }
                                            b.image = iv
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
                if (fb != null && entry.isPhoto) {
                    Image(bitmap = fb.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                }
            }

            if (!playerErr.isNullOrBlank()) {
                Text(tr("Player notice: $playerErr"), color = KDim, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
            }

            Spacer(Modifier.height(10.dp))
            Text(tr("${entry.fileName} · ${entry.width}×${entry.height} · ${entry.sizeText}"),
                color = KDim, fontSize = 12.sp,
            )

            if (entry.isVideo) {
                Slider(
                    value = if (lenMs > 0) (posMs.toFloat() / lenMs).coerceIn(0f, 1f) else 0f,
                    onValueChange = { f -> val t = (f * lenMs).toLong(); currentBundle?.video?.seekTo(t); posMs = t },
                    colors = SliderDefaults.colors(thumbColor = KAccent, activeTrackColor = KAccent),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        val pv = currentBundle?.video ?: return@TextButton
                        if (playing) pv.pause() else pv.resume()
                    }) {
                        Text(tr(if (playing) "Pause" else "Play"), color = KAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(tr("${msText(posMs)} / ${msText(lenMs)}"), color = KDim, fontSize = 12.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        listOf("Normal", "Fisheye", "Pano").forEach { m ->
                            Text(tr(m), color = if (viewModeLabel == m) KAccent else KDim, fontSize = 12.sp,
                                modifier = Modifier.clickable {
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
                        Text(tr(m), color = if (viewModeLabel == m) KAccent else KDim, fontSize = 12.sp,
                            modifier = Modifier.background(KPanel, RoundedCornerShape(12.dp)).clickable {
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
                    val alreadyLocal = entry.isLocal || MediaLibrary.isDownloaded(entry)
                    KButton(
                        label = if (dl != null) "Downloading ${dl.percent}%" else if (alreadyLocal) "Downloaded" else "Download",
                        modifier = Modifier.weight(1f),
                        enabled = dl == null && !alreadyLocal,
                    ) { MediaLibrary.download(entry.key) }
                }
                KButton("Delete", modifier = Modifier.weight(1f), danger = true) { confirmDelete = true }
            }
            if (dl != null) {
                LinearProgressIndicator(progress = { dl.fraction }, color = KAccent, trackColor = KPanelHigh, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }

            Spacer(Modifier.height(10.dp))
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
            if (entry.isVideo) {
                KToggleRow("LRV preview", "Use low-resolution stream for smoother playback", lrvOn) { lrvOn = it }
            }

            Spacer(Modifier.height(14.dp))
            Text(tr("Export"), color = KText, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
            Text(tr("Aspect ratio"), color = KDim, fontSize = 12.sp)
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ratios.forEachIndexed { i, r ->
                    Text(tr("${r.first}:${r.second}"), color = if (ratioIdx == i) Color.Black else KText, fontSize = 12.sp,
                        modifier = Modifier.weight(1f).background(if (ratioIdx == i) KAccent else KPanelHigh, RoundedCornerShape(10.dp))
                            .clickable { ratioIdx = i }.padding(vertical = 9.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
            Text(tr("Mode"), color = KDim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(false to "Flat (Reframed)", true to "360° Panorama").forEach { (pano, label) ->
                    Text(tr(label), color = if (modePanorama == pano) Color.Black else KText, fontSize = 12.sp,
                        modifier = Modifier.weight(1f).background(if (modePanorama == pano) KAccent else KPanelHigh, RoundedCornerShape(10.dp))
                            .clickable { modePanorama = pano }.padding(vertical = 9.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
            if (entry.isVideo) {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1080 to "1080p", 2160 to "4K (2160p)").forEach { (h, label) ->
                        Text(tr(label), color = if (heightOpt == h) Color.Black else KText, fontSize = 12.sp,
                            modifier = Modifier.weight(1f).background(if (heightOpt == h) KAccent else KPanelHigh, RoundedCornerShape(10.dp))
                                .clickable { heightOpt = h }.padding(vertical = 9.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            KButton(
                label = if (ex.active) "Exporting ${(ex.progress * 100).toInt()}%…" else if (entry.isVideo) "Export Video to Gallery" else "Export Photo to Gallery",
                modifier = Modifier.fillMaxWidth(),
                enabled = !ex.active,
            ) {
                val b = bundleHolder.lastOrNull()
                val pv = b?.video
                val iv = b?.image
                val fov = pv?.getFov() ?: iv?.getFov() ?: 90f
                val yaw = pv?.getYaw() ?: iv?.getYaw() ?: 0f
                val pitch = pv?.getPitch() ?: iv?.getPitch() ?: 0f
                val roll = pv?.getRoll() ?: iv?.getRoll() ?: 0f
                val distance = pv?.getDistance() ?: iv?.getDistance() ?: 1f
                val mode = if (modePanorama) ExportMode.PANORAMA else ExportMode.SPHERE
                val ratio = ratios[ratioIdx]
                b?.destroy()
                bundleHolder.clear()
                epoch++
                scope.launch {
                    delay(350)
                    if (entry.isVideo) {
                        MediaExport.exportVideo(
                            work = entry.work,
                            ratio = ratio,
                            exportMode = mode,
                            height = heightOpt,
                            fov = fov, yaw = yaw, pitch = pitch, roll = roll, distance = distance,
                            colorPlus = colorPlus, dePurple = dePurple, dynamicStitch = dynStitch,
                        )
                    } else {
                        MediaExport.exportImage(
                            work = entry.work,
                            ratio = if (modePanorama) null else ratio,
                            exportMode = mode,
                            yaw = yaw, pitch = pitch, fov = fov, distance = distance,
                        )
                    }
                }
            }

            // Export result banner
            if (!ex.active && (ex.resultPath != null || ex.error != null)) {
                Spacer(Modifier.height(10.dp))
                Column(Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(10.dp)).padding(12.dp)) {
                    Text(tr(if (ex.error != null) "Export failed: ${ex.error}" else "Saved to ${if (entry.isVideo) "Movies" else "Pictures"}/Insta360Lite"), color = if (ex.error != null) KRed else KAccent, fontSize = 12.sp)
                    Row(Modifier.padding(top = 6.dp)) {
                        if (ex.galleryUri != null) {
                            Text(tr("View / Share"), color = KText, fontSize = 13.sp, modifier = Modifier.clickable {
                                val uri = ex.galleryUri
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = if (entry.isVideo) "video/mp4" else "image/jpeg"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                ctx.startActivity(Intent.createChooser(send, "Open with"))
                            }.padding(end = 18.dp))
                        }
                        Text(tr("Dismiss"), color = KDim, fontSize = 13.sp, modifier = Modifier.clickable { MediaExport.resetResult(); epoch++ })
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDelete) {
        KConfirmDialog(
            title = "Delete media?",
            message = "Delete ${entry?.fileName} from ${if (entry?.isLocal == true) "local storage" else "camera SD card"}?",
            confirmText = "Delete",
            danger = true,
            onConfirm = {
                entry?.let { MediaLibrary.delete(listOf(it.key)) }
                onBack()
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

private const val TAG_BUNDLE_KEY = 0x7F0A1201
private fun tagBundle(fl: FrameLayout, b: PlayerBundle) { fl.setTag(TAG_BUNDLE_KEY, b) }

private fun msText(ms: Long): String = "%02d:%02d".format(ms / 1000 / 60, (ms / 1000) % 60)
