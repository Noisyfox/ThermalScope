# 巨哥电子 (Magnity) OTG 热成像摄像头完整通信协议规范

本文档基于对 `APP高级版.apk` (`cn.com.magnity.magnitymx` v2.0.7，内置 `libcoresdk.so` v2.2.8 与 `libthermogroupsdk.so`) 的完整逆向解析提取。

---

## 1. USB 设备标识与枚举

原 App 的 `res/xml/device_filter.xml` 与 `MagUsb` 声明了同一厂商 ID 下的两类 USB OTG 热成像硬件：

| 参数 | CoreSDK 模式 (Cx / 160Core / Mx) | ThermoGroupSDK 模式 (C1 / M3 / M6) |
| :--- | :--- | :--- |
| **Vendor ID (VID)** | `0x833C` (33596) | `0x833C` (33596) |
| **Product ID (PID)** | `0x0001` (1) | `0x0002` (2) |
| **原生库** | `libcoresdk.so` | `libthermogroupsdk.so` |
| **USB Configuration** | 优先 `setConfiguration(2)`，失败回退 `setConfiguration(1)` | `setConfiguration(1)` |
| **USB Interface** | `Interface 0` | `Interface 0` |
| **底层传输方式** | 纯 USB Bulk 传输（无 Control 传输） | 纯 USB Bulk 传输（无 Control 传输） |

> **原 App 稳定性差的核心根因**：
> 1. `targetSdkVersion = 25`（Android 7.1），且仅提供 32 位 `armeabi-v7a` 原生库，在现代 64 位 Android 12–16 手机上存在兼容与崩溃风险；
> 2. `MagUsb.java` 中 `PendingIntent.getBroadcast(..., 0)` 缺少 `FLAG_MUTABLE`（Android 12+ 直接抛异常），`registerReceiver` 缺少导出标志（Android 14+ 崩溃）；
> 3. 直接在 native 层用 `libusb_wrap_sys_device` 包装 Java fd，热插拔与锁竞争极易导致 native 崩溃或死锁。

---

## 2. CoreSDK (VID `0x833C`, PID `0x0001`) 完整二进制协议

所有多字节整型字段均为 **小端序 (Little-Endian)**。

### 2.1 USB 端点定义

| 端点地址 | 方向 | 传输类型 | 超时 | 用途 |
| :--- | :--- | :--- | :--- | :--- |
| `0x03` | OUT (Host → Camera) | Bulk | `500 ms` | 控制指令下发 |
| `0x82` | IN (Camera → Host) | Bulk | `2000 ms` | 控制指令响应（最大 4096 字节） |
| `0x81` | IN (Camera → Host) | Bulk | `500 ms` | 实时原始热成像帧数据流 |
| `0x83` 或 `0x84` | IN (Camera → Host) | Bulk | `60000 ms` | 相机内置校准表 (`magcore.cali`) 批量下载（单次最大 512 KB） |

> **校准端点选择规则**（来自 `libcoresdk.so @ 0x4ae48`）：
> 读取相机信息块 1 的偏移 `+8` 字段 (`fwVersion / hwType`, `uint32`)：
> - 若 `(info1[2] & 0xF0000000) == 0x10000000`，使用端点 **`0x83`**；
> - 否则使用端点 **`0x84`**。

### 2.2 控制通道帧格式 (`EP 0x03` / `EP 0x82`)

每次控制交互在互斥锁保护下执行“一问一答”：
1. Host 向 `EP 0x03` 写入指令包（4 字节、8 字节或 60 字节）；
2. Host 立即从 `EP 0x82` 读取响应包（最长 4096 字节），若实际读取长度 `>= 4`：
   - `bytes[0..3]` (`uint32_le`): 响应魔数 / ID (`respId`)
   - `bytes[4..len-1]`: 响应载荷 (`payload`)

### 2.3 完整指令表 (`EP 0x03`)

