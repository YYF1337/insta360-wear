package com.insta360wear.app.core.preview

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView

/** Shared fallback if the hardware cannot render the GL projection. Only this view owns the Surface. */
internal class FlatVideoView(
    context: Context,
    private val attach: (Surface) -> Unit,
    private val detach: (Surface) -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {
    constructor(context: Context) : this(context, {}, {})

    private var output: Surface? = null
    private var viewport: Viewport? = null

    init { surfaceTextureListener = this }

    fun update(view: Viewport) {
        viewport = view
        fit()
    }

    private fun fit() {
        val view = viewport ?: return
        if (width <= 0 || height <= 0 || view.ratio <= 0f) return
        val aspect = width.toFloat() / height
        val scale = minOf(1f, aspect / view.ratio) * view.zoom
        setTransform(Matrix().apply {
            val swapped = view.turn == 90 || view.turn == 270
            val rect = view.crop
            if (rect != null) {
                if (swapped) setScale(1f / aspect, aspect, width / 2f, height / 2f)
                postRotate(view.turn.toFloat(), width / 2f, height / 2f)
                postScale(1f / rect.sx, 1f / rect.sy, width / 2f, height / 2f)
                postTranslate(-rect.ox * width / (2 * rect.sx), -rect.oy * height / (2 * rect.sy))
                return@apply
            }
            setScale(if (swapped) scale / aspect else scale * view.ratio / aspect,
                if (swapped) scale * view.ratio else scale, width / 2f, height / 2f)
            postRotate(view.turn.toFloat(), width / 2f, height / 2f)
        })
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        releaseSurface()
        val surface = Surface(texture)
        output = surface
        try {
            attach(surface)
            fit()
        } catch (error: Exception) {
            releaseSurface()
            throw error
        }
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = fit()
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        releaseSurface()
        return true
    }

    fun releaseSurface() {
        val surface = output ?: return
        output = null
        try { detach(surface) } finally { surface.release() }
    }
}
