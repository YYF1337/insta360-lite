# Insta360 Lite

English | [简体中文](README.md)

Android client built on the Insta360 Camera SDK and Media SDK (`2.3.2`) (v`0.1.0`), written in Kotlin and Jetpack Compose. Covers BLE/Wi-Fi connection, live preview and capture control, device management, media download and reframing export, MP4 editing and RTMP push control. Verified on hardware on the Insta360 X5 only.

## Preface

To address the official Insta360 app's **1.6 GB+** package size, this project keeps only core shooting and device features on the official SDKs and removes AI, community, store and cloud modules.

| Metric | Value |
| --- | --- |
| Official package size | 1.6 GB+ |
| Release APK size | **73.85 MiB (77.44 MB)** |
| Size relative to official package | **4.84%** (vs 1.6 GB) |
| Size reduction | **95.16%** |

## Features

| Module | Status (X5) | Scope |
| --- | --- | --- |
| Connection | Implemented (verified on device) | 10 s BLE scan; BLE switches camera Wi-Fi to AP, reads credentials, joins hotspot via `WifiNetworkSpecifier` (WPA2) and binds process network, releases BLE and opens `ConnectType.WIFI` channel; direct `wlan0` Wi-Fi when already on hotspot; `connectedDevice` foreground service |
| Preview & capture | Implemented (verified on device) | `InstaCapturePlayerView` live preview; 360° drag and pinch FOV zoom; parameter whitelists from `getSupported()` (EV/WB/ISO, exposure, timer, FOV, `FlowStateLevel` stabilization, `VideoGammaMode` color, resolution/aspect, HDR; `VIDEO_LIVE`/`NONE` filtered); lens switch/flip; Horizon Lock; sensor-based level gauge; latest-media thumbnail |
| Device tools | Implemented | Serial/firmware/battery/storage/Wi-Fi readout; storage format and main storage switch, beep mute, body grid, Wi-Fi channel/country, gyro calibration, shutdown; Wi-Fi password masked by default (Show/Hide toggle) |
| Media library | Partial | `WorkManager` lists, thumbnail cache, filter/favorites/multi-select download & delete (with confirmation dialog), auto-download option (waits for list reload), `.mp4`/`.jpg` Gallery mirroring; detail view modes, Color+/De-purple/Dynamic Stitch/LRV; `ExporterManager` flat or 360° export |
| Editing | Partial | MP4 import; trim, speed (0.5x–2x), mute, reorder, HSL color presets, aspect crop; text watermark (corner, timestamp, preview overlay, two-way settings sync); parameter template presets; continuous ExoPlayer multi-clip preview; Media3 `Transformer` H.264/AAC composition; JSON drafts |
| RTMP | Push untested | `preview.startLive`/`stopLive` and `CameraLiveListener` callbacks; `rtmp://` URL, 4 resolutions, `PANO_STITCH`/`PANO_CAPTURE` modes; `fps` fixed at 30, `bitrate` fixed at 8 |
| GPS / accessories | Partial | Phone location stats, 50 local track summaries, per-second `setGpsInfo` during recording; generic BLE scan (20 s timeout) and `createBond()` pairing |
| Firmware update | Flash untested | Local `.bin` picked via SAF and uploaded with progress callback; low-battery guard (blocks at 1–49% when not charging); cached package cleaned up after upgrade or on screen exit |

## Screenshots

| Home | Capture | Params |
| --- | --- | --- |
| <img src="docs/screenshots/home.png" alt="home" width="240"> | <img src="docs/screenshots/capture.png" alt="capture" width="240"> | <img src="docs/screenshots/capture-params.png" alt="params" width="240"> |
| <img src="docs/screenshots/edit.png" alt="edit" width="240"> | <img src="docs/screenshots/live-stream.png" alt="live" width="240"> | |

## Build and Installation