| 指令码 (`uint32_le`) | 字节线序 | 长度 | 参数 | 响应 ID (`EP 0x82`) | 功能说明 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `0x6BB6B66B` | `6B B6 B6 6B` | 4B | 无 | `0x5BB5B55B` + 56B | 读取相机信息块 1（序列号、硬件版本、FPA 宽高） |
| `0x6BB6B66C` | `6C B6 B6 6B` | 4B | 无 | `0x5BB5B55C` + 56B | 读取相机信息块 2（工厂标定与测温参数） |
| `0x6BB6B66D` | `6D B6 B6 6B` | 60B | +56B 结构体 | ACK | 写入相机信息块 1 |
| `0x6BB6B66E` | `6E B6 B6 6B` | 60B | +56B 结构体 | ACK | 写入相机信息块 2 |
| `0x6BB6B66F` | `6F B6 B6 6B` | 4B | 无 | `0x5BB5B55D` 或 `0x5BB5B55E` + 16B | 查询内置校准表元数据（文件大小、时间戳） |
| `0x6BB6B670` | `70 B6 B6 6B` | 4B | 无 | `0x5BB5B55D` 或 `0x5BB5B55E` + 16B | 启动校准表下载，随后从 `EP 0x83`/`0x84` 循环 Bulk 读取 `fileSize` 字节 |
| `0x6BB6B672` | `72 B6 B6 6B` | 8B | `+uint32 state` | ACK | 快门 / FFC 控制：`0`=关闭快门（开始本底采集/FFC），`1`=打开快门（恢复成像） |
| `0x6BB6B673` | `73 B6 B6 6B` | 4B | 无 | ACK | 启动实时热成像数据流 (`EP 0x81`) |
| `0x6BB6B674` | `74 B6 B6 6B` | 4B | 无 | ACK | 停止实时热成像数据流 |
| `0x6BB6B676` | `76 B6 B6 6B` | 8B | `+uint32 val` | ACK | 扩展控制指令 1（IO/外设控制） |
| `0x6BB6B677` | `77 B6 B6 6B` | 8B | `+uint32 val` | ACK | 扩展控制指令 2（IO/外设控制） |

### 2.4 关键数据结构

#### 相机信息块 1 (`0x5BB5B55B`，56 字节)
| 偏移 | 类型 | 含义 |
| :--- | :--- | :--- |
| `0x00` | `uint32_le` | `serialNumber`（相机序列号） |
| `0x04` | `uint32_le` | 硬件/型号子标识 |
| `0x08` | `uint32_le` | `firmwareVersion / hwFlags`（高 4 位 `0x10000000` 决定校准端点 `0x83` vs `0x84`） |
| `0x0C` | `uint32_le` | 保留 / 帧率配置 |
| `0x10` | `uint32_le` | `fpaWidth`（探测器宽度，如 `160`、`256`、`384`、`640`） |
| `0x14` | `uint32_le` | `fpaHeight`（探测器高度，如 `120`、`192`、`288`、`480`） |
| `0x18..0x37` | `bytes[32]` | 扩展设备属性 |

#### 校准表元数据 (`0x5BB5B55D` / `0x5BB5B55E`，16 字节)
| 偏移 | 类型 | 含义 |
| :--- | :--- | :--- |
| `0x00` | `uint32_le` | `caliFileSize`（校准表总字节数，上限 `100 MB` = `0x6400000`） |
| `0x04` | `uint32_le` | 校验/标志字段 |
| `0x08` | `uint64_le` | `caliTimestamp`（校准表版本/时间戳，本地缓存文件名：`cali/magcore.cali.<sn>.<ts>`） |

#### 实时热成像帧格式 (`EP 0x81`，总长 `W * H * 2 + 56` 字节)
```
+---------------------------+---------------------------------+---------------------------+
|     Frame Header (28B)    |   Raw 16-bit Pixels (W*H*2 B)   |     Frame Footer (28B)    |
+---------------------------+---------------------------------+---------------------------+
```
- **帧头 (28 字节)**：
  - `+0x00` (`uint32_le`): 帧起始同步魔数 **`0x1BB1B11B`**
  - `+0x04` (`uint32_le`): 帧序号 (`frameIndex`)
  - `+0x08` (`uint32_le`): 像素载荷字节数（必须等于 `fpaWidth * fpaHeight * 2`）
  - `+0x0C..0x1B`: 保留字段
