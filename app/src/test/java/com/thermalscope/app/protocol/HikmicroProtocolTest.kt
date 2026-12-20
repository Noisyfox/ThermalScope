package com.thermalscope.app.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class HikmicroProtocolTest {

    @Test
    fun `isHikmicroThermalDevice checks VID 0x2BDF and PID range`() {
        assertTrue(HikmicroProtocolConstants.isHikmicroThermalDevice(0x2BDF, 0x0101))
        assertTrue(HikmicroProtocolConstants.isHikmicroThermalDevice(0x2BDF, 0x013F))
        assertTrue(HikmicroProtocolConstants.isHikmicroThermalDevice(0x2BDF, 0x017F))
        assertTrue(HikmicroProtocolConstants.isHikmicroThermalDevice(0x2BDF, 0x0200))

        assertFalse(HikmicroProtocolConstants.isHikmicroThermalDevice(0x2BDF, 0x0100))
        assertFalse(HikmicroProtocolConstants.isHikmicroThermalDevice(0x2BDF, 0x0201))
        assertFalse(HikmicroProtocolConstants.isHikmicroThermalDevice(0x833C, 0x0001))
    }

    @Test
    fun `makeWValue and makeWIndex encode big byte selectors`() {
        assertEquals(0x0300, HikmicroProtocolConstants.makeWValue(HikmicroProtocolConstants.CS_THERMOMETRY))
        assertEquals(0x0A00, HikmicroProtocolConstants.makeWIndex(0x0A, 0x00))
        assertEquals(0x0A01, HikmicroProtocolConstants.makeWIndex(0x0A, 0x01))
    }

    @Test
    fun `parseVersionString strips null terminator`() {
        val raw = byteArrayOf('2'.code.toByte(), '.'.code.toByte(), '0'.code.toByte(), 0x00)
        assertEquals("2.0", HikmicroPackets.parseVersionString(raw))
        assertEquals("2.0", HikmicroPackets.parseVersionString(raw, 3))
    }

    @Test
    fun `buildSwitchCommandPayload matches CUsbDeviceThermalV2 wire order`() {
        val payload = HikmicroPackets.buildSwitchCommandPayload(
            subCmd = HikmicroProtocolConstants.SUB_THERM_JPEG_WITH_APPEND,
            targetCs = HikmicroProtocolConstants.CS_THERMOMETRY
        )
        assertArrayEquals(byteArrayOf(0x03, 0x09), payload)
    }

    @Test
    fun `parseThermalStreamParam reads video coding type byte`() {
        assertEquals(0x08, HikmicroPackets.parseThermalStreamParam(byteArrayOf(0x00, 0x08), headerLen = 0))
        assertEquals(0x04, HikmicroPackets.parseThermalStreamParam(byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0x00, 0x04), headerLen = 3))
        assertNull(HikmicroPackets.parseThermalStreamParam(byteArrayOf(0x01), headerLen = 0))
    }

    @Test
    fun `parseJpegWithAppendData parses header, jpeg and float32 p2p matrix`() {
        val width = 2
        val height = 2
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        val p2pBuf = ByteBuffer.allocate(width * height * 4).order(ByteOrder.LITTLE_ENDIAN)
        val expectedTemps = floatArrayOf(25.5f, 36.2f, 40.0f, 100.75f)
        expectedTemps.forEach { p2pBuf.putFloat(it) }
        val p2p = p2pBuf.array()

        val headerLen = 3
        val packet = ByteBuffer.allocate(headerLen + 0x1B + jpeg.size + p2p.size).order(ByteOrder.LITTLE_ENDIAN)
        packet.position(headerLen)
        packet.put(0x00) // +0x00 status/type
        packet.putInt(jpeg.size) // +0x01 dwJpegPicLen
        packet.putInt(width) // +0x05 dwJpegPicWidth
        packet.putInt(height) // +0x09 dwJpegPicHeight
        packet.putInt(p2p.size) // +0x0D dwP2pDataLen
        packet.put(1) // +0x11 byIsFreezedata
        packet.put(4) // +0x12 byTemperatureDataLength (4 bytes float32)
        packet.putInt(1) // +0x13 dwScale
        packet.putInt(0) // +0x17 iOffset
        packet.put(jpeg)
        packet.put(p2p)

        val parsed = HikmicroPackets.parseJpegWithAppendData(packet.array(), packet.capacity(), headerLen)
        assertNotNull(parsed)
        parsed!!
        assertEquals(width, parsed.width)
        assertEquals(height, parsed.height)
        assertTrue(parsed.isFreezeData)
        assertEquals(4, parsed.temperatureDataLength)
        assertArrayEquals(jpeg, parsed.jpegData)
        assertArrayEquals(p2p, parsed.p2pData)

        val decoded = HikmicroPackets.decodeP2pTemperatures(parsed)
        assertNotNull(decoded)
        assertArrayEquals(expectedTemps, decoded!!, 0.001f)
    }

    @Test
    fun `decodeP2pTemperatures handles uint16 scaled values`() {
        val p2pBuf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        p2pBuf.putShort(2500.toShort()) // 2500 / 100 - 0 = 25.0
        p2pBuf.putShort(3650.toShort()) // 3650 / 100 - 0 = 36.5
        val frame = HikmicroJpegAppendFrame(
            width = 2,
            height = 1,
            jpegData = ByteArray(0),
            p2pData = p2pBuf.array(),
            isFreezeData = false,
            temperatureDataLength = 2,
            scale = 100,
            offset = 0
        )
        val decoded = HikmicroPackets.decodeP2pTemperatures(frame)
        assertNotNull(decoded)
        assertArrayEquals(floatArrayOf(25.0f, 36.5f), decoded!!, 0.001f)
    }

    @Test
    fun `parseJpegWithAppendData rejects truncated buffer`() {
        val shortBuf = ByteArray(10)
        assertNull(HikmicroPackets.parseJpegWithAppendData(shortBuf))
    }

    @Test
    fun `CS_COMMAND_STATE matches GetUVCLastError wValue 0x0600`() {
        assertEquals(0x0600, HikmicroProtocolConstants.makeWValue(HikmicroProtocolConstants.CS_COMMAND_STATE))
        assertEquals(0x00, HikmicroProtocolConstants.CMD_STATE_OK)
        assertEquals(0x01, HikmicroProtocolConstants.CMD_STATE_BUSY)
    }

    @Test
    fun `ProtocolLogBuffer preserves session logs and monotonic order`() {
        val buf = ProtocolLogBuffer(prefix = "[HIK]", maxSessionEntries = 4, maxRuntimeEntries = 3)
        buf.log("handshake-1", pinnedToSession = true)
        buf.log("handshake-2", pinnedToSession = true)
        for (i in 1..10) {
            buf.log("runtime-$i")
        }
        val session = buf.snapshotSessionEntries()
        val runtime = buf.snapshotRuntimeEntries()
        assertEquals(2, session.size)
        assertEquals(3, runtime.size)
        assertTrue(session[0].formatted.contains("handshake-1"))
        assertTrue(runtime[0].formatted.contains("runtime-8"))
        assertTrue(runtime[2].seq > runtime[1].seq && runtime[1].seq > runtime[0].seq)
    }

    @Test
    fun `manual correct is sub 0x04 (cmd 2025) and background correct is sub 0x03 (cmd 2023)`() {
        assertEquals(0x04, HikmicroProtocolConstants.SUB_IMAGE_MANUAL_CORRECT)
        assertEquals(0x03, HikmicroProtocolConstants.SUB_IMAGE_BACKGROUND_CORRECT)
    }

    @Test
    fun `patchBasicParamBytes strips 1B UVC20 recv header and updates verified offsets`() {
        // 模拟 UVC 2.0 GET_CUR 返回 48B（1B 状态头 + 47B 结构体）
        val received = ByteArray(1 + 0x2F) { idx -> (0xA0 + (idx % 16)).toByte() }
        val patchedOff = HikmicroPackets.patchBasicParamBytes(
            received = received,
            recvHeaderLen = 1,
            osdOverlay = false,
            emissivity = 0.92f,
            reflectedTempC = 23.5f
        )
        assertNotNull(patchedOff)
        patchedOff!!
        assertEquals(0x2F, patchedOff.size)
        val bb = ByteBuffer.wrap(patchedOff).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1.toByte(), patchedOff[0x00]) // byChannelID = 1
        assertEquals(1.toByte(), patchedOff[0x01]) // byEnabled = 1
        assertEquals(0.toByte(), patchedOff[0x02]) // byDisplayMaxTemperatureEnabled
        assertEquals(0.toByte(), patchedOff[0x03]) // byDisplayMinTemperatureEnabled
        assertEquals(1.toByte(), patchedOff[0x1F]) // byThermometryStreamOverlay = 1 (off)
        assertEquals(0.toByte(), patchedOff[0x2C]) // byDisplayCenTempEnabled
        assertEquals(92, bb.getInt(0x10)) // dwEmissivity
        assertEquals(received[1 + 0x19], patchedOff[0x19]) // 保留原始 byReflectiveEnable 不误改
        assertEquals(received[1 + 0x1A], patchedOff[0x1A]) // 保留原始 dwReflectiveTemperature 不误改
        assertEquals(received[1 + 0x05], patchedOff[0x05]) // 剥头后保留未改字段
        assertEquals(received[1 + 0x1E], patchedOff[0x1E])

        val patchedOn = HikmicroPackets.patchBasicParamBytes(
            received = received,
            recvHeaderLen = 1,
            osdOverlay = true,
            osdConfig = HikmicroHardwareOsdConfig(showMax = true, showMin = false, showCenter = true, showAvg = true)
        )!!
        assertEquals(2.toByte(), patchedOn[0x1F]) // byThermometryStreamOverlay = 2 (on)
        assertEquals(1.toByte(), patchedOn[0x02]) // showMax
        assertEquals(0.toByte(), patchedOn[0x03]) // showMin
        assertEquals(1.toByte(), patchedOn[0x04]) // showAvg
        assertEquals(1.toByte(), patchedOn[0x2C]) // showCenter
    }

    @Test
    fun `center overlay uses TEMPERATURE_CORRECT and preserves calibration with or without a status header`() {
        assertArrayEquals(
            byteArrayOf(0x03, 0x06),
            HikmicroPackets.buildSwitchCommandPayload(
                HikmicroProtocolConstants.SUB_THERM_TEMP_CORRECT,
                HikmicroProtocolConstants.CS_THERMOMETRY
            )
        )
        for (size in listOf(24, 28)) {
            val payload = ByteArray(size) { (it + 10).toByte() }
            payload[0] = 1
            payload[1] = 0
            payload[2] = 0
            payload[3] = 1
            for (v2 in listOf(false, true)) {
                val received = if (v2) byteArrayOf(0) + payload else payload
                val original = received.copyOf()
                val on = HikmicroPackets.patchTemperatureCorrectOverlay(received, v2, enabled = true)!!
                assertArrayEquals(original, received)
                val coordinates = if (size == 28) {
                    byteArrayOf(-12, 1, 0, 0, -12, 1, 0, 0)
                } else {
                    byteArrayOf(-12, 1, -12, 1)
                }
                val expected = payload.copyOf()
                expected[1] = 1
                expected[2] = 1
                coordinates.copyInto(expected, 0x10)
                assertArrayEquals(expected, on)
                val off = HikmicroPackets.patchTemperatureCorrectOverlay(on, v2, enabled = false)!!
                expected[2] = 0
                assertArrayEquals(expected, off)
            }
        }
    }

    @Test
    fun `center overlay matches the real 2BDF 0101 response and does not change calibration`() {
        val raw = byteArrayOf(
            1, 1, 1, 0, 95, 0, 0, 0, 0x96.toByte(), 0, 0, 0, 0x63, 1, 0, 0,
            0x2b, 2, 0, 0, 0x2b, 2, 0, 0, 0xe8.toByte(), 3, 0, 0
        )
        val off = HikmicroPackets.patchTemperatureCorrectOverlay(raw, true, enabled = false)!!
        assertArrayEquals(raw.copyOf().apply { this[2] = 0 }, off)
        val on = HikmicroPackets.patchTemperatureCorrectOverlay(raw, true, enabled = true)!!
        val bb = ByteBuffer.wrap(on).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(500, bb.getInt(0x10))
        assertEquals(500, bb.getInt(0x14))
        assertEquals(1000, bb.getInt(0x18))
    }

    @Test
    fun `center overlay rejects incomplete or unknown temperature correction packets`() {
        for (size in listOf(0, 3, 23, 26, 27, 30, 32, 47)) {
            assertNull(HikmicroPackets.patchTemperatureCorrectOverlay(ByteArray(size), true, true))
        }
        assertNull(HikmicroPackets.patchTemperatureCorrectOverlay(ByteArray(25), false, true))
    }

    @Test
    fun `palette read and update agree on compact and extended enhancement headers`() {
        val fusion = byteArrayOf(1, 2, 51, 50, 50, 10, 1, 50)
        for (size in listOf(8, 24)) {
            for (header in 0..1) {
                val raw = ByteArray(header) + fusion.copyOf(size)
                val offset = HikmicroPackets.imageEnhancementHeaderLen(raw.size, isProtocolV2 = true)
                assertEquals(header, offset)
                assertEquals(HikmicroHardwarePalette.FUSION_1, HikmicroHardwarePalette.fromCode(raw[offset + 5].toInt()))
                val rainbow = HikmicroPackets.patchImageEnhancementPalette(raw, HikmicroHardwarePalette.RAINBOW.code, offset)
                assertArrayEquals(fusion.copyOf(size).apply { this[5] = 11 }, rainbow)
            }
        }
    }

    @Test
    fun `patchImageEnhancementPalette strips 1B UVC20 recv header and updates offset 0x05`() {
        val received = ByteArray(1 + 0x18) { idx -> (idx + 10).toByte() }
        val patched = HikmicroPackets.patchImageEnhancementPalette(received, HikmicroHardwarePalette.IRONBOW_1.code, recvHeaderLen = 1)
        assertNotNull(patched)
        patched!!
        assertEquals(0x18, patched.size)
        assertEquals(1.toByte(), patched[0x00]) // byChannelID = 1
        assertEquals(HikmicroHardwarePalette.IRONBOW_1.code.toByte(), patched[0x05])
        assertEquals(received[1 + 0x04], patched[0x04])
        assertEquals(received[1 + 0x06], patched[0x06])
        assertEquals(received[1 + 0x17], patched[0x17])
    }

    @Test
    fun `patchImageEnhancement and patchImageVideoAdjust match libHCUSBSDK offsets`() {
        val enhRecv = ByteArray(1 + 0x18) { 0x55 }
        val enhPatched = HikmicroPackets.patchImageEnhancement(
            received = enhRecv,
            recvHeaderLen = 1,
            noiseReduceMode = 2,
            generalNoiseLevel = 40,
            frameNoiseLevel = 65,
            interFrameNoiseLevel = 70,
            detailEnhanceEnabled = true,
            detailEnhanceLevel = 80
        )!!
        assertEquals(0x18, enhPatched.size)
        assertEquals(1.toByte(), enhPatched[0x00])
        assertEquals(2.toByte(), enhPatched[0x01])
        assertEquals(40.toByte(), enhPatched[0x02])
        assertEquals(65.toByte(), enhPatched[0x03])
        assertEquals(70.toByte(), enhPatched[0x04])
        assertEquals(0x55.toByte(), enhPatched[0x05]) // 未改色板保持原值
        assertEquals(1.toByte(), enhPatched[0x06])
        assertEquals(80.toByte(), enhPatched[0x07])

        assertArrayEquals(byteArrayOf(1, 75), HikmicroPackets.buildSingleByteImageParam(75))

        val adjRecv = ByteArray(1 + 0x1D) { 0x33 }
        val adjPatched = HikmicroPackets.patchImageVideoAdjust(
            received = adjRecv,
            recvHeaderLen = 1,
            imageFlipStyle = 3,
            corridorRotate = true
        )!!
        assertEquals(0x1D, adjPatched.size)
        assertEquals(1.toByte(), adjPatched[0x00])
        assertEquals(3.toByte(), adjPatched[0x01])
        assertEquals(0x33.toByte(), adjPatched[0x02])
        assertEquals(1.toByte(), adjPatched[0x03])
    }

    @Test
    fun `patchers support V5_5_10 compact lengths (BASIC_PARAM=32B, IMG_ENHANCE=8B, VIDEO_ADJUST=4B)`() {
        // 真机日志实测字节：V5.5.10 build 210406
        val basic32 = byteArrayOf(
            0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x4c, 0x04, 0x00, 0x00,
            0x62, 0x00, 0x00, 0x00, 0x02, 0x64, 0x00, 0x00,
            0x00, 0x00, 0x4c, 0x04, 0x00, 0x00, 0x01, 0x02
        )
        val basicOff = HikmicroPackets.patchBasicParamBytes(basic32, recvHeaderLen = 0, osdOverlay = false, emissivity = 0.95f)!!
        assertEquals(32, basicOff.size)
        assertEquals(1.toByte(), basicOff[0x1F]) // overlay off
        assertEquals(0.toByte(), basicOff[0x02]) // max off
        assertEquals(0.toByte(), basicOff[0x03]) // min off
        assertEquals(0.toByte(), basicOff[0x04]) // avg off
        assertEquals(95, ByteBuffer.wrap(basicOff).order(ByteOrder.LITTLE_ENDIAN).getInt(0x10))

        // V5.5.10 32B 固件下 offset 0x04 控制平均温
        val basicAvgOn = HikmicroPackets.patchBasicParamBytes(
            basic32,
            recvHeaderLen = 0,
            osdOverlay = true,
            osdConfig = HikmicroHardwareOsdConfig(showMax = true, showMin = true, showAvg = true)
        )!!
        assertEquals(1.toByte(), basicAvgOn[0x02])
        assertEquals(1.toByte(), basicAvgOn[0x03])
        assertEquals(1.toByte(), basicAvgOn[0x04]) // avg on
        assertEquals(2.toByte(), basicAvgOn[0x1F]) // overlay on

        val enh8 = byteArrayOf(0x01, 0x02, 0x32, 0x32, 0x32, 0x0d, 0x01, 0x32)
        val enhPal = HikmicroPackets.patchImageEnhancementPalette(enh8, HikmicroHardwarePalette.RAINBOW.code, recvHeaderLen = 0)!!
        assertEquals(8, enhPal.size)
        assertEquals(11.toByte(), enhPal[0x05])
        assertEquals(0x32.toByte(), enhPal[0x07])

        val adj4 = byteArrayOf(0x01, 0x01, 0x01, 0x01)
        val adjPatched = HikmicroPackets.patchImageVideoAdjust(adj4, recvHeaderLen = 0, imageFlipStyle = 0, corridorRotate = false)!!
        assertEquals(4, adjPatched.size)
        assertEquals(0.toByte(), adjPatched[0x01])
        assertEquals(0.toByte(), adjPatched[0x03])
    }
}
