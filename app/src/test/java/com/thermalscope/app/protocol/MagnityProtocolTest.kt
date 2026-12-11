package com.thermalscope.app.protocol

import com.thermalscope.app.thermal.CorrectionParams
import com.thermalscope.app.thermal.RoiCalculator
import com.thermalscope.app.thermal.RoiShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MagnityProtocolTest {

    @Test
    fun encodeCommandsMatchesLittleEndianSpec() {
        val start = MagnityPacketCodec.encodeCommand(MagnityProtocolConstants.CMD_START_STREAM)
        assertEquals(4, start.size)
        assertEquals(0x73.toByte(), start[0])
        assertEquals(0xB6.toByte(), start[1])
        assertEquals(0xB6.toByte(), start[2])
        assertEquals(0x6B.toByte(), start[3])

        val shutterClose = MagnityPacketCodec.encodeCommandWithArg(MagnityProtocolConstants.CMD_SHUTTER_CTRL, 0)
        assertEquals(8, shutterClose.size)
        assertEquals(0x72.toByte(), shutterClose[0])
        assertEquals(0x00.toByte(), shutterClose[4])
    }

    @Test
    fun parseCameraInfo1AndEndpointSelection() {
        val buf = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(123456)          // SN
            .putInt(1)               // subType
            .putInt(0x10020001)      // fwFlags -> high nibble 0x10000000 => EP 0x83
            .putInt(25)              // reserved
            .putInt(384)             // fpaWidth
            .putInt(288)             // fpaHeight
            .array()

        val info = MagnityPacketCodec.parseCameraInfo1(buf)
        assertNotNull(info)
        assertEquals(123456, info!!.serialNumber)
        assertEquals(384, info.fpaWidth)
        assertEquals(288, info.fpaHeight)
        assertEquals(MagnityProtocolConstants.EP_CALI_IN_V1, info.caliEndpointAddress)
    }

    @Test
    fun frameSynchronizerRecoversSplitAndGarbagePackets() {
        val w = 160
        val h = 120
        val payloadSize = w * h * 2
        val total = payloadSize + MagnityProtocolConstants.FRAME_OVERHEAD_SIZE

        val frameBb = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        frameBb.putInt(0, MagnityProtocolConstants.FRAME_HEADER_MAGIC)
        frameBb.putInt(4, 42)
        frameBb.putInt(8, payloadSize)
        // 写入像素值 0x1234 到第 0 个像素
        frameBb.putShort(MagnityProtocolConstants.FRAME_HEADER_SIZE, 0x1234.toShort())
        val footerOff = MagnityProtocolConstants.FRAME_HEADER_SIZE + payloadSize
        frameBb.putInt(footerOff, MagnityProtocolConstants.FRAME_FOOTER_MAGIC)
        frameBb.putInt(footerOff + 8, 31500) // shutter = 31.5°C
        frameBb.putInt(footerOff + 12, 1)    // status valid

        val rawPacket = frameBb.array()
        // 前置 13 字节垃圾数据 + 拆成 3 段喂入
        val noisy = ByteArray(13 + rawPacket.size)
        System.arraycopy(rawPacket, 0, noisy, 13, rawPacket.size)

        val sync = ThermalFrameSynchronizer(w, h)
        val p1 = sync.feed(noisy.copyOfRange(0, 1000), 1000)
        val p2 = sync.feed(noisy.copyOfRange(1000, 20000), 19000)
        val p3 = sync.feed(noisy.copyOfRange(20000, noisy.size), noisy.size - 20000)

        assertTrue(p1.isEmpty())
        assertTrue(p2.isEmpty())
        assertEquals(1, p3.size)
        val frame = p3.first()
        assertEquals(42, frame.frameIndex)
        assertEquals(0x1234, frame.rawPixels[0])
        assertEquals(31500, frame.shutterTempMilliC)
        assertEquals(31000, frame.fpaTempMilliC)
    }

    @Test
    fun planckRadiometryCorrectionMonotonic() {
        val params = CorrectionParams(emissivity = 0.85f, ambientTempC = 25.0f)
        // 当目标温度高于环境温度且发射率 < 1 时，修正后真实温度应高于表观温度
        val fixedHot = PlanckRadiometry.fixTemperature(60.0f, params)
        assertTrue("Expected $fixedHot > 60.0", fixedHot > 60.0f)

        // 当发射率 = 1.0 时保持不变
        val identity = PlanckRadiometry.fixTemperature(60.0f, CorrectionParams(emissivity = 1.0f))
        assertEquals(60.0f, identity, 0.01f)
    }

    @Test
    fun roiCalculatorRectStats() {
        val temps = FloatArray(100) { it.toFloat() } // 10x10
        val rect = RoiShape.Rect("r1", "R1", 0f, 0f, 1f, 1f)
        val res = RoiCalculator.measureOne(rect, temps, 10, 10)
        assertEquals(0f, res.minTempC, 0.01f)
        assertEquals(99f, res.maxTempC, 0.01f)
        assertEquals(49.5f, res.avgTempC, 0.01f)
    }
}
