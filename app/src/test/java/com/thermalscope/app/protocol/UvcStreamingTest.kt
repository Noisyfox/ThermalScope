package com.thermalscope.app.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class UvcStreamingTest {

    @Test
    fun `descriptor parser finds XU unit and MJPEG and YUY2 frames`() {
        val ifVc = byteArrayOf(0x09, 0x04, 0x00, 0x00, 0x01, 0x0E, 0x01, 0x00, 0x00)
        val xu = byteArrayOf(0x1B, 0x24, 0x06, 0x0A) + ByteArray(23)
        val ifVs = byteArrayOf(0x09, 0x04, 0x01, 0x00, 0x01, 0x0E, 0x02, 0x00, 0x00)
        val mjpegFmt = byteArrayOf(0x0B, 0x24, 0x06, 0x01, 0x01) + ByteArray(6)
        val mjpegFrm = ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(0, 26)
            put(1, 0x24)
            put(2, 0x07)
            put(3, 1) // frameIndex
            putShort(5, 256) // width
            putShort(7, 192) // height
            putInt(17, 98304) // maxBuf
            putInt(21, 400_000) // 25 fps
        }.array()

        val yuy2Fmt = byteArrayOf(
            0x1B, 0x24, 0x04, 0x02, 0x01,
            'Y'.code.toByte(), 'U'.code.toByte(), 'Y'.code.toByte(), '2'.code.toByte()
        ) + ByteArray(18)
        val yuy2Frm = ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(0, 26)
            put(1, 0x24)
            put(2, 0x05)
            put(3, 1)
            putShort(5, 256)
            putShort(7, 192)
            putInt(17, 98304)
            putInt(21, 400_000)
        }.array()

        val raw = ifVc + xu + ifVs + mjpegFmt + mjpegFrm + yuy2Fmt + yuy2Frm
        val info = UvcDescriptorParser.parse(raw)
        assertEquals(listOf(0x0A), info.extensionUnitIds)
        assertEquals(2, info.frames.size)

        val best = info.pickBestFrame()
        assertNotNull(best)
        assertEquals(UvcFormatType.MJPEG, best!!.formatType)
        assertEquals(256, best.width)
        assertEquals(192, best.height)
        assertEquals(25.0f, best.approxFps, 0.1f)
    }

    @Test
    fun `stream control round trip works for 26 bytes`() {
        val src = UvcStreamControl(
            bmHint = 1,
            formatIndex = 1,
            frameIndex = 2,
            frameInterval = 400_000,
            maxVideoFrameSize = 98304,
            maxPayloadTransferSize = 16384,
            length = 26
        )
        val bytes = src.toBytes()
        assertEquals(26, bytes.size)
        val dst = UvcStreamControl.fromBytes(bytes)
        assertNotNull(dst)
        assertEquals(src, dst)
    }

    @Test
    fun `payload assembler joins packets until EOF and resets on error`() {
        val assembler = UvcPayloadAssembler()
        val p1 = byteArrayOf(2, 0x00, 0xFF.toByte(), 0xD8.toByte())
        val p2 = byteArrayOf(2, UvcConstants.PAYLOAD_EOF.toByte(), 0x01, 0x02)
        assertNull(assembler.feed(p1, p1.size))
        val frame1 = assembler.feed(p2, p2.size)
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02), frame1)

        // Error packet drops frame
        val bad = byteArrayOf(2, (UvcConstants.PAYLOAD_FID or UvcConstants.PAYLOAD_ERR).toByte(), 0xAA.toByte())
        assertNull(assembler.feed(bad, bad.size))
        val endAfterErr = byteArrayOf(2, (UvcConstants.PAYLOAD_FID or UvcConstants.PAYLOAD_EOF).toByte(), 0xBB.toByte())
        assertNull(assembler.feed(endAfterErr, endAfterErr.size))
    }

    @Test
    fun `yuy2ToArgb decodes neutral gray pair`() {
        val yuy2 = byteArrayOf(128.toByte(), 128.toByte(), 128.toByte(), 128.toByte())
        val argb = UvcColorConverter.yuy2ToArgb(yuy2, 2, 1)
        assertNotNull(argb)
        assertEquals(2, argb!!.size)
        val r = (argb[0] shr 16) and 0xFF
        val g = (argb[0] shr 8) and 0xFF
        val b = argb[0] and 0xFF
        assertEquals(r, g)
        assertEquals(g, b)
    }
}
