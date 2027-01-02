package com.insta360lite.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.insta360lite.app.R
import com.insta360lite.app.core.media.MediaLibraryState
import com.insta360lite.app.core.media.DownloadProgress
import com.insta360lite.app.ui.screens.AlbumContent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.view.drawToBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.insta360lite.app.core.data.SettingsPrefs
import com.arashivision.sdk.camera.core.model.FunctionMode
import com.arashivision.sdk.camera.core.model.option.SensorMode
import com.insta360lite.app.core.sdk.CaptureOption
import com.insta360lite.app.core.sdk.CaptureUiState
import com.insta360lite.app.core.sdk.DeviceStatus
import com.insta360lite.app.ui.screens.CaptureControls
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.mutableStateOf
import com.insta360lite.app.core.edit.VideoEditEngine
import com.insta360lite.app.core.edit.EditClip
import com.insta360lite.app.core.location.GpsTracker
import com.insta360lite.app.ui.screens.CameraCard
import com.insta360lite.app.ui.screens.GpsActivityStatsScreen
import com.arashivision.sdk.camera.core.model.CameraType
import com.arashivision.sdk.camera.core.model.ConnectType
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import com.insta360lite.app.core.i18n.LocalIsZh
import com.insta360lite.app.ui.theme.Insta360LiteTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

