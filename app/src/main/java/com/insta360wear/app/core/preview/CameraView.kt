package com.insta360wear.app.core.preview

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.GLES20.*
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.view.Surface
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** No CPU copies during playback. The caller owns the producer, this view owns its Surface. */
class CameraView(
    context: Context,
    private val photo: Bitmap? = null,
    private val attach: (Surface) -> Unit = {},
    private val detach: (Surface) -> Unit = {},
    private val fallback: () -> Unit,
) : GLSurfaceView(context), GLSurfaceView.Renderer {
    constructor(context: Context) : this(context, fallback = {})

    private var renderer: ProjectionRenderer? = null
    private var texture: SurfaceTexture? = null
    @Volatile private var output: Surface? = null
    private var aspect = 1f
    private var hasFrame = false
    private val pending = AtomicBoolean()
    @Volatile private var disposed = false
    @Volatile private var viewport = Viewport()
    @Volatile internal var displayedCrop: CropRect? = null
        private set
    @Volatile private var colors = ColorGrade.NONE

    init {
        setEGLContextClientVersion(2)
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun update(value: Viewport, grade: ColorGrade = ColorGrade.NONE) {
        if (viewport == value && colors == grade) return
        viewport = value
        colors = grade
        requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        releaseInput()
        if (disposed) return
        try {
            val engine = ProjectionRenderer(external = photo == null)
            renderer = engine
            if (photo != null) {
                engine.upload(photo)
                hasFrame = true
                return
            }
            val source = SurfaceTexture(engine.texture)
            source.setOnFrameAvailableListener {
                if (!disposed) {
                    pending.set(true)
                    requestRender()
                }
            }
            texture = source
            val surface = Surface(source)
            output = surface
            main.post { if (!disposed && surface.isValid && output === surface) attach(surface) }
        } catch (_: RuntimeException) {
            main.post { if (!disposed) fallback() }
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        aspect = width.toFloat() / height.coerceAtLeast(1)
        glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        glClear(GL_COLOR_BUFFER_BIT)
        val engine = renderer ?: return
        if (disposed) return
        if (pending.getAndSet(false)) {
            val source = texture ?: return
            try {
                source.updateTexImage()
                source.getTransformMatrix(engine.transform)
                hasFrame = true
            } catch (_: RuntimeException) {
                main.post { if (!disposed) fallback() }
                return
            }
        }
        val view = viewport
        if (hasFrame) {
            engine.draw(if (view.singleFisheye) view.fitCircle(aspect) else view, aspect, colors)
            displayedCrop = view.crop
        }
    }

    override fun onAttachedToWindow() {
        disposed = false
        super.onAttachedToWindow()
    }

    override fun onDetachedFromWindow() {
        disposed = true
        super.onDetachedFromWindow()
        releaseInput()
    }

    private fun releaseInput() {
        val old = output
        output = null
        if (old != null) {
            val release = Runnable { try { detach(old) } finally { old.release() } }
            if (Looper.myLooper() == Looper.getMainLooper()) release.run() else main.post(release)
        }
        texture?.setOnFrameAvailableListener(null)
        texture?.release()
        texture = null
        renderer = null
        pending.set(false)
        hasFrame = false
    }

    private companion object {
        val main = Handler(Looper.getMainLooper())
    }
}
