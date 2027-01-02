package com.insta360wear.app.core.media

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/** Full-range NV12 thumbnail from GET_FILE_EXTRA, also found in the optional Insta360 trailer. */
internal object CameraThumbnail {
    private const val HEADER = 40
    private const val MAX_BYTES = 4 * 1024 * 1024
    private val signature = "8db42d694ccc418790edff439fe026bf".toByteArray(Charsets.US_ASCII)

    class Pixels(val width: Int, val height: Int, val argb: IntArray)

    fun decode(data: ByteArray, target: Int): Pixels? {
        if (data.size !in HEADER..MAX_BYTES || target !in 1..1024) return null
        val header = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        if (header.getInt(0) != 1 || header.getInt(4) != data.size || header.getInt(8) != 1) return null
        val w = header.getInt(16)
        val h = header.getInt(20)
        if (w !in 2..4096 || h !in 2..4096 || (w or h) and 1 != 0 || HEADER + w * h * 3 / 2 != data.size) return null
        val maxSide = max(w, h).coerceAtLeast(target)
        val width = (w * target / maxSide).coerceAtLeast(1)
        val height = (h * target / maxSide).coerceAtLeast(1)
        // Sample directly into the final tile. Never allocate a full-resolution RGB intermediate.
        val output = IntArray(width * height)
        for (row in 0 until height) {
            val y = (row * 2 + 1) * h / (height * 2)
            val luminance = HEADER + y * w
            val chroma = HEADER + w * (h + y / 2)
            for (col in 0 until width) {
                val x = (col * 2 + 1) * w / (width * 2)
                val uv = chroma + (x and -2)
                val l = (data[luminance + x].toInt() and 255) * 256 + 128
                val u = (data[uv].toInt() and 255) - 128
                val v = (data[uv + 1].toInt() and 255) - 128
                val r = ((l + 359 * v) shr 8).coerceIn(0, 255)
                val g = ((l - 88 * u - 183 * v) shr 8).coerceIn(0, 255)
                val b = ((l + 454 * u) shr 8).coerceIn(0, 255)
                output[row * width + col] = -0x1000000 or (r shl 16) or (g shl 8) or b
            }
        }
        return Pixels(width, height, output)
    }

    /** Walk the bounded block index backwards. Leave the original file untouched. */
    fun embedded(file: File): ByteArray? = RandomAccessFile(file, "r").use { input ->
        embedded(input.length()) { start, size ->
            input.seek(start)
            ByteArray(size).also { input.readFully(it) }
        }
    }

    fun embedded(end: Long, read: (Long, Int) -> ByteArray?): ByteArray? {
        if (end < 84L) return null
        val footer = read(end - 40, 40) ?: return null
        if (footer.size != 40 || !footer.copyOfRange(8, 40).contentEquals(signature)) return null
        val length = ByteBuffer.wrap(footer).order(ByteOrder.LITTLE_ENDIAN).int
        if (length !in 84..end.coerceAtMost(512L * 1024 * 1024)) return null
        val start = end - length
        var cursor = end - 72
        repeat(64) {
            if (cursor - start < 6) return null
            val block = read(cursor - 6, 6) ?: return null
            if (block.size != 6) return null
            val size = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN).getInt(2)
            if (size < 0 || size.toLong() > cursor - 6 - start) return null
            cursor -= size + 6L
            if (block[1] == 2.toByte() && block[0] == 0.toByte() && size in HEADER..MAX_BYTES) {
                return read(cursor, size)?.takeIf { it.size == size }
            }
        }
        return null
    }
}
