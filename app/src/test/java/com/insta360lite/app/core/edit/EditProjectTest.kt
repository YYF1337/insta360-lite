package com.insta360lite.app.core.edit

import com.insta360lite.app.core.data.AppSettings
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EditProjectTest {
    private val clip = EditClip("id", "content://test/1", "骑行", 8000, 1500, 7000, 2f, muted = true)
    private val original = EditProject(name = "初稿", clips = listOf(clip))

    @Test fun mediaWarningsCountEachDraftOnceAndDistinguishPathsAndGalleryCopies() {
        val file = java.io.File("sample/trip #1.mp4").canonicalFile
        val namesake = java.io.File("elsewhere", file.name).canonicalFile
        val source = clip.copy(uriString = file.toURI().toASCIIString())
        val p = original.copy(clips = listOf(source, source.duplicate(), clip))
        val other = original.copy(clips = listOf(clip.copy(uriString = namesake.toURI().toString())))
        val rows = JSONArray().put(DraftCodec.encode(p)).put(DraftCodec.encode(other)).put(DraftCodec.encode(p))
        val key = setOf(file.canonicalPath)
        assertEquals(EditUsage(true, 2, false), DraftCodec.usage(rows.toString(), p, key))
        assertEquals(EditUsage(false, 2, false), DraftCodec.usage(rows.toString(), other, key))
        assertEquals(EditUsage(false, 1, false), DraftCodec.usage(rows.toString(), p, setOf(namesake.canonicalPath)))
        assertEquals(EditUsage(false, 0, false), DraftCodec.usage("[]", original, key))
        assertEquals(EditUsage(true, 3, false), DraftCodec.usage(rows.toString(), p, key + namesake.canonicalPath))
    }

    @Test fun unreadableRowsDoNotHideTheCurrentProjectOrReadableReferences() {
        val raw = JSONArray().put(DraftCodec.encode(original)).put(JSONObject()).toString()
        val keys = setOf(clip.uriString)
        assertEquals(EditUsage(true, 1, true), DraftCodec.usage(raw, original, keys))
        assertEquals(EditUsage(true, 0, true), DraftCodec.usage("[", original, keys))
        assertEquals(EditUsage(false, 0, true), DraftCodec.usage(null, EditProject(), keys))
        assertEquals(EditUsage(false, 1, true), DraftCodec.usage(raw, EditProject(), keys))
    }

    @Test fun splitUsesClippedSourceTimeAndPreservesAudioSpeedAndLength() {
        val result = original.split(clip.id, 2000)
        assertEquals(2, result.clips.size)
        val (left, right) = result.clips
        assertEquals(3500, left.trimEndMs)
        assertEquals(left.trimEndMs, right.trimStartMs)
        assertEquals(7000, right.trimEndMs)
        assertEquals(original.estimatedOutputMs, result.estimatedOutputMs)
        assertNotEquals(left.id, right.id)
        assertTrue(result.clips.all { it.muted && it.speed == 2f })
    }

    @Test fun relinkingMediaPreservesClipIdentityAndCompatibleEdits() {
        val source = EditClip("new", "content://video/new", "Trip", 12_000)
        assertEquals(clip.copy(uriString = source.uriString, label = "Trip", durationMs = 12_000), clip.withSource(source))
        val shorter = clip.withSource(source.copy(durationMs = 1200))
        assertEquals(0L, shorter.trimStartMs)
        assertEquals(1200L, shorter.trimEndMs)
        assertEquals(12000L, clip.trimmed(0, 8000).withSource(source).lengthMs)
        assertSame(clip, clip.withSource(source.copy(durationMs = 0L)))
        assertSame(clip, clip.withSource(source.copy(uriString = "")))
    }

    @Test fun invalidSplitsAreNoOps() {
        for (position in listOf(-1L, 0L, 499L, 5001L, 5500L)) assertSame(original, original.split("id", position))
        assertSame(original, original.split("bad", 2000))
    }

    @Test fun shortClipsStayInBoundsForEveryTrimAndTemplate() {
        for (duration in listOf(1L, 100L, 499L, 500L, 501L, 20_000L)) {
            for (start in listOf(-42L, 0L, 499L, 500L, 22_000L)) {
                val source = clip.copy(durationMs = duration).trimmed(start, 99_000)
                val project = original.copy(clips = listOf(source))
                for (preset in listOf("FlashCut", "Beat Sync", "3-Clip Collage", "Slow Motion", "Tiny Planet")) {
                    val c = project.applyPreset(preset).clips.single()
                    assertTrue(c.trimStartMs in 0 until c.trimEndMs)
                    assertTrue(c.trimEndMs <= duration)
                    assertTrue(c.lengthMs >= minOf(MIN_CLIP_MS, duration))
                }
            }
        }
    }

    @Test fun presetsRespectExistingTrimAndKeepRemainingClips() {
        val p = original.copy(clips = List(6) { clip.duplicate().trimmed(1000, 1800) })
        assertEquals(6, p.applyPreset("3-Clip Collage").clips.size)
        assertEquals(1800, p.applyPreset("FlashCut").clips.first().trimEndMs)
    }

    @Test fun historyDropsOldestStepAndClearsRedoOnNewChange() {
        val history = EditHistory(2)
        val b = original.copy(name = "b")
        val c = original.copy(name = "c")
        val d = original.copy(name = "d")
        history.record(original)
        history.record(b)
        history.record(c)
        assertEquals(c, history.undo(d))
        assertEquals(b, history.undo(c))
        assertNull(history.undo(b))
        assertEquals(c, history.redo(b))
        history.record(c)
        assertFalse(history.canRedo)
        history.clear()
        assertFalse(history.canUndo)
    }

    @Test fun savingNewProjectsDoesNotReplaceFirstDraftOrReuseNames() {
        val (one, first) = DraftCodec.save("[]", original, "Trip")
        val (two, second) = DraftCodec.save(one, EditProject(clips = listOf(clip)), "Trip")
        val (three, copy) = DraftCodec.save(two, first, "Copy")
        assertNotEquals(first.id, copy.id)
        assertEquals(listOf("Copy", "Trip (2)", "Trip"), DraftCodec.list(three).entries.map { it.name })
        val (edited, updated) = DraftCodec.save(three, second.copy(ratio = "9:16"), second.name)
        assertEquals(second.id, updated.id)
        assertEquals(3, DraftCodec.list(edited).entries.size)
        assertEquals(updated, DraftCodec.decode(JSONObject(DraftCodec.list(edited).entries.first().projectJson)))
        assertEquals(setOf(first.id, copy.id), DraftCodec.list(DraftCodec.delete(edited, second.id)).entries.map { it.id }.toSet())
    }

    @Test fun legacyDuplicateIdsCanBeDeletedSeparately() {
        val legacy = JSONArray().put(DraftCodec.encode(original)).put(DraftCodec.encode(original.copy(name = "second"))).toString()
        val ids = DraftCodec.list(legacy).entries.map { it.id }
        assertNotEquals(ids.first(), ids.last())
        assertEquals("second", DraftCodec.list(DraftCodec.delete(legacy, ids.first())).entries.single().name)
    }

    @Test fun legacyTimingsAndSpeedsAreSanitized() {
        val obj = DraftCodec.encode(original)
        val clips = obj.getJSONArray("clips")
        val first = clips.getJSONObject(0).put("speed", 0).put("ts", 10_000).put("te", -2)
        clips.put(JSONObject(first.toString()))
        val restored = DraftCodec.decode(obj)
        assertTrue(restored.clips.all { it.speed == 1f && it.lengthMs == 500L })
        assertEquals(2, restored.clips.map { it.id }.distinct().size)
    }

    @Test fun malformedStoreIsNotSilentlyOverwritten() {
        for (raw in listOf("[bad", "[] truncated", "{}", "null", "")) {
            assertTrue(runCatching { DraftCodec.list(raw) }.isFailure)
            assertTrue(runCatching { DraftCodec.save(raw, original, "Trip") }.isFailure)
            assertTrue(runCatching { DraftCodec.delete(raw, original.id) }.isFailure)
        }
    }

    @Test fun unreadableNeighborsDoNotBlockReadingSavingOrDeletingGoodDrafts() {
        val broken = JSONObject().put("id", original.id).put("clips", JSONArray().put("bad clip"))
        val raw = JSONArray().put("old invalid entry").put(DraftCodec.encode(original))
            .put(JSONObject.NULL).put(broken).put(42).toString()
        val list = DraftCodec.list(raw)
        assertEquals(4, list.unreadableCount)
        val valid = list.entries.single()
        assertEquals(original, DraftCodec.decode(JSONObject(valid.projectJson)))

        val (edited, saved) = DraftCodec.save(raw, original.copy(ratio = "1:1"), original.name)
        assertEquals(saved, DraftCodec.decode(JSONObject(DraftCodec.list(edited).entries.single().projectJson)))
        val (copied, copy) = DraftCodec.save(edited, saved, "Copy")
        assertEquals(listOf(copy.id, original.id), DraftCodec.list(copied).entries.map { it.id })
        val remaining = DraftCodec.delete(copied, original.id)
        assertEquals(copy.id, DraftCodec.list(remaining).entries.single().id)
        val unknown = JSONArray(DraftCodec.delete(remaining, copy.id))
        assertEquals(4, unknown.length())
        assertEquals("old invalid entry", unknown.getString(0))
        assertTrue(unknown.isNull(1))
        assertEquals(broken.toString(), unknown.getJSONObject(2).toString())
        assertEquals(42, unknown.getInt(3))
    }

    @Test fun cleanupNeedsEveryDraftAndTheCurrentSessionToBeReadable() {
        val drafts = JSONArray().put(DraftCodec.encode(original))
        val session = DraftCodec.encode(original.copy(clips = listOf(clip.copy(uriString = "file:///clip.mp4"))))
        assertEquals(emptySet<String>(), DraftCodec.sourcesInUse("[]", null))
        assertEquals(setOf(clip.uriString, "file:///clip.mp4"), DraftCodec.sourcesInUse(drafts.toString(), session.toString()))
        assertNull(DraftCodec.sourcesInUse(drafts.toString(), "{}"))
        assertNull(DraftCodec.sourcesInUse(drafts.put("bad draft").toString(), session.toString()))
        val invalid = DraftCodec.encode(original)
        invalid.getJSONArray("clips").getJSONObject(0).put("uri", JSONObject.NULL)
        val raw = JSONArray().put(invalid).toString()
        assertEquals(1, DraftCodec.list(raw).unreadableCount)
        assertNull(DraftCodec.sourcesInUse(raw, null))
    }

    @Test fun resolutionSurvivesSavingAndUnknownOrLegacySizesUseAuto() {
        for (edge in listOf(0, 720, 1080, 2160)) {
            val project = original.copy(outputEdge = edge)
            assertEquals(project, DraftCodec.decode(DraftCodec.encode(project)))
            val (raw, saved) = DraftCodec.save("[]", project, project.name)
            val reopened = DraftCodec.decode(JSONObject(DraftCodec.list(raw).entries.single().projectJson))
            assertEquals(edge, reopened.outputEdge)
            assertEquals(saved, reopened)
        }
        val legacy = DraftCodec.encode(original).apply { remove("outputEdge") }
        assertEquals(0, DraftCodec.decode(legacy).outputEdge)
        assertEquals(0, DraftCodec.decode(legacy.put("outputEdge", 1234)).outputEdge)
    }

    @Test fun onlyEffectiveWatermarkChangesAffectCompletedExportsAndActiveJobsStayCancellable() {
        val settings = AppSettings()
        val changed = settings.copy(watermarkCorner = "TopLeft", watermarkShowTime = !settings.watermarkShowTime)
        val project = original.copy(watermarkEnabled = true, outputEdge = 2160)
        val active = VideoExportUiState(exporting = true, snapshot = project, watermark = project.watermark(settings))
        assertSame(active, active.forProject(project, changed))
        assertEquals(ExportWatermark(project.watermarkText, settings.watermarkCorner, settings.watermarkShowTime), active.watermark)
        val done = active.copy(exporting = false, statusText = "Export complete")
        assertSame(done, done.forProject(project, settings.copy(gridOverlay = true)))
        assertEquals(VideoExportUiState(), done.forProject(project, changed))
        assertEquals(VideoExportUiState(), done.forProject(project.copy(outputEdge = 720), settings))
        for (plain in listOf(original, project.copy(watermarkText = "  "))) {
            val unmarked = done.copy(snapshot = plain, watermark = plain.watermark(settings))
            assertNull(unmarked.watermark)
            assertSame(unmarked, unmarked.forProject(plain, changed))
        }
    }
}
