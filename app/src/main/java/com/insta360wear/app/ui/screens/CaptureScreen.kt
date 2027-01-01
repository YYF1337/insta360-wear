package com.insta360wear.app.ui.screens

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.insta360wear.app.R
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.MediaPreview
import com.insta360wear.app.ui.components.OColors
import com.insta360wear.app.ui.components.OImage
import com.insta360wear.app.ui.components.PressBox

private val CapBg = Color(0xFF000000)

/**
 * Capture page following the official Lite activity_capture layout:
 * full-screen live preview, top/bottom shadow gradients, 64dp white-ring
 * shutter with a red inner disc (video) / red rounded square (recording),
 * 44dp album thumbnail on the left, mode wheel (Photo / Video) at the bottom.
 */
@Composable
fun CaptureScreen(onExit: () -> Unit, onOpenAlbum: () -> Unit = {}) {
    val st by AppState.state.collectAsState()
    var photoMode by rememberSaveable { mutableStateOf(false) } // Video by default -> red shutter
    val latestPhoto = remember(st.files) { st.files.filter { !it.isVideo }.lastOrNull()?.uri }
    var thumb by remember(latestPhoto) { mutableStateOf(latestPhoto?.let { MediaPreview.cached(it) }) }
    LaunchedEffect(latestPhoto) {
        if (latestPhoto != null && thumb == null) thumb = MediaPreview.loadPhoto(latestPhoto, 160)
    }

    Box(Modifier.fillMaxSize().background(CapBg).statusBarsPadding()) {
        if (st.connected) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f).align(Alignment.Center).clipToBounds(),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            // Dual-fisheye 2:1 stream: crop horizontally 2x to show the left lens.
                            setTransform(android.graphics.Matrix().apply { setScale(2f, 1f) })
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                                    CameraManager.startPreview(Surface(surfaceTexture))
                                }
                                override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {}
                                override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                                    CameraManager.stopPreview()
                                    return true
                                }
                                override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) {}
                            }
                        }
                    },
                )
            }
        }

        // Official top/bottom capture gradients.
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(120.dp)
                .background(Brush.verticalGradient(listOf(Color(0x80000000), Color(0x00141313)))),
        )
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(220.dp)
                .background(Brush.verticalGradient(listOf(Color(0x00141313), Color(0x80000000)))),
        )

        // capture_btn_back: 40x40dp, oi_cap_back 24dp
        PressBox(
            modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 8.dp).size(40.dp),
            onClick = onExit,
        ) {
            OImage(R.drawable.oi_cap_back, 24.dp)
        }

        if (!st.connected) {
            Column(
                Modifier.align(Alignment.Center).padding(horizontal = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    tr("Camera not connected"), color = Color.White, fontSize = 15.sp,
                    fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    tr("Connect to the camera Wi-Fi hotspot first"),
                    color = OColors.White56, fontSize = 12.sp, textAlign = TextAlign.Center,
                )
            }
        } else {
            // capture_time_layout indicator while recording / saving a photo.
            if (st.recording || st.photoSaving) {
                Row(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 154.dp)
                        .clip(CircleShape).background(Color(0x99000000))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier.size(7.dp).clip(CircleShape)
                            .background(if (st.recording) OColors.Red else OColors.Yellow),
                    )
                    Text(
                        tr(if (st.recording) "Recording" else "Capturing photo…"),
                        color = Color.White, fontSize = 12.sp,
                        style = TextStyle(shadow = Shadow(Color.Black, blurRadius = 4f)),
                    )
                }
            }

            // capture_wheel_view: Photo / Video labels, active one in yellow.
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 30.dp).height(28.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf(true to "Photo", false to "Video").forEach { (isPhoto, label) ->
                    val selected = photoMode == isPhoto
                    Box(
                        Modifier.width(104.dp).height(28.dp)
                            .clickable(enabled = !st.recording && !st.photoSaving) { photoMode = isPhoto },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            tr(label),
                            color = if (selected) OColors.Yellow else Color.White,
                            fontSize = if (selected) 16.sp else 14.sp,
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }

            // layout_shutter_area: album thumbnail + official shutter + mode menu.
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 72.dp).height(64.dp)) {
                PressBox(
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 28.dp).size(44.dp)
                        .clip(CircleShape),
                    onClick = onOpenAlbum,
                ) {
                    val b = thumb
                    if (b != null) {
                        Image(
                            bitmap = b.asImageBitmap(), contentDescription = null,
                            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                        )
                    } else {
                        OImage(R.drawable.oi_thumb_placeholder, 44.dp)
                    }
                }

                OfficialShutterButton(
                    isPhoto = photoMode,
                    isRecording = st.recording,
                    isSaving = st.photoSaving,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    onClick = {
                        when {
                            photoMode -> if (!st.photoSaving) CameraManager.takePhoto()
                            st.recording -> CameraManager.stopRecording()
                            else -> CameraManager.startRecording()
                        }
                    },
                )

                PressBox(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 28.dp).size(44.dp)
                        .clip(CircleShape).background(OColors.CircleBtn),
                    onClick = { photoMode = !photoMode },
                    enabled = !st.recording && !st.photoSaving,
                ) {
                    OImage(R.drawable.oi_mode_menu, 26.dp, tint = Color.White)
                }
            }
        }
    }
}

/** 1:1 replica of Lite's OfficialShutterButton. */
@Composable
private fun OfficialShutterButton(
    isPhoto: Boolean,
    isRecording: Boolean,
    isSaving: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PressBox(modifier = modifier.size(64.dp), onClick = onClick, scaleDown = 0.92f) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val strokePx = 2.67.dp.toPx()
            val ringRadius = w / 2f - strokePx / 2f
            // Soft dark rim keeps the white ring visible on bright preview scenes.
            drawCircle(
                Color(0x40000000),
                radius = ringRadius,
                style = Stroke(width = strokePx + 2.dp.toPx()),
            )
            drawCircle(
                Color.White,
                radius = ringRadius,
                style = Stroke(width = strokePx),
            )
            if (isRecording) {
                val side = 23.dp.toPx()
                drawRoundRect(
                    color = OColors.Red,
                    topLeft = Offset((w - side) / 2f, (w - side) / 2f),
                    size = Size(side, side),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
                )
            } else {
                drawCircle(
                    color = when {
                        isPhoto && isSaving -> Color.White.copy(alpha = 0.45f)
                        isPhoto -> Color.White
                        else -> OColors.Red
                    },
                    radius = 27.15.dp.toPx(),
                )
            }
        }
    }
}
