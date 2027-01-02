package com.insta360lite.app.core.media

import androidx.core.content.edit
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object MediaStoreUtils {
    suspend fun saveToGallery(ctx: Context, src: File, relativeDir: String, displayName: String, mimeType: String): Uri? =
        withContext(Dispatchers.IO) {
            val collection = if (mimeType.startsWith("video/")) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = ctx.contentResolver
            try {
                publishCopy(
                    expected = src.length(),
                    insert = { resolver.insert(collection, values) },
                    input = { src.inputStream() },
                    output = { resolver.openOutputStream(it) },
                    publish = {
                        val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                        resolver.update(it, ready, null, null) == 1
                    },
                    rollback = { resolver.delete(it, null, null) },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }

    fun displayName(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun editorPrefs(ctx: Context) = ctx.getSharedPreferences("insta_lite_drafts", Context.MODE_PRIVATE)
    private const val GRANTS = "editor_owned_grants"
    private val grantsLock = Any()

    fun releaseUnusedEditorGrants(ctx: Context, inUse: Set<String>, before: Long) = synchronized(grantsLock) {
        val prefs = editorPrefs(ctx)
        val owned = prefs.getStringSet(GRANTS, emptySet()).orEmpty().toMutableSet()
        val grants = ctx.contentResolver.persistedUriPermissions.associateBy { it.uri.toString() }
        owned.removeAll { key ->
            val grant = grants[key] ?: return@removeAll true
            if (!grant.isReadPermission || grant.persistedTime !in 1 until before || key in inUse) return@removeAll false
            runCatching { ctx.contentResolver.releasePersistableUriPermission(grant.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.isSuccess
        }
        prefs.edit { putStringSet(GRANTS, owned) }
    }

    /** Keep a document grant instead of duplicating camera-sized videos when the provider supports it. */
    suspend fun editSource(ctx: Context, uri: Uri): Uri? {
        val retained = runCatching {
            synchronized(grantsLock) {
                val alreadyGranted = ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
                if (!alreadyGranted) {
                    ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    val prefs = editorPrefs(ctx)
                    val owned = prefs.getStringSet(GRANTS, emptySet()).orEmpty() + uri.toString()
                    prefs.edit { putStringSet(GRANTS, owned) }
                }
            }
        }.isSuccess
        if (retained) return uri
        return copyDocument(ctx, uri, File(ctx.filesDir, "editor_sources"), "clip_", ".mp4")?.let { Uri.fromFile(it) }
    }

    suspend fun copyUriToCache(ctx: Context, uri: Uri, prefix: String, defaultExt: String): File? {
        val name = displayName(ctx, uri) ?: return null
        if (!name.endsWith(defaultExt, ignoreCase = true)) return null
        return copyDocument(ctx, uri, File(ctx.cacheDir, "imports"), prefix, defaultExt)
    }

    private suspend fun copyDocument(ctx: Context, uri: Uri, dir: File, prefix: String, ext: String): File? {
        var temp: File? = null
        var copied = false
        try {
            dir.mkdirs()
            val file = File.createTempFile(prefix, ext, dir)
            temp = file
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { input ->
                file.outputStream().use { input.copyCancellableTo(it) }
            } ?: return null
            if (bytes <= 0) return null
            copied = true
            return file
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        } finally {
            if (!copied) temp?.delete()
        }
    }
}
