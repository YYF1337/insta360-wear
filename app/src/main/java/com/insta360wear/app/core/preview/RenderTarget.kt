package com.insta360wear.app.core.preview

import android.graphics.Bitmap
import android.opengl.EGL14.*
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES20.*
import android.view.Surface
import androidx.core.graphics.createBitmap
import com.insta360wear.app.core.tools.TrackReading
import com.insta360wear.app.core.tools.DashboardStyle
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** An isolated EGL context for offscreen export. Create, use and close on the same worker thread. */
internal class RenderTarget(
    private val width: Int, private val height: Int, output: Surface? = null, external: Boolean = output != null,
    private val dashboard: DashboardStyle? = null,
    private val grade: ColorGrade = ColorGrade.NONE,
    private val watermark: Watermark? = null,
) : Closeable {
    constructor(size: FrameSize, output: Surface? = null) : this(size.width, size.height, output)

    private val ratio = width.toFloat() / height
    private val display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
    private var context = EGL_NO_CONTEXT
    private var surface = EGL_NO_SURFACE
    private var stats: OverlayRenderer? = null
    private var last: TrackReading? = null
    private val badge by lazy { StatsBadge(dashboard ?: DashboardStyle()) }
    private var label: OverlayRenderer? = null
    val renderer: ProjectionRenderer
    val secondLens by lazy(LazyThreadSafetyMode.NONE) { ProjectionRenderer(external = true) }
    private val round = Viewport(ratio = 1f)

    init {
        check(display != EGL_NO_DISPLAY && eglInitialize(display, null, 0, null, 0)) { "Projection unavailable" }
        try {
            val options = mutableListOf(
                EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
                EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
                EGL_SURFACE_TYPE, if (output == null) EGL_PBUFFER_BIT else EGL_WINDOW_BIT,
            )
            if (output != null) options.addAll(listOf(EGLExt.EGL_RECORDABLE_ANDROID, 1))
            options.add(EGL_NONE)
            val configs = arrayOfNulls<EGLConfig>(1)
            check(eglChooseConfig(display, options.toIntArray(), 0, configs, 0, 1, IntArray(1), 0))
            val config = requireNotNull(configs.first()) { "Projection unavailable" }
            context = eglCreateContext(display, config, EGL_NO_CONTEXT, intArrayOf(EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE), 0)
            check(context != EGL_NO_CONTEXT)
            surface = if (output != null) eglCreateWindowSurface(display, config, output, intArrayOf(EGL_NONE), 0)
            else eglCreatePbufferSurface(display, config, intArrayOf(EGL_WIDTH, width, EGL_HEIGHT, height, EGL_NONE), 0)
            check(surface != EGL_NO_SURFACE && eglMakeCurrent(display, surface, surface, context)) { "Projection unavailable" }
            glViewport(0, 0, width, height)
            renderer = ProjectionRenderer(external = external, flipOutput = output == null)
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    fun submit(view: Viewport, timeUs: Long, reading: TrackReading? = null) {
        renderer.draw(view, ratio, grade)
        if (reading != null) {
            val overlay = stats ?: OverlayRenderer(width, height,
                (dashboard ?: DashboardStyle()).bounds(width.toFloat(), height.toFloat()),
                StatsBadge.WIDTH, StatsBadge.HEIGHT).also { stats = it }
            if (reading == last) overlay.draw() else {
                overlay.draw { badge.draw(it, reading) }
                last = reading
            }
        }
        if (watermark != null) {
            val text = label ?: WatermarkBadge(watermark).let { art ->
                OverlayRenderer(width, height, art.bounds(width.toFloat(), height.toFloat(), dashboard),
                    art.width, art.height, art::draw).also { label = it }
            }
            text.draw()
        }
        present(timeUs)
    }

    /** Preserve both circular images for later interactive projection and reframing. */
    fun submitPair(timeUs: Long, swap: Boolean) {
        require(width == 2 * height)
        glViewport(if (swap) height else 0, 0, height, height)
        renderer.draw(round, 1f)
        glViewport(if (swap) 0 else height, 0, height, height)
        secondLens.draw(round, 1f)
        glViewport(0, 0, width, height)
        present(timeUs)
    }

    private fun present(timeUs: Long) {
        check(EGLExt.eglPresentationTimeANDROID(display, surface, timeUs * 1000L) && eglSwapBuffers(display, surface)) {
            "Cannot encode this video"
        }
    }

    fun photo(input: Bitmap, view: Viewport): Bitmap {
        renderer.upload(input)
        val rgba = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        read(view, rgba)
        return createBitmap(width, height).apply { copyPixelsFromBuffer(rgba) }
    }

    /** Offscreen readback uses top-left origin, including frames decoded to an external texture. */
    fun read(view: Viewport, rgba: ByteBuffer) {
        require(rgba.isDirect && rgba.capacity() >= width * height * 4)
        rgba.clear()
        renderer.draw(view, ratio, grade)
        glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, rgba)
        check(glGetError() == GL_NO_ERROR) { "Projection unavailable" }
        rgba.rewind()
    }

    override fun close() {
        label?.release()
        label = null
        stats?.release()
        stats = null
        eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)
        if (surface != EGL_NO_SURFACE) eglDestroySurface(display, surface)
        if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context)
        eglReleaseThread()
        eglTerminate(display)
    }
}
