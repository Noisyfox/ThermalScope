package com.thermalscope.app.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 海康微影 (HIKMICRO / Hikvision) USB 热成像模块协议常量与纯 Kotlin 编解码
 *
 * 逆向来源：`libHCUSBSDK.so` (arm64-v8a)
 * - `CUsbDeviceFilter::FilterThermalWithID` -> VID 0x2BDF, PID 0x0101..0x0200
 * - `CUsbDeviceThermalV2` -> UVC Extension Unit (Unit ID = 0x0A, Interface = 0x00)
 * - `CUsbProtocolUVC` -> Command selectors & JPEG+P2P 帧结构
 */
object HikmicroProtocolConstants {
    /** 海康微影 / 海康威视 USB Vendor ID (11231) */
    const val VENDOR_ID = 0x2BDF

    /** Thermal 产品 PID 区间（0x0101..0x013F, 0x0140..0x015F, 0x0160..0x017F, 0x0180..0x0200） */
    const val PRODUCT_ID_MIN = 0x0101
    const val PRODUCT_ID_MAX = 0x0200

    /** UVC Class / Subclass */
    const val USB_CLASS_VIDEO = 0x0E
    const val USB_SUBCLASS_VIDEOCONTROL = 0x01

    /** UVC 控制传输标准字段 */
    const val BM_REQUEST_TYPE_SET = 0x21 // Host -> Device, Class, Interface
    const val BM_REQUEST_TYPE_GET = 0xA1 // Device -> Host, Class, Interface
    const val UVC_SET_CUR = 0x01
    const val UVC_GET_CUR = 0x81
    const val UVC_GET_LEN = 0x85

    /** 默认 Extension Unit ID */
    const val DEFAULT_XU_UNIT_ID = 0x0A

    /** Control Selector (位于 wValue 高字节) */
    const val CS_SYSTEM = 0x01
    const val CS_IMAGE = 0x02
    const val CS_THERMOMETRY = 0x03
    const val CS_VERSION = 0x04
    const val CS_SWITCH = 0x05
    /** 命令执行状态 / 错误码查询 (对应 `GetUVCLastError`: wValue = 0x0600, 1B 状态码) */
    const val CS_COMMAND_STATE = 0x06

    /** CS_COMMAND_STATE 返回的 1 字节状态码（对应 `ProtocolStrategyUvc20::CheckDeviceStatus`） */
    const val CMD_STATE_OK = 0x00
    const val CMD_STATE_BUSY = 0x01

    /** Image 子命令 (CS = 0x02) — 已由 `热成像相机.apk` `JavaInterface` 与 `libHCUSBSDK.so` 实证 */
    const val SUB_IMAGE_BRIGHTNESS = 0x01
    const val SUB_IMAGE_CONTRAST = 0x02
    const val SUB_IMAGE_BACKGROUND_CORRECT = 0x03 // cmd=2023 USB_SET_IMAGE_BACKGROUND_CORRECT
    const val SUB_IMAGE_MANUAL_CORRECT = 0x04     // cmd=2025 USB_SET_IMAGE_MANUAL_CORRECT (手动快门校正 FFC)
    const val SUB_IMAGE_ENHANCEMENT = 0x05        // cmd=2026/2027 USB_IMAGE_ENHANCEMENT
    const val SUB_IMAGE_VIDEO_ADJUST = 0x06

    /** Thermometry 子命令 (CS = 0x03) */
    const val SUB_THERM_BASIC_PARAM = 0x01
    const val SUB_THERM_MODE = 0x02
    const val SUB_THERM_REGIONS = 0x03
    const val SUB_THERM_ALG_VERSION = 0x04
    const val SUB_THERM_STREAM_PARAM = 0x05
    const val SUB_THERM_TEMP_CORRECT = 0x06
    const val SUB_THERM_BLACK_BODY = 0x07
    const val SUB_THERM_BODYTEMP_COMP = 0x08
    const val SUB_THERM_JPEG_WITH_APPEND = 0x09
    const val SUB_THERM_ROI_MAX_SEARCH = 0x0A
    const val SUB_THERM_P2P_PARAM = 0x0B

    /** 2.0 协议响应头长度 (DoubleGetDeviceConfig 中 v2 分支使用 7 字节/3 字节头偏移) */
    const val V2_PROTOCOL_VERSION = "2.0"

