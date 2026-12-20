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
}
