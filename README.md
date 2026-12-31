# Insta360 Lite

[English](README.en.md) | 简体中文

基于 Insta360 Camera SDK 与 Media SDK（`2.3.2`）实现的 Android 客户端（v`0.1.0`），使用 Kotlin 与 Jetpack Compose。覆盖 BLE/Wi-Fi 连接、实时预览与拍摄控制、设备管理、素材下载与取景导出、MP4 剪辑和 RTMP 推流控制。目前仅在 Insta360 X5 上完成真机验证。

## 前言

针对 Insta360 官方 App 安装包 **1.6 GB+** 过大的问题，本项目基于官方 SDK 仅保留核心拍摄与设备功能，去除 AI、社区、商城与云模块。

| 指标 | 数值 |
| --- | --- |
| 官方安装包大小 | 1.6 GB+ |
| 本项目 Release 包大小 | **73.85 MiB（77.44 MB）** |
| 体积占比 | **4.84%**（按 1.6 GB 计） |
| 体积缩减比例 | **95.16%** |

## 功能

| 模块 | 状态（X5） | 实现范围 |
| --- | --- | --- |
| 连接 | 已实现（真机已验证） | BLE 10 s 扫描；BLE 切相机 Wi-Fi 至 AP、读取凭据、`WifiNetworkSpecifier`（WPA2）加入热点并绑定进程网络、释放 BLE 后建立 `ConnectType.WIFI` 通道；已处相机热点时 `wlan0` 直连；`connectedDevice` 前台服务保活 |
| 预览与拍摄 | 已实现（真机已验证） | `InstaCapturePlayerView` 实时预览；360° 单指拖动与双指 FOV 缩放；参数白名单来自 `getSupported()`（EV/WB/ISO、曝光、倒计时、FOV、`FlowStateLevel` 防抖、`VideoGammaMode` 色彩、分辨率画幅、HDR，过滤 `VIDEO_LIVE`/`NONE`）；镜头切换与翻转；地平线锁定；传感器水平仪；最新素材缩略图 |
| 设备控制 | 已实现 | 序列号/固件/电量/存储/Wi-Fi 状态读取；存储格式化与主存储切换、静音、机身网格、Wi-Fi 信道/国家码、陀螺仪校准、关机；Wi-Fi 密码默认遮罩（Show/Hide 切换） |
| 媒体库 | 部分实现 | `WorkManager` 列表、缩略图缓存、过滤/收藏/多选下载与删除（多选删除有确认弹窗）、连接自动下载（等待列表刷新完成后执行）、`.mp4`/`.jpg` 镜像相册；详情页视角切换、Color+/De-purple/动态拼接/LRV；`ExporterManager` 平面取景或 360° 导出 |
| 剪辑 | 部分实现 | 导入 MP4；裁剪、倍速（0.5x–2x）、静音、排序、HSL 色彩预设、画幅裁切；文字水印（位置、时间戳、预览叠加与设置双向同步）；参数模板预设；ExoPlayer 多片段连续预览；Media3 `Transformer` 合成 H.264/AAC MP4；JSON 草稿 |
| RTMP | 未实测推流 | `preview.startLive`/`stopLive` 与 `CameraLiveListener` 回调；`rtmp://` 地址、4 档分辨率、`PANO_STITCH`/`PANO_CAPTURE` 模式；`fps` 固定 30、`bitrate` 固定 8 |
| GPS / 配件 | 部分实现 | 手机定位统计、50 条本地轨迹摘要、录像时每秒 `setGpsInfo`；通用 BLE 扫描（20 s 超时）与 `createBond()` 配对 |
| 固件升级 | 未实测刷机 | SAF 选本地 `.bin` 上传并回调进度；低电量拦截（1–49% 且未接电源时阻止）；升级结束或离开页面清理缓存固件包 |

## 截图

| Home | Capture | Params |
| --- | --- | --- |
| <img src="docs/screenshots/home.png" alt="home" width="240"> | <img src="docs/screenshots/capture.png" alt="capture" width="240"> | <img src="docs/screenshots/capture-params.png" alt="params" width="240"> |
| <img src="docs/screenshots/edit.png" alt="edit" width="240"> | <img src="docs/screenshots/live-stream.png" alt="live" width="240"> | |

## 安装与构建

