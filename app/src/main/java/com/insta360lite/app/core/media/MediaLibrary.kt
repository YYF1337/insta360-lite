package com.insta360lite.app.core.media

import androidx.core.content.edit
import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import com.arashivision.sdk.media.api.work.WorkManager
import com.arashivision.sdk.media.api.work.WorkWrapper
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.sdk.CameraSdk
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
private fun displayTime(ms: Long) = dateFormat.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

data class MediaEntry(
    val key: String,
    val work: WorkWrapper,
    val favoriteId: String,
    val cameraSession: Long,
    val complete: Boolean,
    val isLocal: Boolean,
    val isVideo: Boolean,
    val isPhoto: Boolean,
    val isPanorama: Boolean,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val sizeBytes: Long,
    val creationMs: Long,
    val modeTag: String,
    val fileName: String,
    val localPaths: List<String> = emptyList(),
    val photoCount: Int = 1,
    val mainBytes: Long = if (isLocal) sizeBytes else 0L,
    val parts: List<LocalPart>? = null,
) {
    internal val signature = MediaSignature.from(localPaths, mainBytes)
    internal val sources = parts?.mapTo(hashSetOf()) { it.path }
        ?: if (isLocal) localPaths.mapTo(hashSetOf(), ::sourceKey) else emptySet()
    internal fun isInUse(busy: Set<String>) = sources.any(busy::contains)
    val durationText: String get() {
        val sec = durationMs / 1000
        return if (sec >= 3600) "%02d:%02d:%02d".format(sec / 3600, sec % 3600 / 60, sec % 60)
        else "%02d:%02d".format(sec / 60, sec % 60)
    }

    val sizeText: String get() {
        if (sizeBytes <= 0) return "—"
        val prefix = if (!isLocal && mainBytes == 0L) "≈" else ""
        return prefix + if (sizeBytes < 1024L * 1024 * 1024) "%.1f MB".format(sizeBytes / 1048576.0)
            else "%.2f GB".format(sizeBytes / 1073741824.0)
    }

    // Created on the scan worker, once per entry, rather than on every search keystroke.
    val dateText: String = if (creationMs > 0L) displayTime(creationMs) else "—"
    // A missing local timestamp can fall back to capture time for ordering, but never label it as a download.
    private val modified = parts?.maxOfOrNull { it.modified }?.takeIf { isLocal && it > 0L }
    internal val savedAtMs = modified ?: creationMs
    internal val savedDateText = modified?.let(::displayTime)

    internal fun matches(query: String): Boolean = query.isEmpty() || fileName.contains(query, ignoreCase = true) ||
        dateText.contains(query) || savedDateText?.contains(query) == true
}

/** The SDK downloads all main files into a shared directory, including the other lens of a 360° pair. */
internal fun Collection<MediaEntry>.replacementSources(names: Set<String>): Set<String> {
    if (names.isEmpty()) return emptySet()
    return asSequence().filter { local -> local.signature.names.any(names::contains) }
        .flatMap { it.sources }.toHashSet()
}

enum class DownloadStage { RECEIVING, CANCELLING, SAVING }

data class DownloadProgress(
    val downloaded: Long,
    val total: Long,
    val bytesPerSecond: Long = 0,
    val stage: DownloadStage = DownloadStage.RECEIVING,
) {
    val remainingText: String get() {
        if (stage != DownloadStage.RECEIVING || total <= downloaded || downloaded < 0 || bytesPerSecond <= 0) return ""
        val seconds = 1L + (total - downloaded - 1L) / bytesPerSecond
        return if (seconds >= 3600) "%d:%02d:%02d".format(Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60)
            else "%02d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60)
    }
    val speedText: String get() = when {
        bytesPerSecond <= 0 -> ""
        bytesPerSecond < 1_048_576 -> "%.0f KB/s".format(Locale.ROOT, bytesPerSecond / 1024.0)
        else -> "%.1f MB/s".format(Locale.ROOT, bytesPerSecond / 1048576.0)
    }
    val label: String get() = listOfNotNull(
        if (total > 0) "$percent%" else "%.1f MB".format(Locale.ROOT, downloaded / 1048576.0),
        speedText.takeIf(String::isNotBlank),
    ).joinToString("  ·  ")
    // Companion file totals can arrive later. Completion requires a successful SDK return and verification.
    val fraction: Float get() = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, .99f) else 0f
    val percent: Int get() = (fraction * 100).toInt()
}

