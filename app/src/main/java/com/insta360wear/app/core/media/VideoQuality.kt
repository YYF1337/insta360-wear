package com.insta360wear.app.core.media

import java.io.Serializable
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Codes are on disk in draft files. Keep them independent from menu order. */
internal enum class VideoQuality(val code: Int, val label: String, val mbps: String, val bitrate: Int,
    val longEdge: Int, val square: Int) {
    COMPACT(1, "Smaller file", "1.2", 1_200_000, 854, 640),
    STANDARD(2, "Standard", "3.2", 3_200_000, 1280, 960),
    HIGH(3, "High quality", "8", 8_000_000, 1920, 1440);

    fun size(width: Int, height: Int, projected: Boolean): Pair<Int, Int> {
        require(width > 0 && height > 0)
        // A high quality square must also fit back through the same short-edge decoder limit.
        val scale = minOf(if (projected) 1.5 else 1.0, 1080.0 / minOf(width, height), longEdge.toDouble() / maxOf(width, height),
            sqrt(square.toDouble() * square / width / height))
        fun dimension(value: Int) = (value * scale / 2).roundToInt().coerceAtLeast(8) * 2
        return dimension(width) to dimension(height)
    }
}

internal data class VideoEncoding(val quality: VideoQuality = VideoQuality.STANDARD, val fps: Int = 30) : Serializable {
    init { require(fps == 24 || fps == 25 || fps == 30) }

    /** The configured target, before audio, container overhead and any hardware rate-control variance. */
    fun videoBytes(durationMs: Long, speed: Float): Long {
        require(durationMs > 0 && speed in listOf(.5f, 1f, 2f, 4f))
        return (durationMs / speed.toDouble() * quality.bitrate / 8000.0).toLong()
    }

    companion object {
        val DEFAULT = VideoEncoding()
    }
}
