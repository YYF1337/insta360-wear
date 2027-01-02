package com.insta360wear.app

import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.insta360wear.app.core.camera.CameraControl
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.media.*
import com.insta360wear.app.core.protocol.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Read-only profile and cover verification. No file contents or identifying information are logged. */
class CameraCapabilitiesFieldTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val state get() = AppState.state.value
    private val args get() = InstrumentationRegistry.getArguments()

    @Test fun readSettings() {
        val model = requireNotNull(args.getString("model"))
        try {
            ui.runOnUiThread { CameraManager.connect() }
            ui.waitUntil(30000) { state.initialized || !state.connecting && !state.connected }
            assertTrue("Connection failed", state.initialized && state.wifi)
            assertEquals(model, state.shortName)
            assertFalse(state.recording || state.cameraBusy)
            val media = requireNotNull(CameraManager.media)
            val control = CameraControl(media.channel)
            runBlocking {
                val mode = requireNotNull(control.readMode())
                assertTrue(control.status()?.idle == true)
                assertTrue(state.profiled)
                val lens = requireNotNull(control.profiles()?.forLens(mode.dualLens))
                assertEquals(state.supportedModes, lens.modes.keys)
                assertEquals(state.activeSensor, mode.sensor)
                for ((key, options) in lens.modes) {
                    val snapshot = control.readProfile(key, options)
                    val choices = snapshot.choices
                    assertTrue(choices.all { (id, items) -> snapshot.values[id] in items })
                    if (key == ShootingMode.VIDEO) assertTrue(choices[CameraSettings.VIDEO_SIZE].orEmpty().size > 1)
                    Log.i("WearCaps", "$key fields=${choices.size}, resolutions=${choices[31]?.size}, interval=${choices[-4]?.size}")
                }
                if (args.getString("inspectProfile") == "true") {
                    val request = Proto.Writer().varintField(1, 3).toByteArray()
                    val body = media.channel.command(MessageCode.GET_CAMERA_PARAMS_JSON, request).getOrThrow().payload
                    checkNotNull(CameraProfiles.parse(body))
                    ui.activity.cacheDir.resolve("camera-parameters.bin").writeBytes(body)
                }
            }
            val names = args.getString("clips")?.split(",").orEmpty()
            if (names.isEmpty()) return
            ui.runOnUiThread { CameraManager.loadFiles() }
            ui.waitUntil(15000) { !state.filesLoading }
            for (name in names) {
                val clip = state.files.single { it.name == name }
                MediaPreview.evict(clip.uri)
                val started = SystemClock.elapsedRealtime()
                val cover = requireNotNull(runBlocking { MediaPreview.loadPhoto(clip.uri) })
                val elapsed = SystemClock.elapsedRealtime() - started
                assertSame(cover, MediaPreview.cached(clip.uri))
                assertTrue(cover.width in 1..330 && cover.height in 1..330)
                Log.i("WearCaps", "Cover ${cover.width}x${cover.height} in $elapsed ms, extra=${media.preferExtraThumbnail}")
            }
            assertTrue(runBlocking { control.status()?.idle } == true)
        } finally {
            ui.runOnUiThread { CameraManager.disconnect() }
        }
    }
}