data class MediaLibraryState(
    val cameraItems: List<MediaEntry> = emptyList(),
    val localItems: List<MediaEntry> = emptyList(),
    val loadingCamera: Boolean = false,
    val loadingLocal: Boolean = false,
    val downloads: Map<String, DownloadProgress> = emptyMap(),
    val queued: Set<String> = emptySet(),
    val failed: Set<String> = emptySet(),
    val deleting: Set<String> = emptySet(),
    val downloaded: Set<String> = emptySet(),
    val unverified: Set<String> = emptySet(),
    val cameraError: Boolean = false,
    val localError: Boolean = false,
    val favorites: Set<String> = emptySet(),
    val lastCaptureNames: Set<String>? = null,
) {
    // A camera clock can reset. Do not open a different file while the just-saved one is being indexed.
    internal fun latestForCapture(): MediaEntry? {
        val names = lastCaptureNames ?: return cameraItems.firstOrNull() ?: localItems.firstOrNull()
        return cameraItems.singleOrNull { entry -> entry.signature.names.any(names::contains) }
    }

    internal fun recentDownloads(): List<MediaEntry> =
        localItems.asSequence().filter { it.complete }.take(6).toList()

    val pendingCount get() = downloads.size + queued.size
    fun busy(key: String) = key in deleting || key in downloads || key in queued
    fun isDownloaded(entry: MediaEntry) = if (entry.isLocal) entry.complete else entry.key in downloaded
    internal fun canDownload(key: String, replace: Boolean) =
        key !in deleting && key !in downloaded && (key !in unverified || replace)
    fun isFavorite(entry: MediaEntry) = entry.favoriteId in favorites
}

object MediaLibrary {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(MediaLibraryState())
    val state: StateFlow<MediaLibraryState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    private var reloadJob: Job? = null
    private var reloadPending = false
    private var downloadJob: Job? = null
    // WorkManager indexes the same files that download and delete modify.
    // Hold the lock for a single transfer, allowing a pending scan between downloads.
    private val catalog = Mutex()
    private val queue = DownloadQueue()
    private val downloadControl = DownloadControl()
    private lateinit var receipts: BackupReceipts
    private var autoBackupSession: Long? = null
    private val thumbSlots = Semaphore(2)
    private class Thumbnail(val parts: List<LocalPart>?, val bitmap: Bitmap)
    private val thumbCache = object : LruCache<String, Thumbnail>(
        (Runtime.getRuntime().maxMemory() / 16).coerceIn(4L shl 20, 24L shl 20).toInt(),
    ) {
        override fun sizeOf(key: String, value: Thumbnail): Int = value.bitmap.byteCount
    }
    private var inited = false
    private var cameraByKey = emptyMap<String, MediaEntry>()
    private var localByKey = emptyMap<String, MediaEntry>()

    fun init(ctx: Context) {
        if (inited) return
        inited = true
        receipts = BackupReceipts(ctx.getSharedPreferences("insta_lite_backups", Context.MODE_PRIVATE))
        val prefs = ctx.getSharedPreferences("insta_lite_media", Context.MODE_PRIVATE)
        _state.update { it.copy(loadingLocal = true, favorites = prefs.getStringSet("favorites", emptySet()).orEmpty().toSet()) }
        CameraSdk.addConnectedHook {
            if (SettingsPrefs.state.value.autoDownloadOnConnect) autoBackupSession = CameraSdk.sessionId
            reload()
        }
        scope.launch {
            CameraSdk.state.map { it.connected }.distinctUntilChanged().collect { connected ->
                if (!connected) {
                    autoBackupSession = null
                    downloadJob?.cancel()
                    downloadJob = null
                    queue.reset()
                    receipts.disconnect()
                    cameraByKey.keys.forEach { thumbCache.remove(it) }
                    cameraByKey = emptyMap()
                    _state.update { it.copy(
                        cameraItems = emptyList(), loadingCamera = false, cameraError = false, lastCaptureNames = null,
                        downloaded = emptySet(), unverified = emptySet(), downloads = emptyMap(), queued = emptySet(), failed = emptySet(),
                        deleting = it.deleting.intersect(localByKey.keys),
                    ) }
                    reload()
                }
            }
        }
    }

