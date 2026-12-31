package com.insta360lite.app.core.media

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import com.arashivision.sdk.media.api.work.WorkManager
import com.arashivision.sdk.media.api.work.WorkWrapper
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.sdk.CameraSdk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MediaEntry(
    val key: String,
    val work: WorkWrapper,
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
) {
    val durationText: String get() {
        val sec = durationMs / 1000
        return if (sec >= 3600) "%02d:%02d:%02d".format(sec / 3600, sec % 3600 / 60, sec % 60)
        else "%02d:%02d".format(sec / 60, sec % 60)
    }

    val sizeText: String get() = if (sizeBytes < 100 * 1024 * 1024) "%.1f MB".format(sizeBytes / 1024.0 / 1024.0)
        else "%.2f GB".format(sizeBytes / 1024.0 / 1024.0 / 1024.0)

    val dateText: String get() = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(creationMs))
}

data class DownloadProgress(
    val downloaded: Long,
    val total: Long,
) {
    val fraction: Float get() = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
    val percent: Int get() = (fraction * 100).toInt()
}

data class MediaLibraryState(
    val cameraItems: List<MediaEntry> = emptyList(),
    val localItems: List<MediaEntry> = emptyList(),
    val loadingCamera: Boolean = false,
    val loadingLocal: Boolean = false,
    val downloads: Map<String, DownloadProgress> = emptyMap(),
    val favorites: Set<String> = emptySet(),
    val selectedKeys: Set<String> = emptySet(),
    val filterIndex: Int = 0,
)

