package com.insta360wear.app.core.preview

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.opengl.GLES20.*
import android.opengl.GLUtils
import androidx.core.graphics.createBitmap
import com.insta360wear.app.core.tools.TrackReading
import com.insta360wear.app.core.tools.DashboardStyle
import com.insta360wear.app.core.tools.DashboardBounds
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/** Shared artwork in preview and export. Measurements are relative to the shorter video edge. */
internal class StatsBadge(private val style: DashboardStyle) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }

    fun draw(canvas: Canvas, value: TrackReading) {
        val speed = style.speed(value)
        val distance = style.second(value)
        paint.color = 0xCD121316.toInt()
        canvas.drawRoundRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), 20f, 20f, paint)
        paint.color = 0xFFFFDB00.toInt()
        canvas.drawRoundRect(15f, 16f, 22f, 76f, 3.5f, 3.5f, paint)
        fun metric(text: String, unit: String, x: Float, available: Float) {
            paint.color = Color.WHITE
            paint.textSize = 46f
            paint.textScaleX = min(1f, available / paint.measureText(text))
            canvas.drawText(text, x, 52f, paint)
            paint.textScaleX = 1f
            paint.color = 0xFFD8D9DC.toInt()
            paint.textSize = 21f
            canvas.drawText(unit, x + 2f, 77f, paint)
        }
        metric(speed, style.speedUnit, 38f, 159f)
        paint.color = 0x66FFFFFF
        canvas.drawRect(209f, 17f, 211f, 75f, paint)
        metric(distance, style.secondUnit, 230f, 169f)
    }

    companion object {
        const val WIDTH = DashboardStyle.WIDTH
        const val HEIGHT = DashboardStyle.HEIGHT
    }
}

/** A small premultiplied RGBA overlay on the existing hardware encoder surface. */
internal class OverlayRenderer(
    width: Int, height: Int, box: DashboardBounds, textureWidth: Int, textureHeight: Int,
    initial: ((Canvas) -> Unit)? = null,
) {
    private val bitmap = createBitmap(textureWidth, textureHeight)
    private val canvas = Canvas(bitmap)
    private val vertices = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val program = glCreateProgram()
    private val texture: Int
    private val position: Int

    init {
        val x0 = -1f + 2f * box.x / width
        val y0 = 1f - 2f * box.y / height
        val x1 = x0 + 2f * box.width / width
        val y1 = y0 - 2f * box.height / height
        vertices.put(floatArrayOf(x0,y1,0f,1f, x1,y1,1f,1f, x0,y0,0f,0f, x1,y0,1f,0f)).position(0)
        val status = IntArray(1)
        fun attach(kind: Int, src: String) {
            val shader = glCreateShader(kind)
            glShaderSource(shader, src)
            glCompileShader(shader)
            glGetShaderiv(shader, GL_COMPILE_STATUS, status, 0)
            check(status[0] == GL_TRUE) { "Cannot encode this video" }
            glAttachShader(program, shader)
            glDeleteShader(shader)
        }
        attach(GL_VERTEX_SHADER, """
            attribute vec4 vertex;
            varying vec2 uv;
            void main() { gl_Position = vec4(vertex.xy, 0., 1.); uv = vertex.zw; }
        """)
        attach(GL_FRAGMENT_SHADER, """
            precision mediump float;
            varying vec2 uv;
            uniform sampler2D overlay;
            void main() { gl_FragColor = texture2D(overlay, uv); }
        """)
        glLinkProgram(program)
        glGetProgramiv(program, GL_LINK_STATUS, status, 0)
        check(status[0] == GL_TRUE) { "Cannot encode this video" }
        position = glGetAttribLocation(program, "vertex")
        glUseProgram(program)
        glUniform1i(glGetUniformLocation(program, "overlay"), 1)
        glActiveTexture(GL_TEXTURE1)
        glGenTextures(1, status, 0)
        texture = status[0]
        glBindTexture(GL_TEXTURE_2D, texture)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        initial?.invoke(canvas)
        GLUtils.texImage2D(GL_TEXTURE_2D, 0, bitmap, 0)
        glActiveTexture(GL_TEXTURE0)
    }

    fun draw(update: ((Canvas) -> Unit)? = null) {
        glUseProgram(program)
        glActiveTexture(GL_TEXTURE1)
        glBindTexture(GL_TEXTURE_2D, texture)
        if (update != null) {
            bitmap.eraseColor(Color.TRANSPARENT)
            update(canvas)
            GLUtils.texSubImage2D(GL_TEXTURE_2D, 0, 0, 0, bitmap)
        }
        glVertexAttribPointer(position, 4, GL_FLOAT, false, 0, vertices)
        glEnableVertexAttribArray(position)
        glEnable(GL_BLEND)
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        glDisable(GL_BLEND)
        glActiveTexture(GL_TEXTURE0)
        check(glGetError() == GL_NO_ERROR) { "Cannot encode this video" }
    }

    fun release() {
        glDeleteTextures(1, intArrayOf(texture), 0)
        glDeleteProgram(program)
        bitmap.recycle()
    }
}
