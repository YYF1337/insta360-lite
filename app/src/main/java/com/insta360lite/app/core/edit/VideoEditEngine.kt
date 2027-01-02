package com.insta360lite.app.core.edit

import androidx.core.content.edit
import android.content.Context
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.insta360lite.app.core.data.AppSettings
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.media.MediaStoreUtils
import com.insta360lite.app.core.media.SourceAccess
import com.insta360lite.app.core.media.sourceKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExportWatermark(val text: String, val corner: String, val showTime: Boolean)

internal fun EditProject.watermark(settings: AppSettings): ExportWatermark? =
    if (watermarkEnabled && watermarkText.isNotBlank()) {
        ExportWatermark(watermarkText, settings.watermarkCorner, settings.watermarkShowTime)
    } else null

data class VideoExportUiState(
    val exporting: Boolean = false,
    val progress: Float = 0f,
    val statusText: String = "",
    val resultUri: Uri? = null,
    val error: String? = null,
    val snapshot: EditProject? = null,
    val watermark: ExportWatermark? = snapshot?.watermark(SettingsPrefs.state.value),
) {
    // A running job stays cancellable even if global settings change. Only matching
    // revisions, resolutions and effective watermarks can offer a completed export.
    fun forProject(current: EditProject, settings: AppSettings = SettingsPrefs.state.value): VideoExportUiState =
        if (snapshot == current && (exporting || watermark == current.watermark(settings))) this else VideoExportUiState()
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object VideoEditEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var app: android.app.Application? = null
    private var exportJob: Job? = null
    private val history = EditHistory()
    private val _exportState = MutableStateFlow(VideoExportUiState())
    val exportState: StateFlow<VideoExportUiState> = _exportState
    private val _project = MutableStateFlow(EditProject())
    val project: StateFlow<EditProject> = _project
    val canUndo get() = history.canUndo
    val canRedo get() = history.canRedo
    private val prefs get() = checkNotNull(app).getSharedPreferences("insta_lite_drafts", Context.MODE_PRIVATE)
    private fun draftsJson() = prefs.getString("drafts", "[]") ?: "[]"

    private fun blankProject(): EditProject {
        val settings = SettingsPrefs.state.value
        return EditProject(watermarkEnabled = settings.watermarkEnabled, watermarkText = settings.watermarkText)
    }

    fun init(ctx: Context) {
        if (app != null) return
        val application = ctx.applicationContext as android.app.Application
        app = application
        val session = prefs.getString("session", null)
        _project.value = session?.let { runCatching { DraftCodec.decode(JSONObject(it)) }.getOrNull() } ?: blankProject()
        val started = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) {
            application.cacheDir.listFiles()?.forEach { f ->
                if (f.name.startsWith("edit_export_") && f.lastModified() < started - 3_600_000L) f.delete()
            }
            // Only remove our own old fallback copies. Never remove a document picked by the user.
            val used = runCatching { DraftCodec.sourcesInUse(draftsJson(), session) }.getOrNull() ?: return@launch
            File(application.filesDir, "editor_sources").listFiles()?.forEach { f ->
                if (f.name.startsWith("clip_") && f.lastModified() < started && Uri.fromFile(f).toString() !in used) f.delete()
            }
            runCatching { MediaStoreUtils.releaseUnusedEditorGrants(application, used, started) }
        }
    }

    private fun setCurrent(next: EditProject) {
        if (next != _project.value) resetExport()
        _project.value = next
        if (app != null) {
            val json = if (next.clips.isEmpty()) null else DraftCodec.encode(next).toString()
            prefs.edit { putString("session", json) }
        }
    }

    fun updateProject(transform: (EditProject) -> EditProject) {
        val current = _project.value
        val next = transform(current)
        if (next == current) return
        history.record(current)
        setCurrent(next.copy(updatedAt = System.currentTimeMillis()))
    }

    fun newProject() {
        history.clear()
        setCurrent(blankProject())
        resetExport()
    }

    fun undo() = restore(history.undo(_project.value))
    fun redo() = restore(history.redo(_project.value))

    private fun restore(previous: EditProject?) {
        previous ?: return
        val current = _project.value
        setCurrent(previous.copy(id = current.id, name = current.name, updatedAt = System.currentTimeMillis()))
        if (previous.watermarkEnabled != current.watermarkEnabled || previous.watermarkText != current.watermarkText) {
            SettingsPrefs.update { it.copy(watermarkEnabled = previous.watermarkEnabled, watermarkText = previous.watermarkText) }
        }
    }

    suspend fun probeDurationMs(ctx: Context, uri: Uri): Long = withContext(Dispatchers.IO) {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(ctx, uri)
            if (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes") return@withContext 0L
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (t: Throwable) {
            0L
        } finally {
            runCatching { mmr.release() }
        }
    }

    /** Only for files owned by this app. External picker documents use MediaStoreUtils.editSource. */
    suspend fun appendLocalVideo(ctx: Context, uri: Uri, name: String): String? {
        if (_exportState.value.exporting) return null
        val duration = probeDurationMs(ctx, uri)
        if (duration <= 0 || _exportState.value.exporting) return null
        val clip = EditClip(java.util.UUID.randomUUID().toString(), uri.toString(), name, duration)
        updateProject { it.copy(clips = it.clips + clip) }
        return clip.id
    }

    fun updateClip(clipId: String, transform: (EditClip) -> EditClip) {
        updateProject { p -> p.copy(clips = p.clips.map { if (it.id == clipId) transform(it) else it }) }
    }

    fun duplicateClip(clipId: String): String? {
        val clips = _project.value.clips
        val index = clips.indexOfFirst { it.id == clipId }
        val copy = clips.getOrNull(index)?.duplicate() ?: return null
        updateProject { it.copy(clips = clips.toMutableList().apply { add(index + 1, copy) }) }
        return copy.id
    }

    fun removeClip(clipId: String) {
        updateProject { p -> p.copy(clips = p.clips.filterNot { it.id == clipId }) }
    }

    fun moveClip(fromIdx: Int, toIdx: Int) {
        val list = _project.value.clips.toMutableList()
        if (fromIdx !in list.indices || toIdx !in list.indices) return
        val item = list.removeAt(fromIdx)
        list.add(toIdx, item)
        updateProject { it.copy(clips = list) }
    }

    fun applyTemplate(name: String) = updateProject { it.applyPreset(name) }

    fun saveDraft(name: String): Boolean {
        val p = _project.value
        if (p.clips.isEmpty() || app == null) return false
        return runCatching {
            val (json, saved) = DraftCodec.save(draftsJson(), p, name)
            prefs.edit {
                putString("drafts", json)
                putString("session", DraftCodec.encode(saved).toString())
            }
            if (saved != p) resetExport()
            _project.value = saved
            true
        }.getOrDefault(false)
    }

    internal fun listDrafts(): DraftList? = runCatching { DraftCodec.list(draftsJson()) }.getOrNull()

    internal suspend fun mediaUsage(sources: Set<String>, project: EditProject): EditUsage = withContext(Dispatchers.IO) {
        val raw = runCatching { draftsJson() }.getOrNull()
        val usage = DraftCodec.usage(raw, project, sources)
        // A stored session that failed to load may still contain valid source paths.
        if (project.clips.isEmpty() && app != null && prefs.contains("session")) usage.copy(incomplete = true)
        else usage
    }

    fun openDraft(json: String): EditProject? = runCatching {
        DraftCodec.decode(JSONObject(json)).also { p ->
            require(p.clips.isNotEmpty())
            history.clear()
            setCurrent(p)
            resetExport()
        }
    }.getOrNull()

    fun deleteDraft(id: String) = runCatching {
        prefs.edit { putString("drafts", DraftCodec.delete(draftsJson(), id)) }
        true
    }.getOrDefault(false)

    private fun colorEffectsFor(preset: String): List<Effect> = when (preset) {
        "Vivid" -> listOf(HslAdjustment.Builder().adjustSaturation(28f).build(), Contrast(0.12f))
        "B&W" -> listOf(HslAdjustment.Builder().adjustSaturation(-100f).build(), Contrast(0.12f))
        "Warm" -> listOf(HslAdjustment.Builder().adjustHue(10f).adjustSaturation(8f).build(), Brightness(0.03f))
        "Cool" -> listOf(HslAdjustment.Builder().adjustHue(-12f).adjustSaturation(6f).build(), Brightness(-0.02f))
        else -> emptyList()
    }

    internal fun colorEffects(clip: EditClip, project: EditProject): List<Effect> =
        listOf(clip.colorPreset, project.globalPreset).distinct().flatMap(::colorEffectsFor)

    private fun buildWatermarkOverlay(watermark: ExportWatermark): OverlayEffect {
        val (text, corner, showTime) = watermark
        val mainText = text.trimEnd('\n')
        val stamp = if (showTime) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date()) else null
        val full = if (stamp != null) "$mainText\n$stamp" else mainText
        val sp = SpannableString(full)
        sp.setSpan(ForegroundColorSpan(Color.WHITE), 0, sp.length, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
        sp.setSpan(AbsoluteSizeSpan(42), 0, mainText.length, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (stamp != null) {
            sp.setSpan(AbsoluteSizeSpan(26), mainText.length + 1, sp.length, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        // NDC: (-1,-1) bottom-left, (+1,+1) top-right. Overlay anchor aligns matching corner inside frame.
        val (bgX, bgY, ovX, ovY) = when (corner) {
            "TopLeft" -> listOf(-0.94f, 0.94f, -1f, 1f)
            "TopRight" -> listOf(0.94f, 0.94f, 1f, 1f)
            "BottomLeft" -> listOf(-0.94f, -0.94f, -1f, -1f)
            else -> listOf(0.94f, -0.94f, 1f, -1f)
        }
        val overlay = object : TextOverlay() {
            private var settings = OverlaySettings.Builder().build()
            override fun getText(presentationTimeUs: Long) = sp
            override fun getOverlaySettings(presentationTimeUs: Long) = settings

            override fun configure(videoSize: androidx.media3.common.util.Size) {
                super.configure(videoSize)
                val bitmap = getBitmap(0L)
                val scale = minOf(
                    minOf(videoSize.width, videoSize.height) / 1080f,
                    videoSize.width * .88f / bitmap.width.coerceAtLeast(1),
                )
                settings = OverlaySettings.Builder()
                    .setBackgroundFrameAnchor(bgX, bgY)
                    .setOverlayFrameAnchor(ovX, ovY)
                    .setScale(scale, scale)
                    .build()
            }
        }
        return OverlayEffect(listOf(overlay))
    }

    private fun buildComposition(p: EditProject, watermark: ExportWatermark?): Composition {
        val editedItems = p.clips.map { clip ->
            val clipEnd = clip.trimEndMs
            val mediaItem = MediaItem.Builder()
                .setUri(clip.uriString.toUri())
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.trimStartMs.coerceAtLeast(0L))
                        .setEndPositionMs(clipEnd)
                        .build(),
                )
                .build()

            val audioProcessors = ArrayList<androidx.media3.common.audio.AudioProcessor>()
            val videoEffects = ArrayList<Effect>()
            // Speeds are constant per clip. Frame timestamps must not wait on audio callbacks:
            // a muted segment or an input without audio may never supply the next timestamp.
            if (clip.speed != 1f) {
                videoEffects.add(SpeedChangeEffect(clip.speed))
                if (!clip.muted) audioProcessors.add(SonicAudioProcessor().apply { setSpeed(clip.speed) })
            }
            videoEffects.addAll(colorEffects(clip, p))
            EditedMediaItem.Builder(mediaItem)
                .setDurationUs(clip.durationMs * 1000L)
                .setRemoveAudio(clip.muted)
                .setEffects(Effects(audioProcessors, videoEffects))
                .build()
        }

        val compositionEffects = ArrayList<Effect>()
        val layout = if (p.fillCrop) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT
        val size = projectOutputSize(p.ratio, p.outputEdge)
        compositionEffects.add(
            if (size == null) Presentation.createForAspectRatio(frameRatio(p.ratio), layout)
            else Presentation.createForWidthAndHeight(size.width, size.height, layout),
        )
        if (watermark != null) compositionEffects.add(buildWatermarkOverlay(watermark))

        val sequence = EditedMediaItemSequence.Builder(editedItems).build()
        return Composition.Builder(listOf(sequence))
            .experimentalSetForceAudioTrack(p.clips.any { !it.muted })
            .setEffects(Effects(emptyList(), compositionEffects))
            .build()
    }

    fun startExport() {
        val ctx = app ?: return
        val p = _project.value
        if (p.clips.isEmpty() || _exportState.value.exporting) return
        val sources = p.clips.mapTo(hashSetOf()) { sourceKey(it.uriString) }
        val task = VideoExportUiState(exporting = true, statusText = "Starting export…", snapshot = p)
        val finished = task.copy(exporting = false, statusText = "")
        _exportState.value = task
        exportJob = scope.launch {
            val file = File(ctx.cacheDir, "edit_export_${System.currentTimeMillis()}.mp4")
            val result = try {
                SourceAccess.use(sources) {
                    render(ctx, p, task.watermark, file)
                    _exportState.value = task.copy(progress = 0.99f, statusText = "Saving to gallery…")
                    val uri = MediaStoreUtils.saveToGallery(ctx, file, "Movies/Insta360Lite", "EDIT_${System.currentTimeMillis()}.mp4", "video/mp4")
                    if (uri == null) finished.copy(error = "Could not save to gallery. Check available space.")
                    else finished.copy(progress = 1f, statusText = "Export complete", resultUri = uri)
                } ?: finished.copy(error = "Files changed or are in use. Refresh and try again.")
            } catch (e: CancellationException) {
                finishExport(finished.copy(statusText = "Cancelled"))
                throw e
            } catch (e: Exception) {
                finished.copy(error = "Export failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                file.delete()
            }
            finishExport(result)
        }
    }

    private fun finishExport(result: VideoExportUiState) {
        // The file still belongs in the gallery when the user has moved to another project.
        _exportState.value = result.forProject(_project.value)
    }

    private suspend fun render(ctx: Context, p: EditProject, watermark: ExportWatermark?, file: File) {
        // Transformer progress queries and cancellation can wait on a blocked hardware codec.
        // Keep every call, including cancellation, on the same non-UI application looper.
        val thread = HandlerThread("LiteVideoExport").apply { start() }
        try {
            val handler = Handler(thread.looper)
            withContext(handler.asCoroutineDispatcher()) {
                renderOnLooper(ctx, p, watermark, file, handler)
            }
        } finally {
            thread.quitSafely()
        }
    }

    private suspend fun renderOnLooper(
        ctx: Context, p: EditProject, watermark: ExportWatermark?, file: File, handler: Handler,
    ) = kotlinx.coroutines.coroutineScope {
        val composition = buildComposition(p, watermark)
        val t = Transformer.Builder(ctx)
            .setLooper(handler.looper)
            .setVideoMimeType("video/avc")
            .setAudioMimeType("audio/mp4a-latm")
            .build()
        val progress = launch {
            val holder = ProgressHolder()
            delay(250)
            while (true) {
                if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    _exportState.value = _exportState.value.copy(progress = (holder.progress / 100f).coerceIn(0f, 0.99f))
                }
                delay(300)
            }
        }
        try {
            suspendCancellableCoroutine<Unit> { cont ->
                t.addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: ExportResult) {
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onError(composition: Composition, result: ExportResult, exception: ExportException) {
                        if (cont.isActive) cont.resumeWithException(exception)
                    }
                })
                t.start(composition, file.absolutePath)
            }
        } finally {
            progress.cancel()
            if (!isActive) runCatching { t.cancel() }
        }
    }

    fun cancelExport(snapshot: EditProject?) {
        val active = _exportState.value
        if (active.exporting && snapshot != null && active.snapshot == snapshot) exportJob?.cancel()
    }

    fun resetExport() {
        if (!_exportState.value.exporting) _exportState.value = VideoExportUiState()
    }
}
