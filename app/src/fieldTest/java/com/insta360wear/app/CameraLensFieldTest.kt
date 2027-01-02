package com.insta360wear.app

import android.util.Log
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.insta360wear.app.core.camera.CameraControl
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.data.PreviewStatus
import com.insta360wear.app.core.i18n.trStatic
import com.insta360wear.app.core.preview.isSquareSource
import com.insta360wear.app.core.protocol.ShootingMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Opt in explicitly. Temporarily change the viewfinder mode, never fire the shutter or change a lens. */
class CameraLensFieldTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val state get() = AppState.state.value

    @Test fun rearPhotoPreviewAndRestore() {
        val args = InstrumentationRegistry.getArguments()
        require(args.getString("model") == "X5" && args.getString("preview") == "temporary")
        try {
            ui.runOnUiThread { CameraManager.connect() }
            ui.waitUntil(30000) { state.initialized || !state.connecting && !state.connected }
            assertTrue("Connection failed", state.initialized && state.wifi)
            assertEquals("X5", state.shortName)
            assertTrue(state.profiled && state.canChangeMode)
            assertEquals(2, state.activeSensor)
            assertEquals(ShootingMode.VIDEO, state.mode)
            val control = CameraControl(requireNotNull(CameraManager.media).channel)
            val original = runBlocking { control.readMode() }
            assertEquals(2, original?.sensor)
            assertEquals(ShootingMode.VIDEO, original?.mode)
            assertTrue(runBlocking { control.status()?.idle == true })
            try {
                ui.onNodeWithContentDescription(trStatic("Capture")).performClick()
                awaitPreview()
                assertTrue(state.canChangeMode)
                ui.onNodeWithText(trStatic("Photo")).performClick()
                awaitPreview()
                assertEquals(ShootingMode.PHOTO, state.mode)
                assertEquals(ShootingMode.PHOTO, runBlocking { control.readMode()?.mode })
                assertEquals(2, state.activeSensor)
                if (isSquareSource(state.previewWidth.toFloat() / state.previewHeight)) {
                    ui.onNodeWithContentDescription(trStatic("Settings")).performClick()
                    ui.onNodeWithText(trStatic("Correct round preview")).performScrollTo().assertIsDisplayed()
                    ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
                    ui.waitForIdle()
                }
                ui.onNodeWithContentDescription(trStatic("Back")).performClick()
            } finally {
                // Disposing CaptureScreen triggers the same guarded restore as a normal exit.
                ui.runOnUiThread { ui.activity.setContent { } }
                ui.waitForIdle()
                ui.waitUntil(15000) {
                    state.preview == PreviewStatus.OFF && !state.settingBusy &&
                        (state.mode == ShootingMode.VIDEO || !state.connected || state.cameraBusy || state.recording)
                }
                val actual = runBlocking { control.readMode() }
                Log.i("WearLens", "Exit mode=${actual?.mode} sensor=${actual?.sensor}")
                assertEquals(original?.mode, actual?.mode)
                assertEquals(original?.sensor, actual?.sensor)
                assertTrue(runBlocking { control.status()?.idle == true })
            }
        } finally {
            ui.runOnUiThread { CameraManager.disconnect() }
        }
    }

    private fun awaitPreview() {
        ui.waitForIdle()
        ui.waitUntil(25000) {
            !state.connected || (!state.settingBusy && state.preview in listOf(PreviewStatus.PLAYING, PreviewStatus.FAILED))
        }
        Log.i("WearLens", "Preview ${state.mode}, ${state.previewWidth}x${state.previewHeight}, ${state.preview}")
        assertEquals("Camera preview did not start", PreviewStatus.PLAYING, state.preview)
    }
}