internal fun AndroidComposeTestRule<*, ComponentActivity>.snapshot(name: String, dialog: Boolean = false) {
    waitForIdle()
    val image = runOnIdle {
        val view = if (dialog) android.view.inspector.WindowInspector.getGlobalWindowViews().last()
            else activity.findViewById<android.view.View>(android.R.id.content)
        view.drawToBitmap()
    }
    val file = File("build/reports/ui/$name.png")
    file.parentFile?.mkdirs()
    file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun launch(zh: Boolean, dark: Boolean) {
        SettingsPrefs.init(rule.activity.application)
        VideoEditEngine.init(rule.activity.application)
        rule.setContent {
            CompositionLocalProvider(LocalIsZh provides zh) {
                Insta360LiteTheme(darkTheme = dark) { AppRoot() }
            }
        }
    }

    @Test fun navigateOfflineInChinese() {
        launch(zh = true, dark = false)
        rule.onNodeWithText("首页").assertIsDisplayed()
        rule.snapshot("home-zh")
        rule.onNodeWithText("相册").performClick()
        rule.snapshot("album-zh")
        rule.onNodeWithText("剪辑").performClick()
        rule.snapshot("edit-zh")
        rule.onNodeWithText("我的").performClick()
        rule.onNodeWithText("主题").assertExists()
        rule.snapshot("me-zh")
    }

    @Test fun navigateOfflineInEnglishDarkTheme() {
        launch(zh = false, dark = true)
        rule.onNodeWithText("Home").assertIsDisplayed()
        rule.snapshot("home-dark")
        rule.onNodeWithText("Edit").performClick()
        rule.onNodeWithText("Drafts").performClick()
        rule.onNodeWithText("Saved Drafts").assertExists()
        rule.snapshot("drafts-dark")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun smallPhoneOpensEditorAndReturnsToEdit() {
        launch(zh = false, dark = false)
        rule.snapshot("home-small")
        rule.onNodeWithText("Edit phone videos").performScrollTo().performClick()
        rule.onNodeWithText("New project").performClick()
        rule.onNodeWithText("Edit Video").assertExists()
        rule.snapshot("editor-small")
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText("New project").assertIsDisplayed()
        rule.onNodeWithText("Drafts").performClick()
        rule.onNodeWithText("Saved Drafts").assertExists()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText("New project").assertExists()
    }

    @Test fun captureControlsReflectDeviceAndCaptureState() {
        val camera = DeviceStatus(connected = true, battery = 76, storageFreeGb = 12.4, storageTotalGb = 56.0)
        val capture = mutableStateOf(CaptureUiState(
            functionMode = FunctionMode.PHOTO_INTERVAL,
            supportedModes = listOf(FunctionMode.PHOTO_NORMAL, FunctionMode.PHOTO_INTERVAL, FunctionMode.VIDEO_NORMAL),
            lens = SensorMode.ALL,
            supportedLenses = listOf(SensorMode.ALL, SensorMode.FRONT, SensorMode.REAR),
            options = listOf(CaptureOption("photography_self_timer", 3, listOf(0, 3, 5))),
        ))
        val zh = mutableStateOf(false)
        rule.setContent {
            CompositionLocalProvider(LocalIsZh provides zh.value) {
                Insta360LiteTheme(darkTheme = true) {
                    Box(Modifier.fillMaxSize().background(Color(0xFF455061))) {
                        CaptureControls(camera, capture.value, firstFrame = true, failed = false)
                    }
                }
            }
        }
        rule.onNodeWithContentDescription("Take photo").assertIsEnabled()
        rule.onNodeWithContentDescription("HDR").assertDoesNotExist()
        rule.onNodeWithContentDescription("Horizon Lock").assertDoesNotExist()
        rule.snapshot("capture")
        rule.onNodeWithContentDescription("Adjust parameters").performClick()
        rule.onNodeWithText("5s").assertIsDisplayed()
        rule.snapshot("capture-params")
        rule.runOnIdle { zh.value = true }
        rule.onNodeWithText("定时 3 秒").assertIsDisplayed()
        rule.onNodeWithText("间隔拍照").assertIsSelected()
        rule.snapshot("capture-params-zh")
        rule.runOnIdle { zh.value = false }
        rule.runOnIdle { capture.value = capture.value.copy(isWorking = true, canStop = true, photoCount = 14) }
        rule.onNodeWithContentDescription("Stop capture").assertIsEnabled()
        rule.onNodeWithText("5s").assertDoesNotExist()
        rule.snapshot("capture-interval")
    }

    @Test fun connectionSheetCanBeClosedAndReopenedWithoutPermissions() {
        launch(zh = false, dark = false)
        rule.onNodeWithContentDescription("Capture").performClick()
        rule.onNodeWithText("Grant Permissions").assertIsDisplayed()
        rule.onNodeWithText("Connection help").performScrollTo().performClick()
        rule.onNodeWithText("Enable camera Wi-Fi", substring = true).assertExists()
        rule.onNodeWithContentDescription("Close").performClick()
        rule.onNodeWithText("Grant Permissions").assertDoesNotExist()
        rule.onNodeWithText("Edit").performClick()
        rule.onNodeWithText("Home").performClick()
        rule.onNodeWithText("Grant Permissions").assertDoesNotExist()
        rule.onNodeWithText("Connect Camera").performClick()
        rule.onNodeWithText("Grant Permissions").assertExists()
    }

    @Test fun liveAndDownloadsAreUsefulOffline() {
        launch(zh = false, dark = true)
        rule.onNodeWithText("Live Stream").performClick()
        rule.onNodeWithText("RTMP Live Stream").assertIsDisplayed()
        rule.onNodeWithText("Connect Camera").assertIsEnabled()
        rule.onNodeWithText("Start Live").assertDoesNotExist()
        rule.snapshot("live-offline")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Open album").performClick()
        rule.onNodeWithText("Downloaded").assertIsSelected()
        rule.onNodeWithText("No downloads yet").assertIsDisplayed()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText("My camera").assertIsDisplayed()
    }

    @Test fun draftFromEditorReturnsWithoutDuplicatingTheRoute() {
        launch(zh = false, dark = true)
        rule.onNodeWithText("Edit").performClick()
        rule.runOnIdle {
            VideoEditEngine.updateProject { it.copy(clips = listOf(
                EditClip("a", "content://media/external/video/media/12", "Trip", 5000),
            )) }
            check(VideoEditEngine.saveDraft("Trip 100%"))
        }
        rule.onNodeWithText("New project").performClick()
        rule.onNodeWithText("Start a new project?").assertExists()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Continue editing").performClick()
        rule.onNodeWithText("Split").assertExists()
        rule.snapshot("editor-clip")
        rule.onNodeWithText("Drafts").performClick()
        rule.onNodeWithText("Trip 100%").performClick()
        rule.onNodeWithText("Edit Video").assertExists()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText("Video editor").assertExists()
        rule.onNodeWithText("Saved Drafts").assertDoesNotExist()
    }

    @Test fun connectedCardsUseActualDeviceStateAndRespectPowerReadings() {
        rule.setContent {
            Insta360LiteTheme {
                Column(Modifier.padding(16.dp)) {
                    CameraCard(DeviceStatus(connected = true, shortName = "Ace Pro 2", cameraType = CameraType.ACE_PRO_2,
                        battery = 42, storageTotalGb = 64.0, storageFreeGb = 19.8, transport = ConnectType.WIFI)) {}
                    CameraCard(DeviceStatus(connected = true, shortName = "GO 3S", cameraType = CameraType.GO_3S,
                        battery = -1, charging = true, transport = ConnectType.USB)) {}
                }
            }
        }
        rule.onNodeWithText("External power").assertIsDisplayed()
        rule.onNodeWithText("42%  ·  19.8 GB").assertIsDisplayed()
        rule.onNodeWithText("-1%").assertDoesNotExist()
        rule.snapshot("connected")
    }

    @Test fun albumSearchFilterSelectionAndSafeDelete() {
        val covers = listOf(R.drawable.oi_tpl_0, R.drawable.oi_tpl_1, R.drawable.oi_tpl_2, R.drawable.oi_tpl_3)
            .map { BitmapFactory.decodeResource(rule.activity.resources, it) }
        val entries = (0 until 12).map { index ->
            val name = if (index % 3 == 1) "IMG_$index.jpg" else "VID_$index.mp4"
            testMedia(name, index, panorama = index % 4 == 0, thumb = covers[index % covers.size])
        }
        val library = MediaLibraryState(localItems = entries, favorites = setOf("IMG_1.jpg"))
        var opened = ""
        val zh = mutableStateOf(false)
        rule.setContent {
            CompositionLocalProvider(LocalIsZh provides zh.value) {
                Insta360LiteTheme {
                    AlbumContent(DeviceStatus(), library, { opened = it.fileName }, {})
                }
            }
        }
        rule.onNodeWithText("Downloaded").assertIsSelected()
        rule.onNodeWithContentDescription("VID_0.mp4").performClick()
        rule.runOnIdle { check(opened == "VID_0.mp4") }
        rule.onNodeWithText("Favorites").performClick()
        rule.onNodeWithContentDescription("IMG_1.jpg").assertIsDisplayed()
        rule.onNodeWithContentDescription("VID_0.mp4").assertDoesNotExist()
        rule.onNodeWithText("All").performClick()
        rule.onNodeWithContentDescription("List view").performClick()
        rule.onNodeWithText("VID_0.mp4").assertIsDisplayed()
        rule.onNodeWithContentDescription("Search media").performClick()
        rule.onNodeWithContentDescription("File name or date").performTextInput("img_1.")
        rule.onNodeWithText("IMG_1.jpg").assertIsDisplayed()
        rule.onNodeWithText("VID_0.mp4").assertDoesNotExist()
        rule.onNodeWithContentDescription("Close").performClick()
        rule.onNodeWithContentDescription("Grid view").performClick()
        rule.snapshot("album-files")
        rule.runOnIdle { zh.value = true }
        rule.onNodeWithText("已下载").assertIsSelected()
        rule.snapshot("album-files-zh")
        rule.runOnIdle { zh.value = false }
        rule.onNodeWithContentDescription("Select items").performClick()
        rule.onNodeWithContentDescription("VID_0.mp4").performClick().assertIsSelected()
        rule.onNodeWithText("Select all").performClick()
        rule.onNodeWithText("12 selected").assertIsDisplayed()
        rule.onNodeWithText("Deselect all").performClick()
        rule.onNodeWithText("Delete").assertIsNotEnabled()
        rule.onNodeWithContentDescription("IMG_1.jpg").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Delete these downloads from this phone? Camera files will be kept.").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("1 selected").assertIsDisplayed()
    }

    @Test fun offlineAlbumFollowsAnInitialScanAndRespectsExplicitSourceChanges() {
        val library = mutableStateOf(MediaLibraryState(loadingLocal = true))
        rule.setContent { Insta360LiteTheme { AlbumContent(DeviceStatus(), library.value, {}, {}) } }
        rule.onNodeWithText("Camera").assertIsSelected()
        rule.runOnIdle {
            library.value = MediaLibraryState(localItems = listOf(testMedia("Trip.mp4", 1)))
        }
        rule.onNodeWithText("Downloaded").assertIsSelected()
        rule.onNodeWithContentDescription("Trip.mp4").assertIsDisplayed()
        rule.onNodeWithText("Camera").performClick()
        rule.runOnIdle { library.value = library.value.copy(loadingLocal = true) }
        rule.onNodeWithText("Camera").assertIsSelected()
        rule.onNodeWithText("Connect Camera").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun burstSelectionStopsAtBothEndsAndHidesForASinglePhoto() {
        val index = mutableStateOf(0)
        val count = mutableStateOf(3)
        val loaded = mutableStateOf(false)
        rule.setContent {
            CompositionLocalProvider(LocalIsZh provides true) {
                Insta360LiteTheme {
                    Column {
                        com.insta360lite.app.ui.screens.PhotoSequenceControls(index.value, count.value, loaded.value) { index.value = it }
                    }
                }
            }
        }
        rule.onNodeWithContentDescription("上一张").assertIsNotEnabled()
        rule.onNodeWithContentDescription("下一张").assertIsNotEnabled()
        rule.runOnIdle { loaded.value = true }
        rule.onNodeWithText("1 / 3").assertIsDisplayed()
        rule.onNodeWithContentDescription("上一张").assertIsNotEnabled()
        rule.onNodeWithContentDescription("下一张").performClick()
        rule.onNodeWithText("2 / 3").assertIsDisplayed()
        rule.onNodeWithContentDescription("下一张").performClick().assertIsNotEnabled()
        rule.onNodeWithText("3 / 3").assertIsDisplayed()
        rule.onNodeWithText("整组照片", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("上一张").performClick()
        rule.runOnIdle {
            check(index.value == 1)
            index.value = 0
            count.value = 1
        }
        rule.onNodeWithContentDescription("下一张").assertDoesNotExist()
    }

    @Test fun disconnectionDismissesDeletionBeforeSwitchingToPhoneFiles() {
        val connected = mutableStateOf(true)
        val camera = testMedia("Shared.mp4", 0, local = false)
        val phone = testMedia("Shared.mp4", 0).copy(key = "local:Shared.mp4")
        rule.setContent {
            Insta360LiteTheme {
                val library = MediaLibraryState(
                    cameraItems = if (connected.value) listOf(camera) else emptyList(), localItems = listOf(phone),
                )
                AlbumContent(DeviceStatus(connected = connected.value), library, {}, {})
            }
        }
        rule.onNodeWithContentDescription("Select items").performClick()
        rule.onNodeWithText("Select all").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Permanently delete", substring = true).assertIsDisplayed()
        rule.runOnIdle { connected.value = false }
        rule.onNodeWithText("Downloaded").assertIsSelected()
        rule.onNodeWithText("Permanently delete", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Delete").assertDoesNotExist()
        rule.onNodeWithContentDescription("Shared.mp4").assertIsDisplayed()
    }

    @Test fun cameraAlbumProtectsBusyAndDownloadedItems() {
        val files = listOf("A.mp4", "B.mp4", "C.jpg", "D.mp4").mapIndexed { i, name -> testMedia(name, i, local = false) }
        val library = MediaLibraryState(cameraItems = files, downloads = mapOf("A.mp4" to DownloadProgress(75L, 100L)),
            downloaded = setOf("B.mp4"), queued = setOf("C.jpg"))
        rule.setContent {
            Insta360LiteTheme {
                AlbumContent(DeviceStatus(connected = true, shortName = "X5"), library, {}, {})
            }
        }
        rule.onNodeWithText("X5").assertIsSelected()
        rule.onNodeWithText("75%").assertIsDisplayed()
        rule.onNodeWithText("View queue").performClick()
        rule.onNodeWithText("Cancel all queued").assertIsDisplayed()
        rule.onNodeWithText("Cancel download").assertIsDisplayed()
        rule.onNodeWithText("A.mp4").assertIsDisplayed()
        rule.onNodeWithText("C.jpg").assertIsDisplayed()
        rule.onNodeWithContentDescription("Close").performClick()
        rule.onNodeWithContentDescription("Select items").performClick()
        rule.onNodeWithText("Select all").performClick()
        rule.onNodeWithText("Download (1)").assertIsEnabled()
        rule.onNodeWithText("Delete").assertIsNotEnabled()
        rule.onNodeWithText("Deselect all").performClick()
        rule.onNodeWithContentDescription("D.mp4").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Permanently delete these files from the camera? Phone copies will be kept.").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
    }

    @Test
    @Config(qualifiers = "w844dp-h390dp-land-xhdpi")
    fun landscapeMainScreensRemainReachable() {
        launch(zh = true, dark = true)
        rule.snapshot("home-land")
        rule.onNodeWithText("相册").performClick()
        rule.snapshot("album-land")
        rule.onNodeWithText("剪辑").performClick()
        rule.snapshot("edit-land")
        rule.onNodeWithText("我的").performClick()
        rule.onNodeWithText("主题").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-xhdpi")
    fun landscapeCaptureKeepsAllActionsInReach() {
        val camera = DeviceStatus(connected = true, battery = 30, storageFreeGb = 12.4, storageTotalGb = 56.0)
        val capture = CaptureUiState(
            functionMode = FunctionMode.VIDEO_NORMAL, supportedModes = listOf(FunctionMode.PHOTO_NORMAL, FunctionMode.VIDEO_NORMAL),
            lens = SensorMode.FRONT, supportedLenses = listOf(SensorMode.ALL, SensorMode.FRONT, SensorMode.REAR),
            horizonSupported = true, options = listOf(CaptureOption("exposure_iso", 100, listOf(100, 200, 400, 800))),
        )
        rule.setContent {
            Insta360LiteTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFF455061))) {
                    CaptureControls(camera, capture, firstFrame = false, failed = true)
                }
            }
        }
        rule.onNodeWithContentDescription("Start recording").assertIsDisplayed()
        rule.onNodeWithContentDescription("Flip lens").assertIsDisplayed()
        rule.snapshot("capture-land")
        rule.onNodeWithContentDescription("Adjust parameters").performClick()
        rule.onAllNodesWithText("ISO 100").assertCountEquals(2)
        rule.onNodeWithText("ISO 200").assertIsNotSelected()
        rule.snapshot("params-land")
    }

    @Test
    @Config(qualifiers = "w680dp-h680dp-xhdpi")
    fun rotatingWithParametersOpenMovesControlsIntoSheetAndKeepsShutterClear() {
        val wide = mutableStateOf(false)
        val capture = CaptureUiState(
            functionMode = FunctionMode.VIDEO_NORMAL, supportedModes = listOf(FunctionMode.VIDEO_NORMAL),
            lens = SensorMode.FRONT, supportedLenses = listOf(SensorMode.ALL, SensorMode.FRONT, SensorMode.REAR),
            horizonSupported = true, options = listOf(CaptureOption("exposure_iso", 100, listOf(100, 200, 400))),
        )
        rule.setContent {
            Insta360LiteTheme {
                val size = if (wide.value) Modifier.size(580.dp, 252.dp) else Modifier.size(320.dp, 640.dp)
                Box(size) { CaptureControls(DeviceStatus(connected = true), capture, firstFrame = false, failed = true) }
            }
        }
        rule.onNodeWithContentDescription("Adjust parameters").performClick()
        rule.onNodeWithText("ISO 200").assertIsDisplayed()
        rule.runOnIdle { wide.value = true }
        rule.onNodeWithText("Adjust parameters").assertIsDisplayed()
        rule.onNodeWithContentDescription("Close").performClick()
        rule.onNodeWithText("ISO 200").assertDoesNotExist()
        val top = rule.onNodeWithContentDescription("Flip lens").assertIsDisplayed().getUnclippedBoundsInRoot()
        val adjust = rule.onNodeWithContentDescription("Adjust parameters").assertIsDisplayed().getUnclippedBoundsInRoot()
        val shutter = rule.onNodeWithContentDescription("Start recording").assertIsDisplayed().getUnclippedBoundsInRoot()
        val retry = rule.onNodeWithText("Preview unavailable · Retry").assertIsDisplayed().getUnclippedBoundsInRoot()
        check(top.bottom < adjust.top && retry.bottom < shutter.top)
        rule.runOnIdle { wide.value = false }
        rule.onNodeWithContentDescription("Adjust parameters").performClick()
        rule.onNodeWithText("ISO 200").assertIsDisplayed()
        rule.onNodeWithText("Adjust parameters").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-xhdpi")
    fun landscapeEditorKeepsPlayerWhileScrollingAndUndoing() {
        launch(zh = false, dark = false)
        rule.onNodeWithText("Edit").performClick()
        rule.runOnIdle {
            VideoEditEngine.updateProject { it.copy(clips = listOf(
                EditClip("aa", "content://media/external/video/media/33", "Trip", 5000),
            )) }
        }
        rule.onNodeWithText("Continue editing").performScrollTo().performClick()
        rule.onNodeWithText("Duplicate clip").performScrollTo().performClick()
        rule.runOnIdle {
            val clips = VideoEditEngine.project.value.clips
            check(clips.size == 2 && clips[0].id != clips[1].id)
        }
        rule.onNodeWithText("Undo").performScrollTo().performClick()
        rule.runOnIdle { check(VideoEditEngine.project.value.clips.size == 1) }
        rule.onNodeWithText("Redo").performClick()
        rule.runOnIdle { check(VideoEditEngine.project.value.clips.size == 2) }
        rule.onNodeWithText("Play").performScrollTo().assertIsDisplayed()
        rule.snapshot("editor-land")
        rule.onNodeWithText("Export resolution").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("4K").performScrollTo().performClick()
        rule.onNodeWithText("3840 × 2160", substring = true).assertExists()
        rule.onNodeWithText("Replace clip").performScrollTo().assertIsEnabled()
    }

    @Test fun backupPreferencesAreAvailableBeforeConnecting() {
        launch(zh = false, dark = false)
        rule.onNodeWithText("Me").performClick()
        rule.onNodeWithText("Auto backup").performClick()
        rule.onNodeWithText("Copy to phone gallery").assertIsOn().performClick().assertIsOff()
        rule.onNodeWithText("Auto download on connect").assertIsOff()
        rule.onNodeWithText("Connect Camera").assertIsEnabled()
        rule.runOnIdle { check(!SettingsPrefs.state.value.copyDownloadsToGallery) }
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Auto backup").performClick()
        rule.onNodeWithText("Copy to phone gallery").assertIsOff()
        rule.snapshot("backup")
    }

    @Test fun modelListIsUsefulOfflineWithoutImplyingHardwareSupport() {
        launch(zh = true, dark = true)
        rule.onNodeWithText("我的").performClick()
        rule.onNodeWithText("设备信息").performScrollTo().performClick()
        rule.onNodeWithText("SDK 可识别的机型").assertIsDisplayed()
        for (label in com.insta360lite.app.core.sdk.CameraIdentity.labels.values) {
            rule.onNodeWithText(label).assertExists()
        }
        rule.onNodeWithText("连接相机").assertIsEnabled()
        rule.snapshot("models-zh")
        rule.onNodeWithText("复制设备摘要").performScrollTo().performClick()
        rule.runOnIdle {
            val clipboard = rule.activity.getSystemService(android.content.ClipboardManager::class.java)
            val result = clipboard.primaryClip?.getItemAt(0)?.text.toString()
            check(result.contains("Insta360 Lite") && result.contains("Android") && result.contains("手机"))
        }
    }

    @Test fun gpsHasAnExplicitPermissionPath() {
        SettingsPrefs.init(rule.activity)
        GpsTracker.init(rule.activity)
        GpsTracker.setGpsEnabled(rule.activity, true)
        rule.setContent {
            Insta360LiteTheme { GpsActivityStatsScreen {} }
        }
        rule.onNodeWithText("Grant location access").assertIsDisplayed()
        rule.onNodeWithText("Start Track Recording").assertIsNotEnabled()
        rule.snapshot("gps")
    }
}
