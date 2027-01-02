# Insta360 Lite 0.2.0

English · [简体中文](README.md)

## Preface

A lightweight, unofficial Insta360 APP for Android 10+ (`arm64-v8a`). No sign-in, social feed, store or cloud storage.

### Package size comparison

| Official APP | Insta360 Lite |
| :---: | :---: |
| 1.6 GB+ | **77.16 MB** |

Using 1.6 GB as the historical reference, Insta360 Lite is **4.82%** of the official APP’s size, a **95.18%** reduction.

## Main features

- **Capture**  Preview shots, take photos, record video and adjust exposure remotely.
- **Album**  Search, mark favorites, queue downloads, back up and export 360° media.
- **Editing**  Combine, split, retime and color clips, then save a draft.
- **More**  GPS tracking, RTMP streaming and device management.

## Changes in 0.2.0

- Added a download queue, sorting by download time and warnings for files used in drafts.
- Improved camera connections and backup verification. Fixed crashes during 360° preview and export, and stalls when exporting clips at different speeds.
- Removed unnecessary storage permissions. Dropped the camera model table, APK path instructions and outdated screenshots from the README.

## Screens

| Home | Edit | Me |
| --- | --- | --- |
| ![Home and camera connection](docs/screenshots/lite-home.png) | ![Editor and presets](docs/screenshots/lite-edit.png) | ![Device, appearance and language settings](docs/screenshots/lite-me.png) |

| Album | Capture settings | Download queue |
| --- | --- | --- |
| ![Album grid with sample thumbnails](docs/screenshots/lite-album.png) | ![Simulated interval photo options](docs/screenshots/lite-capture.png) | ![Download progress and queued files](docs/screenshots/lite-queue.png) |

## Build

| JDK | Android SDK |
| :---: | :---: |
| 17 | 35 |

```bash
./gradlew :app:assembleRelease
./gradlew :app:testDebugUnitTest :app:lintRelease
```

## License

[MIT + NO CLAUDE License](LICENSE) (`MITNC-1.0`)

---

**Looking for a lighter APP with 32-bit support?** Try [Insta360 Wear](https://github.com/YYF1337/insta360-wear).