    /** GET_LEN 失败或返回异常时的默认缓冲区大小 */
    const val DEFAULT_CTRL_BUF_LEN = 512

    fun isHikmicroThermalDevice(vendorId: Int, productId: Int): Boolean {
        return vendorId == VENDOR_ID && productId in PRODUCT_ID_MIN..PRODUCT_ID_MAX
    }

    fun makeWValue(controlSelector: Int, index: Int = 0): Int {
        return ((controlSelector and 0xFF) shl 8) or (index and 0xFF)
    }

    fun makeWIndex(unitId: Int, interfaceNum: Int): Int {
        return ((unitId and 0xFF) shl 8) or (interfaceNum and 0xFF)
    }
}

/**
 * 解析后的 `tagUSB_JPEGPIC_WITH_APPENDDATA` 响应数据
 */
data class HikmicroJpegAppendFrame(
    val width: Int,
    val height: Int,
    val jpegData: ByteArray,
    val p2pData: ByteArray,
    val isFreezeData: Boolean,
    val temperatureDataLength: Int,
    val scale: Int,
    val offset: Int
)

/**
 * 海康 UVC 模组测温模式
 */
enum class HikmicroMeasurementMode {
    /** App 精准测温：关闭相机硬件 OSD，25fps UVC 原画 + ~4fps 全屏 P2P 矩阵（支持点/线/框、超温报警、真实矩阵同步抓拍） */
    APP_P2P,
    /** 硬件 OSD 极速模式：开启相机硬件 OSD，25fps 原画直出零延迟，隐藏不支持的线/框测温 */
    HARDWARE_OSD
}

/**
 * 海康硬件 OSD 极速模式下的相机叠加项
 */
data class HikmicroHardwareOsdConfig(
    val showMax: Boolean = true,
    val showMin: Boolean = true,
    val showCenter: Boolean = true,
    val showAvg: Boolean = false
)

/**
 * 海康 UVC 专属高级图像设置（严格对应 `热成像相机.apk` 图像调整页，仅 HIKMICRO 生效）
 */
data class HikmicroImageSettings(
    val brightness: Int = 50,            // 0..100 (CS=0x02, sub=0x01)
    val contrast: Int = 50,              // 0..100 (CS=0x02, sub=0x02)
    val noiseReduceMode: Int = 1,        // 1=普通模式, 2=专家模式 (CS=0x02, sub=0x05 @ +0x01)
    val generalNoiseLevel: Int = 50,     // 0..100 普通降噪级别 (+0x02)
    val frameNoiseLevel: Int = 50,       // 0..100 空域降噪级别 (+0x03)
    val interFrameNoiseLevel: Int = 50,  // 0..100 时域降噪级别 (+0x04)
    val detailEnhanceEnabled: Boolean = false, // 0=关闭, 1=普通模式 (+0x06)
    val detailEnhanceLevel: Int = 50,    // 0..100 细节增强等级 (+0x07)
    val imageFlipStyle: Int = 0,         // 0=关闭, 1=左右, 2=上下, 3=中心 (CS=0x02, sub=0x06 @ +0x01)
    val corridorRotate: Boolean = false  // 0=关闭, 1=开启 (CS=0x02, sub=0x06 @ +0x03)
)

/**
 * 海康 UVC 硬件内置伪彩色板 (`USB_IMAGE_ENHANCEMENT.byPaletteMode`, CS=0x02/sub=0x05)
 */
enum class HikmicroHardwarePalette(val code: Int, val displayNameZh: String, val displayNameEn: String) {
    WHITE_HOT(1, "白热", "White Hot"),
    BLACK_HOT(2, "黑热", "Black Hot"),
    FUSION_1(10, "融合 1", "Fusion 1"),
    RAINBOW(11, "彩虹", "Rainbow"),
    FUSION_2(12, "融合 2", "Fusion 2"),
    IRONBOW_1(13, "铁红 1", "Ironbow 1"),
    IRONBOW_2(14, "铁红 2", "Ironbow 2"),
    DARK_BROWN(15, "深褐", "Sepia"),
    COLOR_1(16, "色彩 1", "Color 1"),
    COLOR_2(17, "色彩 2", "Color 2"),
    ICE_FIRE(18, "冰火", "Ice & Fire"),
    RAIN(19, "雨", "Rain"),
    RED_HOT(20, "红热", "Red Hot"),
    GREEN_HOT(21, "绿热", "Green Hot"),
    DEEP_BLUE(22, "深蓝", "Deep Blue");

