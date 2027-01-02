package com.insta360wear.app.core.preview

import org.junit.Assert.*
import org.junit.Test

class VideoBitstreamTest {
    @Test fun separatesMixedStartCodesWithoutVideoHeader() {
        val bytes = ByteArray(12) + byteArrayOf(0, 0, 1, 0x67, 12, 34, 0, 0, 0, 1, 0x68, 22)
        val split = VideoBitstream.split(bytes, 12)
        assertEquals(2, split.size)
        assertArrayEquals(byteArrayOf(0x67, 12, 34), split[0])
        assertArrayEquals(byteArrayOf(0x68, 22), split[1])
        assertEquals(2, VideoBitstream.split(VideoBitstream.annexB(*split.toTypedArray())).size)
    }

    @Test fun avoidsAvcSliceHevcCollision() {
        assertFalse(VideoBitstream.hevcParameter(byteArrayOf(0x41, 1, 3)))
        assertTrue(VideoBitstream.hevcParameter(byteArrayOf(0x40, 1, 3)))
        assertTrue(VideoBitstream.firstSlice(byteArrayOf(0x41, -128), false))
        assertFalse(VideoBitstream.firstSlice(byteArrayOf(0x41, 0x40), false))
        assertTrue(VideoBitstream.firstSlice(byteArrayOf(0x26, 1, -128), true))
        assertFalse(VideoBitstream.firstSlice(byteArrayOf(0x26, 1, 0), true))
    }

    private fun ue(value: Int): String {
        val encoded = (value + 1).toString(2)
        return "0".repeat(encoded.length - 1) + encoded
    }

    private fun bits(data: String) = data.chunked(8).map { it.padEnd(8, '0').toInt(2).toByte() }.toByteArray()

    @Test fun readCroppedAvcAndHevcDimensions() {
        val avc = byteArrayOf(0x67, 66, 0, 31) + bits(ue(0) + ue(0) + ue(0) + ue(0) + ue(1) + "0" +
            ue(119) + ue(67) + "111" + ue(0) + ue(0) + ue(0) + ue(4))
        assertEquals(1920 to 1080, VideoBitstream.dimensions(avc, false))
        val hevc = byteArrayOf(0x42, 1) + bits("00000001" + "0".repeat(96) + ue(0) + ue(1) + ue(1920) + ue(960) + "0")
        assertEquals(1920 to 960, VideoBitstream.dimensions(hevc, true))
        assertNull(VideoBitstream.dimensions(ByteArray(12), false))
        assertNull(VideoBitstream.dimensions(hevc.copyOf(4), true))
    }
}
