package com.insta360wear.app.core.preview

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.withTranslation
import com.insta360wear.app.core.tools.DashboardBounds
import com.insta360wear.app.core.tools.DashboardCorner
import com.insta360wear.app.core.tools.DashboardStyle
import java.io.Serializable
import kotlin.math.ceil
import kotlin.math.min

internal data class Watermark(
    val text: String,
    val corner: DashboardCorner = DashboardCorner.BOTTOM_RIGHT,
    val background: Boolean = true,
    val large: Boolean = false,
) : Serializable {
    init { require(text.isNotBlank() && valid(text)) }
    val code get() = corner.ordinal + (if (background) 4 else 0) + (if (large) 8 else 0)

    /** Keep the label away from a dashboard, including during gaps in a GPS track. */
    fun bounds(width: Float, height: Float, aspect: Float, dashboard: DashboardStyle?): DashboardBounds {
        val edge = min(width, height)
        val inset = edge * .042f
        val labelHeight = min(edge * (if (large) .12f else .083f), (width - 2 * inset) / aspect)
        val labelWidth = labelHeight * aspect
        val x = if (corner.right) width - inset - labelWidth else inset
        val obstacle = dashboard?.bounds(width, height)
        val gap = .024f * edge
        val overlaps = obstacle != null && dashboard.corner.bottom == corner.bottom &&
            obstacle.x < x + labelWidth + gap && x < obstacle.x + obstacle.width + gap
        val y = inset + if (overlaps) requireNotNull(obstacle).height + gap else 0f
        return DashboardBounds(x, if (corner.bottom) height - y - labelHeight else y, labelWidth, labelHeight)
    }

    companion object {
        const val LIMIT = 36
        fun valid(raw: String): Boolean {
            if (raw.length > LIMIT * 2 || raw.codePointCount(0, raw.length) > LIMIT) return false
            var i = 0
            while (i < raw.length) {
                val cp = raw.codePointAt(i)
                if (Character.isISOControl(cp) || cp in 0xd800..0xdfff || cp in 0x2028..0x202e || cp in 0x2066..0x2069) return false
                i += Character.charCount(cp)
            }
            return true
        }
        fun from(text: String, code: Int): Watermark {
            require(code in 0..15)
            return Watermark(text, DashboardCorner.entries[code and 3], code and 4 != 0, code and 8 != 0)
        }
    }
}

/** Single-line artwork shared by Canvas and the static GLES texture. */
internal class WatermarkBadge(private val mark: Watermark) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 42f
        typeface = Typeface.DEFAULT_BOLD
        if (!mark.background) setShadowLayer(4f, 1f, 2f, Color.BLACK)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xBF121316.toInt() }
    val width = ceil(ink.measureText(mark.text)).toInt().coerceIn(1, 1980) + 36
    val height = 68
    init { ink.textScaleX = min(1f, (width - 36f) / ink.measureText(mark.text).coerceAtLeast(1f)) }

    fun bounds(w: Float, h: Float, dashboard: DashboardStyle?) =
        mark.bounds(w, h, width.toFloat() / height, dashboard)

    fun draw(canvas: Canvas) {
        if (mark.background) canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 14f, 14f, fill)
        canvas.drawText(mark.text, 18f, (height - ink.ascent() - ink.descent()) * .5f, ink)
    }

    fun drawOn(canvas: Canvas, w: Float, h: Float, dashboard: DashboardStyle? = null) {
        val box = bounds(w, h, dashboard)
        // Canvas is the receiver inside withTranslation and has its own width and height.
        val factor = box.width / width
        canvas.withTranslation(box.x, box.y) {
            scale(factor, factor)
            draw(this)
        }
    }
}