    companion object {
        fun fromCode(code: Int): HikmicroHardwarePalette =
            entries.firstOrNull { it.code == code } ?: WHITE_HOT
    }
}

/**
 * 海康同步抓拍结果（来自单次 `USB_JPEGPIC_WITH_APPENDDATA`，JPEG 与温度矩阵严格同一瞬间）
 */
data class HikmicroSyncCaptureResult(
    val width: Int,
    val height: Int,
    val tempsC: FloatArray,
    val jpegData: ByteArray,
    val isFreezeData: Boolean
)

/**
 * 温度矩阵帧（可直接送入 ThermalViewModel.processTemperatureFrame）
 */
data class HikmicroTempFrame(
    val width: Int,
    val height: Int,
    val tempsC: FloatArray,
    val frameIndex: Int,
    val isFreezeData: Boolean = false
)

/**
 * UVC 实时视频帧（来自 if#1 Bulk IN EP 0x81，MJPEG 或 YUY2 解码后的 Bitmap）
 */
data class HikmicroVideoFrame(
    val bitmap: android.graphics.Bitmap,
    val width: Int,
    val height: Int,
    val format: UvcFormatType,
    val frameIndex: Int
)

/**
 * 测温基础参数 (`tagUSB_THERMOMETRY_BASIC_PARAM`) 精简视图
 */
data class HikmicroBasicParam(
    val enabled: Boolean,
    val temperatureUnit: Int,
    val temperatureRange: Int,
    val emissivityRaw: Int,
    val distanceRaw: Int,
    val reflectiveTempRaw: Int
)

object HikmicroPackets {

    /**
     * 构造 `SwitchCommand` (CS = 0x05) 的 2 字节载荷：`[targetCS, subCmd]`
     * （对应 `libHCUSBSDK.so @ 0xfe2ec..0xfe308`: `byte[0] = param+5 (wValue高字节/CS)`, `byte[1] = subCmd`）
     */
    fun buildSwitchCommandPayload(subCmd: Int, targetCs: Int): ByteArray {
        return byteArrayOf(targetCs.toByte(), subCmd.toByte())
    }

    /**
     * 构造 `tagUSB_THERMAL_STREAM_PARAM` (CS = 0x03, sub = 0x05) 的 2 字节载荷
     */
    fun buildThermalStreamParamPayload(headerByte: Int, videoCodingType: Int): ByteArray {
        return byteArrayOf(headerByte.toByte(), videoCodingType.toByte())
    }

    /**
     * 解析 `CS = 0x04` 返回的协议版本字符串（如 `"2.0\0"`）
     */
    fun parseVersionString(bytes: ByteArray, length: Int = bytes.size): String {
        val end = minOf(length, bytes.size)
        val zeroIdx = (0 until end).firstOrNull { bytes[it] == 0.toByte() } ?: end
        return String(bytes, 0, zeroIdx, Charsets.US_ASCII).trim()
    }

    /**
     * 解析 `CS = 0x03, sub = 0x05` 返回的 `byVideoCodingType`
     */
    fun parseThermalStreamParam(bytes: ByteArray, headerLen: Int = 0): Int? {
        val idx = headerLen + 1
        if (idx < 0 || idx >= bytes.size) return null
        return bytes[idx].toInt() and 0xFF
    }

