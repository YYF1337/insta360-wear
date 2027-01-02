package com.insta360wear.app.core.tools

import java.io.Serializable
import java.util.Locale
import kotlin.math.min

internal enum class DashboardCorner(val label: String, val right: Boolean, val bottom: Boolean) {
    TOP_LEFT("Top Left", false, false), TOP_RIGHT("Top Right", true, false),
    BOTTOM_LEFT("Bottom Left", false, true), BOTTOM_RIGHT("Bottom Right", true, true),
}

internal data class DashboardBounds(val x: Float, val y: Float, val width: Float, val height: Float)

internal data class DashboardStyle(
    val corner: DashboardCorner = DashboardCorner.TOP_LEFT, val miles: Boolean = false, val altitude: Boolean = false,
) : Serializable {
    val code get() = corner.ordinal + (if (miles) 4 else 0) + (if (altitude) 8 else 0)
    val speedUnit get() = if (miles) "mph" else "km/h"
    val secondUnit get() = when {
        altitude -> if (miles) "ft" else "m"
        miles -> "mi"
        else -> "km"
    }

    fun speed(value: TrackReading) = String.format(Locale.US, "%.1f", value.speedKmh / if (miles) 1.609344 else 1.0)
    fun second(value: TrackReading) = if (altitude) {
        value.altitudeM?.let { String.format(Locale.US, "%.0f", it / if (miles) .3048 else 1.0) } ?: "—"
    } else String.format(Locale.US, "%.2f", value.distanceM / if (miles) 1609.344 else 1000.0)

    /** Same normalized rectangle in the watch preview and the hardware encoder. */
    fun bounds(width: Float, height: Float): DashboardBounds {
        val edge = min(width, height)
        val inset = .042f * edge
        val w = .62f * edge
        val h = w * HEIGHT / WIDTH
        return DashboardBounds(if (corner.right) width - inset - w else inset,
            if (corner.bottom) height - inset - h else inset, w, h)
    }

    companion object {
        const val WIDTH = 416
        const val HEIGHT = 92
        fun from(code: Int): DashboardStyle {
            require(code in 0..15)
            return DashboardStyle(DashboardCorner.entries[code and 3], code and 4 != 0, code and 8 != 0)
        }
    }
}
