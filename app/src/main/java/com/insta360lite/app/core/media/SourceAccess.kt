package com.insta360lite.app.core.media

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Match an editor file:// URI to the same file returned as a path by the SDK. */
internal fun sourceKey(value: String): String {
    if (value.startsWith("content://")) return value
    val file = localFile(value)
    return runCatching { file.canonicalPath }.getOrElse { file.absoluteFile.normalize().path }
}

/** Hold only the files in use. A deletion and a render cannot start on the same input. */
internal object SourceAccess {
    private val _busy = MutableStateFlow(emptySet<String>())
    val busy = _busy.asStateFlow()

    @Synchronized
    private fun acquire(keys: Set<String>): Boolean {
        if (keys.any(_busy.value::contains)) return false
        if (keys.isNotEmpty()) _busy.value += keys
        return true
    }

    @Synchronized
    private fun release(keys: Set<String>) {
        if (keys.isNotEmpty()) _busy.value -= keys
    }

    suspend fun <T : Any> use(keys: Set<String>, block: suspend () -> T): T? {
        if (!acquire(keys)) return null
        return try {
            block()
        } finally {
            release(keys)
        }
    }
}
