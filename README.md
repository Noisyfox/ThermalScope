<p align="center">
  <img src="docs/images/logo.png" width="128" alt="ThermalScope Logo" />
</p>

<h1 align="center">ThermalScope</h1>

<p align="center">
  <b>A clean, modern, 64-bit native Kotlin Android app & open USB OTG driver for Magnity (巨哥电子) thermal cameras.</b>
</p>

<p align="center">
  <b>English</b> | <a href="README_ZH.md">简体中文</a> | <a href="PROTOCOL.md">USB Protocol Spec (协议文档)</a>
</p>

---

## Overview

**ThermalScope** is a ground-up rewrite of the companion Android app for **Magnity (巨哥电子) MAG-Core / MAG-Mx** USB OTG thermal imaging cameras (`VID 0x833C`, `PID 0x0001` / `0x0002`).

The legacy vendor app targeted Android 7.1 (`targetSdk 25`), shipped only 32-bit `armeabi-v7a` `libusb` binaries, and suffered from frequent crashes, USB permission failures on Android 12–16, and a cluttered UI. ThermalScope replaces the entire stack with a **100% pure Kotlin `UsbDeviceConnection` driver**, a **Planck LWIR radiometric engine**, and a **Material 3 minimalist camera UI** — resulting in a ~1.1 MB release APK with full 64-bit (`arm64-v8a`) compatibility.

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
- **Scoped-Storage MediaStore Gallery & Demo Mode**
  - Saves high-resolution annotated thermal snapshots (`Pictures/ThermalScope`) with zero legacy storage permissions; Android 11+ safe delete confirmation.
  - Built-in 256×192 @ 25 FPS simulated thermal source for testing without hardware attached.

## Screenshots

<p align="center">
  <img src="docs/images/screen_camera.png" width="260" alt="ThermalScope Minimalist Camera UI" />
  &nbsp;&nbsp;&nbsp;
  <img src="docs/images/screen_live.png" width="260" alt="ThermalScope Live Thermal View" />
</p>

## Supported Hardware & Protocol

| Parameter | CoreSDK Mode (Full Support) | ThermoGroup Mode (Detected) |
| :--- | :--- | :--- |
| **USB VID / PID** | `0x833C` / `0x0001` | `0x833C` / `0x0002` |
| **Models** | MAG-160Core / 256Core / 384Core / 640Core / Mx | C1 / M3 / M6 |
| **Endpoints** | `0x03` (CMD OUT), `0x82` (CMD IN), `0x81` (Stream IN), `0x83`/`0x84` (Cali IN) | `0x01` (CMD OUT), `0x82` (IN) |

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

**ThermalScope（热成像仪）** 是面向**巨哥电子 (Magnity) MAG-Core / MAG-Mx** 系列 USB OTG 热成像摄像头（`VID 0x833C`, `PID 0x0001 / 0x0002`）从零重写的现代 64 位 Android 应用。

- **彻底摆脱 32 位 libusb 闪退**：采用纯 Kotlin Android `UsbDeviceConnection.bulkTransfer()`（严格遵守 16 KB `usbfs` 分块限制），兼容 Android 8–16（API 26–36），R8 精简发布包仅 **1.1 MB**。
- **完整协议与辐射测温**：完整实现信息块读取、校准表缓存与分块下载、快门 FFC 本底采集、实时帧同步（`0x1BB1B11B` / `0x1BB1B11C`）、普朗克辐射发射率修正、13 种专业伪彩色板及点/线/框 ROI 测温。
- **清新极简相机体验**：Material 3 浅白极简视觉 + 单色线性图标，高频功能（测温模式条、拍照、冻结、FFC 校准、相册、色板）触手可及，低频设置统一收进右上角抽屉，并内置模拟热源与实时 USB 协议诊断日志。

完整中文说明请查看 [README_ZH.md](README_ZH.md)，底层二进制通信协议规范请查看 [PROTOCOL.md](PROTOCOL.md)。

## License

[MIT License](LICENSE)