- **像素载荷 (`W * H * 2` 字节)**：
  - `uint16_le` 行优先 (Row-Major) 原始探测器 ADC 灰度矩阵。
- **帧尾 (28 字节，位于偏移 `28 + W*H*2`)**：
  - `+0x00` (`uint32_le`): 帧结束校验魔数 **`0x1BB1B11C`**
  - `+0x04` (`uint32_le`): 保留
  - `+0x08` (`int32_le`): 传感器/快门温度字段 A（单位 `0.001 ℃` / `m℃`）
  - `+0x0C` (`uint32_le`): 帧状态标志（`<= 1` 为有效帧，`> 1` 丢弃重同步）
  - `+0x10` (`int32_le`): 机身/镜头温度字段 B（单位 `0.001 ℃` / `m℃`）
    - 当 `width == 160`：`shutterTemp = footer[+8]`，`fpaTemp = shutterTemp - 500`
    - 当 `width == 384`：`fpaTemp = footer[+16]`，`shutterTemp = fpaTemp + 500`
    - 其他分辨率：`fpaTemp = footer[+16]`，`shutterTemp = footer[+8]`

### 2.5 校准表格式 (`magcore.cali`) 与辐射测温修正
- 文件头魔数：`0x5AA50003`（v3，36 字节头）或 `0x5AA50004`（v4，324 字节头，含 288 字节扩展参数块）。
- 流程：
  1. 首次连接时先查本地缓存 `cali/magcore.cali.<sn>.<ts>` 与 `caliFileSize` 是否一致，若缺失则发送 `0x6BB6B670` 下载并缓存；
  2. 快门校准 (FFC)：下发 `0x6BB6B672(0)` 闭合快门，采集若干帧计算像素级本底偏移 `shutterBaseline[i]`，完成后下发 `0x6BB6B672(1)` 打开快门；
  3. 辐射测温修正 (`FixTemperature`)：基于长波红外普朗克辐射定律（8–14 μm），结合发射率 $\varepsilon$、大气透过率 $\tau_{\text{atm}}$、滤光片透过率 $\tau_{\text{filter}}$、环境反射温度 $T_{\text{env}}$ 反演目标真实温度：
     $$R_{\text{obj}} = \frac{R_{\text{meas}} - (1 - \varepsilon \tau_{\text{atm}} \tau_{\text{filter}}) \cdot R_{\text{env}}}{\varepsilon \tau_{\text{atm}} \tau_{\text{filter}}}$$

---

## 3. ThermoGroupSDK (VID `0x833C`, PID `0x0002`) USB 协议摘要

- `setConfiguration(1)` + `claimInterface(0)`
- **命令下发 (`EP 0x01`, Bulk OUT, 超时 `2000 ms`)**：`[uint32_le payloadLength][payload...]`（与网络 TCP 通道共用完全一致的封包格式）
- **数据接收 (`EP 0x82`, Bulk IN, 超时 `100 ms`)**：单次读取缓冲上限 `1.5 MB` (`0x180000`)。

---

## 4. 海康微影 (HIKMICRO, VID `0x2BDF`, PID `0x0101..0x0200`) UVC + XU 协议规范

基于对 `热成像.zip` 内 `热成像相机.apk` (`com.example.thermalCamera`) 与 `可调屏幕大小.apk` (`com.uhikcamera.usbcamera`) 共用的 `lib/arm64-v8a/libHCUSBSDK.so`（未剥离符号）逆向解析提取。

### 4.1 USB 设备标识 (`CUsbDeviceFilter::FilterThermalWithID`)

| 参数 | 值 |
| :--- | :--- |
| **Vendor ID (VID)** | `0x2BDF` (`11231`) |
| **Product ID (PID)** | `0x0101`–`0x0200`（分段区间：`0x0101–0x013F`, `0x0140–0x015F`, `0x0160–0x017F`, `0x0180–0x0200`） |
| **USB 接口类型** | 标准 UVC (`Class 0x0E`, `Subclass 0x01` VideoControl + VideoStreaming) |
| **控制通道** | UVC Extension Unit (`Unit ID = 0x0A`, `Interface = 0x00`, `wIndex = 0x0A00`) |

