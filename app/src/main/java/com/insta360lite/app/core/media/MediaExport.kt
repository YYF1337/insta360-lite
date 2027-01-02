package com.insta360lite.app.core.media

import android.net.Uri
import com.arashivision.sdk.media.api.common.ExportMode
import com.arashivision.sdk.media.api.common.StabType
import com.arashivision.sdk.media.api.export.ExporterManager
import com.arashivision.sdk.media.api.export.IExportCallback
import com.arashivision.sdk.media.api.params.ExportParams
import com.arashivision.sdk.media.api.params.ImageExportParams
import com.arashivision.sdk.media.api.params.VideoExportParams
import com.arashivision.sdk.media.api.work.WorkWrapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ExportState(
    val active: Boolean = false,
    val progress: Float = 0f,
    val label: String = "",
    val galleryUri: Uri? = null,
    val mimeType: String = "",
    val error: String? = null,
)

data class ExportOptions(
    val ratio: Pair<Int, Int>,
    val panorama: Boolean,
    val shortEdge: Int,
    val fps: Int,
    val bitrateMbps: Int,
    val fov: Float,
    val yaw: Float,
    val pitch: Float,
    val roll: Float,
    val distance: Float,
    val colorPlus: Boolean,
    val dePurple: Boolean,
    val dynamicStitch: Boolean,
    val frameTimeMs: Long? = null,
    val photoIndex: Int = 0,
)

/** Each image in a burst has its own metadata. Stop between native calls on screen exit. */
internal suspend fun readMetadata(
    count: Int,
    isReady: (Int) -> Boolean,
    load: (Int) -> Boolean,
    onProgress: (Int, Int) -> Unit = { _, _ -> },
): Boolean {
    if (count <= 0) return false
    for (index in 0 until count) {
        currentCoroutineContext().ensureActive()
        if (!isReady(index) && !load(index) && !isReady(index)) return false
        if (count > 1) onProgress(index + 1, count)
    }
    return true
}

object MediaExport {
    private val _state = MutableStateFlow(ExportState())
    val state: StateFlow<ExportState> = _state.asStateFlow()
    private var running: Job? = null

