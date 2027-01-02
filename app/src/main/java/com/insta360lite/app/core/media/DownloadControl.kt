package com.insta360lite.app.core.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope

/** Accessed by the main-thread queue. Cancelling one SDK request must not cancel the queue. */
internal class DownloadControl {
    private class Request(val key: String, val job: Job) {
        var cancelled = false
    }

    private var current: Request? = null

    fun cancel(key: String): Boolean {
        val request = current?.takeIf { it.key == key && !it.cancelled && it.job.isActive } ?: return false
        request.cancelled = true
        request.job.cancel()
        return true
    }

    /** Only an explicit user cancellation returns null. SDK failures and disconnects propagate. */
    suspend fun <T : Any> run(key: String, transfer: suspend () -> T): T? = supervisorScope {
        check(current == null)
        val task = async(start = CoroutineStart.LAZY) { transfer() }
        val request = Request(key, task)
        current = request
        try {
            task.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (!request.cancelled) throw e
            null
        } finally {
            current = null
        }
    }
}
