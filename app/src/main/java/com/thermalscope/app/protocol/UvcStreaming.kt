package com.thermalscope.app.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 纯 Kotlin UVC 描述符解析、Probe/Commit 协商报文、Bulk 载荷分帧与 YUY2 解码
 *
 * 对应海康微影 `HikCamera` (`0x2BDF:0x0101`) 实机描述符：
 * - `class=239/2/1` (IAD Composite)
 * - `if#0`: `class=14/1/0` (VideoControl), interrupt EP `0x83`
 * - `if#1`: `class=14/2/0` (VideoStreaming), Bulk IN EP `0x81` (maxPacket=512)
 */
object UvcConstants {
    const val USB_CLASS_VIDEO = 0x0E
    const val USB_SUBCLASS_VIDEOCONTROL = 0x01
    const val USB_SUBCLASS_VIDEOSTREAMING = 0x02

    const val CS_INTERFACE = 0x24
    const val VC_EXTENSION_UNIT = 0x06
    const val VS_FORMAT_UNCOMPRESSED = 0x04
    const val VS_FRAME_UNCOMPRESSED = 0x05
    const val VS_FORMAT_MJPEG = 0x06
    const val VS_FRAME_MJPEG = 0x07

    const val BM_REQ_SET_IFACE = 0x21
    const val BM_REQ_GET_IFACE = 0xA1
    const val UVC_SET_CUR = 0x01
    const val UVC_GET_CUR = 0x81
    const val UVC_GET_MIN = 0x82
    const val UVC_GET_MAX = 0x83
    const val UVC_GET_DEF = 0x87

    const val VS_PROBE_CONTROL = 0x01
    const val VS_COMMIT_CONTROL = 0x02

    // UVC Payload Header flags (bmHeaderInfo)
    const val PAYLOAD_FID = 0x01
    const val PAYLOAD_EOF = 0x02
    const val PAYLOAD_ERR = 0x40
}

enum class UvcFormatType {
    MJPEG,
    UNCOMPRESSED_YUY2,
    UNKNOWN
}

data class UvcFrameDesc(
    val formatIndex: Int,
    val formatType: UvcFormatType,
    val frameIndex: Int,
    val width: Int,
    val height: Int,
    val defaultFrameInterval: Int,
    val maxVideoFrameBufferSize: Int
) {
    val approxFps: Float
        get() = if (defaultFrameInterval > 0) 10_000_000f / defaultFrameInterval else 0f

    override fun toString(): String =
        "${formatType.name}(fmt=$formatIndex,frm=$frameIndex) ${width}x${height}@${"%.1f".format(approxFps)}fps maxBuf=$maxVideoFrameBufferSize"
}

data class UvcDescriptorInfo(
    val extensionUnitIds: List<Int>,
    val frames: List<UvcFrameDesc>
) {
    fun pickBestFrame(): UvcFrameDesc? {
        if (frames.isEmpty()) return null
        // 优先选择原 APK (MainActivity.s: dwVideoFormat=101 -> MJPEG) 常用的 MJPEG，其次 YUY2；
        // 分辨率优先中等热成像尺寸，避免误选超大占位帧。
        val mjpeg = frames.filter { it.formatType == UvcFormatType.MJPEG }
        val pool = if (mjpeg.isNotEmpty()) mjpeg else frames.filter { it.formatType == UvcFormatType.UNCOMPRESSED_YUY2 }.ifEmpty { frames }
        return pool.sortedWith(
            // 优先匹配常见热成像原生尺寸（如 240x320 / 256x192 / 384x288），避免误选 640x360 宽屏占位
            compareByDescending<UvcFrameDesc> { it.width * it.height in 45_000..120_000 }
                .thenByDescending { it.width * it.height in 19_200..307_200 }
                .thenByDescending { it.approxFps }
                .thenByDescending { it.width * it.height }
        ).firstOrNull()
    }
}

/**
 * UVC Probe / Commit 控制结构体 (UVC 1.0 = 26 字节, UVC 1.1+ = 34 字节)
 */
