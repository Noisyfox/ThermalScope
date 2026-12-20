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

    /** Image 子命令 (CS = 0x02) */
    const val SUB_IMAGE_BRIGHTNESS = 0x01
    const val SUB_IMAGE_CONTRAST = 0x02
    const val SUB_IMAGE_MANUAL_CORRECT = 0x03 // 手动快门校正 (FFC)
    const val SUB_IMAGE_BACKGROUND_CORRECT = 0x04
    const val SUB_IMAGE_ENHANCEMENT = 0x05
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
 * 温度矩阵帧（可直接送入 ThermalViewModel.processTemperatureFrame）
 */
data class HikmicroTempFrame(
    val width: Int,
    val height: Int,
    val tempsC: FloatArray,
    val frameIndex: Int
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
}