要求 JDK 17、Android SDK 35（`minSdk 29`），运行设备 ABI 为 `arm64-v8a`。`sdk-camera`/`sdk-media` 来自 Insta360 Maven 仓库（`https://androidsdk.insta360.com/repository/maven-public/`），`settings.gradle.kts` 已内置官方共享访客凭据，可直接拉取。

```bash
# Debug
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk

# Release
./gradlew :app:assembleRelease
```

Windows 下将 `./gradlew` 换为 `.\gradlew.bat`。Release 产物位于 `app/build/outputs/apk/release/`；根目录存在 `keystore.properties`（`storeFile`/`storePassword`/`keyAlias`/`keyPassword`）时自动签名，否则生成 `app-release-unsigned.apk`。已签名的 `arm64-v8a` Release APK 也可直接从 [GitHub Releases](https://github.com/YYF1337/insta360-lite/releases) 下载安装。

CI 见 `.github/workflows/release.yml`：手动触发或推送 `v*` 标签时执行 `assembleRelease`。配置 GitHub Secrets `RELEASE_KEYSTORE_BASE64`、`RELEASE_STORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD` 后使用正式签名并发布到 GitHub Release；未配置时测试签名包 `insta360-lite-ci.apk` 仅作为 Actions Artifact 保留，不写入正式 Release。

## 实现细节

- **包体优化（`app/build.gradle.kts`）**：`packaging.jniLibs.useLegacyPackaging = true` 与 `packaging.dex.useLegacyPackaging = true` 将原生库和 DEX 压缩存储在 APK 内，配合 `arm64-v8a` 单 ABI 与 Release R8/资源压缩：**Debug APK 从 248.65 MiB 降至 106.08 MiB（-57.4%），Release 已签名包为 73.84 MiB（较原 Debug 减小 70.3%）**。代价是系统安装时需解包压缩的库文件。`proguard-rules.pro` 针对声明 native 方法的类、`.so` 内引用的 JNI 类以及 Horizon 反射目标补齐 keep 规则，Release 已在 X5 真机回归通过。
- **连接与重连（`core/sdk/CameraSdk.kt`）**：BLE 连上后检查 `WiFiData.Mode.AP`（500 ms 轮询最多 10 次），`WifiNetworkSpecifier` 加热点（45 s 超时），`bindProcessToNetwork` 后释放 BLE 再建 Wi-Fi 控制通道；断连时停预览、释放设备并解绑网络。改信道后等待 4 s 按 `wlan0` 句柄重连。
- **预览状态机（`core/sdk/PreviewController.kt`）**：3.5 s 控制会话稳定延迟后启动流；`switchMutex` 串行化切换、`switchReqSeq` 丢弃过期请求、`nonce` 防旧渲染回调串台；`onLoadingFinish` 绑管线并 `requestStreamIframe()`，失败最多重试 3 次（600 ms 递增退避）。
- **360° 手势桥（`PreviewController.PanoGestureBox`）**：SDK `destroyRender()` 会置空内部 `mGestureDetector`，代码反射 `capturePlayerView`/`mGestureController`/`mGestureDetector`，必要时调 `createController`/`bindController` 重建，单指事件转发 `GestureController.onUpdate`（`GravityUp`、`syncEuler=false`）；双指按下注入 `ACTION_CANCEL` 后按间距比例调 `setFov`（`0.35..2.05` rad）。
- **参数与地平线锁（`core/sdk/CaptureController.kt`）**：`refreshParams` 在 `Mutex` 下 10 s `syncAllParams`；写参数失败延迟重拉。快门 `shutterInFlight` 去重并受 2.5 s 切换冷却约束。地平线锁反射 `CameraService.getCamera` 取 `DeviceCoreImpl`，经 `photographyOptionDelegate` 调 `PhotographyOptionDelegateImpl.getPhotographyOption` 与 `DeviceCoreImpl` 的 `setPhotographyOptions*`（JVM 方法名带 `Result` 内联后缀，以 `startsWith`/通配匹配；挂起参数手动传 `Continuation`）。枚举通过 `Class.forName` + `enumConstants` 解析。
- **传感器水平仪与缩略图（`CaptureScreen.kt`）**：开启水平仪时注册 `TYPE_GRAVITY`（回退加速度计）监听，按重力向量在屏幕坐标系中的垂线方向实时绘制水平线（中心参考线固定）。左下角加载 `MediaLibrary` 最新素材缩略图，捕获完成事件触发延迟刷新媒体库。
- **导出与水印**：详情页走 `MediaExport`（`ExporterManager`，`loadExtraData` 后销毁播放器再导出，平面取景取点击时 `yaw`/`pitch`/`roll`/`fov`/`distance` 静态值，默认 30 fps/30 Mbps）。剪辑页走 `VideoEditEngine`（Media3 `Transformer`：`EditedMediaItemSequence` 拼接、`Presentation` 画幅、`HslAdjustment`/`Contrast`/`Brightness` 预设、`TextOverlay` 水印）。水印读取 `SettingsPrefs.watermarkCorner`（按 NDC `(-1,-1)` 左下至 `(1,1)` 右上对齐对应角锚点，取值 `±0.94` 防越界）与 `watermarkShowTime`（文字 52sp、时间戳 30sp），`VideoEditEngine` 与 `WatermarkSettingsScreen`、Editor 页通过 `SettingsPrefs` 双向同步。两条导出管线在成功写入相册后删除 `cacheDir` 临时文件，失败/取消时同样清理，并定期清理超 1 小时残留文件。
- **多片段预览（`EditorScreen.kt`）**：`ExoPlayer.setMediaItems` 装载全部片段（`mediaId` 关联片段 ID），通过 `Player.Listener.onMediaItemTransition` 在切换片段时应用该片段倍速与静音并更新选中态；点选时间线片段直接 `seekTo(index, 0)` 播放。
- **媒体下载与存储**：下载回调顺序 `(totalBytes, downloadedBytes)`；缩略图 `LruCache` 容量 `maxMemory/12`（下限 16 MB）；MediaStore 使用 `IS_PENDING=1→0`；自动下载在 `reloadNow()` 完成 `join()` 后执行；`isDownloaded` 结合文件名、文件大小与本地文件存在性判断。导航由 `AppRoot` 的 `tab`/`captureOpen`/`>` 分隔字符串栈驱动，持久化仅存于 `SharedPreferences`。

## 已知限制

- **未验证范围**：其他映射机型未做真机验证；RTMP 对外推流与真实固件刷写未做端到端实测（Release 包连接、预览、地平线锁、360° 手势及本机多选确认、多片段预览与水印叠加均已实测）。
- **详情页导出无水印**：Media SDK 的 `VideoExportParams`/`ImageExportParams` 没有水印字段，文字水印只在剪辑页 `Transformer` 导出中生效；水印为静态纯文本样式（无字体/描边/动画）。
- **剪辑功能边界**：仅处理 MP4（原始 `.insv` 须先经详情页 `ExporterManager` 导出为 MP4）；无 `.cube` LUT、贴纸、独立字幕轨、转场和关键帧运镜；模板为参数预设而非动效模板；平面取景导出为导出瞬间的单一静态视角。
- **草稿与缓存**：草稿引用的导入 MP4 保存在 `cacheDir/imports`，用户手动清除应用缓存或系统因存储不足清理缓存后草稿引用失效；上传失败等极端中断残留的临时文件依赖 1 小时过期清理。
- **拍摄时序保护**：模式/镜头切换后快门强制等待满 2.5 s，切换后 8 s 内 `onCaptureError` 被抑制（避免管线重建误报，但可能掩盖切换窗口内的真实错误）。保留该时序以维持 X5 拍摄稳定性。
- **功能边界**：GPS 轨迹只存手机本地、不导出轨迹文件也不烧录进视频；配件页仅为通用 BLE 扫描与系统配对，不含打印机或遥控器专用协议。
- **构建成本与工具链告警**：全量 R8 压缩在本项目大型 SDK 上耗时较长（约 4–8 分钟）；AGP 8.9.1 自带 R8 解析 Kotlin 2.3.20 元数据时打印 `parsing kotlin metadata` 警告（Release 真机核心链路回归已通过）。未提供 `keystore.properties` 时 Release 输出未签名包。
- **工程现状**：UI 文案为英文硬编码（无 `strings.xml`），仓库未包含单元测试或 CI 工作流；X5 外接电源时相机上报 `battery_level=0` 界面显示 `0%`。

## 许可证

自有代码与文档采用 MIT + NO CLAUDE License（`MITNC-1.0`），全文见 [LICENSE](LICENSE)。
