package com.insta360lite.app.ui

import android.graphics.Bitmap
import com.arashivision.sdk.media.api.work.IWorkWrapper
import com.arashivision.sdk.media.api.work.WorkWrapper
import com.insta360lite.app.core.media.MediaEntry
import java.lang.reflect.Proxy

/** Synthetic SDK metadata only. Fail if the UI tries to write to a real camera during these tests. */
internal fun testMedia(
    name: String, index: Int, local: Boolean = true, panorama: Boolean = false, thumb: Bitmap? = null,
    transfer: (suspend ((Long, Long) -> Unit) -> Result<List<String>>)? = null,
): MediaEntry {
    val sdk = Proxy.newProxyInstance(IWorkWrapper::class.java.classLoader, arrayOf(IWorkWrapper::class.java)) { _, method, _ ->
        when (method.name) {
            "loadThumbnail" -> thumb
            "getLrvUrls", "getRawUrls" -> emptyArray<String>()
            else -> error("Unexpected media call: ${method.name}")
        }
    } as IWorkWrapper
    val work = object : WorkWrapper(), IWorkWrapper by sdk {
        override fun compareTo(other: WorkWrapper): Int = 0
        override suspend fun download(progressCallback: ((Long, Long) -> Unit)?): Result<List<String>> =
            checkNotNull(transfer)(checkNotNull(progressCallback))
    }
    val video = !name.endsWith(".jpg")
    return MediaEntry(
        key = name, work = work, favoriteId = name, cameraSession = 0, complete = true, isLocal = local,
        isVideo = video, isPhoto = !video, isPanorama = panorama, width = 3840, height = 2160,
        durationMs = 10_000L + index * 1000, sizeBytes = (index + 1) * 9_000_000L,
        creationMs = 1_750_000_000_000L - 86400000L * index, modeTag = "", fileName = name,
    )
}
