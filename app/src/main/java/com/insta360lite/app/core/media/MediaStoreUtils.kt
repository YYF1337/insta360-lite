package com.insta360lite.app.core.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

object MediaStoreUtils {
    /** Save a local file into public Pictures or Movies so system gallery can see it; returns content Uri. */
    fun saveToGallery(ctx: Context, src: File, relativeDir: String, displayName: String, mimeType: String): Uri? {
        if (!src.exists() || src.length() == 0L) return null
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val isVideo = mimeType.startsWith("video")
                val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val resolver = ctx.contentResolver
                val uri = resolver.insert(collection, values) ?: return null
                resolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } else {
                val base = if (mimeType.startsWith("video")) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
                val dir = File(Environment.getExternalStoragePublicDirectory(base), relativeDir.substringAfterLast('/'))
                dir.mkdirs()
                val dest = File(dir, displayName)
                src.copyTo(dest, overwrite = true)
                Uri.fromFile(dest)
            }
        } catch (t: Throwable) {
            t.printStackTrace()
            null
        }
    }

    fun isGalleryVideo(ctx: Context, uri: Uri): Boolean {
        return try {
            val mime = ctx.contentResolver.getType(uri) ?: ""
            if (mime.startsWith("video/")) return true
            ctx.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0).orEmpty().lowercase()
                    name.endsWith(".mp4") || name.endsWith(".mov") || name.endsWith(".mkv")
                } else false
            } ?: false
        } catch (t: Throwable) { false }
    }

    /** Copy SAF uri into app cache and return local File (for Transformer / firmware upload). */
    fun copyUriToCache(ctx: Context, uri: Uri, prefix: String, defaultExt: String): File? {
        return try {
            val name = run {
                var n: String? = null
                ctx.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) n = c.getString(0)
                }
                n
            } ?: "$prefix-${System.currentTimeMillis()}$defaultExt"
            val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val dir = File(ctx.cacheDir, "imports").apply { mkdirs() }
            val outFile = File(dir, "${System.currentTimeMillis()}_$safe")
            ctx.contentResolver.openInputStream(uri)?.use { input -> outFile.outputStream().use { input.copyTo(it) } } ?: return null
            outFile
        } catch (t: Throwable) {
            null
        }
    }

    fun guessMime(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".mp4") -> "video/mp4"
            lower.endsWith(".mov") -> "video/quicktime"
            lower.endsWith(".insv") -> "video/mp4"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".png") -> "image/png"
            else -> "application/octet-stream"
        }
    }
}