    /**
     * 解析 `ParseRecvData<tagUSB_JPEGPIC_WITH_APPENDDATA>` 线格式
     *
     * 相对 `headerLen` 的字段布局（小端序）：
     * - `+0x01` (u32): dwJpegPicLen
     * - `+0x05` (u32): dwJpegPicWidth
     * - `+0x09` (u32): dwJpegPicHeight
     * - `+0x0D` (u32): dwP2pDataLen
     * - `+0x11` (u8):  byIsFreezedata
     * - `+0x12` (u8):  byTemperatureDataLength (每像素字节数，常见为 2 或 4)
     * - `+0x13` (u32): dwScale
     * - `+0x17` (u32): iOffset
     * - `+0x1B`:       JPEG 数据 (`dwJpegPicLen` 字节)
     * - `+0x1B + dwJpegPicLen`: P2P 温度矩阵 (`dwP2pDataLen` 字节)
     */
    fun parseJpegWithAppendData(
        bytes: ByteArray,
        totalLength: Int = bytes.size,
        headerLen: Int = 0
    ): HikmicroJpegAppendFrame? {
        val safeLen = minOf(totalLength, bytes.size)
        val base = headerLen
        val dataStart = base + 0x1B
        if (base < 0 || dataStart > safeLen) return null

        val bb = ByteBuffer.wrap(bytes, base, safeLen - base).slice().order(ByteOrder.LITTLE_ENDIAN)
        val jpegLen = bb.getInt(0x01)
        val width = bb.getInt(0x05)
        val height = bb.getInt(0x09)
        val p2pLen = bb.getInt(0x0D)
        val isFreeze = (bb.get(0x11).toInt() and 0xFF) != 0
        val tempDataLen = bb.get(0x12).toInt() and 0xFF
        val scale = bb.getInt(0x13)
        val offset = bb.getInt(0x17)

        if (jpegLen < 0 || p2pLen < 0 || width <= 0 || height <= 0) return null
        if (dataStart.toLong() + jpegLen.toLong() + p2pLen.toLong() > safeLen.toLong()) return null

        val jpegData = bytes.copyOfRange(dataStart, dataStart + jpegLen)
        val p2pStart = dataStart + jpegLen
        val p2pData = bytes.copyOfRange(p2pStart, p2pStart + p2pLen)

        return HikmicroJpegAppendFrame(
            width = width,
            height = height,
            jpegData = jpegData,
            p2pData = p2pData,
            isFreezeData = isFreeze,
            temperatureDataLength = tempDataLen,
            scale = scale,
            offset = offset
        )
    }

    /**
     * 将 `HikmicroJpegAppendFrame.p2pData` 解码为摄氏度 FloatArray。
     * - 当 `temperatureDataLength == 4` 或 `p2pData.size == width * height * 4` 时按 `float32_le` 解析
     * - 当 `temperatureDataLength == 2` 或 `p2pData.size == width * height * 2` 时按 `int16_le` / `uint16_le` 解析：
     *   `tempC = raw / scale - offset`（若 `scale == 0` 则默认按 `raw / 100f` 或 `raw / 64f - 50f`）
     */
    fun decodeP2pTemperatures(frame: HikmicroJpegAppendFrame): FloatArray? {
        val count = frame.width * frame.height
        if (count <= 0) return null
        val p2p = frame.p2pData
        if (p2p.isEmpty()) return null

        val bytesPerPixel = when {
            frame.temperatureDataLength == 4 || p2p.size == count * 4 -> 4
            frame.temperatureDataLength == 2 || p2p.size == count * 2 -> 2
            else -> return null
        }
        if (p2p.size < count * bytesPerPixel) return null

        val bb = ByteBuffer.wrap(p2p).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(count)
        if (bytesPerPixel == 4) {
            for (i in 0 until count) {
                out[i] = bb.getFloat(i * 4)
            }
        } else {
            val scale = if (frame.scale != 0) frame.scale.toFloat() else 100f
            val offset = frame.offset.toFloat()
            for (i in 0 until count) {
                val raw = bb.getShort(i * 2).toInt() and 0xFFFF
                out[i] = raw / scale - offset
            }
        }
        return out
    }

