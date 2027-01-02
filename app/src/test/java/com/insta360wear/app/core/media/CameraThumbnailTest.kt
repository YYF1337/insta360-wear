package com.insta360wear.app.core.media

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CameraThumbnailTest {
    private fun sample(): ByteArray = ByteBuffer.allocate(52).order(ByteOrder.LITTLE_ENDIAN).apply {
        putInt(1).putInt(52).putInt(1).putInt(0).putInt(4).putInt(2)
        position(40)
        repeat(2) { put(byteArrayOf(76, 76, 29, 29)) }
        put(byteArrayOf(85, -1, -1, 107))
    }.array()

    @Test fun redAndBlueChromaAtTileSize() {
        val pixels = requireNotNull(CameraThumbnail.decode(sample(), 2))
        assertEquals(2, pixels.width)
        assertEquals(1, pixels.height)
        assertTrue(pixels.argb[0] shr 16 and 255 >= 250)
        assertTrue(pixels.argb[1] and 255 >= 250)
        assertTrue(pixels.argb[0] and 255 < 5)
        assertTrue(pixels.argb[1] shr 16 and 255 < 5)
        assertEquals(4, CameraThumbnail.decode(sample(), 220)!!.width)
    }

    @Test fun rejectTruncationInvalidFormatAndOddSizes() {
        val raw = sample()
        for (n in 0 until raw.size) assertNull(CameraThumbnail.decode(raw.copyOf(n), 220))
        for (offset in listOf(0, 4, 8, 16, 20)) {
            val invalid = sample()
            invalid[offset] = 7
            assertNull(CameraThumbnail.decode(invalid, 220))
        }
        assertNull(CameraThumbnail.decode(raw, Int.MAX_VALUE))
    }

    @Test fun readsOnlyIndexedThumbnailBeforeMetadata() {
        val file = File.createTempFile("thumb", ".lrv")
        try {
            val bytes = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN).apply {
                position(80)
                put(sample()).put(0).put(2).putInt(52)
                put(ByteArray(40)).put(0).put(1).putInt(40)
                position(216)
                putInt(176).putInt(3).put("8db42d694ccc418790edff439fe026bf".toByteArray())
            }.array()
            file.writeBytes(bytes)
            assertArrayEquals(sample(), CameraThumbnail.embedded(file))
            bytes[180] = -1
            file.writeBytes(bytes)
            assertNull(CameraThumbnail.embedded(file))
            file.writeBytes(bytes.copyOf(230))
            assertNull(CameraThumbnail.embedded(file))
        } finally {
            file.delete()
        }
    }
}