data class UvcStreamControl(
    val bmHint: Int = 1,
    val formatIndex: Int,
    val frameIndex: Int,
    val frameInterval: Int,
    val maxVideoFrameSize: Int = 0,
    val maxPayloadTransferSize: Int = 0,
    val length: Int = 26
) {
    fun toBytes(): ByteArray {
        val size = if (length >= 34) 34 else 26
        val bb = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(0, bmHint.toShort())
        bb.put(2, formatIndex.toByte())
        bb.put(3, frameIndex.toByte())
        bb.putInt(4, frameInterval)
        bb.putInt(18, maxVideoFrameSize)
        bb.putInt(22, maxPayloadTransferSize)
        return bb.array()
    }

    companion object {
        fun fromBytes(bytes: ByteArray, actualLen: Int = bytes.size): UvcStreamControl? {
            if (actualLen < 26 || bytes.size < 26) return null
            val bb = ByteBuffer.wrap(bytes, 0, minOf(actualLen, bytes.size)).order(ByteOrder.LITTLE_ENDIAN)
            return UvcStreamControl(
                bmHint = bb.getShort(0).toInt() and 0xFFFF,
                formatIndex = bb.get(2).toInt() and 0xFF,
                frameIndex = bb.get(3).toInt() and 0xFF,
                frameInterval = bb.getInt(4),
                maxVideoFrameSize = bb.getInt(18),
                maxPayloadTransferSize = bb.getInt(22),
                length = if (actualLen >= 34) 34 else 26
            )
        }
    }
}

object UvcDescriptorParser {

    /**
     * 解析 Android `UsbDeviceConnection.rawDescriptors` 提取 XU Unit ID 与全部 UVC 格式/帧描述
     */
    fun parse(raw: ByteArray?): UvcDescriptorInfo {
        if (raw == null || raw.isEmpty()) return UvcDescriptorInfo(emptyList(), emptyList())
        val xuIds = mutableListOf<Int>()
        val frames = mutableListOf<UvcFrameDesc>()

        var currentIfaceClass = 0
        var currentIfaceSubclass = 0
        var currentFormatIndex = 0
        var currentFormatType = UvcFormatType.UNKNOWN
        var i = 0
        while (i + 2 <= raw.size) {
            val bLen = raw[i].toInt() and 0xFF
            if (bLen < 2 || i + bLen > raw.size) break
            val bType = raw[i + 1].toInt() and 0xFF
            if (bType == 0x04 && bLen >= 9) {
                // Standard Interface Descriptor (USB_DT_INTERFACE)
                currentIfaceClass = raw[i + 5].toInt() and 0xFF
                currentIfaceSubclass = raw[i + 6].toInt() and 0xFF
            } else if (bType == UvcConstants.CS_INTERFACE && bLen >= 3) {
                val subType = raw[i + 2].toInt() and 0xFF
                if (currentIfaceClass == UvcConstants.USB_CLASS_VIDEO &&
                    currentIfaceSubclass == UvcConstants.USB_SUBCLASS_VIDEOCONTROL
                ) {
                    if (subType == UvcConstants.VC_EXTENSION_UNIT && bLen >= 4) {
                        val uid = raw[i + 3].toInt() and 0xFF
                        if (uid !in xuIds) xuIds.add(uid)
                    }
                } else if (currentIfaceClass == UvcConstants.USB_CLASS_VIDEO &&
                    currentIfaceSubclass == UvcConstants.USB_SUBCLASS_VIDEOSTREAMING
                ) {
                    when (subType) {
                        UvcConstants.VS_FORMAT_MJPEG -> {
                            if (bLen >= 4) {
                                currentFormatIndex = raw[i + 3].toInt() and 0xFF
                                currentFormatType = UvcFormatType.MJPEG
                            }
                        }
                        UvcConstants.VS_FORMAT_UNCOMPRESSED -> {
                            if (bLen >= 21) {
                                currentFormatIndex = raw[i + 3].toInt() and 0xFF
                                // GUID 前 4 字节为 FourCC：'Y','U','Y','2'
                                val isYuy2 = raw[i + 5] == 'Y'.code.toByte() &&
                                    raw[i + 6] == 'U'.code.toByte() &&
                                    raw[i + 7] == 'Y'.code.toByte() &&
                                    raw[i + 8] == '2'.code.toByte()
                                currentFormatType = if (isYuy2) UvcFormatType.UNCOMPRESSED_YUY2 else UvcFormatType.UNKNOWN
                            }
                        }
                        UvcConstants.VS_FRAME_MJPEG, UvcConstants.VS_FRAME_UNCOMPRESSED -> {
                            if (bLen >= 25 && currentFormatIndex > 0) {
                                val bb = ByteBuffer.wrap(raw, i, bLen).slice().order(ByteOrder.LITTLE_ENDIAN)
                                val frameIndex = bb.get(3).toInt() and 0xFF
                                val width = bb.getShort(5).toInt() and 0xFFFF
                                val height = bb.getShort(7).toInt() and 0xFFFF
                                val maxBuf = bb.getInt(17)
                                val defaultInterval = bb.getInt(21)
                                frames.add(
                                    UvcFrameDesc(
                                        formatIndex = currentFormatIndex,
                                        formatType = currentFormatType,
                                        frameIndex = frameIndex,
                                        width = width,
                                        height = height,
                                        defaultFrameInterval = defaultInterval,
                                        maxVideoFrameBufferSize = maxBuf
                                    )
                                )
                            }
                        }
                    }
                }
            }
            i += bLen
        }
        return UvcDescriptorInfo(xuIds, frames)
    }
}

