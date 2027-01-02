package com.insta360wear.app.core.media

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.core.graphics.createBitmap
import com.insta360wear.app.core.preview.CameraView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

/** Copy only the display surface. Player controls, notifications and other windows never enter the file. */
internal object FrameGrab {
    private suspend fun read(view: SurfaceView): Bitmap = withContext(Dispatchers.Main.immediate) {
        check(view.isAttachedToWindow && view.holder.surface.isValid && view.width > 0 && view.height > 0) {
            "No frame available"
        }
        // Trim only explicitly fitted margins, never infer borders from the brightness of a scene.
        val frame = (view as? CameraView)?.displayedCrop
        fun inset(length: Int, fraction: Float?) =
            ((1f - (fraction ?: 1f)) * length / 2f).roundToInt().coerceIn(0, (length - 1) / 2)
        val x = inset(view.width, frame?.visibleWidth)
        val y = inset(view.height, frame?.visibleHeight)
        val rect = Rect(x, y, view.width - x, view.height - y)
        val factor = minOf(1.0, 1280.0 / maxOf(rect.width(), rect.height()))
        val bitmap = createBitmap(maxOf(1, (rect.width() * factor).toInt()), maxOf(1, (rect.height() * factor).toInt()))
        suspendCancellableCoroutine { continuation ->
            PixelCopy.request(view, rect, bitmap, { status ->
                if (status == PixelCopy.SUCCESS && continuation.isActive) continuation.resume(bitmap)
                else {
                    bitmap.recycle()
                    if (continuation.isActive) continuation.resumeWithException(IllegalStateException("No frame available"))
                }
            }, Handler(Looper.getMainLooper()))
        }
    }

    suspend fun save(view: SurfaceView, directory: File): File {
        val frame = read(view)
        return try {
            MediaFiles.create(directory, "VIEW_${System.currentTimeMillis()}.jpg") { part ->
                MediaFiles.ensureSpace(directory, frame.byteCount.toLong())
                part.outputStream().use { check(frame.compress(Bitmap.CompressFormat.JPEG, 94, it)) }
            }
        } finally { frame.recycle() }
    }
}
