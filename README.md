# Insta360 Lite 0.2.0

[English](README.en.md) · 简体中文

## 前言

一款轻量的非官方 Insta360 APP，适用于 Android 10+（`arm64-v8a`）。无需登录，无社区、商城和云盘。

### 安装包体积对比

| 官方 APP | Insta360 Lite |
| :---: | :---: |
| 1.6 GB+ | **77.16 MB** |

按官方 APP 的历史参考值 1.6 GB 计算，Insta360 Lite 体积占比为 **4.82%**，缩减 **95.18%**。

## 主要功能

- **拍摄**　实时预览、遥控拍照和录像、调整曝光。
- **相册**　搜索、收藏、批量下载、自动备份和全景导出。
- **剪辑**　拼接、分割、调速、调色和保存草稿。
- **其他**　GPS 轨迹、RTMP 直播和设备管理。

## 0.2.0 更新

- 新增下载队列、按下载时间排序和草稿引用提醒。
- 改进相机连接和备份核验，修复全景预览、导出闪退和变速剪辑卡顿。
- 移除多余的存储权限，删除 README 中的机型表、APK 路径说明和旧截图。

## 界面

| 首页 | 剪辑 | 我的 |
| --- | --- | --- |
| ![首页和连接入口](docs/screenshots/lite-home.png) | ![剪辑和预设](docs/screenshots/lite-edit.png) | ![设备管理、主题及语言](docs/screenshots/lite-me.png) |

| 相册 | 拍摄参数 | 下载队列 |
| --- | --- | --- |
| ![相册网格和模拟素材](docs/screenshots/lite-album.png) | ![模拟间隔拍摄参数](docs/screenshots/lite-capture.png) | ![下载进度和排队文件](docs/screenshots/lite-queue.png) |

## 构建

| JDK | Android SDK |
| :---: | :---: |
| 17 | 35 |

```bash
./gradlew :app:assembleRelease
./gradlew :app:testDebugUnitTest :app:lintRelease
```

## 许可证

[MIT + NO CLAUDE License](LICENSE)（`MITNC-1.0`）

---

**需要更轻量、支持 32 位的 APP？** 试试 [Insta360 Wear](https://github.com/YYF1337/insta360-wear)。
