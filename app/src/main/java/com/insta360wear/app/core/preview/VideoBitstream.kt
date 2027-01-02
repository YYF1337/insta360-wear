package com.insta360wear.app.core.preview

/** Annex B access-unit helpers. Avoid converting full 1080p slices to boxed Int lists. */
internal object VideoBitstream {
    fun split(data: ByteArray, offset: Int = 0): List<ByteArray> {
        val nals = ArrayList<ByteArray>(4)
        var start = -1
        var zeros = 0
        for (i in offset until data.size) {
            val value = data[i].toInt()
            if (value == 0) {
                zeros++
                continue
            }
            if (value == 1 && zeros >= 2) {
                if (start >= 0 && i - zeros > start) nals.add(data.copyOfRange(start, i - zeros))
                if (nals.size >= 256) return emptyList()
                start = i + 1
            }
            zeros = 0
        }
        if (start >= 0 && start < data.size) nals.add(data.copyOfRange(start, data.size))
        return nals
    }

    fun annexB(vararg sets: ByteArray): ByteArray {
        val bytes = ByteArray(sets.sumOf { it.size + 4 })
        var pos = 0
        for (nal in sets) {
            bytes[pos + 3] = 1
            nal.copyInto(bytes, pos + 4)
            pos += nal.size + 4
        }
        return bytes
    }

    // AVC non-IDR slices often start with 0x41. Testing only the six type bits mistakes them for HEVC VPS.
    fun hevcParameter(nal: ByteArray) = nal.size >= 3 && nal[0].toInt() in listOf(0x40, 0x42, 0x44) &&
        nal[1].toInt() in 1..7

    fun firstSlice(nal: ByteArray, hevc: Boolean): Boolean {
        // first_mb_in_slice = ue(0) and first_slice_segment_in_pic_flag are both a leading one.
        val header = if (hevc) 2 else 1
        return nal.size > header && nal[header].toInt() and 0x80 != 0
    }

    fun dimensions(nal: ByteArray, hevc: Boolean): Pair<Int, Int>? {
        if (nal.size !in 4..65536) return null
        return try {
            val reader = Bits(nal, if (hevc) 2 else 1)
            val size = if (hevc) hevcSize(reader) else avcSize(reader)
            size.takeIf { it.first in 16..16384 && it.second in 16..16384 }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private class Bits(nal: ByteArray, header: Int) {
        private val bytes = ByteArray(nal.size - header)
        private var count = 0
        private var position = 0

        init {
            var zeros = 0
            for (idx in header until nal.size) {
                val v = nal[idx]
                if (zeros >= 2 && v.toInt() == 3) { zeros = 0; continue }
                bytes[count++] = v
                zeros = if (v.toInt() == 0) zeros + 1 else 0
            }
        }

        fun u(n: Int): Int {
            require(n in 0..31 && position + n <= count * 8)
            var v = 0
            repeat(n) {
                val byte = bytes[position ushr 3].toInt()
                v = (v shl 1) or ((byte ushr (7 - (position and 7))) and 1)
                position++
            }
            return v
        }

        fun skip(n: Int) {
            require(n >= 0 && position + n <= count * 8)
            position += n
        }

        fun ue(): Int {
            var zeros = 0
            while (u(1) == 0) require(++zeros <= 20)
            return (1 shl zeros) - 1 + u(zeros)
        }

        fun se(): Int {
            val k = ue()
            return if (k % 2 == 0) -(k / 2) else (k + 1) / 2
        }

        fun crop(w: Int, h: Int, chroma: Int, scaleY: Int = 1): Pair<Int, Int> {
            if (u(1) == 0) return w to h
            val unitX = if (chroma == 1 || chroma == 2) 2 else 1
            val unitY = (if (chroma == 1) 2 else 1) * scaleY
            return w - (ue() + ue()) * unitX to h - (ue() + ue()) * unitY
        }
    }

    private fun avcSize(r: Bits): Pair<Int, Int> {
        val profile = r.u(8)
        r.skip(16)
        r.ue()
        var chroma = 1
        var separate = false
        if (profile in listOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)) {
            chroma = r.ue()
            require(chroma <= 3)
            if (chroma == 3) separate = r.u(1) != 0
            r.ue()
            r.ue()
            r.skip(1)
            if (r.u(1) == 1) {
                repeat(if (chroma == 3) 12 else 8) { index ->
                    if (r.u(1) == 1) {
                        var last = 8
                        var next = 8
                        repeat(if (index < 6) 16 else 64) {
                            if (next != 0) next = (last + r.se() + 256) and 255
                            if (next != 0) last = next
                        }
                    }
                }
            }
        }
        r.ue()
        when (r.ue()) {
            0 -> r.ue()
            1 -> {
                r.skip(1)
                r.se()
                r.se()
                val n = r.ue()
                require(n <= 255)
                repeat(n) { r.se() }
            }
            2 -> Unit
            else -> throw IllegalArgumentException()
        }
        r.ue()
        r.skip(1)
        val w = (r.ue() + 1) * 16
        val h = (r.ue() + 1) * 16
        val scale = 2 - r.u(1)
        if (scale == 2) r.skip(1)
        r.skip(1)
        return r.crop(w, h * scale, if (separate) 0 else chroma, scale)
    }

    private fun hevcSize(r: Bits): Pair<Int, Int> {
        r.skip(4)
        val sublayers = r.u(3)
        r.skip(1 + 96) // temporal nesting and general profile_tier_level
        val present = IntArray(sublayers) { r.u(2) }
        if (sublayers > 0) r.skip((8 - sublayers) * 2)
        for (flags in present) {
            if (flags and 2 != 0) r.skip(88)
            if (flags and 1 != 0) r.skip(8)
        }
        r.ue()
        val chroma = r.ue()
        require(chroma <= 3)
        val separate = chroma == 3 && r.u(1) == 1
        return r.crop(r.ue(), r.ue(), if (separate) 0 else chroma)
    }
}