/**
 * UVC Bulk 载荷分帧重组器：根据 `bHeaderLength`、`FID` 翻转和 `EOF` 标志拼装完整帧。
 */
class UvcPayloadAssembler(
    private val maxFrameBytes: Int = 2 * 1024 * 1024
) {
    private var buffer = ByteArray(256 * 1024)
    private var writePos = 0
    private var lastFid = -1
    private var hasError = false

    fun reset() {
        writePos = 0
        lastFid = -1
        hasError = false
    }

    /**
     * 喂入一次 Bulk IN 传输数据。若拼装完成一帧则返回帧字节数组，否则返回 null。
     */
    fun feed(packet: ByteArray, length: Int): ByteArray? {
        if (length < 2 || length > packet.size) return null
        val headerLen = packet[0].toInt() and 0xFF
        val headerInfo = packet[1].toInt() and 0xFF

        if (headerLen < 2 || headerLen > 12 || headerLen > length) {
            return null
        }

        val fid = headerInfo and UvcConstants.PAYLOAD_FID
        val isEof = (headerInfo and UvcConstants.PAYLOAD_EOF) != 0
        val isErr = (headerInfo and UvcConstants.PAYLOAD_ERR) != 0

        var completedFrame: ByteArray? = null

        // FID 翻转表示新的一帧开始；如果上一帧没有收到 EOF 但已有数据，也先吐出
        if (lastFid != -1 && fid != lastFid) {
            if (!hasError && writePos > 0) {
                completedFrame = buffer.copyOf(writePos)
            }
            writePos = 0
            hasError = false
        }
        lastFid = fid

        if (isErr) {
            hasError = true
            writePos = 0
            return completedFrame
        }

        val payloadLen = length - headerLen
        if (payloadLen > 0 && !hasError) {
            if (writePos + payloadLen > maxFrameBytes) {
                hasError = true
                writePos = 0
            } else {
                ensureCapacity(writePos + payloadLen)
                System.arraycopy(packet, headerLen, buffer, writePos, payloadLen)
                writePos += payloadLen
            }
        }

        if (isEof) {
            if (!hasError && writePos > 0) {
                completedFrame = buffer.copyOf(writePos)
            }
            writePos = 0
            hasError = false
        }

        return completedFrame
    }

    private fun ensureCapacity(needed: Int) {
        if (needed <= buffer.size) return
        val newSize = maxOf(needed, buffer.size * 2).coerceAtMost(maxFrameBytes)
        buffer = buffer.copyOf(newSize)
    }
}

object UvcColorConverter {
    /**
     * 将 YUY2 (YUYV, 4:2:2) 帧解码为 ARGB_8888 像素数组
     */
    fun yuy2ToArgb(data: ByteArray, width: Int, height: Int): IntArray? {
        val needed = width * height * 2
        if (width <= 0 || height <= 0 || data.size < needed) return null
        val out = IntArray(width * height)
        var outIdx = 0
        var inIdx = 0
        while (inIdx + 3 < needed) {
            val y0 = (data[inIdx].toInt() and 0xFF) - 16
            val u = (data[inIdx + 1].toInt() and 0xFF) - 128
            val y1 = (data[inIdx + 2].toInt() and 0xFF) - 16
            val v = (data[inIdx + 3].toInt() and 0xFF) - 128

            out[outIdx++] = yuvToArgb(y0, u, v)
            out[outIdx++] = yuvToArgb(y1, u, v)
            inIdx += 4
        }
        return out
    }

    private fun yuvToArgb(yIn: Int, u: Int, v: Int): Int {
        val c = if (yIn < 0) 0 else yIn
        val r = ((298 * c + 409 * v + 128) shr 8).coerceIn(0, 255)
        val g = ((298 * c - 100 * u - 208 * v + 128) shr 8).coerceIn(0, 255)
        val b = ((298 * c + 516 * u + 128) shr 8).coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
