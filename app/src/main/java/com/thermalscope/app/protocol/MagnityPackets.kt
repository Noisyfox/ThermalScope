package com.thermalscope.app.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 相机信息块 1 (指令 0x6BB6B66B -> 响应 0x5BB5B55B, 56 字节)
 */
data class CameraInfoBlock1(
    val serialNumber: Int,
    val subType: Int,
    val firmwareFlags: Int,
    val reservedC: Int,
    val fpaWidth: Int,
    val fpaHeight: Int,
    val rawBytes: ByteArray
) {
    /**
     * 模组硬件子类型高 8 位 (libcoresdk.so @ 0x4fb3c: [fp+0x960] >>> 24)，决定预热补校与冷却策略
     */
    val hwType: Int
        get() = subType ushr 24

    /**
     * 根据 libcoresdk.so @ 0x4ae48 逻辑选择校准表下载 Bulk IN 端点
     */
    val caliEndpointAddress: Int
        get() = if ((firmwareFlags and 0xF0000000.toInt()) == 0x10000000) {
            MagnityProtocolConstants.EP_CALI_IN_V1
        } else {
            MagnityProtocolConstants.EP_CALI_IN_V2
        }

    val modelLabel: String
        get() = when {
            fpaWidth == 160 && fpaHeight == 120 -> "MAG-160Core"
            fpaWidth == 256 && fpaHeight == 192 -> "MAG-256Core"
            fpaWidth == 384 && fpaHeight == 288 -> "MAG-384Core"
            fpaWidth == 640 && fpaHeight == 480 -> "MAG-640Core"
            else -> "MAG-Core (${fpaWidth}x${fpaHeight})"
        }

    val rawFramePayloadBytes: Int
        get() = fpaWidth * fpaHeight * 2

    val totalFrameBytes: Int
        get() = rawFramePayloadBytes + MagnityProtocolConstants.FRAME_OVERHEAD_SIZE

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CameraInfoBlock1) return false
        return serialNumber == other.serialNumber &&
            firmwareFlags == other.firmwareFlags &&
            fpaWidth == other.fpaWidth &&
            fpaHeight == other.fpaHeight
    }

    override fun hashCode(): Int {
        var result = serialNumber
        result = 31 * result + firmwareFlags
        result = 31 * result + fpaWidth
        result = 31 * result + fpaHeight
        return result
    }
}

/**
 * 相机信息块 2 (指令 0x6BB6B66C -> 响应 0x5BB5B55C, 56 字节)
 * 字段偏移严格对应 libcoresdk.so @ 0x4fb64..0x4fd4a (fp + 0x994..0x9b0):
 * - +0x00: shutterCollectFrames   (快门闭合期间本底采集帧数)
 * - +0x0E: tempOffsetMilliC       (int16, 探测器/快门温度补偿偏移, 单位 0.001 ℃)
 * - +0x10: shutterCloseDelayFrames (关快门后等待机械闭合的丢弃帧数)
 * - +0x14: shutterOpenDelayFrames  (开快门后等待机械打开的丢弃帧数)
 * - +0x18: ffcFrameTrigger         (自动校准最大帧数间隔阈值)
 * - +0x1C: ffcTempTriggerMilliC    (自动校准焦平面温漂阈值, 单位 0.001 ℃)
 */
data class CameraInfoBlock2(
    val shutterCollectFrames: Int,
    val tempOffsetMilliC: Int,
    val shutterCloseDelayFrames: Int,
    val shutterOpenDelayFrames: Int,
    val ffcFrameTrigger: Int,
    val ffcTempTriggerMilliC: Int,
    val rawBytes: ByteArray
) {
    val effectiveCollectFrames: Int
        get() = shutterCollectFrames.takeIf { it in 1..30 } ?: 6

    val effectiveCloseDelayFrames: Int
        get() = shutterCloseDelayFrames.takeIf { it in 0..40 } ?: 5

    val effectiveOpenDelayFrames: Int
        get() = shutterOpenDelayFrames.takeIf { it in 0..40 } ?: 3

    val effectiveFrameTrigger: Int
        get() = ffcFrameTrigger.takeIf { it in 100..200_000 } ?: 4500

    val effectiveTempTriggerMilliC: Int
        get() = ffcTempTriggerMilliC.takeIf { it in 50..10_000 } ?: 500

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CameraInfoBlock2) return false
        return rawBytes.contentEquals(other.rawBytes)
    }

    override fun hashCode(): Int = rawBytes.contentHashCode()
}

/**
 * 校准文件元数据 (指令 0x6BB6B66F / 0x6BB6B670 -> 响应 0x5BB5B55D/E, 16 字节)
 */
data class CalibrationMetadata(
    val fileSize: Int,
    val flags: Int,
    val timestamp: Long
) {
    val isValid: Boolean
        get() = fileSize in 1..MagnityProtocolConstants.CALI_FILE_MAX_BYTES

    fun cacheFileName(serialNumber: Int): String = "magcore.cali.$serialNumber.$timestamp"
}

