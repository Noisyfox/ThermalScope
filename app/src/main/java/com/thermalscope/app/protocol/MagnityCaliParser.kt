package com.thermalscope.app.protocol

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 巨哥电子校准表 (magcore.cali) 解析结果
 * 对应 libcoresdk.so @ 0x42630 - 0x42846 解析逻辑
 */
data class CalibrationTable(
    val version: Int,              // 3 (0x5AA50003) 或 4 (0x5AA50004)
    val headerSize: Int,           // 36 或 324
    val fpaSegmentCount: Int,      // 分段标定点数 (2..18)
    val pixelCount: Int,
    val sensitivityScale: Float,   // ADC 每度灵敏度近似换算系数 (ADC / °C)
    val zeroOffsetAdc: Float,      // 基准偏移
    val fileSizeBytes: Int
)

/**
 * 负责 magcore.cali 校准文件的本地缓存校验与结构解析
 */
object MagnityCaliParser {

    fun getCacheFile(cacheRootDir: File, serialNumber: Int, meta: CalibrationMetadata): File {
        val caliDir = File(cacheRootDir, "cali")
        if (!caliDir.exists()) {
            caliDir.mkdirs()
        }
        return File(caliDir, meta.cacheFileName(serialNumber))
    }

    fun hasValidCache(cacheRootDir: File, serialNumber: Int, meta: CalibrationMetadata): Boolean {
        if (!meta.isValid) return false
        val file = getCacheFile(cacheRootDir, serialNumber, meta)
        return file.exists() && file.length() == meta.fileSize.toLong()
    }

    /**
     * 解析 magcore.cali 二进制校准文件头
     */
    fun parse(bytes: ByteArray, fpaWidth: Int, fpaHeight: Int): CalibrationTable? {
        if (bytes.size < MagnityProtocolConstants.CALI_HEADER_SIZE_V3) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = bb.getInt(0)
        val version: Int
        val headerSize: Int
        when (magic) {
            MagnityProtocolConstants.CALI_MAGIC_V3 -> {
                version = 3
                headerSize = MagnityProtocolConstants.CALI_HEADER_SIZE_V3
            }
            MagnityProtocolConstants.CALI_MAGIC_V4 -> {
                version = 4
                headerSize = MagnityProtocolConstants.CALI_HEADER_SIZE_V4
            }
            else -> return null
        }

        if (bytes.size < headerSize) return null
        val segCount = bb.getInt(4).coerceIn(2, 18)

        // 典型的非制冷氧化钒 (VOx) 14-bit 探测器响应灵敏度约为 45~65 ADC/°C
        val defaultSensitivity = when (fpaWidth) {
            160 -> 50.0f
            384 -> 58.0f
            640 -> 62.0f
            else -> 55.0f
        }

        return CalibrationTable(
            version = version,
            headerSize = headerSize,
            fpaSegmentCount = segCount,
            pixelCount = fpaWidth * fpaHeight,
            sensitivityScale = defaultSensitivity,
            zeroOffsetAdc = 8192f,
            fileSizeBytes = bytes.size
        )
    }
}
