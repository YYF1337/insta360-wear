package com.insta360wear.app.core.protocol

/** A few IDs are shared by a square single lens and a 2:1 panorama. Resolve against the actual menu. */
internal object CameraSizes {
    val photo = mapOf(
        "6912_3456" to 0, "6272_3136" to 1, "6080_3040" to 2, "4000_3000" to 3, "4000_2250" to 4,
        "5212_3542" to 5, "5312_2988" to 6, "8000_6000" to 7, "8000_4500" to 8, "2976_2976" to 9,
        "5984_5984" to 10, "11968_5984" to 11, "5952_2976" to 12, "8192_6144" to 17,
        "8192_4608" to 18, "4096_3072" to 19,
    )
    val video = buildMap {
        fun sizes(size: String, vararg entries: Pair<Int, Int>) {
            for ((fps, id) in entries) put("${size}_$fps", id)
        }
        sizes("11264_5632", 30 to 306)
        sizes("7680_3840", 30 to 167, 25 to 166, 24 to 165)
        sizes("5760_2880", 60 to 252, 50 to 251, 48 to 338, 30 to 10, 25 to 19, 24 to 20)
        listOf(60, 50, 48, 30, 25, 24).forEachIndexed { i, fps -> put("5760_2880_${fps}_plus", 314 + i) }
        sizes("5760_1440", 120 to 307)
        sizes("3040_760", 240 to 262)
        sizes("3840_1920", 120 to 348, 100 to 250, 60 to 11, 50 to 12, 48 to 208, 30 to 0, 25 to 98, 24 to 97)
        sizes("3040_1520", 30 to 15)
        sizes("3008_1504", 100 to 13)
        sizes("2560_1280", 60 to 3, 30 to 1)
        sizes("2176_1088", 30 to 16)
        sizes("1920_960", 30 to 2)
        sizes("1440_720", 30 to 9)
        sizes("5312_2988", 30 to 37, 25 to 46, 24 to 47)
        sizes("4000_3000", 30 to 31, 25 to 54, 24 to 55)
        sizes("3000_4000", 30 to 278, 25 to 279, 24 to 280)
        sizes("3840_3840", 30 to 167, 25 to 166, 24 to 165)
        sizes("3840_2160", 120 to 214, 100 to 220, 60 to 23, 50 to 92, 48 to 258, 30 to 24, 25 to 48, 24 to 49, 15 to 264)
        sizes("2160_3840", 60 to 122, 50 to 123, 30 to 124, 25 to 125, 24 to 126)
        sizes("2880_2880", 60 to 252, 50 to 251, 30 to 10, 25 to 19)
        sizes("2720_2720", 60 to 288, 50 to 289, 30 to 291, 25 to 292, 24 to 293)
        sizes("2720_2040", 60 to 215, 50 to 216, 30 to 41, 25 to 56, 24 to 57)
        sizes("2040_2720", 60 to 308, 50 to 309, 30 to 311, 25 to 312, 24 to 313)
        sizes("2720_1530", 120 to 217, 100 to 25, 60 to 38, 50 to 100, 30 to 39, 25 to 50, 24 to 51)
        sizes("1530_2720", 120 to 261, 100 to 149, 60 to 132, 50 to 133, 30 to 134, 25 to 135, 24 to 136)
        sizes("2560_1440", 60 to 61, 50 to 83, 30 to 60, 25 to 69, 24 to 86)
        sizes("1440_2560", 60 to 66, 50 to 84, 30 to 63, 25 to 70, 24 to 87)
        sizes("1920_1920", 60 to 299, 50 to 300, 30 to 302, 25 to 303, 24 to 304)
        sizes("1920_1440", 60 to 62, 50 to 218, 30 to 42, 25 to 58, 24 to 59)
        sizes("1440_1920", 60 to 67, 50 to 294, 30 to 65, 25 to 296, 24 to 297)
        sizes("1920_1080", 240 to 27, 200 to 26, 120 to 28, 100 to 150, 60 to 40, 50 to 81, 48 to 260, 30 to 29, 25 to 52, 24 to 53)
        sizes("1080_1920", 120 to 88, 100 to 151, 60 to 68, 50 to 82, 30 to 64, 25 to 71, 24 to 85)
        sizes("1280_720", 30 to 43)
        sizes("720_1280", 30 to 72)
    }

    fun label(size: String): String {
        val parts = size.split('_')
        val shape = parts[0] + "×" + parts[1]
        val fps = parts.getOrNull(2) ?: return shape
        val name = when (shape) {
            "11264×5632" -> "11K"
            "7680×3840" -> "8K"
            "5760×2880" -> "5.7K"
            "3840×1920", "3840×2160" -> "4K"
            "2160×3840" -> "4K 9:16"
            "2720×1530" -> "2.7K"
            "1530×2720" -> "2.7K 9:16"
            "1920×1080" -> "1080p"
            "1080×1920" -> "1080p 9:16"
            else -> shape
        }
        return name + (if (parts.last() == "plus") "+" else "") + "  $fps fps"
    }
}
