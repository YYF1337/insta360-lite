package com.insta360lite.app.core.media

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.io.OutputStream

/** A pending gallery item must either become a complete, visible file or be rolled back. */
internal suspend fun <T : Any> publishCopy(
    expected: Long,
    insert: () -> T?,
    input: () -> InputStream?,
    output: (T) -> OutputStream?,
    publish: (T) -> Boolean,
    rollback: (T) -> Unit,
): T? {
    if (expected <= 0) return null
    val item = insert() ?: return null
    var committed = false
    try {
        val written = input()?.use { src ->
            output(item)?.use { dest -> src.copyCancellableTo(dest) }
        }
        currentCoroutineContext().ensureActive()
        if (written != expected || !publish(item)) return null
        committed = true
        return item
    } finally {
        if (!committed) runCatching { rollback(item) }
    }
}

internal suspend fun InputStream.copyCancellableTo(dest: OutputStream): Long {
    val buffer = ByteArray(256 * 1024)
    var written = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = read(buffer)
        if (count < 0) return written
        dest.write(buffer, 0, count)
        written += count
    }
}