    internal fun cachedThumb(entry: MediaEntry): Bitmap? =
        thumbCache.get(entry.key)?.takeIf { it.parts == entry.parts }?.bitmap

    suspend fun loadThumb(entry: MediaEntry, index: Int = 0): Bitmap? {
        if (index !in 0 until entry.photoCount || (entry.isLocal && !entry.complete)) return null
        if (index == 0) cachedThumb(entry)?.let { return it }
        return thumbSlots.withPermit {
            if (index == 0) cachedThumb(entry)?.let { return@withPermit it }
            if (!validSession(entry)) return@withPermit null
            val bmp = withContext(Dispatchers.IO) {
                runCatching { entry.work.loadThumbnail(index) }.getOrNull()
            }
            if (index == 0 && bmp != null && validSession(entry)) thumbCache.put(entry.key, Thumbnail(entry.parts, bmp))
            bmp
        }
    }

    private fun validSession(entry: MediaEntry): Boolean = entry.isLocal ||
        (CameraSdk.state.value.connected && entry.cameraSession == CameraSdk.sessionId)

    internal fun onCaptured(paths: List<String>) {
        val session = CameraSdk.sessionId
        val names = paths.mapTo(hashSetOf(), ::mediaName)
        _state.update { it.copy(lastCaptureNames = names) }
        scope.launch {
            delay(1200L)
            if (sameCamera(session)) reload()
        }
    }

    fun reload() {
        if (!inited) return
        // Do not interrupt an SDK scan just because another view needs its result.
        reloadPending = true
        if (reloadJob?.isActive == true) return
        reloadJob = scope.launch {
            while (reloadPending) {
                delay(160)
                reloadPending = false
                catalog.withLock { refreshCatalog() }
            }
        }
    }

    private suspend fun refreshCatalog() {
        val session = CameraSdk.sessionId
        val connected = CameraSdk.state.value.connected
        _state.update { it.copy(loadingLocal = true, loadingCamera = connected) }
        try {
            val local = scan(local = true, session)
            if (local != null) localByKey = local.items.associateBy { it.key }
            _state.update { it.copy(
                localItems = local?.items ?: it.localItems, loadingLocal = false, localError = local?.complete != true,
            ) }
            if (!connected || !sameCamera(session)) return
            val camera = scan(local = false, session)
            if (!sameCamera(session)) return
            if (camera != null) cameraByKey = camera.items.associateBy { it.key }
            val backup = if (local != null) receipts.compare(
                camera?.items ?: _state.value.cameraItems, local.items, CameraSdk.state.value.serialNumber,
            ) else BackupStatus(emptySet(), cameraByKey.keys.toSet())
            if (!sameCamera(session)) return
            _state.update { it.copy(
                cameraItems = camera?.items ?: it.cameraItems, loadingCamera = false, cameraError = camera?.complete != true,
                downloaded = backup.verified,
                unverified = backup.unverified,
                failed = it.failed.intersect(cameraByKey.keys) - backup.verified,
            ) }
            if (local?.complete == true && camera?.complete == true && autoBackupSession == session) {
                autoBackupSession = null
                if (SettingsPrefs.state.value.autoDownloadOnConnect) {
                    // Never overwrite an ambiguous namesake on reconnect.
                    val count = enqueue(camera.items.map { it.key })
                    if (count > 0) emitMsg(if (count == 1) "Auto backup: downloading 1 new file…"
                        else "Auto backup: downloading $count new files…")
                }
            }
        } finally {
            _state.update { it.copy(loadingCamera = false, loadingLocal = false) }
        }
    }

