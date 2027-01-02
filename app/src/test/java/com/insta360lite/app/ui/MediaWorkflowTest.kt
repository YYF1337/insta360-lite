package com.insta360lite.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import com.insta360lite.app.core.i18n.LocalIsZh
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.arashivision.sdk.camera.core.model.FunctionMode
import com.arashivision.sdk.camera.core.model.photography.RecordResolution
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.core.edit.*
import com.insta360lite.app.core.media.*
import com.insta360lite.app.core.sdk.CameraSdk
import com.insta360lite.app.core.sdk.CaptureUiState
import com.insta360lite.app.core.sdk.DeviceStatus
import com.insta360lite.app.ui.screens.AlbumContent
import com.insta360lite.app.ui.screens.CaptureControls
import com.insta360lite.app.ui.screens.DownloadQueueSheet
import com.insta360lite.app.ui.screens.DraftsScreen
import com.insta360lite.app.ui.screens.EditorScreen
import com.insta360lite.app.ui.screens.MediaDetailScreen
import com.insta360lite.app.ui.screens.rememberMediaThumbnail
import com.insta360lite.app.ui.theme.Insta360LiteTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real Compose controls with temporary files and no native camera, playback, or write commands. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MediaWorkflowTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()

    @Before fun setup() {
        SettingsPrefs.init(rule.activity.application)
        // Robolectric swaps Application instances between tests but retains the engine singleton.
        // Bind each test to its own draft preferences, even when the entire suite runs together.
        VideoEditEngine.javaClass.getDeclaredField("app").apply { isAccessible = true }.set(VideoEditEngine, null)
        VideoEditEngine.init(rule.activity.application)
    }

    @After fun resetFixtures() {
        // Robolectric reuses singletons across test classes. Keep synthetic clips out of the home feed.
        catalog(emptyList())
        state<VideoExportUiState>(VideoEditEngine, "_exportState").value = VideoExportUiState()
        VideoEditEngine.newProject()
    }

    // Inject SDK scan results only in the test process. No test-only hooks in the APP.
    @Suppress("UNCHECKED_CAST")
    private fun <T> state(owner: Any, name: String) =
        owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner) as MutableStateFlow<T>

    private fun catalog(items: List<MediaEntry>, loading: Boolean = false, error: Boolean = false) {
        MediaLibrary.javaClass.getDeclaredField("localByKey").apply { isAccessible = true }
            .set(MediaLibrary, items.associateBy { it.key })
        state<MediaLibraryState>(MediaLibrary, "_state").value =
            MediaLibraryState(localItems = items, loadingLocal = loading, localError = error)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun smallPhoneCanRemoveOneOrAllWaitingItemsAndCancelOnlyTheActiveTransfer() {
        val names = listOf("VID_20260101_112233_00_001.insv", "IMG_02.jpg", "IMG_03.jpg", "IMG_04.jpg")
        val files = names.mapIndexed { i, name -> testMedia(name, i, local = false) }
        val first = names.first()
        val library = mutableStateOf(MediaLibraryState(cameraItems = files,
            downloads = mapOf(first to DownloadProgress(1_048_576L, 0)), queued = names.drop(1).toSet()))
        var cancelled: String? = null
        rule.setContent { CompositionLocalProvider(LocalIsZh provides true) {
            Insta360LiteTheme(darkTheme = true) {
                DownloadQueueSheet(library.value, {}, cancelActive = { cancelled = it }, cancelQueued = { key ->
                    library.value = library.value.copy(queued = if (key == null) emptySet() else library.value.queued - key)
                })
            }
        } }
        rule.onNodeWithText("1.0 MB").assertIsDisplayed()
        rule.onNodeWithText("%", substring = true).assertDoesNotExist()
        rule.onNodeWithText("预计剩余", substring = true).assertDoesNotExist()
        fun update(p: DownloadProgress) = rule.runOnIdle {
            library.value = library.value.copy(downloads = mapOf(first to p))
        }
        val progress = DownloadProgress(10_485_760, 41_943_040, 1_048_576)
        update(progress)
        rule.onNodeWithText("25%  ·  1.0 MB/s").assertIsDisplayed()
        rule.onNodeWithText("预计剩余  00:30").assertIsDisplayed()
        rule.snapshot("queue-small-zh", dialog = true)
        rule.onNodeWithContentDescription("移出队列 IMG_03.jpg").performScrollTo().performClick()
        rule.onNodeWithText("IMG_03.jpg").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("IMG_02.jpg", "IMG_04.jpg"), library.value.queued.toList()) }
        rule.onNodeWithText("取消全部排队").performClick()
        rule.onNodeWithText("取消全部排队").assertDoesNotExist()
        rule.runOnIdle { assertNull(cancelled) }
        rule.onNodeWithText("取消下载").performClick()
        rule.runOnIdle { assertEquals(first, cancelled) }
        update(progress.copy(stage = DownloadStage.CANCELLING))
        rule.onNodeWithText("正在取消…").assertIsDisplayed()
        rule.onNodeWithText("取消下载").assertDoesNotExist()
        update(progress.copy(stage = DownloadStage.SAVING))
        rule.onNodeWithText("正在保存到系统相册…").assertIsDisplayed()
        rule.onNodeWithText("取消下载").assertDoesNotExist()
        rule.onNodeWithText("预计剩余", substring = true).assertDoesNotExist()
    }

    @Test fun cancellationInTheSheetAdvancesTheRealQueueAndRejectsLateProgressOnRetry() {
        val settings = SettingsPrefs.state.value
        val camera = state<DeviceStatus>(CameraSdk, "_state")
        val originalCamera = camera.value
        val catalog = state<MediaLibraryState>(MediaLibrary, "_state")
        val index = MediaLibrary.javaClass.getDeclaredField("cameraByKey").apply { isAccessible = true }
        val previousIndex = index.get(MediaLibrary)
        val receipts = MediaLibrary.javaClass.getDeclaredField("receipts").apply { isAccessible = true }
        val previousReceipts = receipts.get(MediaLibrary)
        val prefs = rule.activity.getSharedPreferences("queue-test", Context.MODE_PRIVATE)
        val cancelled = CompletableDeferred<Unit>()
        val ready = CompletableDeferred<(Long, Long) -> Unit>()
        val retry = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = temp.newFile("first.mp4").apply { writeText("video") }
        val next = temp.newFile("next.jpg").apply { writeText("photo") }
        val skipped = temp.newFile("skipped.jpg")
        var calls = 0
        // IO resumes the real queue on Android’s main looper, which is paused under Robolectric.
        fun awaitQueueIdle() = rule.waitUntil(5000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            catalog.value.pendingCount == 0
        }
        fun remote(name: String, block: suspend ((Long, Long) -> Unit) -> Result<List<String>>) =
            testMedia(name, 0, local = false, transfer = block)
                .copy(localPaths = listOf("/cam/$name"), cameraSession = CameraSdk.sessionId)
        val list = listOf(
            remote(first.name) { report ->
                if (++calls == 1) {
                    report(5, 2)
                    ready.complete(report)
                    try { awaitCancellation() } finally { cancelled.complete(Unit) }
                }
                report(5, 1)
                retry.complete(Unit)
                release.await()
                report(5, 5)
                Result.success(listOf(first.path))
            },
            remote(skipped.name) { error("Removed item must never start") },
            remote(next.name) { report ->
                check(cancelled.isCompleted)
                report(5, 5)
                Result.success(listOf(next.path))
            },
        )
        try {
            SettingsPrefs.update { it.copy(copyDownloadsToGallery = false) }
            receipts.set(MediaLibrary, BackupReceipts(prefs))
            index.set(MediaLibrary, list.associateBy { it.key })
            camera.value = DeviceStatus(connected = true, shortName = "X5", serialNumber = "test")
            catalog.value = MediaLibraryState(cameraItems = list)
            rule.setContent { Insta360LiteTheme { AppRoot() } }
            rule.onNodeWithText("Album").performClick()
            rule.onNodeWithContentDescription("Select items").performClick()
            rule.onNodeWithText("Select all").performClick()
            rule.onNodeWithText("Download (3)").performClick()
            rule.onNodeWithText("3 selected").assertDoesNotExist()
            rule.waitUntil(5000) { ready.isCompleted }
            rule.onNodeWithText("View queue").performClick()
            rule.onNodeWithContentDescription("Remove from queue " + skipped.name).performClick()
            assertEquals(setOf(next.name), catalog.value.queued)
            rule.onNodeWithText("Cancel download").performClick()
            assertTrue(cancelled.isCompleted || catalog.value.downloads[first.name]?.stage == DownloadStage.CANCELLING)
            awaitQueueIdle()
            rule.onNodeWithText("View queue").assertDoesNotExist()
            assertTrue(org.robolectric.shadows.ShadowToast.showedToast("Download cancelled"))
            assertEquals(setOf(next.name), catalog.value.downloaded)
            assertTrue(catalog.value.failed.isEmpty())
            assertTrue(cancelled.isCompleted)
            rule.runOnIdle { assertEquals(1, MediaLibrary.enqueue(listOf(first.name))) }
            rule.waitUntil(5000) { retry.isCompleted }
            runBlocking { ready.await().invoke(5, 5) }
            assertEquals(1L, catalog.value.downloads.getValue(first.name).downloaded)
            release.complete(Unit)
            awaitQueueIdle()
            assertEquals(setOf(first.name, next.name), catalog.value.downloaded)
            assertTrue(catalog.value.failed.isEmpty())
            assertTrue(catalog.value.unverified.isEmpty())
            assertEquals(2, calls)
        } finally {
            release.complete(Unit)
            rule.runOnIdle {
                MediaLibrary.cancelPending()
                catalog.value.downloads.keys.forEach(MediaLibrary::cancelDownload)
            }
            awaitQueueIdle()
            camera.value = originalCamera
            index.set(MediaLibrary, previousIndex)
            receipts.set(MediaLibrary, previousReceipts)
            SettingsPrefs.update { settings }
        }
    }

    @Test fun albumKeepsSeparateDownloadAndCameraOrderingWhenTheClockResets() {
        val shotLast = testMedia("Shot-last.mp4", 0).copy(parts = listOf(LocalPart("/a", 300L, 1_760_000_000_000L)))
        val savedLast = testMedia("Saved-last.mp4", 30).copy(parts = listOf(LocalPart("/b", 300L, 1_780_000_000_000L)))
        val incomplete = testMedia("Broken.mp4", 0).copy(complete = false)
        assertTrue(savedLast.savedAtMs > shotLast.savedAtMs)
        assertEquals(shotLast.creationMs, shotLast.copy(parts = null).savedAtMs)
        assertNull(shotLast.copy(parts = null).savedDateText)
        val library = MediaLibraryState(localItems = listOf(savedLast, shotLast), cameraItems = listOf(
            testMedia("Camera.mp4", 0, local = false), testMedia("Camera-old.mp4", 4, local = false),
        ))
        assertEquals(listOf(savedLast, shotLast), library.copy(localItems = listOf(incomplete) + library.localItems).recentDownloads())
        rule.setContent { Insta360LiteTheme {
            AlbumContent(DeviceStatus(connected = true, shortName = "X5"), library, {}, {}, downloadedFirst = true)
        } }
        fun before(first: String, other: String) {
            val a = rule.onNodeWithText(first).assertIsDisplayed().getUnclippedBoundsInRoot()
            val b = rule.onNodeWithText(other).assertIsDisplayed().getUnclippedBoundsInRoot()
            check(a.top < b.top)
        }
        fun sort() = rule.onNodeWithContentDescription("Sort and filter").performClick()
        rule.onNodeWithContentDescription("List view").performClick()
        before(savedLast.fileName, shotLast.fileName)
        val date = checkNotNull(savedLast.savedDateText)
        rule.onNodeWithText("Saved on $date", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Search media").performClick()
        for (q in listOf(date.take(10), savedLast.dateText.take(10))) {
            rule.onNodeWithContentDescription("File name or date").performTextReplacement(q)
            rule.onNodeWithText(savedLast.fileName).assertIsDisplayed()
            rule.onNodeWithText(shotLast.fileName).assertDoesNotExist()
        }
        rule.onNodeWithContentDescription("Close").performClick()
        sort()
        rule.onNodeWithText("Recently downloaded").assertIsSelected()
        rule.onNodeWithText("Newest first").performClick()
        rule.onNodeWithText(savedLast.dateText, substring = true).assertIsDisplayed()
        rule.onNodeWithText("Saved on", substring = true).assertDoesNotExist()
        before(shotLast.fileName, savedLast.fileName)
        rule.onNodeWithText("X5").performClick()
        sort()
        rule.onNodeWithText("Recently downloaded").assertDoesNotExist()
        rule.onNodeWithText("Oldest first").performClick()
        before("Camera-old.mp4", "Camera.mp4")
        rule.onNodeWithText("Downloaded").performClick()
        before(shotLast.fileName, savedLast.fileName)
        sort()
        rule.onNodeWithText("Recently downloaded").performClick()
        before(savedLast.fileName, shotLast.fileName)
        rule.onNodeWithText("X5").performClick()
        before("Camera-old.mp4", "Camera.mp4")
    }

    @Test fun homeDoesNotPresentIncompleteOrUnreadableMediaAsAnEmptyLibrary() {
        catalog(emptyList(), error = true)
        rule.setContent { Insta360LiteTheme { AppRoot() } }
        rule.onNodeWithText("Could not load media").assertIsDisplayed()
        rule.onNodeWithText("Retry").assertIsEnabled()
        rule.onNodeWithText("No downloads yet").assertDoesNotExist()
        rule.runOnIdle { catalog(listOf(testMedia("Partial.mp4", 0).copy(complete = false))) }
        rule.onNodeWithText("Incomplete downloads").assertIsDisplayed()
        rule.onNodeWithText("View all").performClick()
        rule.onNodeWithText("Incomplete").assertIsDisplayed()
    }

    @Test fun restoreDetailWaitsForLocalScanAndReopensTheSameItem() {
        val item = testMedia("Trip.mp4", 0).copy(complete = false)
        val other = testMedia("Other.mp4", 1).copy(complete = false)
        catalog(listOf(item, other))
        val restore = StateRestorationTester(rule)
        restore.setContent { Insta360LiteTheme { AppRoot() } }
        rule.onNodeWithText("Album").performClick()
        rule.onNodeWithContentDescription("Trip.mp4").performClick()
        rule.onNodeWithText("Incomplete download.", substring = true).assertIsDisplayed()
        rule.runOnIdle { catalog(emptyList(), loading = true) }
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Loading media…").assertIsDisplayed()
        rule.onNodeWithText("Media item not found", substring = true).assertDoesNotExist()
        rule.runOnIdle { catalog(listOf(other), error = true) }
        rule.onNodeWithText("Could not refresh media").assertIsDisplayed()
        rule.onNodeWithText("Refresh").assertIsDisplayed()
        rule.runOnIdle { catalog(listOf(other, item)) }
        rule.onNodeWithText("Incomplete download.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Delete Trip.mp4 from local storage?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.runOnIdle { catalog(listOf(other)) }
        rule.onNodeWithText("Media item not found", substring = true).assertIsDisplayed()
    }

    @Test fun oldCameraRouteNeverFallsBackToSameNamedLocalFile() {
        val item = testMedia("Trip.mp4", 0).copy(complete = false)
        catalog(listOf(item))
        val key = mediaKey(false, 23, item.favoriteId, "/camera/Trip.mp4")
        rule.setContent { Insta360LiteTheme { MediaDetailScreen(key, {}, {}) } }
        rule.onNodeWithText("Reopen this file", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Delete").assertDoesNotExist()
    }

    private fun awaitText(text: String) {
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(text, substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun bulkDeleteWarnsAboutTheCurrentProjectAndDraftsWithoutTouchingFiles() {
        val file = temp.newFile("VID_00.mp4").apply { writeText("test") }
        val source = EditClip("a", file.toURI().toString(), file.name, 2000)
        VideoEditEngine.updateProject { it.copy(clips = listOf(source, source.duplicate())) }
        assertTrue(VideoEditEngine.saveDraft("Trip 1"))
        assertTrue(VideoEditEngine.saveDraft("Trip 2"))
        val local = testMedia(file.name, 0).copy(localPaths = listOf(file.absolutePath))
        val other = testMedia("B.mp4", 1).copy(localPaths = listOf(temp.newFile("B.mp4").absolutePath))
        catalog(listOf(local, other))
        rule.setContent { CompositionLocalProvider(LocalIsZh provides true) {
            Insta360LiteTheme { AlbumContent(DeviceStatus(), MediaLibrary.state.collectAsState().value, {}, {}) }
        } }
        rule.onNodeWithContentDescription("选择素材").performClick()
        rule.onNodeWithText("全选").performClick()
        rule.onNodeWithText("删除").performClick()
        rule.onNodeWithText("删除 2 个文件？").assertIsDisplayed()
        awaitText("当前项目和 2 份草稿")
        rule.onNodeWithText("删除后可能无法播放或导出。", substring = true).assertIsDisplayed()
        rule.snapshot("delete-drafts-zh", dialog = true)
        rule.onNodeWithText("取消").performClick()
        rule.onNodeWithContentDescription(file.name).performClick()
        rule.onNodeWithText("删除").performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText("正在检查剪辑项目…").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText("删除后可能", substring = true).assertDoesNotExist()
        rule.onNodeWithText("取消").performClick()
        assertEquals("test", file.readText())
        assertEquals(2, VideoEditEngine.listDrafts()!!.entries.size)
    }

    @Test fun overwritingAnEditorSourceWarnsWhileTheSameCameraFileCanBeDeletedSeparately() = runBlocking {
        val file = temp.newFile("A.mp4").apply { writeText("phone") }
        val remote = testMedia(file.name, 0, local = false).copy(key = "camera", localPaths = listOf("/DCIM/A.mp4"))
        val local = testMedia(file.name, 0).copy(localPaths = listOf(file.absolutePath))
        VideoEditEngine.updateProject { it.copy(clips = listOf(EditClip("a", file.toURI().toString(), file.name, 2000))) }
        val lib = MediaLibraryState(cameraItems = listOf(remote), localItems = listOf(local), unverified = setOf(remote.key))
        rule.setContent { Insta360LiteTheme { AlbumContent(DeviceStatus(connected = true), lib, {}, {}) } }
        rule.onNodeWithContentDescription("Download").performClick()
        awaitText("Used by the current project.")
        rule.onNodeWithText("Replacing files may change", substring = true).assertIsDisplayed()
        SourceAccess.use(local.sources) {
            rule.onNodeWithText("File in use").assertIsDisplayed()
            rule.onNodeWithText("Download").assertIsNotEnabled()
        }
        rule.onNodeWithText("Download").assertIsEnabled()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithContentDescription("Select items").performClick()
        rule.onNodeWithText("Select all").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Permanently delete", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Used by", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals("phone", file.readText())
    }

    @Test fun individualDeleteWarnsWhenOnlyASavedDraftUsesTheFileAndWhenADraftIsUnreadable() {
        val file = temp.newFile("Video.mp4")
        val item = testMedia(file.name, 0).copy(complete = false, localPaths = listOf(file.absolutePath))
        val project = EditProject(clips = listOf(EditClip("a", file.toURI().toString(), file.name, 2000)))
        val prefs = rule.activity.getSharedPreferences("insta_lite_drafts", Context.MODE_PRIVATE)
        val raw = JSONArray().put(DraftCodec.encode(project)).put(JSONObject()).toString()
        prefs.edit().putString("drafts", raw).apply()
        catalog(listOf(item))
        rule.setContent { Insta360LiteTheme { MediaDetailScreen(item.key, {}, {}) } }
        rule.onNodeWithText("Delete").performClick()
        awaitText("Used by 1 draft.")
        rule.onNodeWithText("Some drafts could not be checked.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertTrue(file.exists())
        assertEquals(raw, prefs.getString("drafts", null))
    }

    @Test fun activeSourceIsProtectedInAlbumAndDeleteHandler() = runBlocking {
        val file = temp.newFile("test file.mp4").apply { writeText("dummy") }
        val item = testMedia(file.name, 0).copy(localPaths = listOf(file.absolutePath))
        val other = testMedia("Other.mp4", 1).copy(localPaths = listOf(temp.newFile("Other.mp4").absolutePath))
        catalog(listOf(item, other))
        rule.setContent { Insta360LiteTheme {
            AlbumContent(DeviceStatus(), MediaLibrary.state.collectAsState().value, {}, {})
        } }
        rule.onNodeWithContentDescription("Select items").performClick()
        rule.onNodeWithText("Select all").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Delete these downloads", substring = true).assertIsDisplayed()
        SourceAccess.use(setOf(sourceKey(file.toURI().toString()))) {
            rule.onNodeWithText("Delete these downloads", substring = true).assertDoesNotExist()
            rule.onNodeWithText("Delete").assertIsNotEnabled()
            rule.onNodeWithText("File in use").assertIsDisplayed()
            rule.snapshot("active-source")
            rule.runOnIdle { assertFalse(MediaLibrary.delete(listOf(item.key, other.key), local = true)) }
            assertTrue(MediaLibrary.state.value.deleting.isEmpty())
            rule.onNodeWithContentDescription(file.name).performClick()
            rule.onNodeWithText("Delete").assertIsEnabled()
            rule.onNodeWithContentDescription(file.name).performClick()
        }
        rule.onNodeWithText("Delete").assertIsEnabled()
        assertTrue(file.exists())
    }

    @Test fun samePathReplacementRefreshesThePreviewEvenWhenTheLengthIsIdentical() {
        val file = temp.newFile("revision.jpg")
        fun revision(time: Long, color: Int): MediaEntry {
            val image = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            return testMedia(file.name, 0, thumb = image).copy(
                key = file.absolutePath, localPaths = listOf(file.path), parts = listOf(LocalPart(file.canonicalPath, 32L, time)),
            )
        }
        val old = revision(10, Color.BLUE)
        val replaced = revision(11, Color.RED)
        val current = mutableStateOf(old)
        rule.setContent { Insta360LiteTheme {
            val image = rememberMediaThumbnail(current.value)
            androidx.compose.material3.Text(image?.getPixel(0, 0)?.toString() ?: "Empty")
        } }
        awaitText(Color.BLUE.toString())
        rule.runOnIdle {
            assertNotNull(MediaLibrary.cachedThumb(old))
            assertNull(MediaLibrary.cachedThumb(replaced))
            current.value = replaced
        }
        awaitText(Color.RED.toString())
        rule.runOnIdle {
            assertNull(MediaLibrary.cachedThumb(old))
            current.value = replaced.copy(complete = false, parts = null)
        }
        rule.onNodeWithText("Empty").assertIsDisplayed()
    }

    @Test fun nativeExportCannotStartWhenAReplacementHoldsItsInput() = runBlocking {
        val file = temp.newFile("native-export.mp4")
        val entry = testMedia(file.name, 0).copy(localPaths = listOf(file.path))
        val opts = ExportOptions(16 to 9, false, 720, 30, 16, 90f, 0f, 0f, 0f, 1f, false, false, true)
        try {
            SourceAccess.use(entry.sources) {
                MediaExport.export(entry, opts)
                assertFalse(MediaExport.state.value.active)
                assertEquals("Files changed or are in use. Refresh and try again.", MediaExport.state.value.error)
                assertEquals(entry.sources, SourceAccess.busy.value)
            }
            assertTrue(SourceAccess.busy.value.isEmpty())
        } finally {
            MediaExport.resetResult()
        }
    }

    @Test fun detailHonorsSourceLockAndUnlock() = runBlocking {
        val file = temp.newFile("test file.mp4")
        val item = testMedia(file.name, 0).copy(complete = false, localPaths = listOf(file.absolutePath))
        catalog(listOf(item))
        rule.setContent { Insta360LiteTheme { MediaDetailScreen(item.key, {}, {}) } }
        SourceAccess.use(setOf(sourceKey(file.toURI().toString()))) {
            rule.onNodeWithText("Delete").assertIsNotEnabled()
            rule.onNodeWithText("File in use").assertIsDisplayed()
        }
        rule.onNodeWithText("Delete").assertIsEnabled()
        Unit
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun uncertainBackupHasLocalizedWarningOnSmallPhone() {
        val file = temp.newFile("VID_00.mp4").apply { writeText("test") }
        val paths = listOf(file.absolutePath)
        val item = testMedia(file.name, 0, local = false).copy(
            localPaths = listOf("/DCIM/${file.name}"), mainBytes = file.length(),
        )
        val local = testMedia(file.name, 0).copy(
            creationMs = 0, localPaths = paths, parts = localParts(paths), mainBytes = file.length(),
        )
        val receipts = BackupReceipts(rule.activity.getSharedPreferences("backup-ui", Context.MODE_PRIVATE))
        val backup = runBlocking { receipts.compare(listOf(item), listOf(local), "A") }
        val lib = MediaLibraryState(cameraItems = listOf(item), downloaded = backup.verified, unverified = backup.unverified)
        rule.setContent { CompositionLocalProvider(LocalIsZh provides true) {
            Insta360LiteTheme { AlbumContent(DeviceStatus(connected = true), lib, {}, {}) }
        } }
        rule.onNodeWithText("待核验").assertIsDisplayed()
        rule.snapshot("unverified-small-zh")
        rule.onNodeWithContentDescription("下载").performClick()
        rule.onNodeWithText("重新下载？").assertIsDisplayed()
        rule.onNodeWithText("下载可能覆盖同名文件，请先检查手机中的副本。").assertIsDisplayed()
        rule.onNodeWithText("取消").performClick()
        rule.onNodeWithText("重新下载？").assertDoesNotExist()
    }

    @Test fun reDownloadNeedsConfirmationAndDisconnectCancelsIt() {
        val item = testMedia("Trip.mp4", 0, local = false)
        val library = mutableStateOf(MediaLibraryState(cameraItems = listOf(item), unverified = setOf(item.key)))
        rule.setContent { Insta360LiteTheme {
            AlbumContent(DeviceStatus(connected = library.value.cameraItems.isNotEmpty()), library.value, {}, {})
        } }
        rule.onNodeWithText("Unverified").assertIsDisplayed()
        rule.onNodeWithContentDescription("Download").performClick()
        rule.onNodeWithText("Download again?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithContentDescription("Select items").performClick()
        rule.onNodeWithText("Select all").performClick()
        rule.onNodeWithText("Download (1)").performClick()
        rule.onNodeWithText("Download again?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("1 selected").assertIsDisplayed()
        rule.onNodeWithContentDescription("Trip.mp4").assertIsSelected()
        rule.onNodeWithText("Download (1)").performClick()
        rule.onNodeWithText("Download again?").assertIsDisplayed()
        rule.runOnIdle { library.value = MediaLibraryState() }
        rule.onNodeWithText("Download again?").assertDoesNotExist()
    }

    @Test fun ambiguousCameraNamesDoNotAutomaticallyReplaceEachOther() = runBlocking {
        val prefs = rule.activity.getSharedPreferences("same-name", Context.MODE_PRIVATE)
        val a = testMedia("A.mp4", 0, local = false).copy(
            key = "A", localPaths = listOf("/dcim/one/A.mp4"), mainBytes = 4,
        )
        val b = a.copy(key = "B", localPaths = listOf("/dcim/two/A.mp4"))
        val receipts = BackupReceipts(prefs)
        val files = listOf(a, b)
        assertEquals(setOf("A", "B"), receipts.compare(files, emptyList(), "device").unverified)
        val path = temp.newFile("A.mp4").apply { writeText("test") }.absolutePath
        val parts = localParts(listOf(path))
        val copy = testMedia("A.mp4", 0).copy(localPaths = listOf(path), parts = parts, mainBytes = 4)
        assertEquals(setOf("A", "B"), receipts.compare(files, listOf(copy), "device").unverified)
        assertEquals(setOf("A"), receipts.compare(listOf(a), listOf(copy), "device").verified)
        assertEquals(setOf("A"), receipts.compare(listOf(a.copy(mainBytes = 0)), listOf(copy), "device").unverified)
        val checked = a.signature.checkTransfer(listOf(path), emptyList(), 4, 4)!!
        receipts.record(a, "device", checked)
        assertEquals(setOf("A"), receipts.compare(files, listOf(copy), "device").verified)
        receipts.record(b, "device", checked)
        assertEquals(setOf("B"), receipts.compare(files, listOf(copy), "device").verified)
        receipts.disconnect()
        assertEquals(setOf("B"), receipts.compare(files, listOf(copy), "device").verified)
    }

    @Test fun captureUsesCallbackNamesWhenTheClockIsWrongAndNeverGuessesWhileLoading() {
        val older = testMedia("old.jpg", 0, false).copy(localPaths = listOf("/cam/old.jpg"))
        val justTaken = testMedia("new.jpg", 1, false).copy(localPaths = listOf("/cam/NEW.jpg?stream"))
        val library = MediaLibraryState(cameraItems = listOf(older), localItems = listOf(testMedia("local.jpg", 2)))
        assertSame(older, library.latestForCapture())
        val pending = library.copy(lastCaptureNames = setOf("new.jpg"))
        assertNull(pending.latestForCapture())
        val loaded = pending.copy(cameraItems = listOf(older, justTaken))
        assertSame(justTaken, loaded.latestForCapture())
        val duplicate = justTaken.copy(key = "conflict", localPaths = listOf("/other/new.jpg"))
        assertNull(loaded.copy(cameraItems = loaded.cameraItems + duplicate).latestForCapture())
        assertNull(loaded.copy(lastCaptureNames = emptySet()).latestForCapture())
        assertNull(loaded.copy(cameraItems = emptyList()).latestForCapture())
    }

    @Test fun x5EstimatedSizesAreDisplayOnlyAndFinalBytesVerifyAfterReconnect() = runBlocking {
        val prefs = rule.activity.getSharedPreferences("camera-estimates", Context.MODE_PRIVATE)
        val receipts = BackupReceipts(prefs)
        val main = temp.newFile("VID.mp4").apply { writeText("video") }
        val proxy = temp.newFile("LRV.lrv").apply { writeText("preview") }
        val paths = listOf(main.path)
        val remote = testMedia(main.name, 0, local = false).copy(localPaths = listOf("/cam/VID.mp4"))
        val local = testMedia(main.name, 0).copy(localPaths = paths, mainBytes = 5, parts = localParts(paths))
        assertTrue(remote.sizeText.startsWith("≈"))
        assertEquals(0L, remote.mainBytes)
        val files = paths + proxy.path
        val companions = listOf("/cam/LRV.lrv")
        assertNull(remote.signature.checkTransfer(files, companions, 13, 13))
        val checked = remote.signature.checkTransfer(files, companions, 12, 12)!!
        assertTrue(checked.verified)
        assertEquals(paths, checked.mainPaths)
        receipts.record(remote, "camera", checked)
        receipts.disconnect()
        val changedEstimate = remote.copy(sizeBytes = 12_000_000L, key = "next-session")
        val status = BackupReceipts(prefs).compare(listOf(changedEstimate), listOf(local), "camera")
        assertEquals(setOf(changedEstimate.key), status.verified)
    }

    @Test fun missingCreationTimeNeedsConfirmationUnlessThereIsADownloadReceipt() = runBlocking {
        val original = temp.newFolder("camera").resolve("VID_A.mp4").apply { writeText("AAAA") }
        val localFile = temp.newFile(original.name).apply { writeText("BBBB") }
        val paths = listOf(localFile.absolutePath)
        val remote = testMedia(original.name, 0, local = false).copy(
            key = "remote", localPaths = listOf(original.absolutePath), mainBytes = original.length(),
        )
        fun local() = testMedia(localFile.name, 0).copy(
            localPaths = paths, mainBytes = localFile.length(), parts = localParts(paths),
        )
        val prefs = rule.activity.getSharedPreferences("unknown-time", Context.MODE_PRIVATE)
        val receipts = BackupReceipts(prefs)
        val time = remote.creationMs
        for ((left, right) in listOf(time to 0L, 0L to time, 0L to 0L, -1L to -1L, time to time + 1)) {
            val match = receipts.compare(listOf(remote.copy(creationMs = left)), listOf(local().copy(creationMs = right)), "A")
            assertTrue(match.verified.isEmpty())
            assertEquals(setOf(remote.key), match.unverified)
            val state = MediaLibraryState(downloaded = match.verified, unverified = match.unverified)
            assertFalse(state.canDownload(remote.key, replace = false))
            assertTrue(state.canDownload(remote.key, replace = true))
        }
        original.copyTo(localFile, overwrite = true)
        val undated = remote.copy(creationMs = 0)
        receipts.record(undated, "A", remote.signature.checkTransfer(paths, emptyList(), 4, 4)!!)
        assertEquals(setOf(remote.key), receipts.compare(listOf(undated), listOf(local()), "A").verified)
        receipts.disconnect()
        assertEquals(setOf(remote.key), BackupReceipts(prefs).compare(listOf(undated), listOf(local()), "A").verified)
    }

    @Test fun receiptsSurviveReconnectionButNotAnotherCameraOrLensChange() = runBlocking {
        val prefs = rule.activity.getSharedPreferences("receipt-test", Context.MODE_PRIVATE)
        val front = temp.newFile("00.insv").apply { writeText("00") }
        val back = temp.newFile("10.insv").apply { writeText("10") }
        val paths = listOf(front.absolutePath, back.absolutePath)
        val remote = testMedia("00.insv", 0, local = false).copy(
            localPaths = listOf("/dcim/00.insv", "/dcim/10.insv"), mainBytes = 0,
        )
        fun local() = testMedia("00.insv", 0).copy(localPaths = paths, mainBytes = 4, parts = localParts(paths))
        val receipts = BackupReceipts(prefs)
        val unknown = receipts.compare(listOf(remote), listOf(local()), "device-A")
        assertEquals(setOf(remote.key), unknown.unverified)
        assertTrue(unknown.verified.isEmpty())
        val transfer = remote.signature.checkTransfer(paths, emptyList(), 4, 4)!!
        receipts.record(remote, "device-A", transfer)
        assertEquals(setOf(remote.key), receipts.compare(listOf(remote), listOf(local()), "device-A").verified)
        receipts.disconnect()
        val next = remote.copy(key = "camera:next")
        val reopened = BackupReceipts(prefs)
        assertEquals(setOf(next.key), reopened.compare(listOf(next), listOf(local()), "device-A").verified)
        assertEquals(setOf(next.key), reopened.compare(listOf(next), listOf(local()), "device-B").unverified)
        assertFalse(prefs.all.toString().contains("device-A"))
        assertFalse(prefs.all.toString().contains("00.insv"))
        front.writeText("0")
        back.writeText("100")
        assertEquals(setOf(next.key), reopened.compare(listOf(next), listOf(local()), "device-A").unverified)
        assertTrue(reopened.compare(listOf(next), emptyList(), "device-A").unverified.isEmpty())
        reopened.forget(local())
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun differentDraftAndNewerRevisionDoNotInheritProgressOrShareTargets() {
        val a = EditProject(name = "A", clips = listOf(EditClip("a","content://media/A","Clip A",2000)))
        val b = EditProject(name = "B", clips = listOf(EditClip("b","content://media/B","Clip B",2000)))
        VideoEditEngine.updateProject { a }
        val source = VideoEditEngine.project.value
        val task = VideoExportUiState(exporting = true, progress = .7f, snapshot = source)
        val flow = state<VideoExportUiState>(VideoEditEngine, "_exportState")
        flow.value = task
        assertEquals(.7f, task.forProject(source).progress, .001f)
        assertFalse(task.forProject(source.copy(ratio = "1:1")).exporting)
        assertFalse(task.forProject(source.copy(updatedAt = source.updatedAt + 1)).exporting)
        assertNotNull(VideoEditEngine.openDraft(DraftCodec.encode(b).toString()))
        val current = VideoEditEngine.project.value
        assertEquals(b.id, current.id)
        assertFalse(flow.value.forProject(current).exporting)
        rule.setContent { Insta360LiteTheme { EditorScreen(onBack = {}) } }
        rule.onNodeWithText("Another edit is exporting.").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Cancel export").assertDoesNotExist()
        rule.onNodeWithText("View export").performScrollTo().assertIsDisplayed()
        rule.snapshot("other-edit-export")
        rule.onNodeWithText("Exporting… 70%").assertDoesNotExist()
        val result = task.copy(exporting = false, progress = 1f,
            statusText = "Export complete", resultUri = Uri.parse("content://export/A"))
        assertNull(result.forProject(current).resultUri)
        rule.runOnIdle { flow.value = result }
        rule.onNodeWithText("Share").assertDoesNotExist()
        rule.runOnIdle { flow.value = result.copy(snapshot = current) }
        rule.onNodeWithText("Share").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { VideoEditEngine.updateProject { it.copy(fillCrop = !it.fillCrop) } }
        rule.onNodeWithText("Share").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun draftScreenKeepsGoodProjectsAccessibleAndProtectsUnreadableRecords() {
        val prefs = rule.activity.getSharedPreferences("insta_lite_drafts", Context.MODE_PRIVATE)
        val saved = prefs.getString("drafts", null)
        val project = EditProject(name = "骑行", outputEdge = 2160, clips = listOf(
            EditClip("a", "content://media/A", "Clip A", 2000),
        ))
        val damaged = JSONObject().put("id", project.id).put("clips", JSONArray().put("bad clip"))
        val rows = JSONArray().put(damaged).put(DraftCodec.encode(project)).put("unknown")
        VideoEditEngine.newProject()
        prefs.edit().putString("drafts", rows.toString()).apply()
        try {
            assertEquals(2, VideoEditEngine.listDrafts()?.unreadableCount)
            rule.setContent { CompositionLocalProvider(LocalIsZh provides true) {
                Insta360LiteTheme { DraftsScreen(onBack = {}) }
            } }
            rule.onNodeWithText("2 份草稿无法读取，已保留原数据。").assertIsDisplayed()
            rule.onNodeWithText("骑行").assertIsDisplayed().performClick()
            assertEquals(project, VideoEditEngine.project.value)
            rule.snapshot("partial-drafts-zh")
            rule.onNodeWithContentDescription("删除").performClick()
            rule.onNodeWithText("删除草稿？").assertIsDisplayed()
            rule.onNodeWithText("删除").performClick()
            rule.onNodeWithText("骑行").assertDoesNotExist()
            rule.onNodeWithText("2 份草稿无法读取，已保留原数据。").assertIsDisplayed()
            rule.onNodeWithText("暂无已保存的草稿", substring = true).assertDoesNotExist()
            val remaining = JSONArray(prefs.getString("drafts", null)!!)
            assertEquals(2, remaining.length())
            assertEquals(damaged.toString(), remaining.getJSONObject(0).toString())
            assertEquals("unknown", remaining.getString(1))
            rule.runOnIdle { assertTrue(VideoEditEngine.saveDraft("骑行备份")) }
            assertEquals("骑行备份", VideoEditEngine.listDrafts()!!.entries.single().name)
            assertEquals(2, VideoEditEngine.listDrafts()!!.unreadableCount)
        } finally {
            prefs.edit().putString("drafts", saved).apply()
        }
    }

    @Test fun brokenDraftArrayShowsAnErrorAndCannotBeOverwritten() {
        val prefs = rule.activity.getSharedPreferences("insta_lite_drafts", Context.MODE_PRIVATE)
        val saved = prefs.getString("drafts", null)
        val broken = "[{\"clips\":["
        prefs.edit().putString("drafts", broken).apply()
        try {
            assertNull(VideoEditEngine.listDrafts())
            VideoEditEngine.updateProject { it.copy(clips = listOf(EditClip("a", "content://media/A", "A", 2000))) }
            rule.setContent { Insta360LiteTheme { DraftsScreen(onBack = {}) } }
            rule.onNodeWithText("Could not read the draft list. Your data is unchanged.").assertIsDisplayed()
            rule.onNodeWithText("No saved drafts yet", substring = true).assertDoesNotExist()
            assertFalse(VideoEditEngine.saveDraft("Test"))
            assertFalse(VideoEditEngine.deleteDraft("a"))
            assertEquals(broken, prefs.getString("drafts", null))
        } finally {
            prefs.edit().putString("drafts", saved).apply()
        }
    }

    @Test fun sharingFollowsTheExportedResolutionAndActiveWatermarkSettings() {
        val clip = EditClip("a", "content://media/A", "Clip A", 2000)
        VideoEditEngine.updateProject { EditProject(clips = listOf(clip), watermarkEnabled = true) }
        val flow = state<VideoExportUiState>(VideoEditEngine, "_exportState")
        val defaults = SettingsPrefs.state.value
        val old = Uri.parse("content://export/old")
        fun completed() = VideoExportUiState(snapshot = VideoEditEngine.project.value,
            progress = 1f, statusText = "Export complete", resultUri = old)
        flow.value = completed()
        rule.setContent { CompositionLocalProvider(LocalIsZh provides true) {
            Insta360LiteTheme { EditorScreen(onBack = {}) }
        } }
        try {
            rule.onNodeWithText("分享").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("4K").performScrollTo().performClick()
            rule.onNodeWithText("4K").assertIsSelected()
            rule.onNodeWithText("3840 × 2160", substring = true).assertExists()
            assertEquals(2160, VideoEditEngine.project.value.outputEdge)
            rule.onNodeWithText("已导出到 Movies/Insta360Lite").assertDoesNotExist()
            rule.onNodeWithText("分享").assertDoesNotExist()
            assertNull(flow.value.forProject(VideoEditEngine.project.value).resultUri)
            rule.onNodeWithText("导出视频（16:9）").performScrollTo()
            rule.snapshot("editor-resolution-changed")
            rule.runOnIdle { flow.value = completed() }
            rule.onNodeWithText("分享").performScrollTo().assertIsDisplayed()
            rule.runOnIdle {
                SettingsPrefs.update { it.copy(watermarkCorner = if (it.watermarkCorner == "TopLeft") "TopRight" else "TopLeft") }
            }
            rule.onNodeWithText("分享").assertDoesNotExist()
            assertNull(flow.value.forProject(VideoEditEngine.project.value).resultUri)
            rule.runOnIdle { flow.value = completed() }
            rule.onNodeWithText("分享").assertExists()
            rule.runOnIdle { SettingsPrefs.update { it.copy(watermarkShowTime = !it.watermarkShowTime) } }
            rule.onNodeWithText("分享").assertDoesNotExist()
            assertNull(flow.value.forProject(VideoEditEngine.project.value).resultUri)
        } finally {
            SettingsPrefs.update { defaults }
        }
    }

    @Test fun renderCannotAcquireAFileBeingDeleted() = runBlocking {
        val file = temp.newFile("render.mp4")
        val clip = EditClip("a", file.toURI().toString(), "Clip", 1000)
        VideoEditEngine.updateProject { it.copy(clips = listOf(clip)) }
        SourceAccess.use(setOf(sourceKey(file.absolutePath))) {
            rule.runOnIdle { VideoEditEngine.startExport() }
            val task = VideoEditEngine.exportState.value
            assertFalse(task.exporting)
            assertEquals("Files changed or are in use. Refresh and try again.", task.error)
            assertNull(task.resultUri)
        }
        assertTrue(SourceAccess.busy.value.isEmpty())
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun resolutionHeaderMatchesTheSelectedSize() {
        val options = listOf(
            RecordResolution.RES_6016_3384_30, RecordResolution.RES_5760_2880_30,
            RecordResolution.RES_3072_1536_30, RecordResolution.RES_2720_1530_30,
        )
        val status = mutableStateOf(CaptureUiState(
            functionMode = FunctionMode.VIDEO_NORMAL, videoRes = options.first(),
            supportedModes = listOf(FunctionMode.VIDEO_NORMAL), videoResOptions = options,
        ))
        val labels = options.map { status.value.copy(videoRes = it).videoResShortLabel }
        assertEquals(listOf("6016×3384 30", "5.7K 30", "3072×1536 30", "2.7K 30"), labels)
        rule.setContent { Insta360LiteTheme {
            CaptureControls(DeviceStatus(connected = true), status.value, true, false)
        } }
        options.forEachIndexed { index, resolution ->
            rule.runOnIdle { status.value = status.value.copy(videoRes = resolution) }
            rule.onNodeWithText(labels[index]).assertIsDisplayed()
            if (index == 0) rule.snapshot("resolution-small")
        }
        rule.onNodeWithText("2.7K 30").performClick()
        rule.onNodeWithText("6016×3384").assertExists()
        rule.onNodeWithText("5760×2880").assertExists()
    }
}
