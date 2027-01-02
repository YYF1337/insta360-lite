package com.insta360lite.app.core.edit

import com.insta360lite.app.core.media.sourceKey
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.UUID

data class DraftEntry(
    val id: String,
    val name: String,
    val clipCount: Int,
    val updatedAt: Long,
    val projectJson: String,
)

internal data class DraftList(val entries: List<DraftEntry>, val unreadableCount: Int)

internal data class EditUsage(val current: Boolean, val drafts: Int, val incomplete: Boolean)

internal object DraftCodec {
    // A broken array must never be mistaken for an empty store and overwritten.
    private fun parse(raw: String): Any {
        val reader = JSONTokener(raw)
        val value = reader.nextValue()
        require(reader.nextClean() == '\u0000')
        return value
    }

    private fun hasClips(item: JSONObject): Boolean {
        val clips = item.optJSONArray("clips") ?: return false
        if (clips.length() == 0) return false
        for (i in 0 until clips.length()) {
            val clip = clips.optJSONObject(i) ?: return false
            if (clip.optLong("dur") <= 0 || (clip.opt("uri") as? String).isNullOrBlank()) return false
        }
        return true
    }

    private class Store(raw: String) {
        private val rows = parse(raw) as JSONArray
        val drafts = buildList {
            val seen = mutableSetOf<String>()
            for (i in 0 until rows.length()) {
                val item = rows.optJSONObject(i)?.takeIf(::hasClips) ?: continue
                // Older builds reused project IDs across "Save as".
                val id = item.opt("id") as? String ?: ""
                if (id.isBlank() || !seen.add(id)) {
                    var unique = "legacy-${item.optLong("updatedAt")}-$i-$id"
                    while (!seen.add(unique)) unique += "-"
                    item.put("id", unique)
                }
                add(item)
            }
        }
        val unreadableCount get() = rows.length() - drafts.size

        // Remove only the readable object selected by the user. Even an invalid row with
        // the same ID must survive edits to its neighbors.
        fun rewrite(id: String, replacement: JSONObject? = null): String {
            val old = drafts.firstOrNull { it.getString("id") == id }
            val result = JSONArray()
            if (replacement != null) result.put(replacement)
            for (i in 0 until rows.length()) {
                val row = rows.opt(i) ?: JSONObject.NULL
                if (row !== old) result.put(row)
            }
            return result.toString()
        }
    }

    fun list(raw: String): DraftList {
        val store = Store(raw)
        val entries = store.drafts.map {
            DraftEntry(
                id = it.getString("id"),
                name = it.optString("name", "Draft"),
                clipCount = it.getJSONArray("clips").length(),
                updatedAt = it.optLong("updatedAt"),
                projectJson = it.toString(),
            )
        }
        return DraftList(entries, store.unreadableCount)
    }

    /** Count projects, not clips. A split, duplicated clip or batch selection only counts once per draft. */
    fun usage(raw: String?, project: EditProject, sources: Set<String>): EditUsage {
        val matches = hashMapOf<String, Boolean>()
        fun uses(uri: String) = matches.getOrPut(uri) { sourceKey(uri) in sources }
        val current = project.clips.any { uses(it.uriString) }
        val store = raw?.let { runCatching { Store(it) }.getOrNull() }
            ?: return EditUsage(current, 0, incomplete = true)
        val count = store.drafts.count { draft ->
            val clips = draft.getJSONArray("clips")
            (0 until clips.length()).any { uses(clips.getJSONObject(it).getString("uri")) }
        }
        return EditUsage(current, count, incomplete = store.unreadableCount != 0)
    }

    // Unknown records may still reference media. Skip both file and URI grant cleanup.
    fun sourcesInUse(raw: String, session: String?): Set<String>? {
        val store = Store(raw)
        if (store.unreadableCount != 0) return null
        val projects = store.drafts.toMutableList()
        if (session != null) projects.add((parse(session) as JSONObject).takeIf(::hasClips) ?: return null)
        return buildSet {
            for (project in projects) {
                val clips = project.getJSONArray("clips")
                for (i in 0 until clips.length()) add(clips.getJSONObject(i).getString("uri"))
            }
        }
    }

    fun save(raw: String, project: EditProject, name: String): Pair<String, EditProject> {
        val store = Store(raw)
        val all = store.drafts
        val old = all.firstOrNull { it.getString("id") == project.id }
        val base = name.trim().ifBlank { project.name }.ifBlank { "Project" }
        val id = if (old != null && old.optString("name") != base) UUID.randomUUID().toString() else project.id
        val retained = all.filterNot { it.getString("id") == id }
        val taken = retained.map { it.optString("name") }.toSet()
        var label = base
        var n = 2
        while (label in taken) label = "$base (${n++})"
        val saved = project.copy(id = id, name = label, updatedAt = System.currentTimeMillis())
        return store.rewrite(id, encode(saved)) to saved
    }

    fun delete(raw: String, id: String): String = Store(raw).rewrite(id)

    fun encode(p: EditProject): JSONObject {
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
            put("wmText", p.watermarkText); put("updatedAt", p.updatedAt)
            put("outputEdge", p.outputEdge)
        }
    }

    fun decode(o: JSONObject): EditProject {
        val arr = o.optJSONArray("clips") ?: JSONArray()
        val clips = mutableListOf<EditClip>()
        val ids = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val dur = c.getLong("dur")
            require(dur > 0 && c.getString("uri").isNotBlank())
            val id = c.optString("id").takeIf { it.isNotBlank() && ids.add(it) } ?: UUID.randomUUID().toString()
            val ts = c.optLong("ts").coerceIn(0L, dur)
            val te = c.optLong("te").let { if (it <= ts || it > dur) dur else it }
            clips.add(
                EditClip(
                    id = id, uriString = c.optString("uri"), label = c.optString("label"),
                    durationMs = dur, trimStartMs = ts, trimEndMs = te,
                    speed = c.optDouble("speed", 1.0).toFloat().takeIf { it in 0.25f..4f } ?: 1f, muted = c.optBoolean("muted"),
                    colorPreset = c.optString("color", "Standard"),
                ).trimmed(ts, te),
            )
        }
        return EditProject(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString() }, name = o.optString("name", "Project"), clips = clips, ratio = o.optString("ratio", "16:9"),
            fillCrop = o.optBoolean("fill", true), globalPreset = o.optString("gp", "Standard"),
            watermarkEnabled = o.optBoolean("wm"), watermarkText = o.optString("wmText"), updatedAt = o.optLong("updatedAt"),
            outputEdge = o.optInt("outputEdge").takeIf { it in outputEdges } ?: 0,
        )
    }
}
