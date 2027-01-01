package com.insta360wear.app.ui.components

import androidx.annotation.DrawableRes
import com.insta360wear.app.R

/**
 * Maps a BLE / SSID model label to the official product render, mirroring the
 * mapping used by the Lite app.
 */
object CameraImages {
    @DrawableRes
    fun forModel(modelText: String?): Int {
        val s = (modelText ?: "").lowercase().trim()
        if (s.isNotEmpty()) {
            val clean = s.substringBefore('(').substringBefore('.').replace(Regex("[\\-_]"), " ").trim()
            val compact = clean.replace(" ", "")
            return when {
                Regex("ace\\s*pro\\s*3").containsMatchIn(s) || compact.startsWith("iac4") -> R.drawable.oi_cam_ace_pro3
                Regex("ace\\s*pro\\s*2").containsMatchIn(s) || compact.startsWith("iac3") || clean == "ibg" -> R.drawable.oi_cam_ace_pro2
                Regex("ace\\s*pro").containsMatchIn(s) || compact.startsWith("iac2") -> R.drawable.oi_cam_ace_pro
                Regex("\\bace\\b").containsMatchIn(s) || compact.startsWith("iac1") -> R.drawable.oi_cam_ace
                Regex("go\\s*ultra").containsMatchIn(s) || clean == "tc4" || clean == "ibe" -> R.drawable.oi_cam_go_ultra
                Regex("go\\s*3s").containsMatchIn(s) || clean == "tc2" || clean == "iat" -> R.drawable.oi_cam_go3s
                Regex("go\\s*3\\b").containsMatchIn(s) || Regex("^go3\\b").containsMatchIn(compact) -> R.drawable.oi_cam_go3
                Regex("go\\s*2\\b").containsMatchIn(s) || Regex("^go2\\b").containsMatchIn(compact) -> R.drawable.oi_cam_go2
                Regex("\\bgo\\b").containsMatchIn(s) && !s.contains("gopro") -> R.drawable.oi_cam_go
                Regex("x4\\s*air").containsMatchIn(s) || clean == "b2" || clean == "iaf" -> R.drawable.oi_cam_x4_air
                Regex("\\bx6\\b").containsMatchIn(s) || clean == "c9" || clean == "bx" -> R.drawable.oi_cam_x6
                Regex("\\bx5\\b").containsMatchIn(s) || clean == "a3" || clean == "iah" -> R.drawable.oi_cam_x5
                Regex("\\bx4\\b").containsMatchIn(s) || clean == "dlc4" -> R.drawable.oi_cam_x4
                Regex("\\bx3\\b").containsMatchIn(s) -> R.drawable.oi_cam_x3
                Regex("one\\s*x2").containsMatchIn(s) -> R.drawable.oi_cam_one_x2
                Regex("one\\s*x\\b").containsMatchIn(s) || Regex("^one2\\b").containsMatchIn(compact) -> R.drawable.oi_cam_one_x
                Regex("one\\s*rs").containsMatchIn(s) -> R.drawable.oi_cam_one_rs
                Regex("one\\s*r\\b").containsMatchIn(s) -> R.drawable.oi_cam_one_r
                s.contains("sphere") -> R.drawable.oi_cam_sphere
                s.contains("nano") -> R.drawable.oi_cam_generic_pano
                else -> R.drawable.oi_cam_generic_pano
            }
        }
        return R.drawable.oi_cam_generic_pano
    }

    @DrawableRes
    fun forDeviceLabel(label: String?): Int = forModel(label)

    private val knownPrefixes = listOf(
        "Ace Pro 3", "Ace Pro 2", "Ace Pro", "Ace",
        "GO Ultra", "GO 3S", "GO 3", "GO 2", "GO",
        "ONE X2", "ONE X", "ONE RS", "ONE R",
        "X4 Air", "X6", "X5", "X4", "X3", "Sphere", "Nano S",
    )

    /** Infer a clean model name from an SSID or BLE name like "X5 77YJ8M" / "GO 3S 1A2B.OSC". */
    fun modelHintFromRaw(raw: String): String {
        val base = raw.trim().substringBefore('.').substringBefore('(').trim()
            .replace(Regex("^Insta360\\s+", RegexOption.IGNORE_CASE), "")
        if (base.isEmpty()) return ""
        val tokens = base.split(Regex("\\s+")).filter { it.isNotBlank() }
        val last = tokens.lastOrNull().orEmpty()
        val serialLike = tokens.size >= 2 && last.length in 4..8 && !last.equals("Air", true) &&
            (last.any { it.isDigit() } || last.all { it.isUpperCase() })
        val stem = if (serialLike) tokens.dropLast(1).joinToString(" ") else base
        val stemCompact = stem.replace(" ", "")
        return knownPrefixes.firstOrNull { it.replace(" ", "").equals(stemCompact, ignoreCase = true) } ?: stem
    }
}
