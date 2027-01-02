package com.insta360lite.app.core.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class FileTransferTest {
    private val data = ByteArray(900_000) { (it % 251).toByte() }
    private val result = ByteArrayOutputStream()
    private var rolledBack = 0
    private var published = 0

    private fun transfer(
        size: Long = data.size.toLong(), open: () -> ByteArrayOutputStream? = { result }, commit: Boolean = true,
    ) = runBlocking {
        publishCopy(size, { "pending" }, { ByteArrayInputStream(data) }, { open() }, { published++; commit }, { rolledBack++ })
    }

    @Test fun burstMetadataSkipsLoadedImagesAndReportsProgress() = runBlocking {
        val loaded = mutableListOf<Int>()
        val progress = mutableListOf<Int>()
        assertTrue(readMetadata(5, { it == 2 }, { loaded.add(it) }) { i, count ->
            assertEquals(5, count)
            progress.add(i)
        })
        assertEquals(listOf(0, 1, 3, 4), loaded)
        assertEquals(listOf(1, 2, 3, 4, 5), progress)
        assertFalse(readMetadata(3, { it == 0 }, { false }))
        assertFalse(readMetadata(0, { true }, { true }))
    }

    @Test fun burstMetadataPropagatesCancellation() {
        val loaded = mutableListOf<Int>()
        assertThrows(CancellationException::class.java) {
            runBlocking {
                readMetadata(10, { false }, { i ->
                    if (i == 3) throw CancellationException()
                    loaded.add(i)
                })
            }
        }
        assertEquals(listOf(0, 1, 2), loaded)
    }

    @Test fun onlyPublishCompleteFiles() {
        assertEquals("pending", transfer())
        assertArrayEquals(data, result.toByteArray())
        assertEquals(1, published)
        assertEquals(0, rolledBack)
    }

    @Test fun emptyInputIsNotInserted() {
        assertNull(transfer(0))
        assertEquals(0, published + rolledBack)
    }

    @Test fun nullStreamOrTruncatedInputRollsBack() {
        assertNull(transfer(open = { null }))
        assertNull(transfer(size = data.size + 1L))
        assertEquals(0, published)
        assertEquals(2, rolledBack)
    }

    @Test fun cancelAndWriteFailuresCleanUpAndPropagate() {
        assertThrows(IOException::class.java) { transfer(open = { throw IOException("no space") }) }
        assertThrows(CancellationException::class.java) { transfer(open = { throw CancellationException() }) }
        assertEquals(2, rolledBack)
    }

    @Test fun rejectedPublicationRollsBack() {
        assertNull(transfer(commit = false))
        assertEquals(1, rolledBack)
    }

    @Test fun portraitAndPanoramaAreEvenAndInsideEncoderLimits() {
        assertEquals(ExportSize(1080, 1920), exportSize(9 to 16, false, 1080, false))
        assertEquals(ExportSize(3840, 2160), exportSize(16 to 9, false, 2160, false))
        assertEquals(ExportSize(3840, 1920), exportSize(9 to 16, true, 2160, false))
        assertEquals(ExportSize(2160, 3840), exportSize(9 to 16, false, 1080, true))
        for (ratio in listOf(16 to 9, 9 to 16, 3 to 4, 4 to 3, 1 to 1)) {
            for (edge in listOf(720, 1080, 2160)) {
                val size = exportSize(ratio, false, edge, false)
                assertTrue(size.width % 2 == 0 && size.height % 2 == 0)
                assertEquals(edge, minOf(size.width, size.height))
            }
        }
    }
}
