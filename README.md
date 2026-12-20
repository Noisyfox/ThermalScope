<p align="center">
  <img src="docs/images/logo.png" width="128" alt="ThermalScope Logo" />
</p>

<h1 align="center">ThermalScope</h1>

<p align="center">
  <b>A clean, modern, 64-bit native Kotlin Android app & open USB OTG driver for Magnity (巨哥电子) and HIKMICRO (海康微影) thermal cameras.</b>
</p>

<p align="center">
  <b>English</b> | <a href="README_ZH.md">简体中文</a> | <a href="PROTOCOL.md">USB Protocol Spec (协议文档)</a>
</p>

---

## Overview

**ThermalScope** (v1.3.0) is a ground-up 64-bit pure Kotlin Android thermal imaging app supporting both **Magnity (巨哥电子) MAG-Core / MAG-Mx** (`VID 0x833C`, `PID 0x0001` / `0x0002`) and **HIKMICRO (海康微影) UVC + XU** (`VID 0x2BDF`, `PID 0x0101` / UVC 2.0) USB OTG thermal cameras.

The legacy vendor apps shipped 32-bit native `.so` / `libusb` binaries, suffered from USB permission failures on modern Android, and had cluttered UIs. ThermalScope replaces the stack with **100% pure Kotlin `UsbDeviceConnection` drivers**, a **Planck LWIR radiometric engine**, and a **Material 3 minimalist camera UI** — with full 64-bit (`arm64-v8a`) compatibility and zero native `.so` dependencies.

## Features

- **Pure Kotlin USB OTG Driver (`MagnityUsbDriver`)**
  - Direct Android `UsbManager` / `UsbDeviceConnection.bulkTransfer()` implementation with zero 32-bit `.so` dependencies.
  - Strict 16 KB `usbfs` bulk chunking, serialized connection lifecycle, hot-plug attach/detach recovery, and Android 12–16 compliant `PendingIntent.FLAG_MUTABLE` & `RECEIVER_NOT_EXPORTED`.
  - Complete CoreSDK (`0x833C:0x0001`) protocol support: Camera Info Block 1 & 2, `magcore.cali` calibration table download & local caching, Shutter FFC baseline calibration, and live raw 16-bit frame stream synchronization (`0x1BB1B11B` ... `0x1BB1B11C`).
- **Radiometric Temperature Engine (`PlanckRadiometry`)**
  - LWIR (8–14 μm) Planck radiation LUT inversion with emissivity, ambient/reflected temperature, distance, and atmospheric/filter transmittance correction.
  - 10 built-in material emissivity presets + `℃` / `℉` / `K` unit switching.
  - Manual & periodic Auto-FFC (every 3 / 5 min) shutter calibration.
- **Minimalist Camera-First Material 3 UI**
  - Clean light theme with monochrome line icons, native Material 3 transitions (`AnimatedContent`, `AnimatedVisibility`, `SecondaryTabRow`, `SnackbarHost`), spring shutter button, shutter flash, and haptic feedback.
  - High-frequency controls at thumb reach: `Browse / Spot / Line / Rect` ROI mode strip, Gallery, Freeze, Shutter, FFC, and 13 thermal color palettes (`IronBow`, `WhiteHot`, `BlackHot`, `Rainbow`, `GlowBow`, `Autumn`, `Winter`, `HotMetal`, `Jet`, `RedSaturation`, `HighContrast`, `IronBow2`, `Blue2Red`).
  - Low-frequency settings tucked cleanly into the top-right drawer: Manual Span, Isotherm, High/Low Temperature Alarm with vibration, 90° Rotation & Mirror, Emissivity/Ambient parameters, Language (`Follow System` / `简体中文` / `English`), and live USB Protocol Diagnostics Log.
- **Full Bilingual UI (English & 简体中文)**
  - Automatically follows your Android system language by default, with instant in-app switching (`Follow System / 简体中文 / English`) in Settings without restarting the Activity or interrupting the USB camera stream.
- **Pure Kotlin HIKMICRO UVC + XU Driver (`HikmicroUsbDriver`, new in v1.3.0)**
  - Real-time 25 FPS UVC Bulk MJPEG video streaming with strict UVC payload header validation, plus parallel low-frequency `USB_JPEGPIC_WITH_APPENDDATA` (P2P full-frame float32 temperature matrix) polling.
  - Full UVC Extension Unit (XU) control compatible with both compact `V5.5.10` (32B/8B/4B) and extended (47B/24B/29B) firmwares via safe Read-Modify-Write.
  - **Dual Measurement Modes**: switch between **App P2P Mode** (software ROI spot/line/rect + full-frame analysis) and **Hardware OSD Mode** (camera-rendered Max / Min / Avg / Center* overlays with quick toggle chips right on the main screen; center toggle adapts automatically to firmware capability).
  - **15 Hardware Palettes & Advanced Image Controls** (HIKMICRO-exclusive): 1-to-1 mapped camera palettes (`WhiteHot`, `BlackHot`, `Fusion1/2`, `Rainbow`, `Ironbow1/2`, `DarkBrown`, `Color1/2`, `IceFire`, `Rain`, `RedHot`, `GreenHot`, `DeepBlue`), Brightness, Contrast, Normal/Expert Digital Noise Reduction (General/Spatial/Temporal), LSE Detail Enhancement, Hardware Flip/Mirror, Corridor Rotation, and verified FFC shutter calibration (`sub=0x04` + `CS_COMMAND_STATE=0x06` polling).
  - **Synchronized Capture & Raw UVC Snapshot**: captures synchronized non-freeze P2P temperature + JPEG frames (with aspect-ratio-correct rendering and Spot/Line/Rect overlays) or direct raw UVC snapshots in Hardware OSD mode.
