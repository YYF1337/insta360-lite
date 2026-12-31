package com.insta360lite.app.core.edit

import android.content.Context
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Looper
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.effect.BitmapOverlay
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
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.media.MediaStoreUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class EditClip(
    val id: String,
    val uriString: String,
    val label: String,
    val durationMs: Long,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = durationMs,
    val speed: Float = 1f,
    val muted: Boolean = false,
    val colorPreset: String = "Standard",
)

data class EditProject(
    val id: String = System.currentTimeMillis().toString(),
    val name: String = "Project",
    val clips: List<EditClip> = emptyList(),
    val ratio: String = "16:9",
    val fillCrop: Boolean = true,
    val globalPreset: String = "Standard",
    val watermarkEnabled: Boolean = false,
    val watermarkText: String = "Insta360 Lite",
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val estimatedOutputMs: Long get() = clips.sumOf { ((it.trimEndMs - it.trimStartMs).coerceAtLeast(0L) / it.speed.coerceAtLeast(0.1f)).toLong() }
}

data class DraftEntry(
    val id: String,
    val name: String,
    val clipCount: Int,
    val updatedAt: Long,
    val projectJson: String,
)

data class VideoExportUiState(
    val exporting: Boolean = false,
    val progress: Float = 0f,
    val statusText: String = "",
    val resultUri: Uri? = null,
    val error: String? = null,
)

object VideoEditEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var appCtx: Context? = null
    private var transformer: Transformer? = null
    private var progressJob: Job? = null
    private var currentOutFile: File? = null

    private val _exportState = kotlinx.coroutines.flow.MutableStateFlow(VideoExportUiState())
    val exportState: kotlinx.coroutines.flow.StateFlow<VideoExportUiState> = _exportState

    private val _project = kotlinx.coroutines.flow.MutableStateFlow(EditProject())
    val project: kotlinx.coroutines.flow.StateFlow<EditProject> = _project

    fun updateProject(transform: (EditProject) -> EditProject) {
        _project.value = transform(_project.value).copy(updatedAt = System.currentTimeMillis())
    }

    fun loadProject(p: EditProject) { _project.value = p }

    private var wmSyncedFromPrefs = false

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        if (!wmSyncedFromPrefs) {
            wmSyncedFromPrefs = true
            val s = SettingsPrefs.state.value
            _project.value = _project.value.copy(watermarkEnabled = s.watermarkEnabled, watermarkText = s.watermarkText)
        }
        scope.launch(Dispatchers.IO) {
            runCatching {
                val cutoff = System.currentTimeMillis() - 3600_000L
                ctx.cacheDir.listFiles()?.forEach { f ->
                    if (f.name.startsWith("edit_export_") && f.lastModified() < cutoff) f.delete()
                }
            }
        }
    }

    suspend fun probeDurationMs(ctx: Context, uri: Uri): Long = withContext(Dispatchers.IO) {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(ctx, uri)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (t: Throwable) {
            0L
        } finally {
            runCatching { mmr.release() }
        }
    }

    fun updateClip(clipId: String, transform: (EditClip) -> EditClip) {
        updateProject { p -> p.copy(clips = p.clips.map { if (it.id == clipId) transform(it) else it }) }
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

    fun applyTemplate(name: String) {
        when (name) {
            "FlashCut" -> updateProject { p ->
                p.copy(
                    ratio = "16:9", globalPreset = "Vivid",
                    clips = p.clips.map { c ->
                        val end = (c.trimStartMs + 2500L).coerceAtMost(c.durationMs)
                        c.copy(trimEndMs = end.coerceAtLeast(c.trimStartMs + 300L), speed = 1.25f, colorPreset = "Vivid")
                    },
                )
            }
            "3-Clip Collage" -> updateProject { p ->
                p.copy(
                    ratio = "9:16",
                    clips = p.clips.take(3).map { c -> c.copy(trimEndMs = (c.trimStartMs + 3500L).coerceAtMost(c.durationMs), speed = 1f) },
                )
            }
            "Doodle Pic" -> updateProject { p -> p.copy(watermarkEnabled = true, watermarkText = p.watermarkText.ifBlank { "Insta360 Lite" }) }
            "3D Animation" -> updateProject { p -> p.copy(ratio = "16:9", globalPreset = "Cool", fillCrop = true) }
            "Pano Shot" -> updateProject { p -> p.copy(ratio = "16:9", globalPreset = "Vivid", fillCrop = true) }
            "Tiny Planet" -> updateProject { p -> p.copy(ratio = "1:1", globalPreset = "Standard", fillCrop = true) }
            "Beat Sync" -> updateProject { p ->
                p.copy(clips = p.clips.map { c -> c.copy(trimEndMs = (c.trimStartMs + 1500L).coerceAtMost(c.durationMs), speed = 1.5f) })
            }
            "Slow Motion" -> updateProject { p -> p.copy(clips = p.clips.map { c -> c.copy(speed = 0.5f) }) }
        }
    }

    fun saveDraft(name: String): Boolean {
        val ctx = appCtx ?: return false
        val p = _project.value
        if (p.clips.isEmpty()) return false
        val arr = loadDraftsArray(ctx)
        val obj = projectToJson(p.copy(name = name.ifBlank { p.name }))
        // remove same name existing draft
        val next = JSONArray()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.optString("name") != obj.optString("name")) next.put(item)
        }
        next.put(0, obj) // Note: JSONArray puts appends; rebuild sorted below
        val sorted = JSONArray()
        val all = mutableListOf<JSONObject>()
        for (i in 0 until next.length()) next.optJSONObject(i)?.let { all.add(it) }
        all.sortByDescending { it.optLong("updatedAt") }
        all.forEach { sorted.put(it) }
        ctx.getSharedPreferences("insta_lite_drafts", Context.MODE_PRIVATE).edit()
            .putString("drafts", sorted.toString()).apply()
        return true
    }

    private fun loadDraftsArray(ctx: Context): JSONArray {
        val raw = ctx.getSharedPreferences("insta_lite_drafts", Context.MODE_PRIVATE).getString("drafts", "[]") ?: "[]"
        return runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
    }

    fun listDrafts(): List<DraftEntry> {
        val ctx = appCtx ?: return emptyList()
        val arr = loadDraftsArray(ctx)
        val out = mutableListOf<DraftEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                DraftEntry(
                    id = o.optString("id"),
                    name = o.optString("name", "Draft"),
                    clipCount = o.optJSONArray("clips")?.length() ?: 0,
                    updatedAt = o.optLong("updatedAt"),
                    projectJson = o.toString(),
                ),
            )
        }
        return out
    }

    fun openDraft(json: String): EditProject? {
        return runCatching {
            val p = jsonToProject(JSONObject(json))
            _project.value = p
            p
        }.getOrNull()
    }

    fun deleteDraft(id: String) {
        val ctx = appCtx ?: return
        val arr = loadDraftsArray(ctx)
        val next = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") != id) next.put(o)
        }
        ctx.getSharedPreferences("insta_lite_drafts", Context.MODE_PRIVATE).edit()
            .putString("drafts", next.toString()).apply()
    }

    private fun projectToJson(p: EditProject): JSONObject {
        val clips = JSONArray()
        p.clips.forEach { c ->
            clips.put(
                JSONObject().apply {
                    put("id", c.id); put("uri", c.uriString); put("label", c.label); put("dur", c.durationMs)
                    put("ts", c.trimStartMs); put("te", c.trimEndMs); put("speed", c.speed.toDouble())
                    put("muted", c.muted); put("color", c.colorPreset)
                },
            )
        }
        return JSONObject().apply {
            put("id", p.id); put("name", p.name); put("clips", clips); put("ratio", p.ratio)
            put("fill", p.fillCrop); put("gp", p.globalPreset); put("wm", p.watermarkEnabled)
            put("wmText", p.watermarkText); put("updatedAt", System.currentTimeMillis())
        }
    }

    private fun jsonToProject(o: JSONObject): EditProject {
        val arr = o.optJSONArray("clips") ?: JSONArray()
        val clips = mutableListOf<EditClip>()
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val dur = c.optLong("dur")
            val ts = c.optLong("ts").coerceIn(0L, dur)
            val te = c.optLong("te").let { if (it <= ts || it > dur) dur else it }
            clips.add(
                EditClip(
                    id = c.optString("id"), uriString = c.optString("uri"), label = c.optString("label"),
                    durationMs = dur, trimStartMs = ts, trimEndMs = te,
                    speed = c.optDouble("speed", 1.0).toFloat(), muted = c.optBoolean("muted"),
                    colorPreset = c.optString("color", "Standard"),
                ),
            )
        }
        return EditProject(
            id = o.optString("id"), name = o.optString("name"), clips = clips, ratio = o.optString("ratio", "16:9"),
            fillCrop = o.optBoolean("fill", true), globalPreset = o.optString("gp", "Standard"),
            watermarkEnabled = o.optBoolean("wm"), watermarkText = o.optString("wmText"), updatedAt = o.optLong("updatedAt"),
        )
    }

    private fun colorEffectsFor(preset: String): List<Effect> = when (preset) {
        "Vivid" -> listOf(HslAdjustment.Builder().adjustSaturation(0.28f).build(), Contrast(0.12f))
        "B&W" -> listOf(HslAdjustment.Builder().adjustSaturation(-1f).build(), Contrast(0.12f))
        "Warm" -> listOf(HslAdjustment.Builder().adjustHue(10f).adjustSaturation(0.08f).build(), Brightness(0.03f))
        "Cool" -> listOf(HslAdjustment.Builder().adjustHue(-12f).adjustSaturation(0.06f).build(), Brightness(-0.02f))
        else -> emptyList()
    }

    private fun ratioFloat(r: String): Float = when (r) {
        "9:16" -> 9f / 16f
        "1:1" -> 1f
        "4:3" -> 4f / 3f
        "3:4" -> 3f / 4f
        else -> 16f / 9f
    }

    private fun buildWatermarkOverlay(text: String, corner: String, showTime: Boolean): OverlayEffect? {
        if (text.isBlank()) return null
        val mainText = text.trimEnd('\n')
        val stamp = if (showTime) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date()) else null
        val full = if (stamp != null) "$mainText\n$stamp" else mainText
        val sp = SpannableString(full)
        sp.setSpan(ForegroundColorSpan(Color.WHITE), 0, sp.length, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
        sp.setSpan(AbsoluteSizeSpan(52, true), 0, mainText.length, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (stamp != null) {
            sp.setSpan(AbsoluteSizeSpan(30, true), mainText.length + 1, sp.length, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        // NDC: (-1,-1) bottom-left, (+1,+1) top-right. Overlay anchor aligns matching corner inside frame.
        val (bgX, bgY, ovX, ovY) = when (corner) {
            "TopLeft" -> listOf(-0.94f, 0.94f, -1f, 1f)
            "TopRight" -> listOf(0.94f, 0.94f, 1f, 1f)
            "BottomLeft" -> listOf(-0.94f, -0.94f, -1f, -1f)
            else -> listOf(0.94f, -0.94f, 1f, -1f)
        }
        val settings = OverlaySettings.Builder()
            .setBackgroundFrameAnchor(bgX, bgY)
            .setOverlayFrameAnchor(ovX, ovY)
            .build()
        val overlay = TextOverlay.createStaticTextOverlay(sp, settings)
        return OverlayEffect(listOf(overlay))
    }

    fun startExport() {
        val ctx = appCtx ?: return
        val p = _project.value
        if (p.clips.isEmpty() || _exportState.value.exporting) return
        _exportState.value = VideoExportUiState(exporting = true, progress = 0f, statusText = "Starting export…")

        val outFile = File(ctx.cacheDir, "edit_export_${System.currentTimeMillis()}.mp4")
        currentOutFile = outFile

        val editedItems = p.clips.map { clip ->
            val clipEnd = clip.trimEndMs.coerceAtMost(clip.durationMs).coerceAtLeast(clip.trimStartMs + 100L)
            val mediaItem = MediaItem.Builder()
                .setUri(Uri.parse(clip.uriString))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.trimStartMs.coerceAtLeast(0L))
                        .setEndPositionMs(clipEnd)
                        .build(),
                )
                .build()

            val audioProcessors = ArrayList<androidx.media3.common.audio.AudioProcessor>()
            val videoEffects = ArrayList<Effect>()
            if (clip.speed != 1f) {
                val provider = object : SpeedProvider {
                    override fun getSpeed(positionUs: Long): Float = clip.speed
                    override fun getNextSpeedChangeTimeUs(positionUs: Long): Long = C.TIME_END_OF_SOURCE
                }
                val pair = Effects.createExperimentalSpeedChangingEffect(provider)
                audioProcessors.add(pair.first)
                videoEffects.add(pair.second)
            }
            videoEffects.addAll(colorEffectsFor(clip.colorPreset))
            if (clip.colorPreset != p.globalPreset) videoEffects.addAll(colorEffectsFor(p.globalPreset))
            if (clip.muted) {
                EditedMediaItem.Builder(mediaItem)
                    .setRemoveAudio(true)
                    .setEffects(Effects(audioProcessors, videoEffects))
                    .build()
            } else {
                EditedMediaItem.Builder(mediaItem)
                    .setEffects(Effects(audioProcessors, videoEffects))
                    .build()
            }
        }

        val compositionEffects = ArrayList<Effect>()
        compositionEffects.add(
            Presentation.createForAspectRatio(
                ratioFloat(p.ratio),
                if (p.fillCrop) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT,
            ),
        )
        val appSettings = SettingsPrefs.state.value
        if (p.watermarkEnabled && p.watermarkText.isNotBlank()) {
            buildWatermarkOverlay(p.watermarkText, appSettings.watermarkCorner, appSettings.watermarkShowTime)?.let { compositionEffects.add(it) }
        }

        val sequence = EditedMediaItemSequence(editedItems)
        val composition = Composition.Builder(listOf(sequence))
            .setEffects(Effects(emptyList(), compositionEffects))
            .build()

        scope.launch {
            if (Looper.myLooper() != Looper.getMainLooper()) return@launch
            val t = Transformer.Builder(ctx)
                .setVideoMimeType("video/avc")
                .setAudioMimeType("audio/mp4a-latm")
                .build()
            transformer = t
            t.addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, result: ExportResult) {
                    progressJob?.cancel()
                    val uri = MediaStoreUtils.saveToGallery(ctx, outFile, "Movies/Insta360Lite", "EDIT_${System.currentTimeMillis()}.mp4", "video/mp4")
                    if (uri != null) outFile.delete()
                    currentOutFile = null
                    _exportState.value = VideoExportUiState(
                        exporting = false, progress = 1f, statusText = "Export complete (${result.durationMs / 1000}s)",
                        resultUri = uri, error = if (uri == null) "Saved to cache: ${outFile.absolutePath}" else null,
                    )
                    transformer = null
                }

                override fun onError(composition: Composition, result: ExportResult, exception: ExportException) {
                    progressJob?.cancel()
                    outFile.delete()
                    currentOutFile = null
                    _exportState.value = VideoExportUiState(
                        exporting = false, statusText = "Export failed",
                        error = exception.message ?: exception.javaClass.simpleName,
                    )
                    transformer = null
                }
            })
            runCatching { t.start(composition, outFile.absolutePath) }
                .onFailure { e ->
                    outFile.delete()
                    currentOutFile = null
                    _exportState.value = VideoExportUiState(exporting = false, statusText = "Start failed", error = e.message)
                    return@launch
                }
            progressJob = scope.launch {
                val holder = ProgressHolder()
                while (_exportState.value.exporting) {
                    runCatching {
                        t.getProgress(holder)
                        _exportState.value = _exportState.value.copy(progress = (holder.progress / 100f).coerceIn(0f, 0.99f))
                    }
                    delay(300)
                }
            }
        }
    }

    fun cancelExport() {
        progressJob?.cancel()
        runCatching { transformer?.cancel() }
        currentOutFile?.delete()
        currentOutFile = null
        transformer = null
        _exportState.value = VideoExportUiState(exporting = false, statusText = "Cancelled")
    }

    fun resetExport() {
        if (!_exportState.value.exporting) _exportState.value = VideoExportUiState()
    }
}
