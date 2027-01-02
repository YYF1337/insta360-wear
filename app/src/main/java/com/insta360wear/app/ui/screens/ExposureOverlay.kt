package com.insta360wear.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withScale
import com.insta360wear.app.core.camera.attempt
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.preview.CameraView
import com.insta360wear.app.core.preview.CropRect
import com.insta360wear.app.core.preview.ExposureMeter
import com.insta360wear.app.ui.components.OColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** PixelCopy reads the GL surface only. The grid, meter and zebra are separate Compose layers. */
private suspend fun sample(view: CameraView, bitmap: Bitmap, handler: Handler) =
    suspendCancellableCoroutine<Boolean> { continuation ->
        PixelCopy.request(view, bitmap, { status ->
            if (continuation.isActive) continuation.resume(status == PixelCopy.SUCCESS)
        }, handler)
    }

@Composable
internal fun BoxScope.ExposureOverlay(
    view: CameraView, frame: CropRect?, histogram: Boolean, zebra: Boolean, top: Dp, small: Boolean,
) {
    val current by rememberUpdatedState(frame)
    val result by produceState<ExposureMeter?>(null, view, zebra) {
        value = null
        val side = ExposureMeter.SIDE
        val bitmap = createBitmap(side, side)
        val pixels = IntArray(side * side)
        val handler = Handler(Looper.getMainLooper())
        // Only one read can be in flight. Leave a cancelled buffer to PixelCopy until its callback.
        while (isActive) {
            val bounds = current
            value = attempt {
                if (view.isAttachedToWindow && view.holder.surface.isValid && sample(view, bitmap, handler)) {
                    withContext(Dispatchers.Default) {
                        bitmap.getPixels(pixels, 0, side, 0, 0, side, side)
                        ExposureMeter.read(pixels, bounds, zebra)
                    }
                } else null
            }.getOrNull()
            delay(if (value == null) 900L else if (zebra) 300L else 500L)
        }
    }
    val meter = result ?: return
    if (zebra && meter.stripes.isNotEmpty()) {
        val description = tr("Zebra stripes")
        val paint = remember { Paint().apply { color = 0xbbf32934.toInt(); strokeWidth = 1f } }
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = description }) {
            drawIntoCanvas {
                it.nativeCanvas.withScale(size.width / ExposureMeter.SIDE, size.height / ExposureMeter.SIDE) {
                    drawLines(meter.stripes, paint)
                }
            }
        }
    }
    if (!histogram) return
    val percent = (100f * meter.bright / meter.samples).roundToInt()
    val label = tr("Histogram")
    Row(Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = top)
        .background(Color(0xad101010), RoundedCornerShape(6.dp))
        .semantics { contentDescription = label }.padding(5.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(if (small) 62.dp else 88.dp, if (small) 24.dp else 32.dp)) {
            val max = meter.bins.maxOrNull()?.coerceAtLeast(1) ?: 1
            val step = size.width / meter.bins.size
            for (i in 1..3) {
                val x = size.width * i / 4f
                drawLine(Color.White.copy(alpha = .25f), Offset(x, 0f), Offset(x, size.height))
            }
            for ((i, amount) in meter.bins.withIndex()) {
                if (amount == 0) continue
                val x = (i + .5f) * step
                val height = size.height * sqrt(amount.toFloat() / max)
                val color = if (i >= 61) OColors.Red else if (i <= 2) Color(0xFF6EBBFF) else Color.White
                drawLine(color, Offset(x, size.height), Offset(x, size.height - height), step.coerceAtLeast(1f))
            }
            drawLine(Color.White.copy(alpha = .6f), Offset(0f, size.height), Offset(size.width, size.height))
        }
        if (zebra && !small) Text("$percent%", color = if (meter.bright > 0) OColors.Red else Color.White,
            fontSize = 11.sp, modifier = Modifier.padding(start = 6.dp))
    }
}