### 4.2 控制传输格式（USB Control Transfer）

| 字段 | SET_CUR | GET_CUR | GET_LEN |
| :--- | :--- | :--- | :--- |
| `bmRequestType` | `0x21` | `0xA1` | `0xA1` |
| `bRequest` | `0x01` | `0x81` | `0x85` |
| `wValue` | `(CS << 8) \| 0x00` | `(CS << 8) \| 0x00` | `(CS << 8) \| 0x00` |
| `wIndex` | `(unitId << 8) \| ifaceNum`（默认 `0x0A00`） | 同左 | 同左 |

- **协议版本探测 (`CS = 0x04`)**：先 `GET_LEN`，再 `GET_CUR`；返回 `"2.0\0"` 表示 v2.0 协议。
- **命令切换 (`CS = 0x05`)**：`SET_CUR` 写入 2 字节 `[targetCS, subCmd]`，切换后续 `GET_LEN` / `GET_CUR` / `SET_CUR` 所针对的子命令。

### 4.3 关键 Control Selector 与子命令表

| `wValue` (`CS`) | `subCmd` | SDK 命令 ID | 结构体 / 功能 |
| :--- | :--- | :--- | :--- |
| `0x0100` (`0x01`) | `0x01` | `2011` | `USB_SYSTEM_DEVICE_INFO` 读取设备信息 |
| `0x0200` (`0x02`) | `0x03` | `2023` | `USB_SET_IMAGE_MANUAL_CORRECT` 手动快门校正 (FFC) |
| `0x0200` (`0x02`) | `0x04` | `2025` | `USB_SET_IMAGE_BACKGROUND_CORRECT` 背景校正 |
| `0x0300` (`0x03`) | `0x01` | `2030/2031` | `USB_THERMOMETRY_BASIC_PARAM` 基础测温参数 |
| `0x0300` (`0x03`) | `0x02` | `2032/2033` | `USB_THERMOMETRY_MODE` 测温模式 |
| `0x0300` (`0x03`) | `0x05` | `2038/2039` | `USB_THERMAL_STREAM_PARAM` 视频流编码类型（1B `byVideoCodingType`） |
| `0x0300` (`0x03`) | `0x06` | `2040/2041` | `USB_TEMPERATURE_CORRECT` 中心点测温叠加（去除接收状态头后 `+0x02 byStreamOverlay`，0 关、1 开。开启时从 `+0x10` 写入中心坐标 (500, 500)，24B 包用两个 u16_le，28B 包用两个 u32_le） |
| `0x0300` (`0x03`) | `0x09` | `2046` | `USB_JPEGPIC_WITH_APPENDDATA` JPEG 图像 + 全帧 P2P 温度矩阵 |
| `0x0300` (`0x03`) | `0x0A` | `2047` | `USB_ROI_MAX_TEMPERATURE_SEARCH` 区域最高温检索 |
| `0x0300` (`0x03`) | `0x0B` | `2048/2049` | `USB_P2P_PARAM` 全屏测温参数 |

### 4.4 `tagUSB_JPEGPIC_WITH_APPENDDATA` 响应格式（小端序）

相对响应体偏移 `base`：
- `+0x01` (`uint32_le`): `dwJpegPicLen`
- `+0x05` (`uint32_le`): `dwJpegPicWidth`
- `+0x09` (`uint32_le`): `dwJpegPicHeight`
- `+0x0D` (`uint32_le`): `dwP2pDataLen`
- `+0x11` (`uint8`): `byIsFreezedata`
- `+0x12` (`uint8`): `byTemperatureDataLength`（每像素字节数，常见 `2` 或 `4`）
- `+0x13` (`uint32_le`): `dwScale`
- `+0x17` (`uint32_le`): `iOffset`
- `+0x1B`: JPEG 数据（`dwJpegPicLen` 字节）
- `+0x1B + dwJpegPicLen`: P2P 温度矩阵（`dwP2pDataLen` 字节，`float32_le` 或 `uint16_le` 按 `raw / scale - offset` 解码）