/**
 * 解析完成的一帧原始热成像数据 (EP 0x81)
 */
data class RawThermalFrame(
    val frameIndex: Int,
    val width: Int,
    val height: Int,
    val rawPixels: IntArray,         // 长度 = width * height, 无符号 16-bit ADC 值 (0..65535)
    val fpaTempMilliC: Int,          // 探测器温度 (单位: 0.001 °C)
    val shutterTempMilliC: Int,      // 快门/机身温度 (单位: 0.001 °C)
    val status: Int,                 // 帧状态标志 (0 或 1 为有效)
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * 二进制指令封包与响应解包工具
 */
object MagnityPacketCodec {

    fun encodeCommand(cmd: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(cmd).array()

    fun encodeCommandWithArg(cmd: Int, arg: Int): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(cmd)
            .putInt(arg)
            .array()

    fun encodeCommandWithPayload(cmd: Int, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(4 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(cmd)
            .put(payload)
            .array()

    /**
     * ThermoGroupSDK (PID 0x0002) 命令封包: [uint32_le len][payload]
     */
    fun encodeThermoGroupPacket(payload: ByteArray): ByteArray =
        ByteBuffer.allocate(4 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(payload.size)
            .put(payload)
            .array()

    fun parseResponseHeader(buffer: ByteArray, length: Int): Pair<Int, ByteArray>? {
        if (length < 4 || buffer.size < length) return null
        val bb = ByteBuffer.wrap(buffer, 0, length).order(ByteOrder.LITTLE_ENDIAN)
        val respId = bb.int
        val payload = buffer.copyOfRange(4, length)
        return respId to payload
    }

    fun parseCameraInfo1(payload: ByteArray): CameraInfoBlock1? {
        if (payload.size < MagnityProtocolConstants.CAM_INFO_BLOCK_SIZE) return null
        val bb = ByteBuffer.wrap(payload, 0, MagnityProtocolConstants.CAM_INFO_BLOCK_SIZE)
            .order(ByteOrder.LITTLE_ENDIAN)
        val sn = bb.int
        val subType = bb.int
        val fwFlags = bb.int
        val reservedC = bb.int
        val width = bb.int
        val height = bb.int
        if (width <= 0 || height <= 0 || width > 2048 || height > 2048) return null
        return CameraInfoBlock1(
            serialNumber = sn,
            subType = subType,
            firmwareFlags = fwFlags,
            reservedC = reservedC,
            fpaWidth = width,
            fpaHeight = height,
            rawBytes = payload.copyOfRange(0, MagnityProtocolConstants.CAM_INFO_BLOCK_SIZE)
        )
    }

    fun parseCameraInfo2(payload: ByteArray): CameraInfoBlock2? {
        if (payload.size < MagnityProtocolConstants.CAM_INFO_BLOCK_SIZE) return null
        val bb = ByteBuffer.wrap(payload, 0, MagnityProtocolConstants.CAM_INFO_BLOCK_SIZE)
            .order(ByteOrder.LITTLE_ENDIAN)
        return CameraInfoBlock2(
            shutterCollectFrames = bb.getInt(0x00),
            tempOffsetMilliC = bb.getShort(0x0E).toInt(),
            shutterCloseDelayFrames = bb.getInt(0x10),
            shutterOpenDelayFrames = bb.getInt(0x14),
            ffcFrameTrigger = bb.getInt(0x18),
            ffcTempTriggerMilliC = bb.getInt(0x1C),
            rawBytes = payload.copyOfRange(0, MagnityProtocolConstants.CAM_INFO_BLOCK_SIZE)
        )
    }

    fun parseCaliMetadata(payload: ByteArray): CalibrationMetadata? {
        if (payload.size < MagnityProtocolConstants.CALI_INFO_BLOCK_SIZE) return null
        val bb = ByteBuffer.wrap(payload, 0, MagnityProtocolConstants.CALI_INFO_BLOCK_SIZE)
            .order(ByteOrder.LITTLE_ENDIAN)
        val fileSize = bb.int
        val flags = bb.int
        val timestamp = bb.long
        return CalibrationMetadata(fileSize = fileSize, flags = flags, timestamp = timestamp)
    }
}

/**
 * 实时流帧同步器 (复刻 libcoresdk.so @ 0x4a1f4 - 0x4a38e 的帧边界扫描与校验逻辑)
 * 能够从任意拆包/粘包的 USB Bulk IN 字节流中稳定恢复完整帧。
 */
class ThermalFrameSynchronizer(
    private val width: Int,
    private val height: Int
) {
    private val payloadBytes: Int = width * height * 2
    private val frameBytes: Int = payloadBytes + MagnityProtocolConstants.FRAME_OVERHEAD_SIZE
    private val buffer = ByteArray(frameBytes * 3)
    private var writePos = 0

    fun reset() {
        writePos = 0
    }

    /**
     * 喂入新收到的 USB Bulk 字节块，返回本次完整解析出的所有帧
     */
    fun feed(data: ByteArray, length: Int): List<RawThermalFrame> {
        if (length <= 0) return emptyList()
        val frames = mutableListOf<RawThermalFrame>()

        // 防止缓冲区溢出：如果空间不足则丢弃旧字节保留尾部
        if (writePos + length > buffer.size) {
            val keep = minOf(writePos, frameBytes)
            if (keep > 0) {
                System.arraycopy(buffer, writePos - keep, buffer, 0, keep)
            }
            writePos = keep
            if (writePos + length > buffer.size) {
                writePos = 0
                if (length > buffer.size) return emptyList()
            }
        }

        System.arraycopy(data, 0, buffer, writePos, length)
        writePos += length

        while (writePos >= frameBytes) {
            val syncOffset = findHeaderMagic(0, writePos - 4)
            if (syncOffset < 0) {
                // 未找到帧头，保留最后 3 字节防止魔数跨包被切分
                val keep = minOf(writePos, 3)
                System.arraycopy(buffer, writePos - keep, buffer, 0, keep)
                writePos = keep
                break
            }

            if (syncOffset > 0) {
                System.arraycopy(buffer, syncOffset, buffer, 0, writePos - syncOffset)
                writePos -= syncOffset
            }

            if (writePos < frameBytes) break

            val bb = ByteBuffer.wrap(buffer, 0, frameBytes).order(ByteOrder.LITTLE_ENDIAN)
            val startMagic = bb.getInt(0)
            val frameIndex = bb.getInt(4)
            val declaredPayload = bb.getInt(8)

            val footerOffset = MagnityProtocolConstants.FRAME_HEADER_SIZE + payloadBytes
            val endMagic = bb.getInt(footerOffset)
            val tempFieldA = bb.getInt(footerOffset + 8)
            val status = bb.getInt(footerOffset + 12)
            val tempFieldB = bb.getInt(footerOffset + 16)

            if (startMagic == MagnityProtocolConstants.FRAME_HEADER_MAGIC &&
                declaredPayload == payloadBytes &&
                endMagic == MagnityProtocolConstants.FRAME_FOOTER_MAGIC &&
                status in 0..1
            ) {
                // 按 libcoresdk.so @ 0x4a296 - 0x4a300 规则换算 FPA 温度与快门温度
                val fpaTempMilliC: Int
                val shutterTempMilliC: Int
                when (width) {
                    160 -> {
                        shutterTempMilliC = tempFieldA
                        fpaTempMilliC = tempFieldA - 500
                    }
                    384 -> {
                        fpaTempMilliC = tempFieldB
                        shutterTempMilliC = tempFieldB + 500
                    }
                    else -> {
                        fpaTempMilliC = tempFieldB
                        shutterTempMilliC = tempFieldA
                    }
                }

                val pixelCount = width * height
                val pixels = IntArray(pixelCount)
                var byteIdx = MagnityProtocolConstants.FRAME_HEADER_SIZE
                for (i in 0 until pixelCount) {
                    val lo = buffer[byteIdx].toInt() and 0xFF
                    val hi = buffer[byteIdx + 1].toInt() and 0xFF
                    pixels[i] = lo or (hi shl 8)
                    byteIdx += 2
                }

                frames.add(
                    RawThermalFrame(
                        frameIndex = frameIndex,
                        width = width,
                        height = height,
                        rawPixels = pixels,
                        fpaTempMilliC = fpaTempMilliC,
                        shutterTempMilliC = shutterTempMilliC,
                        status = status
                    )
                )

                // 消费整帧
                val remaining = writePos - frameBytes
                if (remaining > 0) {
                    System.arraycopy(buffer, frameBytes, buffer, 0, remaining)
                }
                writePos = remaining
            } else {
                // 伪帧头或校验失败，跳过当前 4 字节继续重同步
                System.arraycopy(buffer, 4, buffer, 0, writePos - 4)
                writePos -= 4
            }
        }

        return frames
    }

    private fun findHeaderMagic(start: Int, maxStart: Int): Int {
        val b0 = (MagnityProtocolConstants.FRAME_HEADER_MAGIC and 0xFF).toByte()
        val b1 = ((MagnityProtocolConstants.FRAME_HEADER_MAGIC ushr 8) and 0xFF).toByte()
        val b2 = ((MagnityProtocolConstants.FRAME_HEADER_MAGIC ushr 16) and 0xFF).toByte()
        val b3 = ((MagnityProtocolConstants.FRAME_HEADER_MAGIC ushr 24) and 0xFF).toByte()
        var i = start
        while (i <= maxStart) {
            if (buffer[i] == b0 && buffer[i + 1] == b1 && buffer[i + 2] == b2 && buffer[i + 3] == b3) {
                return i
            }
            i++
        }
        return -1
    }
}
