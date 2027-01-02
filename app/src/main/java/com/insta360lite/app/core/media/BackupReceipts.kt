package com.insta360lite.app.core.media

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Base64

internal data class BackupStatus(val verified: Set<String>, val unverified: Set<String>)

/**
 * The SDK can estimate sizes for grouped works. Retain the actual file lengths and modification
 * times as one fingerprint per verified download. No media, serial numbers or URLs are stored.
 */
internal class BackupReceipts(private val prefs: SharedPreferences) {
    private data class SessionCopy(val source: String, val parts: List<LocalPart>)
    private val session = mutableMapOf<List<String>, SessionCopy>()

    fun disconnect() = session.clear()

    fun record(camera: MediaEntry, serial: String, checked: CheckedTransfer) {
        if (!checked.verified) return
        session[camera.signature.names] = SessionCopy(camera.key, checked.parts)
        if (serial.isNotBlank()) prefs.edit {
            putString(receiptKey(camera), fingerprint(camera, serial, checked.parts))
        }
    }

    fun forget(local: MediaEntry) {
        session.remove(local.signature.names)
        prefs.edit { remove(receiptKey(local)) }
    }

    suspend fun compare(camera: List<MediaEntry>, local: List<MediaEntry>, serial: String): BackupStatus {
        val recent = session.toMap()
        return withContext(Dispatchers.Default) {
            val verified = hashSetOf<String>()
            val unverified = hashSetOf<String>()
            val byName = local.groupBy { it.signature.names }
            val localNames = local.flatMapTo(hashSetOf()) { it.signature.names }
            val seen = hashSetOf<String>()
            val conflicts = hashSetOf<String>()
            camera.forEach { entry -> entry.signature.names.forEach { if (!seen.add(it)) conflicts.add(it) } }
            for (remote in camera) {
                val names = remote.signature.names
                val conflict = names.any(conflicts::contains)
                if (!conflict && names.none { it in localNames }) continue
                val current = recent[names]
                val copies = byName[names].orEmpty()
                val receipt = prefs.getString(receiptKey(remote), null)
                val match = copies.any { item ->
                    val parts = item.parts ?: return@any false
                    if (!item.complete || (remote.mainBytes > 0 && !remote.signature.matches(item.signature))) return@any false
                    when {
                        current != null -> current.source == remote.key && current.parts == parts
                        receipt != null -> serial.isNotBlank() && receipt == fingerprint(remote, serial, parts)
                        // Without a receipt, a missing timestamp cannot distinguish a namesake.
                        else -> !conflict && remote.creationMs > 0 && remote.creationMs == item.creationMs &&
                            remote.signature.matches(item.signature)
                    }
                }
                if (match) verified.add(remote.key) else unverified.add(remote.key)
            }
            BackupStatus(verified, unverified)
        }
    }

    private fun receiptKey(item: MediaEntry) = digest(item.signature.names.joinToString("\u0000"))

    private fun fingerprint(entry: MediaEntry, serial: String, parts: List<LocalPart>) = digest(buildString {
        append(serial).append('\u0000').append(entry.creationMs).append('\u0000').append(entry.durationMs)
        entry.localPaths.map { it.substringBefore('?') }.sorted().forEach { append('\u0000').append(it) }
        for (part in parts) append('\u0000').append(part.path).append('\u0000').append(part.bytes).append('/').append(part.modified)
    })

    private fun digest(text: String): String = Base64.getEncoder()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))
}