    /**
     * Read-Modify-Write 修改 `USB_THERMOMETRY_BASIC_PARAM` (`CS=0x03, sub=0x01`, 47B 发送线格式)。
     *
     * 已由 `libHCUSBSDK.so` `CUsbDeviceThermalV2::Open()` (0xfdd04) + `ParseRecvData` (0x10b744) + `ConvertData` (0x10d2ac) 证实：
     * - UVC 2.0 `GET_CUR` 返回前带 `m_byHeaderLen = 1` 字节状态头（总长 48B），`SET_CUR` 发送无该头（总长 47B，`send[0] = byChannelID = 1`）！
     * - 发送线格式偏移：
     *   - `+0x00`: byChannelID (= 1)
     *   - `+0x01`: byEnabled (= 1)
     *   - `+0x02`: byDisplayMaxTemperatureEnabled (0/1)
     *   - `+0x03`: byDisplayMinTemperatureEnabled (0/1)
     *   - `+0x04`: byDisplayAverageTemperatureEnabled (0/1)
     *   - `+0x10..0x13` (u32_le): dwEmissivity (发射率 * 100)
     *   - `+0x19`: byReflectiveEnable (0/1)
     *   - `+0x1A..0x1D` (u32_le): dwReflectiveTemperature (摄氏度 * 10)
     *   - `+0x1F`: byThermometryStreamOverlay (`热成像相机.apk` 开启写 `2`，关闭写 `1`)
     *   - `+0x2C`: byDisplayCenTempEnabled (0/1)
     *   - `+0x2E`: byShowAlarmColorEnabled (0/1)
     */
    fun patchBasicParamBytes(
        received: ByteArray,
        recvHeaderLen: Int = 0,
        osdOverlay: Boolean? = null,
        osdConfig: HikmicroHardwareOsdConfig? = null,
        emissivity: Float? = null,
        reflectedTempC: Float? = null
    ): ByteArray? {
        // 兼容不同固件版本长度：V5.5.10 为 32B (0x20, 含至 0x1F byThermometryStreamOverlay)，新版为 47B (0x2F)
        val minPayloadLen = 0x20
        val available = received.size - recvHeaderLen
        if (recvHeaderLen < 0 || available < minPayloadLen) return null
        val out = received.copyOfRange(recvHeaderLen, received.size)
        val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        out[0x00] = 1 // byChannelID = 1
        out[0x01] = 1 // byEnabled = 1
        if (osdOverlay != null) {
            if (osdOverlay) {
                val cfg = osdConfig ?: HikmicroHardwareOsdConfig()
                out[0x02] = if (cfg.showMax) 1 else 0
                out[0x03] = if (cfg.showMin) 1 else 0
                out[0x04] = if (cfg.showAvg) 1 else 0
                out[0x1F] = 2 // 对齐热成像相机.apk: 开启流叠加
                if (out.size > 0x2C) out[0x2C] = if (cfg.showCenter) 1 else 0
                if (out.size > 0x2E) out[0x2E] = 0
            } else {
                out[0x02] = 0
                out[0x03] = 0
                out[0x04] = 0
                out[0x1F] = 1 // 关闭流叠加
                if (out.size > 0x2C) out[0x2C] = 0
                if (out.size > 0x2E) out[0x2E] = 0
            }
        }
        if (emissivity != null) {
            val rawEmissivity = (emissivity * 100f).toInt().coerceIn(1, 100)
            bb.putInt(0x10, rawEmissivity)
        }
        // 注：实机日志证实 V5.5.10 的 byReflectiveEnable=0 且 dwReflectiveTemperature=1100（带固件基数偏移，非 tempC*10），
        // 为避免错误覆盖导致测温整体偏移，此处保留相机原始反射温度字段不动。
        return out
    }

    /**
     * 参考 APK 的中心点开关使用 USB_TEMPERATURE_CORRECT (2040/2041)，
     * 独立于 BASIC_PARAM 的长度。SDK 两种线格式为 24B / 28B，UVC 2.0 回包可带 1B 状态头。
     */
    fun patchTemperatureCorrectOverlay(received: ByteArray, isProtocolV2: Boolean, enabled: Boolean): ByteArray? {
        val header = when (received.size) {
            24, 28 -> 0
            25, 29 -> if (isProtocolV2) 1 else return null
            else -> return null
        }
        val out = received.copyOfRange(header, received.size)
        out[0] = 1 // byChannelID
        out[2] = if (enabled) 1 else 0 // byStreamOverlay
        if (enabled) {
            out[1] = 1 // byEnabled
            // 相机坐标范围为 0..1000。实测参考 APK 写入的 (555, 555) 会使十字偏离画面中心。
            val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            if (out.size == 28) {
                bb.putInt(0x10, 500)
                bb.putInt(0x14, 500)
            } else {
                bb.putShort(0x10, 500)
                bb.putShort(0x12, 500)
            }
        }
        return out
    }

    /** 8B 和 24B 图像增强参数在部分 UVC 2.0 固件上带 1B 接收状态头。 */
    fun imageEnhancementHeaderLen(length: Int, isProtocolV2: Boolean): Int =
        if (isProtocolV2 && (length == 9 || length == 25)) 1 else 0

