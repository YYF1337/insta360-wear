package com.insta360wear.app.core.media

import android.graphics.*
import androidx.core.graphics.createBitmap
import com.insta360wear.app.core.preview.Reframe
import com.insta360wear.app.core.preview.RenderTarget
import com.insta360wear.app.core.preview.ColorGrade
import com.insta360wear.app.core.preview.FlatCrop
import com.insta360wear.app.core.preview.Watermark
import com.insta360wear.app.core.preview.WatermarkBadge
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

data class PhotoEdit(
    val rotation: Int = 0, val aspect: Int = 0, val filter: Int = 0, val brightness: Int = 0, val mirror: Boolean = false,
    val contrast: Int = 0, val saturation: Int = 0, val warmth: Int = 0,
    val zoom: Float = 1f, val x: Float = 0f, val y: Float = 0f,
) : java.io.Serializable {
    val grade get() = ColorGrade(filter, brightness, contrast, saturation, warmth)
    fun withGrade(colors: ColorGrade) = copy(filter = colors.filter, brightness = colors.brightness,
        contrast = colors.contrast, saturation = colors.saturation, warmth = colors.warmth)
    val crop get() = FlatCrop(aspect, zoom, x, y)
    fun withCrop(value: FlatCrop) = copy(aspect = value.aspect, zoom = value.zoom, x = value.x, y = value.y)
    fun rotate() = withCrop(crop.quarterTurn(mirror)).copy(rotation = (rotation + 90) % 360)
    fun flip() = copy(mirror = !mirror, x = 0f - x)
    fun orientedRatio(source: Bitmap) = if (rotation % 180 == 0) source.width.toFloat() / source.height
        else source.height.toFloat() / source.width
}

object PhotoEditor {
    val filters = ColorGrade.filters
    internal fun paint(grade: ColorGrade) = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        if (grade.active) colorFilter = ColorMatrixColorFilter(grade.matrix())
    }

    /** Draw directly on the preview canvas during a gesture. Only export needs a second bitmap. */
    internal fun draw(canvas: Canvas, source: Bitmap, edit: PhotoEdit, outW: Float, outH: Float, paint: Paint) {
        val rotated = edit.rotation % 180 != 0
        val width = if (rotated) source.height else source.width
        val height = if (rotated) source.width else source.height
        val rect = edit.crop.rect(width.toFloat() / height)
        val state = canvas.save()
        try {
            canvas.clipRect(0f, 0f, outW, outH)
            canvas.drawColor(Color.BLACK)
            canvas.translate(outW / 2f, outH / 2f)
            canvas.scale(outW / (width * rect.sx), outH / (height * rect.sy))
            canvas.translate(-rect.ox * width / 2f, -rect.oy * height / 2f)
            if (edit.mirror) canvas.scale(-1f, 1f)
            canvas.rotate(edit.rotation.toFloat())
            canvas.translate(-source.width / 2f, -source.height / 2f)
            canvas.drawBitmap(source, null, Rect(0, 0, source.width, source.height), paint)
        } finally {
            canvas.restoreToCount(state)
        }
    }

    fun render(source: Bitmap, edit: PhotoEdit): Bitmap {
        val (w, h) = if (edit.rotation % 180 == 0) edit.crop.size(source.width, source.height)
            else edit.crop.size(source.height, source.width)
        return createBitmap(w, h).also { draw(Canvas(it), source, edit, w.toFloat(), h.toFloat(), paint(edit.grade)) }
    }

    internal suspend fun export(file: File, edit: PhotoEdit, directory: File, frame: Reframe = Reframe(),
        watermark: Watermark? = null): File {
        return MediaFiles.create(directory, "EDIT_${System.currentTimeMillis()}.jpg") { part ->
            MediaFiles.ensureSpace(directory, 4 * 1024 * 1024L)
            val source = MediaPreview.decode(file, if (frame.active) 2048 else 1440) ?: error("Cannot preview this file")
            try {
                require(frame.layout.supports(source.width.toFloat() / source.height)) { "Projection unavailable" }
                currentCoroutineContext().ensureActive()
                val bitmap = when {
                    frame.active -> RenderTarget(frame.size.width, frame.size.height, grade = edit.grade).use {
                        it.photo(source, frame.display())
                    }
                    edit != PhotoEdit() || watermark != null -> render(source, edit)
                    else -> source
                }
                try {
                    watermark?.let { WatermarkBadge(it).drawOn(Canvas(bitmap), bitmap.width.toFloat(), bitmap.height.toFloat()) }
                    part.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 94, it)) }
                } finally { if (bitmap !== source) bitmap.recycle() }
            } finally { source.recycle() }
        }
    }
}
