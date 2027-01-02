package com.insta360lite.app.core.media

import java.io.File
import java.util.Locale

// A restored activity must never match a new process's first camera session.
private val cameraProcess = java.util.UUID.randomUUID().toString()

/** A session tag prevents a menu opened on camera A from resolving to camera B after reconnect. */
internal fun mediaKey(local: Boolean, session: Long, id: String, mainPath: String): String {
    val source = if (local) "local" else "camera:$cameraProcess:$session"
    return "$source:${id.length}:$id:$mainPath"
}

internal fun localFile(path: String): File {
    if (path.startsWith("file:/")) runCatching { File(java.net.URI(path)) }.getOrNull()?.let { return it }
    return File(path.removePrefix("file://"))
}

/** Snapshot only filesystem metadata, never read a whole video into memory to validate a download. */
data class LocalPart(val path: String, val bytes: Long, val modified: Long)

internal fun localParts(paths: List<String>): List<LocalPart>? {
    if (paths.isEmpty()) return null
    val seen = hashSetOf<String>()
    return paths.map { path ->
        val file = localFile(path)
        if (!file.isAbsolute || !file.isFile) return null
        val key = sourceKey(path)
        val bytes = file.length()
        if (bytes <= 0L || !seen.add(key)) return null
        LocalPart(key, bytes, file.lastModified())
    }.sortedBy { it.path }
}

internal fun completeMedia(paths: List<String>) = localParts(paths) != null

internal fun mediaName(path: String): String =
    (if (path.startsWith("file:/")) localFile(path).name else File(path.substringBefore('?')).name)
        .lowercase(Locale.ROOT)

internal data class MediaSignature(val names: List<String>, val size: Long) {
    companion object {
        fun from(paths: List<String>, size: Long) = MediaSignature(paths.map(::mediaName).sorted(), size)
    }

    private val validNames = names.isNotEmpty() && names.none(String::isBlank) && names.distinct().size == names.size

    /** Proxies and duplicate copies of one lens cannot substitute for another main file. */
    private fun checkedMain(files: List<String>): CheckedTransfer? {
        if (!validNames) return null
        val byName = files.groupBy(::mediaName)
        val main = names.map { name -> byName[name]?.singleOrNull() ?: return null }
        val parts = localParts(main) ?: return null
        if (size > 0 && parts.sumOf { it.bytes } != size) return null
        return CheckedTransfer(main, parts, verified = size > 0)
    }

    fun downloadedMainFiles(files: List<String>) = checkedMain(files)?.mainPaths

    fun matches(other: MediaSignature): Boolean =
        validNames && names == other.names && size > 0 && size == other.size

    /** SDK 2.3.2 downloads main + RAW + LRV. Totals can be partial until all files report. */
    fun checkTransfer(
        files: List<String>,
        companionUrls: List<String>,
        reportedTotal: Long,
        reportedDone: Long,
    ): CheckedTransfer? {
        val checked = checkedMain(files) ?: return null
        val allNames = (names + companionUrls.map(::mediaName)).sorted()
        val hasFinalTotal = reportedTotal > 0 && reportedDone == reportedTotal &&
            files.map(::mediaName).sorted() == allNames
        if (hasFinalTotal) {
            val transferred = if (files.size == checked.mainPaths.size) checked.parts else localParts(files) ?: return null
            if (transferred.sumOf { it.bytes } != reportedTotal) return null
        }
        return if (hasFinalTotal) checked.copy(verified = true) else checked
    }
}

internal data class CheckedTransfer(val mainPaths: List<String>, val parts: List<LocalPart>, val verified: Boolean)

internal fun nextSelection(visible: Set<String>, selected: Set<String>): Set<String> =
    if (visible.isNotEmpty() && selected.containsAll(visible)) emptySet() else visible

/** Linked order and a single running job bound network use even for large auto-backups. */
internal class DownloadQueue {
    // Confirmation is specific to the file the user reviewed. A rescan can reveal a conflict
    // between enqueue and execution, even when there was no local copy at enqueue time.
    private val waiting = linkedMapOf<String, Boolean>()
    var replacementConfirmed = false
        private set
    var active: String? = null
        private set
    val queued: Set<String> get() = waiting.keys.toSet()

    fun add(keys: Iterable<String>, reviewed: Set<String> = emptySet(), unavailable: (String) -> Boolean): Int {
        val before = waiting.size
        keys.forEach { if (it != active && !unavailable(it)) waiting.putIfAbsent(it, it in reviewed) }
        return waiting.size - before
    }

    fun next(): String? {
        check(active == null)
        val key = waiting.keys.firstOrNull() ?: return null
        replacementConfirmed = waiting.remove(key) == true
        active = key
        return key
    }

    fun finish(key: String) {
        if (key == active) {
            active = null
            replacementConfirmed = false
        }
    }

    fun cancelPending(key: String? = null) {
        if (key == null) waiting.clear() else waiting.remove(key)
    }

    fun reset() {
        waiting.clear()
        active = null
        replacementConfirmed = false
    }
}
