package com.insta360lite.app.core.media

import android.net.Uri
import com.arashivision.sdk.media.api.common.ExportMode
import com.arashivision.sdk.media.api.common.OffsetType
import com.arashivision.sdk.media.api.common.RenderModel
import com.arashivision.sdk.media.api.common.StabType
import com.arashivision.sdk.media.api.export.ExporterManager
import com.arashivision.sdk.media.api.export.IExportCallback
import com.arashivision.sdk.media.api.params.ImageExportParams
import com.arashivision.sdk.media.api.params.VideoExportParams
import com.arashivision.sdk.media.api.work.WorkWrapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

data class ExportState(
    val active: Boolean = false,
    val progress: Float = 0f,
    val label: String = "",
    val resultPath: String? = null,
    val galleryUri: Uri? = null,
    val error: String? = null,
)

object MediaExport {
    private val _state = MutableStateFlow(ExportState())
    val state: StateFlow<ExportState> = _state.asStateFlow()
    private var exportId = -1
    @Volatile private var cancelled = false

    suspend fun ensureExtraData(work: WorkWrapper): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            if (!work.isExtraDataLoaded()) work.loadExtraData()
        }
        runCatching { work.isExtraDataLoaded() }.getOrDefault(false)
    }

    fun cancel() {
        cancelled = true
        if (exportId != -1) runCatching { ExporterManager.stopExport(exportId) }
        _state.value = ExportState(active = false, label = "Cancelled")
    }

    private fun deleteTemp(path: String?) {
        path?.let { runCatching { File(it).delete() } }
    }

    private fun cleanupStaleTemp() {
        runCatching {
            val cutoff = System.currentTimeMillis() - 3600_000L
            AppHolderCtx.get().cacheDir.listFiles()?.forEach { f ->
                if ((f.name.startsWith("export_") || f.name.startsWith("export_img_")) && f.lastModified() < cutoff) f.delete()
            }
        }
    }

    suspend fun exportVideo(
        work: WorkWrapper,
        ratio: Pair<Int, Int> = 16 to 9,
        exportMode: ExportMode = ExportMode.SPHERE,
        height: Int = 1080,
        fps: Int = 30,
        bitrateMbps: Int = 30,
        fov: Float = 90f,
        yaw: Float = 0f,
        pitch: Float = 0f,
        roll: Float = 0f,
        distance: Float = 1f,
        colorPlus: Boolean = false,
        dePurple: Boolean = false,
        dynamicStitch: Boolean = true,
        colorFusion: Boolean = false,
    ): ExportState {
        cancelled = false
        cleanupStaleTemp()
        _state.value = ExportState(active = true, progress = 0f, label = "Preparing metadata…")
        withContext(Dispatchers.IO) {
            runCatching { if (!work.isExtraDataLoaded()) work.loadExtraData() }
        }
        _state.value = ExportState(active = true, progress = 0f, label = "Exporting video…")

        val params = VideoExportParams(work).apply {
            targetPath = java.io.File(AppHolderCtx.get().cacheDir, "export_${System.currentTimeMillis()}.mp4").absolutePath
            this.exportMode = exportMode
            screenRatio = intArrayOf(ratio.first, ratio.second)
            val w = (height * ratio.first.toFloat() / ratio.second).toInt().coerceAtLeast(16) / 2 * 2
            val h = height / 2 * 2
            this.width = if (exportMode == ExportMode.PANORAMA) (height * 2).coerceAtMost(5760) else w
            this.height = h
            this.fps = fps.coerceIn(24, 120)
            this.bitrate = bitrateMbps * 1024 * 1024
            this.fov = fov
            this.yaw = yaw
            this.pitch = pitch
            this.roll = roll
            this.distance = distance
            this.colorPlusEnable = colorPlus
            this.isDePurpleFilterOn = dePurple
            this.isDynamicStitch = dynamicStitch
            this.isColorFusion = colorFusion
            stabType = StabType.AUTO
        }

        val outState = suspendCancellableCoroutine { cont ->
            val cb = object : IExportCallback {
                override fun onStart(id: Int) {
                    exportId = id
                    if (cancelled) ExporterManager.stopExport(id)
                }

                override fun onSuccess() {
                    val path = params.targetPath
                    _state.value = ExportState(active = false, progress = 1f, label = "Saving to gallery…")
                    val uri = path?.let {
                        val f = File(it)
                        MediaStoreUtils.saveToGallery(AppHolderCtx.get(), f, "Movies/Insta360Lite", "INS_${System.currentTimeMillis()}.mp4", "video/mp4")
                    }
                    if (uri != null) deleteTemp(path)
                    val done = ExportState(active = false, progress = 1f, label = "Export complete", resultPath = path, galleryUri = uri)
                    _state.value = done
                    if (cont.isActive) cont.resume(done)
                }

                override fun onFail(throwable: Throwable) {
                    deleteTemp(params.targetPath)
                    val err = ExportState(active = false, label = "Export failed", error = throwable.message ?: throwable.javaClass.simpleName)
                    _state.value = err
                    if (cont.isActive) cont.resume(err)
                }

                override fun onCancel() {
                    deleteTemp(params.targetPath)
                    val c = ExportState(active = false, label = "Cancelled")
                    _state.value = c
                    if (cont.isActive) cont.resume(c)
                }

                override fun onProgress(progress: Float) {
                    if (!_state.value.active) return
                    _state.value = _state.value.copy(progress = progress.coerceIn(0f, 1f))
                }
            }
            cont.invokeOnCancellation { runCatching { if (exportId != -1) ExporterManager.stopExport(exportId) } }
            runCatching { ExporterManager.exportVideo(params, cb) }
                .onFailure { t ->
                    val err = ExportState(active = false, label = "Export failed", error = t.message ?: t.javaClass.simpleName)
                    _state.value = err
                    if (cont.isActive) cont.resume(err)
                }
        }
        return outState
    }

    suspend fun exportImage(
        work: WorkWrapper,
        ratio: Pair<Int, Int>? = 16 to 9,
        exportMode: ExportMode = ExportMode.SPHERE,
        yaw: Float = 0f,
        pitch: Float = 0f,
        fov: Float = 90f,
        distance: Float = 1f,
    ): ExportState {
        cancelled = false
        cleanupStaleTemp()
        _state.value = ExportState(active = true, progress = 0f, label = "Preparing photo…")
        withContext(Dispatchers.IO) { runCatching { if (!work.isExtraDataLoaded()) work.loadExtraData() } }

        val params = ImageExportParams(work).apply {
            targetPath = java.io.File(AppHolderCtx.get().cacheDir, "export_img_${System.currentTimeMillis()}.jpg").absolutePath
            this.exportMode = exportMode
            if (ratio != null) {
                screenRatio = intArrayOf(ratio.first, ratio.second)
                this.width = 3840
                this.height = (3840 * ratio.second.toFloat() / ratio.first).toInt()
            } else {
                screenRatio = intArrayOf(2, 1)
                this.width = 3840
                this.height = 1920
            }
            this.fov = fov
            this.yaw = yaw
            this.pitch = pitch
            this.distance = distance
        }

        return suspendCancellableCoroutine { cont ->
            val cb = object : IExportCallback {
                override fun onStart(id: Int) { exportId = id }

                override fun onSuccess() {
                    val path = params.targetPath
                    val uri = path?.let {
                        MediaStoreUtils.saveToGallery(AppHolderCtx.get(), File(it), "Pictures/Insta360Lite", "INS_${System.currentTimeMillis()}.jpg", "image/jpeg")
                    }
                    if (uri != null) deleteTemp(path)
                    val ok = ExportState(active = false, progress = 1f, label = "Saved to gallery", resultPath = path, galleryUri = uri)
                    _state.value = ok
                    if (cont.isActive) cont.resume(ok)
                }

                override fun onFail(throwable: Throwable) {
                    deleteTemp(params.targetPath)
                    val err = ExportState(active = false, label = "Export failed", error = throwable.message)
                    _state.value = err
                    if (cont.isActive) cont.resume(err)
                }

                override fun onCancel() {
                    deleteTemp(params.targetPath)
                    val c = ExportState(active = false, label = "Cancelled")
                    _state.value = c
                    if (cont.isActive) cont.resume(c)
                }
            }
            cont.invokeOnCancellation { runCatching { if (exportId != -1) ExporterManager.stopExport(exportId) } }
            runCatching { ExporterManager.exportImage(params, cb) }
                .onFailure { t ->
                    val err = ExportState(active = false, label = "Export failed", error = t.message)
                    _state.value = err
                    if (cont.isActive) cont.resume(err)
                }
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
