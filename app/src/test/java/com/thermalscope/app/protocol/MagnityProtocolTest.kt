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

    @Test
    fun parseCameraInfo2ExtractsFirmwareFfcThresholds() {
        val bb = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(0x00, 8)      // collectFrames
        bb.putShort(0x0E, -250) // tempOffsetMilliC = -0.25°C
        bb.putInt(0x10, 6)      // closeDelayFrames
        bb.putInt(0x14, 4)      // openDelayFrames
        bb.putInt(0x18, 3000)   // ffcFrameTrigger
        bb.putInt(0x1C, 400)    // ffcTempTriggerMilliC = 0.40°C

        val info2 = MagnityPacketCodec.parseCameraInfo2(bb.array())
        assertNotNull(info2)
        assertEquals(8, info2!!.effectiveCollectFrames)
        assertEquals(-250, info2.tempOffsetMilliC)
        assertEquals(6, info2.effectiveCloseDelayFrames)
        assertEquals(4, info2.effectiveOpenDelayFrames)
        assertEquals(3000, info2.effectiveFrameTrigger)
        assertEquals(400, info2.effectiveTempTriggerMilliC)
    }

    @Test
    fun autoFfcControllerFollowsInitialWarmupDriftAndFrameLimit() {
        val info2 = CameraInfoBlock2(
            shutterCollectFrames = 3,
            tempOffsetMilliC = 0,
            shutterCloseDelayFrames = 2,
            shutterOpenDelayFrames = 1,
            ffcFrameTrigger = 200,
            ffcTempTriggerMilliC = 500, // 0.5°C
            rawBytes = ByteArray(56)
        )
        // hwType = 0 -> fast warmup module (warmup at frame 75, minCooldown = 30)
        val ctrl = AutoFfcController(hwType = 0, info2 = info2)

        fun makeFrame(idx: Int, fpaMilliC: Int, pixelVal: Int = 1000) = RawThermalFrame(
            frameIndex = idx,
            width = 4,
            height = 4,
            rawPixels = IntArray(16) { pixelVal },
            fpaTempMilliC = fpaMilliC,
            shutterTempMilliC = fpaMilliC + 200,
            status = 1
        )

        // 1. 首帧必须触发 INITIAL FFC
        val d0 = ctrl.onFrame(makeFrame(0, 30_000), smartAutoEnabled = true)
        assertEquals(FfcShutterAction.CLOSE_SHUTTER, d0.action)
        assertEquals(FfcTriggerReason.INITIAL, d0.triggerReason)
        assertTrue(d0.isShutterActive)

        // 2. 经过 closeDelay(2) + collect(3) 后产出 baseline 并开快门
        var openDecision: FfcFrameDecision? = null
        for (i in 1..6) {
            val d = ctrl.onFrame(makeFrame(i, 30_000, pixelVal = 2000), smartAutoEnabled = true)
            if (d.action == FfcShutterAction.OPEN_SHUTTER) {
                openDecision = d
            }
        }
        assertNotNull(openDecision)
        assertNotNull(openDecision!!.completedBaseline)
        assertEquals(2000f, openDecision.completedBaseline!![0], 0.01f)

        // 3. 快门结束后，在冷却期内(framesSinceFfc < 6 + 30) 即使大温漂也不应提前触发
        var driftTriggered = false
        for (f in 7..35) {
            val d = ctrl.onFrame(makeFrame(f, 31_000), smartAutoEnabled = true)
            if (d.action == FfcShutterAction.CLOSE_SHUTTER) driftTriggered = true
        }
        assertEquals(false, driftTriggered)

        // 4. 冷却期结束后 (framesSinceFfc == 36)，ΔT = 1.0°C > 0.5°C 立即触发 TEMP_DRIFT
        val driftDecision = ctrl.onFrame(makeFrame(36, 31_000), smartAutoEnabled = true)
        assertEquals(FfcShutterAction.CLOSE_SHUTTER, driftDecision.action)
        assertEquals(FfcTriggerReason.TEMP_DRIFT, driftDecision.triggerReason)

        // 5. 手动模式 (smartAutoEnabled = false) 下，走完快门后即使温漂很大也不自动触发
        for (i in 1..6) {
            ctrl.onFrame(makeFrame(100 + i, 31_000), smartAutoEnabled = false)
        }
        var manualModeAutoTrigger = false
        for (i in 7..120) {
            val d = ctrl.onFrame(makeFrame(100 + i, 35_000), smartAutoEnabled = false)
            if (d.action == FfcShutterAction.CLOSE_SHUTTER) manualModeAutoTrigger = true
        }
        assertEquals(false, manualModeAutoTrigger)
    }
}