    private fun sameCamera(session: Long) = session == CameraSdk.sessionId && CameraSdk.state.value.connected

    private data class Scan(val items: List<MediaEntry>, val complete: Boolean)

    private suspend fun scan(local: Boolean, session: Long): Scan? = try {
        withTimeoutOrNull(60_000L) {
            withContext(Dispatchers.IO) {
                val works = if (local) WorkManager.getAllLocalWorks() else WorkManager.getAllCameraWorks().getOrThrow()
                val result = works.mapNotNull { wrapper ->
                    ensureActive()
                    try {
                        toEntry(wrapper, local, session)
                    } catch (_: Exception) {
                        // Unsupported or corrupt files must not hide unrelated recordings.
                        null
                    }
                }.distinctBy { it.key }.sortedByDescending { if (local) it.savedAtMs else it.creationMs }
                if (works.isNotEmpty() && result.isEmpty()) null else Scan(result, result.size == works.size)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun emitMsg(msg: String) { _messages.tryEmit(msg) }

    private fun toEntry(w: WorkWrapper, local: Boolean, session: Long): MediaEntry? {
        val urls = w.mainUrls.toList()
        if (urls.isEmpty() || urls.any(String::isBlank)) return null
        val url = urls.first()
        val id = runCatching { w.getIdenticalKey() }.getOrNull()?.takeIf { it.isNotBlank() } ?: url
        // Reject contradictory SDK metadata instead of offering deletion against an ambiguous source.
        if (w.isLocalFile() != local) return null
        val photo = w.isPhoto()
        val parts = if (local) localParts(urls) else null
        val reported = runCatching { w.getFileSize() }.getOrDefault(0L).coerceAtLeast(0L)
        // Even a single X5 JPEG or MP4 can have an estimated WorkV2 size. Only filesystem
        // lengths and the completed transfer callback are authoritative for verification.
        val mainBytes = parts?.sumOf { it.bytes } ?: 0L
        return MediaEntry(
            key = mediaKey(local, session, id, url),
            work = w,
            favoriteId = id,
            cameraSession = if (local) 0L else session,
            complete = parts != null,
            mainBytes = mainBytes,
            parts = parts,
            isLocal = local,
            isVideo = w.isVideo(),
            isPhoto = photo,
            photoCount = if (photo) runCatching { w.getCount() }.getOrDefault(1).coerceAtLeast(1) else 1,
            isPanorama = w.isPanoramaFile(),
            width = runCatching { w.getWidth(0) }.getOrDefault(0),
            height = runCatching { w.getHeight(0) }.getOrDefault(0),
            durationMs = runCatching { w.getDurationInMs(0) }.getOrDefault(0L),
            sizeBytes = if (local) mainBytes else reported,
            creationMs = runCatching { w.getCreationTime() }.getOrDefault(0L),
            modeTag = runCatching { modeTag(w) }.getOrDefault(""),
            fileName = url.substringBefore('?').substringAfterLast('/'),
            localPaths = urls,
        )
    }

    private fun modeTag(w: WorkWrapper): String = when {
        w.isBulletTime() -> "Bullet Time"
        w.isBurst() -> "Burst"
        w.isHDRPhoto() -> "HDR"
        w.isHDRVideo() -> "HDR Video"
        w.isTimeLapse() -> "Timelapse"
        w.isTimeShift() -> "TimeShift"
        w.isPureVideo() -> "PureVideo"
        w.isSlowMotion() -> "Slow-mo"
        w.isStarLapse() -> "Starlapse"
        w.isLooperVideo() -> "Loop"
        else -> ""
    }

    fun toggleFavorite(key: String) {
        val id = findEntry(key)?.favoriteId ?: return
        val ctx = CameraSdk.appContext() ?: return
        val cur = _state.value.favorites.toMutableSet()
        if (!cur.add(id)) cur.remove(id)
        _state.update { it.copy(favorites = cur) }
        ctx.getSharedPreferences("insta_lite_media", Context.MODE_PRIVATE).edit { putStringSet("favorites", cur) }
    }

    fun findEntry(key: String): MediaEntry? = (localByKey[key] ?: cameraByKey[key])?.takeIf(::validSession)

    fun cancelPending(key: String? = null) {
        queue.cancelPending(key)
        _state.update { it.copy(queued = queue.queued) }
    }

    fun cancelDownload(key: String) {
        if (_state.value.downloads[key]?.stage == DownloadStage.RECEIVING && downloadControl.cancel(key)) {
            updateStage(key, DownloadStage.CANCELLING)
        }
    }

    private fun updateStage(key: String, stage: DownloadStage) {
        _state.update { state ->
            val progress = state.downloads[key] ?: return@update state
            state.copy(downloads = mapOf(key to progress.copy(stage = stage)))
        }
    }

    fun enqueue(keys: Collection<String>, reviewed: Set<String> = emptySet()): Int {
        if (!CameraSdk.state.value.connected) return 0
        val state = _state.value
        if (reviewed.isNotEmpty()) {
            // The SDK saves to a flat directory. Do not let one batch overwrite its own output.
            val names = hashSetOf<String>()
            val inFlight = state.queued + state.downloads.keys
            val candidates = (inFlight + keys).mapNotNull { cameraByKey[it] }
            if (candidates.any { item -> item.signature.names.any { !names.add(it) } }) {
                emitMsg("Download files with the same name one at a time.")
                return 0
            }
        }
        val added = queue.add(keys, reviewed) { key ->
            val entry = cameraByKey[key]
            entry == null || !validSession(entry) || !state.canDownload(key, key in reviewed)
        }
        if (added == 0) return 0
        val pending = queue.queued
        _state.update { it.copy(queued = pending, failed = it.failed - pending) }
        if (downloadJob?.isActive != true) {
            val session = CameraSdk.sessionId
            downloadJob = scope.launch { processQueue(session) }
        }
        return added
    }

    private suspend fun processQueue(session: Long) {
        var succeeded = 0
        var failed = 0
        var cancelled = 0
        var galleryErrors = 0
        var unverified = 0
        try {
            while (sameCamera(session)) {
                currentCoroutineContext().ensureActive()
                val result = catalog.withLock {
                    if (!sameCamera(session)) return
                    val key = queue.next() ?: return@withLock null
                    val entry = cameraByKey[key]
                    if (entry == null || !validSession(entry) || !_state.value.canDownload(key, queue.replacementConfirmed)) {
                        queue.finish(key)
                        _state.update { it.copy(queued = queue.queued) }
                        return@withLock Transfer.SKIPPED
                    }
                    val existing = if (key in _state.value.unverified) {
                        localByKey.values.replacementSources(entry.signature.names.toHashSet())
                    } else emptySet()
                    SourceAccess.use(existing) { transfer(entry) } ?: run {
                        queue.finish(key)
                        _state.update { it.copy(queued = queue.queued, failed = it.failed + key) }
                        emitMsg("File in use")
                        Transfer.FAILED
                    }
                } ?: break
                when (result) {
                    Transfer.SKIPPED -> continue
                    Transfer.CANCELLED -> {
                        cancelled++
                        emitMsg("Download cancelled")
                    }
                    Transfer.FAILED -> failed++
                    Transfer.UNVERIFIED -> unverified++
                    Transfer.SAVED, Transfer.GALLERY_FAILED -> {
                        succeeded++
                        if (result == Transfer.GALLERY_FAILED) galleryErrors++
                        if (succeeded % 10 == 0) reload()
                    }
                }
            }
        } finally {
            if (sameCamera(session)) {
                queue.reset()
                _state.update { it.copy(downloads = emptyMap(), queued = emptySet()) }
                if (succeeded + failed + unverified + cancelled > 0) {
                    if (succeeded + failed > 0) emitMsg("Downloaded $succeeded · Failed $failed")
                    if (unverified > 0) emitMsg("Some downloads need verification. Check the originals before deleting them.")
                    if (galleryErrors > 0) emitMsg("Some downloads could not be copied to the phone gallery.")
                    reload()
                }
            }
        }
    }

    private enum class Transfer { SKIPPED, SAVED, FAILED, CANCELLED, UNVERIFIED, GALLERY_FAILED }

    private suspend fun receive(entry: MediaEntry): CheckedTransfer = withContext(Dispatchers.IO) {
        val key = entry.key
        val job = currentCoroutineContext().job
        var reportedTotal = 0L
        var reportedDone = 0L
        val started = android.os.SystemClock.elapsedRealtime()
        var lastUpdate = -150L
        val files = entry.work.download { total, done ->
            // Keep every callback for verification, but do not recompose the album for every packet.
            reportedTotal = total
            reportedDone = done
            val elapsed = android.os.SystemClock.elapsedRealtime() - started
            if (job.isActive && (elapsed - lastUpdate >= 150L || (total > 0L && total == done))) {
                lastUpdate = elapsed
                val bytes = done.coerceAtLeast(0L)
                val progress = DownloadProgress(bytes, total.coerceAtLeast(0L),
                    if (elapsed >= 500L) (bytes * 1000.0 / elapsed).toLong() else 0L)
                _state.update { state ->
                    val last = state.downloads[key]
                    if (!job.isActive || last?.stage != DownloadStage.RECEIVING || bytes < last.downloaded) state
                    else state.copy(downloads = mapOf(key to progress))
                }
            }
        }.getOrThrow()
        ensureActive()
        val companions = entry.work.rawUrls.toList() + entry.work.lrvUrls
        checkNotNull(entry.signature.checkTransfer(files, companions, reportedTotal, reportedDone))
    }

    private suspend fun transfer(entry: MediaEntry): Transfer {
        val key = entry.key
        _state.update { it.copy(queued = queue.queued, downloads = mapOf(key to DownloadProgress(0, 0))) }
        val attempt = try {
            Result.success(downloadControl.run(key) { receive(entry) })
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Result.failure(e)
        }
        if (!validSession(entry)) return Transfer.SKIPPED
        val checked = attempt.getOrNull()
        val result = when {
            attempt.isFailure -> Transfer.FAILED
            checked == null -> Transfer.CANCELLED
            !checked.verified -> Transfer.UNVERIFIED
            !SettingsPrefs.state.value.copyDownloadsToGallery -> Transfer.SAVED
            else -> {
                updateStage(key, DownloadStage.SAVING)
                if (saveToGallery(checked.mainPaths)) Transfer.SAVED else Transfer.GALLERY_FAILED
            }
        }
        if (!validSession(entry)) return Transfer.SKIPPED
        if (checked?.verified == true) receipts.record(entry, CameraSdk.state.value.serialNumber, checked)
        queue.finish(key)
        _state.update { it.copy(
            downloads = emptyMap(),
            failed = if (result == Transfer.FAILED) it.failed + key else it.failed - key,
            unverified = when {
                result == Transfer.UNVERIFIED -> it.unverified + key
                checked == null -> it.unverified
                else -> it.unverified - key
            },
            downloaded = if (checked?.verified == true) it.downloaded + key else it.downloaded - key,
        ) }
        return result
    }

    private suspend fun saveToGallery(paths: List<String>): Boolean {
        val ctx = CameraSdk.appContext() ?: return false
        var ok = true
        withContext(Dispatchers.IO) {
            for (path in paths) {
                val file = localFile(path)
                val video = file.extension.equals("mp4", true)
                if (!video && !file.extension.equals("jpg", true) && !file.extension.equals("jpeg", true)) continue
                val dir = if (video) "Movies/Insta360Lite" else "Pictures/Insta360Lite"
                val mime = if (video) "video/mp4" else "image/jpeg"
                if (MediaStoreUtils.saveToGallery(ctx, file, dir, file.name, mime) == null) ok = false
            }
        }
        return ok
    }

    fun delete(keys: List<String>, local: Boolean): Boolean {
        val targets = keys.distinct()
        if (targets.isEmpty()) return false
        val state = _state.value
        val list = targets.mapNotNull(::findEntry)
        if (list.size != targets.size || list.any { it.isLocal != local || state.busy(it.key) || it.isInUse(SourceAccess.busy.value) } ||
            MediaExport.state.value.active || state.deleting.isNotEmpty()) {
            emitMsg("Files changed or are in use. Refresh and try again.")
            return false
        }
        _state.update { it.copy(deleting = targets.toSet()) }
        scope.launch {
            catalog.withLock { deleteEntries(targets, local) }
        }
        return true
    }

    private suspend fun deleteEntries(targets: List<String>, local: Boolean) {
        val deleted = hashSetOf<String>()
        try {
            for (key in targets) {
                val entry = findEntry(key) ?: continue
                if (entry.isLocal != local || MediaExport.state.value.active) break
                val success = try {
                    // Recheck after waiting for the catalog. An export may have started since confirmation.
                    SourceAccess.use(entry.sources) {
                        withContext(Dispatchers.IO) {
                            entry.work.isLocalFile() == local && entry.work.delete().isSuccess
                        }
                    } ?: false
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    false
                } catch (_: Exception) {
                    false
                }
                if (success) {
                    if (local) receipts.forget(entry)
                    deleted.add(entry.key)
                    thumbCache.remove(entry.key)
                }
            }
        } finally {
            if (local) localByKey = localByKey - deleted else cameraByKey = cameraByKey - deleted
            _state.update { it.copy(
                deleting = it.deleting - targets.toSet(), failed = it.failed - deleted,
                cameraItems = if (local) it.cameraItems else it.cameraItems.filterNot { e -> e.key in deleted },
                localItems = if (local) it.localItems.filterNot { e -> e.key in deleted } else it.localItems,
                downloaded = it.downloaded - deleted,
                unverified = it.unverified - deleted,
            ) }
            emitMsg("Deleted ${deleted.size} · Failed ${targets.size - deleted.size}")
            reload()
        }
    }

    fun localMp4Files(entries: List<MediaEntry>): List<java.io.File> {
        val files = linkedMapOf<String, java.io.File>()
        entries.filter { it.isLocal && it.complete }.forEach { e ->
            val candidates = e.localPaths
            candidates.forEach { u ->
                val f = localFile(u)
                if (f.isFile && f.extension.equals("mp4", ignoreCase = true)) {
                    files[f.absolutePath] = f
                }
            }
        }
        return files.values.sortedByDescending { it.lastModified() }
    }

    suspend fun exportedGalleryVideos(ctx: Context): List<Pair<String, android.net.Uri>> = withContext(Dispatchers.IO) {
        val out = mutableListOf<Pair<String, android.net.Uri>>()
        try {
            val collection = android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(android.provider.MediaStore.Video.Media._ID, android.provider.MediaStore.Video.Media.DISPLAY_NAME)
            val selection = "${android.provider.MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
            val args = arrayOf("Movies/Insta360Lite%")
            ctx.contentResolver.query(collection, projection, selection, args, "${android.provider.MediaStore.Video.Media.DATE_ADDED} DESC")?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(android.provider.MediaStore.Video.Media._ID)
                val nameIdx = c.getColumnIndexOrThrow(android.provider.MediaStore.Video.Media.DISPLAY_NAME)
                while (c.moveToNext()) {
                    val id = c.getLong(idIdx)
                    val name = c.getString(nameIdx) ?: "video.mp4"
                    out.add(name to android.content.ContentUris.withAppendedId(collection, id))
                }
            }
        } catch (_: Throwable) {}
        out
    }
}
