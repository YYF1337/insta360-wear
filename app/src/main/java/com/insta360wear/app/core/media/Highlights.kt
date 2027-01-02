package com.insta360wear.app.core.media

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.insta360wear.app.core.protocol.ShootingMode
import kotlin.math.abs

/** Elapsed wall-time only matches normal-speed video. Never infer a file from an unsynced clock. */
internal data class Highlights(val startedAt: Long, val points: List<Long> = emptyList()) {
    init {
        require(startedAt > 0 && points.size <= LIMIT)
        require(points.all { it in 0..MAX_MS } && points.zipWithNext().all { (a, b) -> b - a >= 500 })
    }

    fun withPoint(time: Long): Highlights? {
        if (time !in 0..MAX_MS || points.size >= LIMIT || points.any { abs(time - it) < 500 }) return null
        return copy(points = (points + time).sorted())
    }

    companion object {
        const val LIMIT = 256
        private const val MAX_MS = 7 * 24 * 60 * 60 * 1000L

        fun supports(mode: ShootingMode) = when (mode) {
            ShootingMode.VIDEO, ShootingMode.HDR_VIDEO, ShootingMode.PURE_VIDEO,
            ShootingMode.SUPER_VIDEO, ShootingMode.SELFIE, ShootingMode.GIMBAL -> true
            else -> false
        }

        fun decode(start: String, raw: String): Highlights? = runCatching {
            require(raw.length in 1..(LIMIT * 12))
            Highlights(start.toLong(), raw.split(',').map(String::toLong))
        }.getOrNull()

        fun around(time: Long, duration: Long): LongRange {
            require(duration > 0 && time in 0 until duration)
            val length = minOf(10000L, duration)
            val start = (time - length / 2).coerceIn(0L, duration - length)
            return start..start + length
        }
    }
}

/** Small watch-only index. No camera identifiers, recording names or locations. */
internal class HighlightStore(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("wear_highlights", Context.MODE_PRIVATE))

    fun list(): List<Highlights> = prefs.all.mapNotNull { (key, value) ->
        Highlights.decode(key, value as? String ?: return@mapNotNull null)
    }.sortedByDescending { it.startedAt }

    fun read(start: Long): Highlights = prefs.getString(start.toString(), null)?.let { Highlights.decode(start.toString(), it) }
        ?: Highlights(start)

    fun save(marks: Highlights) {
        require(marks.points.isNotEmpty())
        prefs.edit { putString(marks.startedAt.toString(), marks.points.joinToString(",")) }
    }

    fun remove(marks: Highlights): Boolean {
        if (read(marks.startedAt) != marks) return false
        prefs.edit { remove(marks.startedAt.toString()) }
        return true
    }
}
