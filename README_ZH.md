<p align="center">
  <img src="docs/images/logo.png" width="128" alt="ThermalScope Logo" />
</p>

<h1 align="center">ThermalScope · 热成像仪</h1>

<p align="center">
  <a href="README.md">English</a> | <b>简体中文</b> | <a href="PROTOCOL.md">USB 协议规范</a>
</p>

---

## 项目简介

**ThermalScope** 是为 **巨哥电子 (Magnity) MAG-Core / MAG-Mx** 系列手机 OTG 热成像摄像头（`VID 0x833C`, `PID 0x0001 / 0x0002`）完全从零重写的现代 Android 客户端。

针对原厂旧版 App（`targetSdk 25`、仅 32 位 `armeabi-v7a` `libusb` 原生库、Android 12+ 权限崩溃、界面繁杂）的痛点，本项目提取了完整的底层 USB 二进制通信协议，以 **100% 纯 Kotlin + Jetpack Compose + Material 3** 重构了整个驱动与界面，最终 R8 精简版 Release APK 仅 **1.1 MB**。

## 核心特性

- **纯 Kotlin 64 位 USB OTG 驱动 (`MagnityUsbDriver`)**
  - 基于 Android 原生 `UsbManager` / `UsbDeviceConnection.bulkTransfer()`，零 `.so` 原生库依赖，彻底杜绝 32 位兼容与 native 崩溃。
  - 严格遵守 Linux `usbfs` 单次 `16384 B` 传输上限，互斥序列化连接生命周期，完美支持热插拔与 Android 12–16 USB 权限规范。
  - 完整支持 CoreSDK (`0x833C:0x0001`) 协议：相机信息块 1/2 握手、校准表 (`magcore.cali`) 本地缓存与分块下载、快门 FFC 本底采集与实时帧同步解析。
- **辐射测温与专业分析**
  - 长波红外（8–14 μm）普朗克辐射修正（支持发射率、环境反射温度、测量距离、大气/滤光片透过率），内置 10 种常见材质发射率预设与 `℃ / ℉ / K` 单位切换。
  - 支持手动与定时自动 FFC 快门校准（每 3 / 5 分钟）。
  - 全屏高/中/低温实时追踪、点/线/框 ROI 测温、自动增益 / 手动锁温 / 等温线高亮、高低温超温震动报警。
- **清新浅白极简相机界面**
  - 原生 Material 3 控件与标准动效（`AnimatedContent`、`SecondaryTabRow`、`SnackbarHost`、弹簧快门、白闪动效与触觉反馈）。
  - 高频操作（`浏览 / 点测温 / 线测温 / 框测温`、相册、冻结、快门、FFC、13 种伪彩色板）集中在拇指区，低频参数、语言切换与实时 USB 协议日志统一收进右上角抽屉。
  - **完整中英双语界面**：默认自动跟随系统语言，同时支持在设置中一键热切换（跟随系统 / 简体中文 / English），切换过程不重启页面、不中断 OTG 图传。
  - 内置 256×192 @ 25 FPS 模拟热源，无硬件也可完整体验全部功能。

## 编译构建

需要 JDK 17/21 与 Android SDK（`compileSdk 36`, `buildToolsVersion 36.0.0`, `minSdk 26`）：

```bash
# 运行协议与测温单元测试
./gradlew testDebugUnitTest

# 编译 Debug APK
./gradlew assembleDebug

# 编译 R8 精简优化版 Release APK (~1.1 MB)
./gradlew assembleRelease
```

## 开源协议

基于 [MIT License](LICENSE) 开源。