    suspend fun ensureExtraData(
        work: WorkWrapper,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val count = if (work.isPhoto()) work.getCount().coerceAtLeast(1) else 1
            readMetadata(count, work::isExtraDataLoaded, work::loadExtraData, onProgress)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    fun cancel() { running?.cancel() }

    suspend fun export(entry: MediaEntry, options: ExportOptions) {
        if (running != null) return
        SourceAccess.use(entry.sources) { exportLocked(entry, options) }
            ?: run { _state.value = ExportState(error = "Files changed or are in use. Refresh and try again.") }
    }

    private suspend fun exportLocked(entry: MediaEntry, options: ExportOptions) = coroutineScope {
        if (running != null) return@coroutineScope
        running = coroutineContext.job
        val video = entry.isVideo && options.frameTimeMs == null
        val panorama = options.panorama && entry.isPanorama
        val mime = if (video) "video/mp4" else "image/jpeg"
        val ext = if (video) "mp4" else "jpg"
        val dir = if (video) "Movies/Insta360Lite" else "Pictures/Insta360Lite"
        val ctx = AppHolderCtx.get()
        val file = File(ctx.cacheDir, "export_${UUID.randomUUID()}.$ext")
        _state.value = ExportState(active = true, label = "Preparing metadata…")
        try {
            // The player and exporter share the native pipeline. Allow disposal before starting a job.
            delay(350)
            withContext(Dispatchers.IO) {
                val cutoff = System.currentTimeMillis() - 3_600_000L
                ctx.cacheDir.listFiles()?.filter { it.name.startsWith("export_") && it.lastModified() < cutoff }
                    ?.forEach { it.delete() }
            }
            if (!ensureExtraData(entry.work)) {
                _state.value = ExportState(error = "Cannot read media information. Reconnect or download the file.")
                return@coroutineScope
            }
            val size = exportSize(options.ratio, panorama, options.shortEdge, !video)
            val params: ExportParams = if (video) {
                VideoExportParams(entry.work).apply {
                    fps = options.fps.coerceIn(24, 120)
                    bitrate = options.bitrateMbps.coerceIn(4, 120) * 1024 * 1024
                    roll = options.roll
                }
            } else {
                ImageExportParams(entry.work).apply {
                    if (entry.isPhoto) {
                        require(options.photoIndex in 0 until entry.photoCount)
                        index = options.photoIndex
                    }
                    options.frameTimeMs?.let { timestampList = listOf(0.0, it.toDouble()) }
                }
            }
            params.apply {
                targetPath = file.absolutePath
                exportMode = if (panorama) ExportMode.PANORAMA else ExportMode.SPHERE
                screenRatio = if (panorama) intArrayOf(2, 1) else intArrayOf(options.ratio.first, options.ratio.second)
                width = size.width
                height = size.height
                fov = options.fov
                yaw = options.yaw
                pitch = options.pitch
                distance = options.distance
                colorPlusEnable = options.colorPlus
                isDePurpleFilterOn = options.dePurple
                isDynamicStitch = entry.isPanorama && options.dynamicStitch
                stabType = StabType.AUTO
            }
            _state.value = ExportState(active = true, label = if (video) "Exporting video…" else "Exporting photo…")
            runNativeExport(params, options.frameTimeMs != null)
            _state.value = ExportState(active = true, progress = 0.99f, label = "Saving to gallery…")
            val uri = MediaStoreUtils.saveToGallery(ctx, file, dir, "INS_${System.currentTimeMillis()}.$ext", mime)
            _state.value = if (uri == null) ExportState(error = "Could not save to gallery. Check available space.")
                else ExportState(progress = 1f, label = "Saved to $dir", galleryUri = uri, mimeType = mime)
        } catch (e: CancellationException) {
            _state.value = ExportState(label = "Cancelled")
            throw e
        } catch (e: Exception) {
            _state.value = ExportState(error = e.message ?: e.javaClass.simpleName)
        } finally {
            running = null
            file.delete()
        }
    }

    private suspend fun runNativeExport(params: ExportParams, frame: Boolean) = suspendCancellableCoroutine<Unit> { cont ->
        val idRef = AtomicInteger(-1)
        val done = AtomicBoolean(false)
        fun stop() {
            val id = idRef.getAndSet(-1)
            if (id >= 0) runCatching { ExporterManager.stopExport(id) }
        }
        val callback = object : IExportCallback {
            override fun onStart(id: Int) {
                idRef.set(id)
                if (!cont.isActive) stop()
            }

            override fun onSuccess() {
                if (done.compareAndSet(false, true)) cont.resume(Unit)
            }

            override fun onFail(throwable: Throwable) {
                if (done.compareAndSet(false, true)) cont.resumeWithException(throwable)
            }

            override fun onCancel() {
                if (done.compareAndSet(false, true)) cont.cancel()
            }

            override fun onProgress(progress: Float) {
                if (cont.isActive && !done.get() && progress.isFinite()) {
                    _state.update { if (cont.isActive) it.copy(progress = progress.coerceIn(0f, 0.99f)) else it }
                }
            }
        }
        cont.invokeOnCancellation {
            if (done.compareAndSet(false, true)) stop()
        }
        when (params) {
            is VideoExportParams -> ExporterManager.exportVideo(params, callback)
            is ImageExportParams -> if (frame) ExporterManager.exportVideoToImage(params, callback)
                else ExporterManager.exportImage(params, callback)
            else -> error("Unsupported export type")
        }
    }

    fun resetResult() { if (!_state.value.active) _state.value = ExportState() }
}

/** Simple holder to avoid threading Application references through UI callbacks. */
object AppHolderCtx {
    private var app: android.app.Application? = null
    fun init(a: android.app.Application) { app = a }
    fun get(): android.content.Context = app ?: throw IllegalStateException("App not initialized")
}
