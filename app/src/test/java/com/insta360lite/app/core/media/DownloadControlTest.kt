package com.insta360lite.app.core.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class DownloadControlTest {
    @Test fun cancelOneItemKeepsTheQueueAndReleasesTheFile() = runBlocking {
        withTimeout(3000L) {
            val queue = DownloadQueue()
            val control = DownloadControl()
            val started = CompletableDeferred<Unit>()
            val released = CompletableDeferred<Unit>()
            queue.add(listOf("video", "photo")) { false }
            val results = async {
                val first = checkNotNull(queue.next())
                val cancelled = SourceAccess.use(setOf("test-camera-original")) {
                    val result = control.run<String>(first) {
                        started.complete(Unit)
                        try { awaitCancellation() } finally { released.complete(Unit) }
                    }
                    check(result == null)
                    true
                }
                queue.finish(first)
                val next = checkNotNull(queue.next())
                val saved = control.run(next) { next }
                queue.finish(next)
                cancelled to saved
            }
            started.await()
            assertFalse(control.cancel("photo"))
            assertTrue(control.cancel("video"))
            assertFalse(control.cancel("video"))
            assertEquals(true to "photo", results.await())
            assertTrue(released.isCompleted)
            assertFalse("test-camera-original" in SourceAccess.busy.value)
            assertFalse(control.cancel("photo"))
            assertNull(queue.active)
        }
    }

    @Test fun parentCancellationStopsTheSessionAndNeverAdvancesTheQueue() = runBlocking {
        withTimeout(3000L) {
            val control = DownloadControl()
            val started = CompletableDeferred<Unit>()
            var advanced = false
            val session = async {
                control.run<Unit>("old") { started.complete(Unit); awaitCancellation() }
                advanced = true
            }
            started.await()
            session.cancelAndJoin()
            assertFalse(advanced)
            assertFalse(control.cancel("old"))
            assertEquals("new", control.run("new") { "new" })
        }
    }

    @Test fun sdkFailuresAreNotMistakenForCancellationByTheUser() = runBlocking {
        val control = DownloadControl()
        for (failure in listOf(CancellationException("SDK stopped"), IllegalStateException("network lost"))) {
            val error = runCatching { control.run<Unit>("item") { throw failure } }.exceptionOrNull()
            assertEquals(failure.javaClass, error?.javaClass)
            assertEquals(failure.message, error?.message)
            assertEquals("saved", control.run("retry") { "saved" })
        }
    }

    @Test fun remainingTimeRoundsUpAndHidesUnreliableEstimates() {
        val p = DownloadProgress(1, 62, 2)
        assertEquals("00:31", p.remainingText)
        assertEquals("1:00:01", p.copy(total = 7202).remainingText)
        assertEquals("", p.copy(total = 0).remainingText)
        assertEquals("", p.copy(bytesPerSecond = 0).remainingText)
        assertEquals("", p.copy(downloaded = 62).remainingText)
        assertEquals("", p.copy(stage = DownloadStage.SAVING).remainingText)
        assertEquals("", p.copy(stage = DownloadStage.CANCELLING).remainingText)
    }
}
