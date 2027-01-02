package com.insta360lite.app.core.sdk

import android.Manifest
import com.arashivision.sdk.camera.core.model.CameraType
import com.arashivision.sdk.camera.core.model.FunctionMode
import com.arashivision.sdk.camera.core.model.option.StorageData
import com.arashivision.sdk.camera.core.model.photography.Exposure
import com.arashivision.sdk.camera.core.model.photography.ExposureMode
import com.arashivision.sdk.camera.core.model.photography.RecordResolution
import org.junit.Assert.*
import org.junit.Test

class CameraCapabilitiesTest {
    @Test fun everyVideoHeaderDistinguishesSizeOrientationAndFrameRate() {
        val labels = RecordResolution.entries.filter { it.width > 0 && it.height > 0 && it.fps > 0 }
            .groupBy { CaptureUiState(videoRes = it).videoResShortLabel }
        for ((label, options) in labels) {
            assertEquals(label, 1, options.map { Triple(it.width, it.height, it.fps) }.distinct().size)
            assertTrue(label.endsWith(" ${options.first().fps}"))
        }
        assertEquals("—", CaptureUiState().videoResShortLabel)
        assertEquals("—", CaptureUiState(videoRes = RecordResolution.UNKNOWN).videoResShortLabel)
    }

    @Test fun everySdkCameraHasADisplayNameAndRoundTrips() {
        val models = CameraType.entries.filter { it != CameraType.UNKNOWN }
        assertEquals(models.toSet(), CameraIdentity.labels.keys)
        for (type in models) {
            val name = CameraIdentity.labels.getValue(type)
            assertEquals("Insta360 $name", CameraIdentity.displayName(type, "ignored"))
            for (raw in listOf(type.type, type.simpleName, type.displayName, type.getProductCode()).filter { it.isNotBlank() }) {
                assertEquals(raw, name, CameraIdentity.modelHint(raw))
            }
            assertEquals(name, CameraIdentity.modelHint("Insta360 " + name.replace(' ', '_') + "_432ABC.OSC"))
        }
    }

    @Test fun sharingDeviceDetailsUsesOnlyTheSdkModelAndOmitsPrivateFields() {
        val status = DeviceStatus(
            connected = true, cameraType = CameraType.GO_3S, firmware = "v2.1", model = "Private BLE name",
            shortName = "Private name", wifiSsid = "Private hotspot", wifiPwd = "Private passphrase",
            serialNumber = "Private serial", message = "Private message", devices = listOf("Private device"),
            transport = com.arashivision.sdk.camera.core.model.ConnectType.WIFI,
        )
        fun summary(device: DeviceStatus) = com.insta360lite.app.ui.screens.deviceSummary(
            device, listOf(FunctionMode.VIDEO_NORMAL), "0.2.0 (2)", "Android 15", false,
        )
        val report = summary(status)
        assertFalse(report.contains("Private"))
        assertTrue(listOf("Insta360 Lite 0.2.0 (2)", "GO 3S", "v2.1", "Video", "Android 15", "Wi-Fi").all(report::contains))
        assertFalse(summary(status.copy(cameraType = CameraType.UNKNOWN)).contains("Private"))
        assertFalse(summary(status.copy(connected = false)).contains("v2.1"))
    }

    @Test fun futureModelsUseADisplayHintOnly() {
        assertEquals("Insta360 Camera", CameraIdentity.displayName(CameraType.UNKNOWN, ""))
        assertEquals("Insta360 X7", CameraIdentity.displayName(CameraType.UNKNOWN, "Insta360 X7_3210.OSC"))
        assertEquals("GO 3S", CameraIdentity.modelHint("Insta360 GO_3S 45678 (AA:BB)"))
        assertEquals("Ace Pro 2", CameraIdentity.modelHint("IAC3 Q2T4A"))
        assertEquals("X4 Air", CameraIdentity.modelHint("X4-Air 1A2B"))
    }

    @Test fun matchingRequiresTheSameModelAndUniqueSuffix() {
        assertTrue(CameraIdentity.matchesDevice("Insta360 X5_12ABCD.OSC", "X5 12abcd"))
        assertTrue(CameraIdentity.matchesDevice("GO-3S_0011.ONE", "Insta360 GO 3S 0011"))
        assertFalse(CameraIdentity.matchesDevice("X5_1111.OSC", "X5 2222"))
        assertFalse(CameraIdentity.matchesDevice("X5_1111.OSC", "X4 1111"))
        assertFalse(CameraIdentity.matchesDevice("X5", "X5"))
        assertFalse(CameraIdentity.matchesDevice("GO Ultra", "GO Ultra"))
        assertFalse(CameraIdentity.matchesDevice("A3", "A3"))
        assertFalse(CameraIdentity.matchesDevice("", ""))
    }