Requires JDK 17 and Android SDK 35 (`minSdk 29`); target device ABI must be `arm64-v8a`. `sdk-camera`/`sdk-media` come from the Insta360 Maven repo (`https://androidsdk.insta360.com/repository/maven-public/`); `settings.gradle.kts` already configures the official shared guest credentials, so dependencies resolve directly.

```bash
# Debug
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk

# Release
./gradlew :app:assembleRelease
```

Use `.\gradlew.bat` on Windows. Release artifacts are in `app/build/outputs/apk/release/`: signed automatically when `keystore.properties` (`storeFile`/`storePassword`/`keyAlias`/`keyPassword`) exists in the root, otherwise written as `app-release-unsigned.apk`. Prebuilt signed `arm64-v8a` Release APKs are also available on [GitHub Releases](https://github.com/YYF1337/insta360-lite/releases).

CI workflow: `.github/workflows/release.yml` runs `assembleRelease` on manual dispatch or `v*` tag pushes. Set GitHub Secrets `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD` to sign with your release key and attach the APK to the GitHub Release; without them the test-signed `insta360-lite-ci.apk` is kept only as a workflow artifact, not attached to formal Releases.

## Implementation Details

- **APK size optimizations (`app/build.gradle.kts`)**: `packaging.jniLibs.useLegacyPackaging = true` and `packaging.dex.useLegacyPackaging = true` compress native libraries and DEX inside the APK, combined with `arm64-v8a` single-ABI filtering and Release R8/resource shrinking: **Debug APK drops from 248.65 MiB to 106.08 MiB (-57.4%), and the signed Release APK is 73.84 MiB (-70.3% vs original Debug)**. Trade-off: the system unpacks compressed libraries at install time. `proguard-rules.pro` keeps native-method declaring classes, `.so`-referenced JNI classes and Horizon reflection targets; the Release build passed on-device regression on X5.
- **Connection and reconnect (`core/sdk/CameraSdk.kt`)**: after BLE connect, checks `WiFiData.Mode.AP` (500 ms polling, up to 10 tries), joins hotspot via `WifiNetworkSpecifier` (45 s timeout), calls `bindProcessToNetwork` and releases BLE before opening the Wi-Fi control channel. Disconnect stops preview, releases device and unbinds network. Channel changes wait 4 s and reconnect via the `wlan0` handle.
- **Preview state machine (`core/sdk/PreviewController.kt`)**: starts stream after a 3.5 s settle delay; `switchMutex` serializes switches, `switchReqSeq` drops superseded requests and `nonce` blocks stale render callbacks. `onLoadingFinish` binds pipeline and calls `requestStreamIframe()`, with up to 3 retries (600 ms linear backoff).
- **360° gesture bridge (`PreviewController.PanoGestureBox`)**: SDK `destroyRender()` nulls internal `mGestureDetector`. Reflection reads `capturePlayerView`/`mGestureController`/`mGestureDetector` and calls `createController`/`bindController` when needed; single-finger events go to `GestureController.onUpdate` (`GravityUp`, `syncEuler=false`). A second finger injects `ACTION_CANCEL` then scales `setFov` by span ratio (`0.35..2.05` rad).
- **Parameters and Horizon Lock (`core/sdk/CaptureController.kt`)**: `refreshParams` runs 10 s `syncAllParams` under a `Mutex` and re-fetches after failed writes. Shutter is guarded by `shutterInFlight` with a 2.5 s cooldown. Horizon Lock reflects `CameraService.getCamera` to get `DeviceCoreImpl`, reads `photographyOptionDelegate`, calls `PhotographyOptionDelegateImpl.getPhotographyOption` and `DeviceCoreImpl` `setPhotographyOptions*` (JVM names carry Kotlin `Result` inline suffixes, matched by prefix/wildcard; `Continuation` passed manually for suspend). Enums load via `Class.forName` + `enumConstants`.
- **Level gauge and thumbnail (`CaptureScreen.kt`)**: registers `TYPE_GRAVITY` (fallback accelerometer) when level gauge is enabled and draws a horizon line perpendicular to the gravity up-vector in screen coordinates (fixed center reference marks). Bottom-left loads the latest `MediaLibrary` thumbnail and refreshes after capture-finish events.
- **Export and watermark**: detail pages use `MediaExport` (`ExporterManager`, `loadExtraData` and player teardown before export, static `yaw`/`pitch`/`roll`/`fov`/`distance` at export click, 30 fps / 30 Mbps defaults). Editing uses `VideoEditEngine` (Media3 `Transformer`: `EditedMediaItemSequence`, `Presentation` ratio, `HslAdjustment`/`Contrast`/`Brightness` presets, `TextOverlay` watermark). Watermark uses `SettingsPrefs.watermarkCorner` (NDC `(-1,-1)` bottom-left to `(1,1)` top-right with matching overlay corner anchor at `±0.94` so text stays inside frame) and `watermarkShowTime` (52sp text, 30sp timestamp), synced two-way through `SettingsPrefs` across the settings page, Editor and `VideoEditEngine`. Both export pipelines delete `cacheDir` intermediates after Gallery save and on failure/cancel, and clean leftovers older than 1 hour.
- **Multi-clip preview (`EditorScreen.kt`)**: `ExoPlayer.setMediaItems` loads all clips (`mediaId` set to clip ID); `Player.Listener.onMediaItemTransition` applies each clip's speed and mute and updates selection; tapping a timeline chip seeks directly via `seekTo(index, 0)`.
- **Downloads and storage**: download callback order is `(totalBytes, downloadedBytes)`; thumbnail `LruCache` is `maxMemory/12` (min 16 MB); MediaStore uses `IS_PENDING=1→0`; auto-download runs after `reloadNow()` `join()` completes; `isDownloaded` checks file name, size and local file existence. Navigation uses `AppRoot`'s `tab`/`captureOpen` and `>`-delimited string stack; persistence lives only in `SharedPreferences`.

## Limitations

- **Unverified areas**: other mapped models have no hardware tests, and external RTMP push or real firmware flashing was not run end-to-end (Release camera connection, preview, Horizon Lock, 360° gestures and local batch-delete confirmation, multi-clip preview and watermark overlay were tested on device).
- **No watermark in detail export**: Media SDK `VideoExportParams`/`ImageExportParams` have no watermark field, so text watermark only applies to Editor `Transformer` exports; watermark is plain static text (no font/outline/animation styling).
- **Editing boundaries**: MP4 only (raw `.insv` must be exported to MP4 via detail `ExporterManager` first); no `.cube` LUTs, stickers, subtitle track, transitions or keyframed reframing; templates are parameter presets rather than animated templates; detail flat reframe uses one static viewpoint.
- **Drafts and cache**: imported MP4s referenced by drafts live in `cacheDir/imports`, so manually clearing app cache (or OS cache eviction under storage pressure) breaks draft references. Intermediates left by abrupt process death rely on the 1-hour stale cleanup.
- **Capture timing protection**: shutter waits a full 2.5 s after mode/lens switches, and `onCaptureError` within 8 s is suppressed (prevents pipeline-rebuild noise but can mask real errors inside that window). Kept intentionally for X5 capture stability.
- **Feature boundaries**: GPS tracks stay local on the phone (no track export or video overlay burn-in); accessories page is a generic BLE scanner and pairing tool with no printer or remote proprietary protocols.
- **Build cost and toolchain warnings**: full R8 takes several minutes (about 4–8 minutes on this large SDK). AGP 8.9.1's R8 prints `parsing kotlin metadata` warnings for Kotlin 2.3.20 (core Release paths passed on-device regression). Release is unsigned without `keystore.properties`.
- **Project hygiene**: UI strings are hardcoded English (no `strings.xml`), and no unit tests or CI workflows are committed. X5 reports `battery_level=0` on external adapter power.

## License

Own source code and documentation are licensed under MIT + NO CLAUDE License (`MITNC-1.0`). Full text: [LICENSE](LICENSE).