- **Scoped-Storage MediaStore Gallery, Diagnostics & Demo Mode**
  - Saves high-resolution annotated thermal snapshots (`Pictures/ThermalScope`) with zero legacy storage permissions; Android 11+ safe delete confirmation.
  - Thread-safe `ProtocolLogBuffer` preserving handshake/session logs + rolling runtime logs with one-tap export for field debugging.
  - Built-in 256×192 @ 25 FPS simulated thermal source for testing without hardware attached.

## Screenshots

<p align="center">
  <img src="docs/images/screen_camera.png" width="260" alt="ThermalScope Minimalist Camera UI" />
  &nbsp;&nbsp;&nbsp;
  <img src="docs/images/screen_live.png" width="260" alt="ThermalScope Live Thermal View" />
</p>

## Supported Hardware & Protocol

| Parameter | Magnity CoreSDK (Full) | Magnity ThermoGroup (Detected) | HIKMICRO UVC + XU (Full, v1.3.0) |
| :--- | :--- | :--- | :--- |
| **USB VID / PID** | `0x833C` / `0x0001` | `0x833C` / `0x0002` | `0x2BDF` / `0x0101` (and `0x2BDF` UVC) |
| **Models** | MAG-160Core / 256Core / 384Core / 640Core / Mx | C1 / M3 / M6 | HIKMICRO USB Thermal Modules (e.g. V5.5.10+) |
| **Transport / Endpoints** | `0x03` (CMD OUT), `0x82` (CMD IN), `0x81` (Stream IN), `0x83`/`0x84` (Cali IN) | `0x01` (CMD OUT), `0x82` (IN) | Standard UVC Bulk MJPEG (`EP 0x81`) + XU Control (`CS 0x02/0x03/0x04/0x06`) |

See [PROTOCOL.md](PROTOCOL.md) for the complete reverse-engineered binary command table, frame layout, and calibration file format.

## Build from Source

### Requirements
- JDK 17 or 21
- Android SDK (`compileSdk 36`, `buildToolsVersion 36.0.0`, `minSdk 26`)

### Commands
```bash
# Run unit tests (protocol codec, frame sync, Planck radiometry, ROI math)
./gradlew testDebugUnitTest

# Build Debug APK
./gradlew assembleDebug

# Build R8-optimized Release APK (~1.1 MB)
./gradlew assembleRelease
```

---

## 中文简介

**ThermalScope（热成像仪）v1.3.0** 是面向**巨哥电子 (Magnity) MAG-Core / MAG-Mx**（`VID 0x833C`）与**海康微影 (HIKMICRO) UVC+XU**（`VID 0x2BDF`）USB OTG 热成像摄像头的纯 Kotlin 64 位 Android 应用。

- **彻底摆脱 32 位原生库闪退**：采用 100% 纯 Kotlin Android `UsbDeviceConnection` 实现，零 `.so` 原生库依赖，兼容 Android 8–16（API 26–36）。
- **双品牌完整协议支持**：
  - **巨哥电子 CoreSDK**：信息块读取、校准表缓存与分块下载、快门 FFC、实时帧同步（`0x1BB1B11B` / `0x1BB1B11C`）、普朗克辐射发射率修正与 13 种软件伪彩色板。
  - **海康微影 UVC+XU（v1.3.0 新增）**：25 FPS UVC 原画实时预览 + P2P 温度矩阵同步抓拍、双测温模式（App P2P / 硬件 OSD）、主界面硬件 OSD 快捷开关（自适应 V5.5.10 32B 与新固件 47B）、15 种硬件伪彩色板、亮度/对比度/普通及专家降噪/细节增强/镜像/旋转控制与快门 FFC 校准。
- **清新极简相机体验与可观测诊断**：Material 3 浅白极简视觉、点/线/框 ROI 测温、自动归约冗余几何变换、线程安全协议日志缓冲与一键导出。

完整中文说明请查看 [README_ZH.md](README_ZH.md)，底层二进制通信协议规范请查看 [PROTOCOL.md](PROTOCOL.md)。

## License

[MIT License](LICENSE)