    /**
     * Read-Modify-Write 修改 `USB_IMAGE_ENHANCEMENT` (`CS=0x02, sub=0x05`, 24B 发送线格式)。
     * - UVC 2.0 `GET_CUR` 前带 1B 状态头（总长 25B），剥头后 `send[0] = byChannelID = 1`。
     * - 偏移已由 `libHCUSBSDK.so` `ConvertData<tagUSB_IMAGE_ENHANCEMENT>` (0x10d0cc) 证实：
     *   +0x01 byNoiseReduceMode (1=普通, 2=专家)
     *   +0x02 dwGeneralLevel (0..100)
     *   +0x03 dwFrameNoiseReduceLevel (空域 0..100)
     *   +0x04 dwInterFrameNoiseReduceLevel (时域 0..100)
     *   +0x05 byPaletteMode
     *   +0x06 byLSEDetailEnabled (0=关, 1=开)
     *   +0x07 dwLSEDetailLevel (0..100)
     */
    fun patchImageEnhancement(
        received: ByteArray,
        recvHeaderLen: Int = 0,
        paletteCode: Int? = null,
        noiseReduceMode: Int? = null,
        generalNoiseLevel: Int? = null,
        frameNoiseLevel: Int? = null,
        interFrameNoiseLevel: Int? = null,
        detailEnhanceEnabled: Boolean? = null,
        detailEnhanceLevel: Int? = null
    ): ByteArray? {
        // 兼容不同固件长度：V5.5.10 为 8B (0x08, 覆盖 0x00..0x07 全部核心字段)，新版为 24B (0x18)
        val minPayloadLen = 0x08
        val available = received.size - recvHeaderLen
        if (recvHeaderLen < 0 || available < minPayloadLen) return null
        val out = received.copyOfRange(recvHeaderLen, received.size)
        out[0x00] = 1 // byChannelID = 1
        noiseReduceMode?.let { out[0x01] = it.coerceIn(0, 2).toByte() }
        generalNoiseLevel?.let { out[0x02] = it.coerceIn(0, 100).toByte() }
        frameNoiseLevel?.let { out[0x03] = it.coerceIn(0, 100).toByte() }
        interFrameNoiseLevel?.let { out[0x04] = it.coerceIn(0, 100).toByte() }
        paletteCode?.let { out[0x05] = (it and 0xFF).toByte() }
        detailEnhanceEnabled?.let { out[0x06] = if (it) 1 else 0 }
        detailEnhanceLevel?.let { out[0x07] = it.coerceIn(0, 100).toByte() }
        return out
    }

    fun patchImageEnhancementPalette(
        received: ByteArray,
        paletteCode: Int,
        recvHeaderLen: Int = 0
    ): ByteArray? = patchImageEnhancement(
        received = received,
        recvHeaderLen = recvHeaderLen,
        paletteCode = paletteCode
    )

    /**
     * 构造 `USB_IMAGE_BRIGHTNESS` (sub=0x01) / `USB_IMAGE_CONTRAST` (sub=0x02) 的 2B 发送载荷：
     * `[byChannelID=1, value(0..100)]`
     */
    fun buildSingleByteImageParam(value: Int): ByteArray {
        return byteArrayOf(1, value.coerceIn(0, 100).toByte())
    }

    /**
     * Read-Modify-Write 修改 `USB_IMAGE_VIDEO_ADJUST` (`CS=0x02, sub=0x06`, 29B 发送线格式)。
     * 偏移已由 `libHCUSBSDK.so` `ConvertData<tagUSB_IMAGE_VIDEO_ADJUST>` (0x10d1c0) 证实：
     * - `+0x00`: byChannelID (= 1)
     * - `+0x01`: byImageFlipStyle (0=关, 1=左右, 2=上下, 3=中心)
     * - `+0x03`: byCorridor (0=关, 1=开)
     */
    fun patchImageVideoAdjust(
        received: ByteArray,
        recvHeaderLen: Int = 0,
        imageFlipStyle: Int? = null,
        corridorRotate: Boolean? = null
    ): ByteArray? {
        // 兼容不同固件长度：V5.5.10 为 4B (0x04, 覆盖 flip@0x01 & corridor@0x03)，新版为 29B (0x1D)
        val minPayloadLen = 0x04
        val available = received.size - recvHeaderLen
        if (recvHeaderLen < 0 || available < minPayloadLen) return null
        val out = received.copyOfRange(recvHeaderLen, received.size)
        out[0x00] = 1
        imageFlipStyle?.let { out[0x01] = it.coerceIn(0, 3).toByte() }
        corridorRotate?.let { out[0x03] = if (it) 1 else 0 }
        return out
    }
}