object MediaLibrary {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(MediaLibraryState())
    val state: StateFlow<MediaLibraryState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    private var reloadJob: Job? = null
    private val thumbCache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 12).toInt().coerceAtLeast(16 * 1024 * 1024)) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private var inited = false
    private var autoBackupArmed = false

    fun init(ctx: Context) {
        if (inited) return
        inited = true
        val prefs = ctx.getSharedPreferences("insta_lite_media", Context.MODE_PRIVATE)
        _state.update { it.copy(favorites = prefs.getStringSet("favorites", emptySet()) ?: emptySet()) }
        CameraSdk.addConnectedHook {
            scope.launch {
                reloadJob?.cancel()
                val job = scope.launch { reloadNow() }
                reloadJob = job
                job.join()
                maybeAutoDownloadAll()
            }
        }
        scope.launch {
            CameraSdk.state.collect { st ->
                if (!st.connected) {
                    _state.update { it.copy(cameraItems = emptyList(), loadingCamera = false) }
                }
            }
        }
    }

    fun cachedThumb(key: String): Bitmap? = thumbCache.get(key)

    suspend fun loadThumb(entry: MediaEntry): Bitmap? {
        val ck = entry.key
        thumbCache.get(ck)?.let { return it }
        val bmp = withContext(Dispatchers.IO) {
            runCatching { entry.work.loadThumbnail(0) }.getOrNull()
        }
        if (bmp != null) thumbCache.put(ck, bmp)
        return bmp
    }

    fun reload() {
        reloadJob?.cancel()
        reloadJob = scope.launch { reloadNow() }
    }

    private suspend fun reloadNow() {
        // Coalesce rapid consecutive reload calls instead of cancelling mid-IO work.
        kotlinx.coroutines.delay(180L)
        val connected = CameraSdk.state.value.connected
        _state.update { it.copy(loadingCamera = connected, loadingLocal = true) }
        if (connected && CameraSdk.state.value.connected) {
            try {
                val res = withContext(Dispatchers.IO) { WorkManager.getAllCameraWorks() }
                res.onSuccess { works ->
                    _state.update { it.copy(cameraItems = works.map { w -> toEntry(w) }.sortedByDescending { it.creationMs }) }
                }.onFailure { t ->
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    android.util.Log.w("MediaLibrary", "camera media list failed (silent): ${t.message}")
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                android.util.Log.w("MediaLibrary", "camera media list error (silent): ${t.message}")
            }
        } else {
            _state.update { it.copy(cameraItems = emptyList()) }
        }
        try {
            val local = withContext(Dispatchers.IO) { WorkManager.getAllLocalWorks() }
            _state.update { it.copy(localItems = local.map { w -> toEntry(w) }.sortedByDescending { it.creationMs }) }
        } catch (t: Throwable) {
            // Background library refresh failures never surface as user-facing error toasts.
            if (t is kotlinx.coroutines.CancellationException) throw t
            android.util.Log.w("MediaLibrary", "local media scan error (silent): ${t.message}")
        }
        _state.update { it.copy(loadingCamera = false, loadingLocal = false) }
    }

    private suspend fun emitMsg(msg: String) { _messages.emit(msg) }

    private fun toEntry(w: WorkWrapper): MediaEntry {
        val url0 = runCatching { w.mainUrls.firstOrNull() }.getOrNull() ?: ""
        val urls = runCatching { w.mainUrls.toList() }.getOrDefault(emptyList())
        return MediaEntry(
            key = runCatching { w.getIdenticalKey() }.getOrDefault(url0),
            work = w,
            isLocal = w.isLocalFile(),
            isVideo = w.isVideo(),
            isPhoto = w.isPhoto(),
            isPanorama = w.isPanoramaFile(),
            width = w.getWidth(0),
            height = w.getHeight(0),
            durationMs = w.getDurationInMs(0),
            sizeBytes = w.getFileSize(),
            creationMs = w.getCreationTime(),
            modeTag = modeTag(w),
            fileName = url0.substringAfterLast('/', "media"),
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
        val ctx = CameraSdk.appContext() ?: return
        val cur = _state.value.favorites.toMutableSet()
        if (!cur.add(key)) cur.remove(key)
        _state.update { it.copy(favorites = cur) }
        ctx.getSharedPreferences("insta_lite_media", Context.MODE_PRIVATE).edit().putStringSet("favorites", cur).apply()
    }

    fun isFavorite(key: String): Boolean = key in _state.value.favorites

    fun toggleSelect(key: String) {
        _state.update {
            val s = it.selectedKeys.toMutableSet()
            if (!s.add(key)) s.remove(key)
            it.copy(selectedKeys = s)
        }
    }

    fun clearSelection() { _state.update { it.copy(selectedKeys = emptySet()) } }

    fun toggleSelectAllInView(topTab: Int) {
        val raw = if (topTab == 0) _state.value.cameraItems else _state.value.localItems
        val filtered = applyFilters(raw, _state.value.filterIndex)
        if (filtered.isEmpty()) return
        _state.update { it.copy(selectedKeys = filtered.map { e -> e.key }.toSet()) }
    }

    fun setFilter(idx: Int) { _state.update { it.copy(filterIndex = idx) } }

    fun applyFilters(items: List<MediaEntry>, filterIdx: Int): List<MediaEntry> = items.filter { e ->
        when (filterIdx) {
            1 -> e.isPanorama
            2 -> e.key in _state.value.favorites
            3 -> e.isVideo
            4 -> e.isPhoto
            else -> true
        }
    }

    fun findEntry(key: String): MediaEntry? =
        (_state.value.cameraItems + _state.value.localItems).firstOrNull { it.key == key }

    fun isDownloaded(entry: MediaEntry): Boolean {
        if (entry.isLocal) return true
        return _state.value.localItems.any { local ->
            local.fileName == entry.fileName &&
                (entry.sizeBytes <= 0L || local.sizeBytes == entry.sizeBytes) &&
                run {
                    val paths = local.localPaths + runCatching { local.work.allUrls.toList() }.getOrDefault(emptyList())
                    val candidates = paths.filter { it.isNotBlank() }
                    candidates.isEmpty() || candidates.any { p -> java.io.File(p.removePrefix("file://")).isFile }
                }
        }
    }

    fun download(entry: MediaEntry) = download(entry.key)

    fun download(key: String) {
        val entry = findEntry(key) ?: return
        if (entry.isLocal) { scope.launch { emitMsg("Already downloaded") }; return }
        if (_state.value.downloads.containsKey(key)) return
        scope.launch {
            _state.update { it.copy(downloads = it.downloads + (key to DownloadProgress(0L, entry.sizeBytes.coerceAtLeast(1)))) }
            emitMsg("Downloading ${entry.fileName}…")
            runCatching {
                entry.work.download { a: Long, b: Long ->
                    // SDK callback: first = total, second = downloaded bytes (matches official SDKDemo)
                    val total = a.coerceAtLeast(b)
                    val downloaded = b
                    _state.update { st ->
                        st.copy(downloads = st.downloads + (key to DownloadProgress(downloaded, total)))
                    }
                }
            }.onSuccess { res ->
                _state.update { st -> st.copy(downloads = st.downloads - key, selectedKeys = st.selectedKeys - key) }
                if (res.isSuccess) {
                    emitMsg("Downloaded ${entry.fileName}")
                    saveMp4ToGallery(res.getOrNull().orEmpty(), entry)
                    reload()
                } else {
                    emitMsg("Download failed: ${res.exceptionOrNull()?.message}")
                }
            }.onFailure { t ->
                _state.update { st -> st.copy(downloads = st.downloads - key) }
                emitMsg("Download failed: ${t.message}")
            }
        }
    }

    private suspend fun saveMp4ToGallery(paths: List<String>, entry: MediaEntry) {
        if (CameraSdk.appContext() == null) return
        withContext(Dispatchers.IO) {
            paths.forEach { p ->
                try {
                    val f = java.io.File(p.removePrefix("file://"))
                    if (f.exists() && (f.name.endsWith(".mp4") || f.name.endsWith(".jpg"))) {
                        val mime = if (f.name.endsWith(".mp4")) "video/mp4" else "image/jpeg"
                        val dir = if (f.name.endsWith(".mp4")) "Movies/Insta360Lite" else "Pictures/Insta360Lite"
                        MediaStoreUtils.saveToGallery(CameraSdk.appContext()!!, f, dir, f.name, mime)
                    }
                } catch (_: Throwable) {}
            }
        }
    }

    fun downloadAllFiltered(filterIdx: Int) {
        val items = applyFilters(_state.value.cameraItems, filterIdx).filter { !isDownloaded(it) }
        if (items.isEmpty()) {
            scope.launch { emitMsg("No new camera files to download") }
            return
        }
        items.forEach { download(it.key) }
    }

    private suspend fun maybeAutoDownloadAll() {
        val ctx = CameraSdk.appContext() ?: return
        if (!SettingsPrefs.state.value.autoDownloadOnConnect) return
        val items = _state.value.cameraItems.filter { !isDownloaded(it) }
        if (items.isNotEmpty()) {
            emitMsg("Auto backup: downloading ${items.size} new file(s)…")
            items.forEach { download(it.key) }
        }
    }

    fun delete(key: String) = delete(listOf(key))

    fun delete(keys: List<String>) {
        val list = keys.mapNotNull { findEntry(it) }
        if (list.isEmpty()) return
        scope.launch {
            list.forEach { e ->
                val r = e.work.delete()
                if (r.isFailure) emitMsg("Delete failed: ${r.exceptionOrNull()?.message}")
            }
            clearSelection()
            emitMsg("Deleted ${list.size} item(s)")
            reload()
        }
    }

    fun localMp4Files(entries: List<MediaEntry>): List<java.io.File> {
        val files = linkedMapOf<String, java.io.File>()
        entries.forEach { e ->
            val candidates = e.localPaths + runCatching { e.work.allUrls.toList() }.getOrDefault(emptyList())
            candidates.forEach { u ->
                val p = u.removePrefix("file://")
                val f = java.io.File(p)
                if (f.exists() && f.isFile && (p.endsWith(".mp4") || p.endsWith(".MP4"))) {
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
