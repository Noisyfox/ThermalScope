<p align="center">
  <img src="docs/images/logo.png" width="128" alt="ThermalScope Logo" />
</p>

<h1 align="center">ThermalScope · 热成像仪</h1>

<p align="center">
  <a href="README.md">English</a> | <b>简体中文</b> | <a href="PROTOCOL.md">USB 协议规范</a>
</p>

---

## 项目简介

**ThermalScope（v1.3.0）** 是面向 **巨哥电子 (Magnity) MAG-Core / MAG-Mx**（`VID 0x833C`, `PID 0x0001 / 0x0002`）与 **海康微影 (HIKMICRO) UVC + XU**（`VID 0x2BDF`, `PID 0x0101`）手机 OTG 热成像摄像头的现代 64 位 Android 客户端。

针对原厂旧版 App 仅提供 32 位原生库、Android 12+ 权限崩溃、界面繁杂等痛点，本项目以 **100% 纯 Kotlin + Jetpack Compose + Material 3** 实现全部 USB 驱动、测温与交互界面，零 `.so` 原生库依赖。

## 核心特性

- **纯 Kotlin 64 位 USB OTG 驱动 (`MagnityUsbDriver`)**
  - 基于 Android 原生 `UsbManager` / `UsbDeviceConnection.bulkTransfer()`，零 `.so` 原生库依赖，彻底杜绝 32 位兼容与 native 崩溃。
  - 严格遵守 Linux `usbfs` 单次 `16384 B` 传输上限，互斥序列化连接生命周期，完美支持热插拔与 Android 12–16 USB 权限规范。
  - 完整支持 CoreSDK (`0x833C:0x0001`) 协议：相机信息块 1/2 握手、校准表 (`magcore.cali`) 本地缓存与分块下载、快门 FFC 本底采集与实时帧同步解析。
- **辐射测温与专业分析**
  - 长波红外（8–14 μm）普朗克辐射修正（支持发射率、环境反射温度、测量距离、大气/滤光片透过率），内置 10 种常见材质发射率预设与 `℃ / ℉ / K` 单位切换。
  - 支持手动与定时自动 FFC 快门校准（每 3 / 5 分钟）。
  - 全屏高/中/低温实时追踪、点/线/框 ROI 测温、自动增益 / 手动锁温 / 等温线高亮、高低温超温震动报警。
- **纯 Kotlin 海康微影 UVC + XU 驱动 (`HikmicroUsbDriver`，v1.3.0 新增)**
  - 支持标准 25 FPS UVC Bulk MJPEG 原画实时流（含严格 UVC 包头校验）与并行低频 `USB_JPEGPIC_WITH_APPENDDATA` 全屏 `float32` 温度矩阵采集。
  - 兼容海康 `V5.5.10` 紧凑结构体（32B / 8B / 4B）与新固件扩展结构体（47B / 24B / 29B），全部采用安全 Read-Modify-Write，不破坏固件原有反射温校准字段。
  - **双测温模式与主界面硬件 OSD 快捷条**：支持「App P2P 测温」与「硬件 OSD」一键切换；硬件 OSD 模式下主界面直接提供最高温 / 最低温 / 平均温 / 点测温快捷开关（中心温开关按固件结构体能力自动显隐），并自动隐藏重复的软件悬浮温标胶囊。
  - **15 种硬件伪彩色板与专属图像调整**：一对一映射海康 15 种硬件色板，支持亮度、对比度、数字降噪（普通 / 专家空域 & 时域）、图像细节增强（LSE）、硬件镜像与旋转，以及实机验证的快门 FFC 校准（`sub=0x04` + `CS_COMMAND_STATE=0x06` 状态轮询）。
  - **同步抓拍与原画直存**：支持拍照瞬间同步抓取非冻结温度矩阵与 JPEG，正确保持竖屏比例并叠加点/线/框标注；硬件 OSD 模式下支持 UVC 原画直存。
- **清新浅白极简相机界面与日志诊断**
  - 原生 Material 3 控件与标准动效（`AnimatedContent`、`SecondaryTabRow`、`SnackbarHost`、弹簧快门、白闪动效与触觉反馈）。
  - 高频操作（`浏览 / 点测温 / 线测温 / 框测温`、相册、冻结、快门、FFC、色板）集中在拇指区，低频参数、语言切换与实时 USB 协议日志统一收进右上角抽屉。
  - **自动归约冗余几何变换**：自动折叠等效恒等变换（如 `rot=180 + 水平/垂直镜像`），避免多余的逐帧 Bitmap 拷贝。
  - **线程安全协议日志与一键导出**：保留完整握手会话日志与运行期滚动日志，方便现场排障。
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