    @Test fun hotspotDetectionRejectsAccessoriesAndAmbiguousAliases() {
        assertTrue(CameraIdentity.isCameraHotspot("\"Insta360 X6_1234.OSC\""))
        assertTrue(CameraIdentity.isCameraHotspot("Insta360 Ace Pro 2 4321"))
        assertFalse(CameraIdentity.isCameraHotspot("Insta360 Link 2"))
        assertFalse(CameraIdentity.isCameraHotspot("Insta360 Flow 2.OSC"))
        assertFalse(CameraIdentity.isCameraHotspot("B2"))
        assertFalse(CameraIdentity.isCameraHotspot("Guest WiFi"))
        assertFalse(CameraIdentity.isCameraHotspot("Conference.OSC"))
        assertFalse(CameraIdentity.isCameraHotspot("Guest.ONE"))
        assertFalse(CameraIdentity.isCameraHotspot("GO Home"))
        assertTrue(CameraIdentity.isCameraHotspot("X4_Air_3210"))
        assertTrue(CameraIdentity.isCameraHotspot("Insta360 X7_3210.OSC"))
    }

    @Test fun permissionsFollowPhoneVersion() {
        assertEquals(setOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION),
            connectionPermissions(29).toSet())
        assertTrue(connectionPermissions(31).containsAll(connectionPermissions(30)))
        assertTrue(Manifest.permission.BLUETOOTH_CONNECT in connectionPermissions(32))
        assertFalse(Manifest.permission.ACCESS_FINE_LOCATION in connectionPermissions(33))
        assertTrue(Manifest.permission.NEARBY_WIFI_DEVICES in connectionPermissions(35))
    }

    @Test fun locationChecksAreLimitedToDiscoveryAndFailedAutomaticJoinsOnOlderPhones() {
        for (api in 29..36) {
            assertFalse(needsLocationServices(api, scan = false))
            assertEquals(api < 31, needsLocationServices(api, scan = true))
            assertEquals(api < 33, needsLocationServices(api, scan = false, joinFailed = true))
        }
    }

    @Test fun noUnsupportedFallbackAndNoLiveModesOnShutter() {
        val live = FunctionMode.VIDEO_LIVE
        val video = FunctionMode.VIDEO_NORMAL
        assertNull(selectMode(listOf(live, FunctionMode.NONE, FunctionMode.VIDEO_CAMERA_LIVE), live))
        assertEquals(video, selectMode(listOf(video), FunctionMode.PHOTO_NORMAL))
        assertEquals(video, selectMode(emptyList(), video))
        assertNull(selectMode(emptyList(), null))
        assertFalse(CaptureUiState().canShoot)
    }

    @Test fun timedAndCountModesUseStopEvenForPhotos() {
        assertTrue(FunctionMode.PHOTO_INTERVAL.hasManualStop())
        assertTrue(FunctionMode.VIDEO_NORMAL.hasManualStop())
        assertFalse(FunctionMode.PHOTO_NORMAL.hasManualStop())
        val interval = CaptureUiState(functionMode = FunctionMode.PHOTO_INTERVAL, isWorking = true)
        assertFalse(interval.canShoot)
        assertTrue(interval.copy(canStop = true).canShoot)
        assertFalse(interval.copy(canStop = true, commandPending = true).canShoot)
        assertFalse(interval.adjustable)
    }

    @Test fun lateProgressCannotRestartCaptureOrReenableStop() {
        val mode = FunctionMode.PHOTO_INTERVAL
        val idle = CaptureUiState(functionMode = mode)
        assertSame(idle, idle.progress(mode, count = 1))
        val working = idle.copy(isWorking = true, canStop = true, photoCount = 4)
        assertSame(working, working.progress(FunctionMode.VIDEO_NORMAL, seconds = 5L))
        assertEquals(4, working.progress(mode, count = 2).photoCount)
        assertEquals(5, working.progress(mode, count = 5).photoCount)
        val stopping = working.copy(canStop = false).progress(mode, count = 6)
        assertFalse(stopping.canShoot)
        assertFalse(stopping.canStop)
        assertTrue(stopping.isWorking)
    }

    @Test fun refreshingCameraSettingsCannotUndoANewerCaptureCallback() {
        val video = FunctionMode.VIDEO_NORMAL
        val idle = CaptureUiState(functionMode = video)
        assertSame(idle, idle.withCaptureSnapshot(video, working = true, statusChanged = true))
        val active = idle.copy(isWorking = true, canStop = true, recordSeconds = 21)
        assertSame(active, active.withCaptureSnapshot(video, working = false, statusChanged = true))
        val stopping = active.copy(canStop = false)
        assertFalse(stopping.withCaptureSnapshot(video, working = true, statusChanged = true).canShoot)
        assertEquals(21L, active.withCaptureSnapshot(video, working = true, statusChanged = false).recordSeconds)
        assertEquals(idle, active.withCaptureSnapshot(video, working = false, statusChanged = false))
        val next = active.withCaptureSnapshot(FunctionMode.PHOTO_INTERVAL, working = true, statusChanged = false)
        assertEquals(0L, next.recordSeconds)
        assertTrue(next.canStop)
    }

    @Test fun synchronizingPreventsNewCommandsButDoesNotHideStop() {
        val preparing = CaptureUiState(functionMode = FunctionMode.VIDEO_NORMAL, preparingPreview = true)
        assertFalse(preparing.canShoot)
        assertFalse(preparing.adjustable)
        assertTrue(preparing.copy(isWorking = true, canStop = true, loadingParams = true).canShoot)
        assertTrue(preparing.copy(preparingPreview = false).canShoot)
    }

    @Test fun batteryAndStorageNotificationsDuringRefreshTakePrecedenceIndependently() {
        val before = DeviceStatus(connected = true, battery = 55, storageFreeGb = 4.0, storageTotalGb = 32.0)
        val snapshot = before.copy(firmware = "v1", battery = 53, storageFreeGb = 3.0)
        val power = before.copy(battery = 14, lowBattery = true).mergeRefresh(before, snapshot)
        assertEquals(snapshot.copy(battery = 14, lowBattery = true), power)
        val removed = before.copy(storageFreeGb = 0.0, storageTotalGb = 0.0).mergeRefresh(before, snapshot)
        assertEquals(snapshot.copy(storageFreeGb = 0.0, storageTotalGb = 0.0), removed)
        assertEquals(snapshot, before.mergeRefresh(before, snapshot))
    }

    @Test fun manualExposureRespectsLockedIsoAndShutter() {
        val iso = CaptureOption("exposure_iso", 200, listOf(0, 100, 200))
        val speed = CaptureOption("exposure_shutter_speed", 1.0 to 60.0, listOf(Exposure.AUTO_SHUTTER_SPEED, 1.0 to 60.0))
        val ev = CaptureOption("exposure_bias", 0.0, listOf(-1.0, 0.0, 1.0))
        val mode = CaptureOption("exposure_program", ExposureMode.MANUAL, listOf(ExposureMode.MANUAL, ExposureMode.AUTO))
        val manual = listOf(mode, iso, speed, ev)
        assertFalse(ev in visibleOptions(manual, pro = false))
        assertTrue(ev in visibleOptions(manual, pro = true))
        assertTrue(ev in visibleOptions(listOf(mode, iso.copy(current = 0), speed, ev), false))
        val automatic = visibleOptions(listOf(mode.copy(current = ExposureMode.AUTO), iso, speed, ev), false)
        assertFalse(iso in automatic)
        assertFalse(speed in automatic)
        assertTrue(ev in automatic)
        assertEquals("1/60", speed.display(speed.current))
    }

    @Test fun unsafeDeviceOperationsRequireKnownGoodInputs() {
        assertFalse(enoughPowerForUpgrade(-1))
        assertFalse(enoughPowerForUpgrade(0))
        assertFalse(enoughPowerForUpgrade(50))
        assertTrue(enoughPowerForUpgrade(51))
        assertFalse(enoughPowerForUpgrade(255))
        assertFalse(canFormat(StorageData.State.NO_CARD))
        assertFalse(canFormat(StorageData.State.WP_CARD))
        assertTrue(canFormat(StorageData.State.INVALID_FORMAT))
        assertFalse(validCountry("AB"))
        assertTrue(validCountry("CN"))
    }
}
