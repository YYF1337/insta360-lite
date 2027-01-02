package com.insta360lite.app.core.edit

import com.insta360lite.app.core.media.exportSize
import java.util.UUID
import kotlin.math.roundToLong

const val MIN_CLIP_MS = 500L
internal val outputEdges = listOf(0, 720, 1080, 2160)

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
) {
    val lengthMs: Long get() = trimEndMs - trimStartMs
    val outputMs: Long get() = (lengthMs / speed.toDouble()).roundToLong()

    /** Durations are source time, including the position reported by the clipped ExoPlayer item. */
    fun trimmed(start: Long, end: Long): EditClip {
        val minimum = minOf(MIN_CLIP_MS, durationMs)
        val first = start.coerceIn(0, durationMs - minimum)
        return copy(trimStartMs = first, trimEndMs = end.coerceIn(first + minimum, durationMs))
    }

    fun canSplit(positionMs: Long): Boolean =
        positionMs >= MIN_CLIP_MS && positionMs <= lengthMs - MIN_CLIP_MS

    /** Preserve a deliberate trim if possible. An untrimmed clip uses the entire new source. */
    fun withSource(source: EditClip): EditClip {
        if (source.durationMs <= 0 || source.uriString.isBlank()) return this
        val updated = copy(uriString = source.uriString, durationMs = source.durationMs, label = source.label)
        if (trimStartMs == 0L && trimEndMs == durationMs) return updated.trimmed(0, source.durationMs)
        val length = minOf(lengthMs, source.durationMs)
        val start = minOf(trimStartMs, source.durationMs - length)
        return updated.trimmed(start, start + length)
    }

    fun duplicate() = copy(id = UUID.randomUUID().toString())
}

data class EditProject(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Project",
    val clips: List<EditClip> = emptyList(),
    val ratio: String = "16:9",
    val fillCrop: Boolean = true,
    val globalPreset: String = "Standard",
    val watermarkEnabled: Boolean = false,
    val watermarkText: String = "Insta360 Lite",
    val updatedAt: Long = System.currentTimeMillis(),
    val outputEdge: Int = 0, // Short edge in pixels, or 0 for automatic sizing.
) {
    val estimatedOutputMs: Long get() = clips.sumOf { it.outputMs }

    fun split(clipId: String, positionMs: Long): EditProject {
        val index = clips.indexOfFirst { it.id == clipId }
        val source = clips.getOrNull(index) ?: return this
        if (!source.canSplit(positionMs)) return this
        val splitAt = source.trimStartMs + positionMs
        val list = clips.toMutableList()
        list[index] = source.copy(trimEndMs = splitAt)
        list.add(index + 1, source.duplicate().copy(trimStartMs = splitAt))
        return copy(clips = list)
    }

    fun applyPreset(name: String): EditProject {
        fun EditClip.firstMs(ms: Long) = trimmed(trimStartMs, minOf(trimEndMs, trimStartMs + ms))
        return when (name) {
            "FlashCut" -> copy(
                ratio = "16:9", globalPreset = "Vivid",
                clips = clips.map { it.firstMs(2500).copy(speed = 1.25f) },
            )
            "3-Clip Collage" -> copy(
                ratio = "9:16",
                clips = clips.mapIndexed { i, c -> if (i < 3) c.firstMs(3500).copy(speed = 1f) else c },
            )
            "Doodle Pic" -> copy(watermarkEnabled = true, watermarkText = watermarkText.ifBlank { "Insta360 Lite" })
            "3D Animation" -> copy(ratio = "16:9", globalPreset = "Cool", fillCrop = true)
            "Pano Shot" -> copy(ratio = "16:9", globalPreset = "Vivid", fillCrop = true)
            "Tiny Planet" -> copy(ratio = "1:1", globalPreset = "Standard", fillCrop = true)
            "Beat Sync" -> copy(clips = clips.map { it.firstMs(1500).copy(speed = 1.5f) })
            "Slow Motion" -> copy(clips = clips.map { it.copy(speed = 0.5f) })
            else -> this
        }
    }
}

internal class EditHistory(private val capacity: Int = 30) {
    private val past = ArrayDeque<EditProject>()
    private val future = ArrayDeque<EditProject>()
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun record(project: EditProject) {
        if (past.size >= capacity) past.removeFirst()
        past.addLast(project)
        future.clear()
    }

    fun undo(current: EditProject): EditProject? =
        past.removeLastOrNull()?.also { future.addLast(current) }

    fun redo(current: EditProject): EditProject? =
        future.removeLastOrNull()?.also { past.addLast(current) }

    fun clear() {
        past.clear()
        future.clear()
    }
}

fun frameRatio(ratio: String) = when (ratio) {
    "9:16" -> 9f / 16f
    "1:1" -> 1f
    "4:3" -> 4f / 3f
    "3:4" -> 3f / 4f
    else -> 16f / 9f
}

fun projectOutputSize(ratio: String, shortEdge: Int): com.insta360lite.app.core.media.ExportSize? {
    if (shortEdge == 0 || shortEdge !in outputEdges) return null
    val aspect = when (ratio) {
        "9:16" -> 9 to 16
        "1:1" -> 1 to 1
        "4:3" -> 4 to 3
        "3:4" -> 3 to 4
        else -> 16 to 9
    }
    return exportSize(aspect, panorama = false, shortEdge = shortEdge, photo = false)
}
