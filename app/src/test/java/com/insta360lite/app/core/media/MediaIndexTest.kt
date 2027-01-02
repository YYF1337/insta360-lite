package com.insta360lite.app.core.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MediaIndexTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun localAndDifferentCameraSessionsNeverShareAnActionKey() {
        val local = mediaKey(true, 1, "same", "VID.mp4")
        val first = mediaKey(false, 1, "same", "VID.mp4")
        val second = mediaKey(false, 2, "same", "VID.mp4")
        assertEquals(3, setOf(local, first, second).size)
        assertEquals(local, mediaKey(true, 2, "same", "VID.mp4"))
        assertNotEquals(local, mediaKey(true, 1, "same", "other/VID.mp4"))
    }

    @Test fun aMissingOrEmptyLensFileIsNotABackup() {
        val front = temp.newFile("00.insv").apply { writeText("front") }
        val rear = temp.newFile("10.insv")
        val files = listOf(front.absolutePath, rear.absolutePath)
        assertFalse(completeMedia(files))
        rear.writeText("back")
        assertTrue(completeMedia(files))
        assertFalse(completeMedia(files + "${temp.root}/missing"))
        assertFalse(completeMedia(emptyList()))
    }

    @Test fun downloadsVerifyOneFilePerLensAndDoNotPublishProxies() {
        val signature = MediaSignature.from(listOf("/cam/00.mp4", "/cam/10.mp4?wifi"), 0)
        val front = temp.newFile("00.mp4").apply { writeText("front") }
        val rear = temp.newFile("10.mp4").apply { writeText("rear") }
        val proxy = temp.newFile("preview.mp4").apply { writeText("proxy") }
        val duplicate = temp.newFolder("backup").resolve("00.mp4").apply { writeText("front") }
        val paths = listOf(front.absolutePath, rear.absolutePath)
        assertEquals(paths, signature.downloadedMainFiles(paths.reversed() + proxy.absolutePath))
        assertNull(signature.downloadedMainFiles(listOf(front.absolutePath, duplicate.absolutePath)))
        assertNull(signature.downloadedMainFiles(paths + duplicate.absolutePath))
        assertNull(signature.downloadedMainFiles(listOf(front.absolutePath, proxy.absolutePath)))
        assertFalse(completeMedia(listOf(front.absolutePath, front.toURI().toString())))
        assertTrue(completeMedia(listOf(temp.newFile("test file.jpg").apply { writeText("jpg") }.toURI().toString())))
        assertFalse(completeMedia(listOf("missing.mp4")))
    }

    @Test fun matchingUsesEveryMainFileAndKnownSizes() {
        val remote = MediaSignature.from(listOf("http://camera/V_00.insv", "/V_10.insv?ts=1"), 222)
        val paths = listOf("/local/v_10.INSV", "/local/v_00.insv")
        assertTrue(remote.matches(MediaSignature.from(paths, 222)))
        assertFalse(remote.matches(MediaSignature.from(paths, 123)))
        assertFalse(remote.matches(MediaSignature.from(paths.take(1), 222)))
        assertFalse(remote.matches(MediaSignature.from(listOf("v_00.insv","other.insv"), 222)))
    }

    @Test fun truncatedOrOversizedFileCannotPassAnExactMainByteCount() {
        val file = temp.newFile("VID.mp4").apply { writeBytes(byteArrayOf(1)) }
        val remote = MediaSignature.from(listOf("/cam/VID.mp4"), 17_000_000)
        val paths = listOf(file.absolutePath)
        assertNull(remote.downloadedMainFiles(paths))
        assertNull(remote.checkTransfer(paths, emptyList(), 1, 1))
        assertNull(MediaSignature.from(paths, 1).checkTransfer(paths, emptyList(), 20, 20))
        file.writeText("1234")
        assertNull(MediaSignature.from(paths, 2).downloadedMainFiles(paths))
        assertTrue(MediaSignature.from(paths, 4).checkTransfer(paths, emptyList(), -1, 0)!!.verified)
    }

    @Test fun unknownLengthsNeverMatchByNameAlone() {
        val known = MediaSignature.from(listOf("http://camera/VID.mp4?session"), 123L)
        val unknown = MediaSignature.from(listOf("/another/VID.mp4"), 0L)
        assertFalse(known.matches(unknown))
        assertFalse(unknown.matches(known))
        assertFalse(unknown.matches(unknown))
        assertFalse(MediaSignature.from(emptyList(), 1).matches(MediaSignature.from(emptyList(), 1)))
    }

    @Test fun finalTransferCountIncludesProxiesButGalleryGetsOnlyOriginals() {
        val front = temp.newFile("A.mp4").apply { writeText("front") }
        val back = temp.newFile("B.mp4").apply { writeText("back") }
        val proxy = temp.newFile("LRV.mp4").apply { writeText("12") }
        val paths = listOf(front.absolutePath, back.absolutePath)
        val group = MediaSignature.from(paths, 0)
        val proxyUrls = listOf("/camera/LRV.mp4")
        val all = paths.reversed() + proxy.absolutePath
        val result = group.checkTransfer(all, proxyUrls, 11, 11)!!
        assertTrue(result.verified)
        assertEquals(paths, result.mainPaths)
        assertEquals(listOf(5L, 4L), result.parts.map { it.bytes })
        assertNull(group.checkTransfer(all, proxyUrls, 12, 12))
        assertNull(group.checkTransfer(all.drop(1), proxyUrls, 6, 6))
        assertFalse(group.checkTransfer(all, proxyUrls, 11, 8)!!.verified)
        assertFalse(group.checkTransfer(paths, proxyUrls, 9, 9)!!.verified)
        assertFalse(group.checkTransfer(paths, emptyList(), 0, 0)!!.verified)
        assertTrue(MediaSignature.from(paths, 9).checkTransfer(all, proxyUrls, 11, 11)!!.verified)
        assertTrue(MediaSignature.from(paths, 9).checkTransfer(paths, proxyUrls, 0, 0)!!.verified)
    }

    @Test fun rawCompanionCountsTowardsTransferButIsNotPublishedAsTheJpeg() {
        val photo = temp.newFile("photo.jpg").apply { writeText("jpeg") }
        val raw = temp.newFile("photo.dng").apply { writeText("dng") }
        val photos = listOf(photo.path)
        val files = photos + raw.path
        val signature = MediaSignature.from(photos, 0L)
        val companions = listOf("camera/photo.dng")
        val complete = signature.checkTransfer(files, companions, 7, 7)!!
        assertTrue(complete.verified)
        assertEquals(photos, complete.mainPaths)
        assertFalse(signature.checkTransfer(photos, companions, 4, 4)!!.verified)
        assertNull(signature.checkTransfer(files, companions, 8, 8))
    }

    @Test fun nestedAccessProtectsSharedLensesAndReleasesOnCancellation() = runBlocking {
        val main = temp.newFile("test clip.mp4")
        val fileKey = sourceKey(main.absolutePath)
        val uriKey = sourceKey(main.toURI().toString())
        val other = sourceKey(temp.newFile("other.mp4").absolutePath)
        assertEquals(fileKey, uriKey)
        assertEquals(fileKey, sourceKey(temp.root.resolve("./test clip.mp4").path))
        assertNotEquals(fileKey, sourceKey("content://example/test%20clip.mp4"))
        try {
            SourceAccess.use(setOf(fileKey)) {
                assertNull(SourceAccess.use(setOf(uriKey, other)) { true })
                assertEquals(true, SourceAccess.use(setOf(other)) { true })
                assertEquals(setOf(fileKey), SourceAccess.busy.value)
                throw CancellationException("test")
            }
            fail("Cancellation must be propagated")
        } catch (_: CancellationException) {
            assertTrue(SourceAccess.busy.value.isEmpty())
        }
        assertEquals(true, SourceAccess.use(setOf(uriKey)) { true })
        assertTrue(SourceAccess.busy.value.isEmpty())
    }

    @Test fun selectingAllAgainClearsOnlyVisibleSelection() {
        val visible = setOf("1", "2")
        assertEquals(visible, nextSelection(visible, setOf("1", "3")))
        assertTrue(nextSelection(visible, visible).isEmpty())
    }

    @Test fun progressSupportsUnknownSizeAndSlowOrFastLinks() {
        assertEquals("1.0 MB", DownloadProgress(1_048_576, 0).label)
        assertEquals("50%  ·  256 KB/s", DownloadProgress(350, 700, 262144).label)
        assertEquals("99%  ·  2.5 MB/s", DownloadProgress(12, 10, 2_621_440).label)
        assertEquals(99, DownloadProgress(10, 10).percent)
    }

    @Test fun rescanCannotTurnAnAutomaticDownloadIntoAnOverwrite() {
        val q = DownloadQueue()
        val state = MediaLibraryState(unverified = setOf("normal", "reviewed"))
        q.add(listOf("normal", "reviewed"), reviewed = setOf("reviewed")) { false }
        assertEquals("normal", q.next())
        assertFalse(state.canDownload("normal", q.replacementConfirmed))
        q.finish("normal")
        assertEquals("reviewed", q.next())
        assertTrue(state.canDownload("reviewed", q.replacementConfirmed))
        assertFalse(state.copy(deleting = setOf("reviewed")).canDownload("reviewed", q.replacementConfirmed))
        q.finish("reviewed")
        assertFalse(q.replacementConfirmed)
        q.add(listOf("reviewed"), reviewed = setOf("reviewed")) { false }
        q.cancelPending()
        q.add(listOf("reviewed")) { false }
        assertEquals("reviewed", q.next())
        assertFalse(q.replacementConfirmed)
    }

    @Test fun queueKeepsOrderAndIgnoresDuplicates() {
        val q = DownloadQueue()
        assertEquals(3, q.add(listOf("a", "c", "a", "b", "invalid")) { it == "invalid" })
        assertEquals("a", q.next())
        assertEquals(0, q.add(listOf("a", "b")) { false })
        assertThrows(IllegalStateException::class.java) { q.next() }
        q.finish("a")
        assertEquals("c", q.next())
        q.finish("c")
        assertEquals("b", q.next())
        q.finish("b")
        assertNull(q.next())
    }

    @Test fun cancelPendingDoesNotStopActiveTransferAndResetClearsSession() {
        val q = DownloadQueue()
        q.add(listOf("a", "b", "c")) { false }
        q.next()
        q.cancelPending("b")
        assertEquals(setOf("c"), q.queued)
        q.cancelPending()
        assertEquals("a", q.active)
        q.reset()
        assertNull(q.active)
        assertTrue(q.queued.isEmpty())
    }
}
