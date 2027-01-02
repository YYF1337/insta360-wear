package com.insta360wear.app

import android.media.MediaPlayer
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.insta360wear.app.core.camera.CameraControl
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.media.*
import com.insta360wear.app.core.preview.CameraView
import com.insta360wear.app.core.preview.Viewport
import com.insta360wear.app.core.protocol.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.net.HttpURLConnection
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Optional read-only checks. No scan, shutter, file modification, setting changes or preview mode switch. */
class CameraFieldTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val state get() = AppState.state.value
    private fun report(message: String) = Log.i("WearField", message)
    private val args get() = InstrumentationRegistry.getArguments()

    @Test fun checkConnectedCamera() {
        val cameraModel = requireNotNull(args.getString("model")) { "Supply the expected camera model" }
        val name = args.getString("clip")
        try {
            ui.runOnUiThread { CameraManager.connect() }
            ui.waitUntil(30000) { state.initialized || !state.connecting && !state.connected }
            assertTrue("Connection failed", state.initialized && state.wifi)
            assertEquals(cameraModel, state.shortName)
            assertFalse(state.recording || state.cameraBusy)
            report("Ready, battery=${state.battery}, card=${state.cardState}, mode=${state.mode}, Wi-Fi channel=${state.wifiChannel}")
            val media = requireNotNull(CameraManager.media)
            val control = CameraControl(media.channel)
            runBlocking {
                val mode = control.readMode()
                report("Mode fields=$mode, status=${control.status()}")
                report("Switches=${control.switches()}, settings=${control.properties(state.mode)}")
                fun shape(payload: ByteArray) = Proto.decodeFields(payload).joinToString { field ->
                    if (field.wireType != 2) "${field.number}=${field.longValue}"
                    else if (field.number != 2) "${field.number}:${field.bytes.size}b" else
                        Proto.decodeFields(field.bytes).joinToString(prefix = "opts{", postfix = "}") {
                            if (it.wireType == 0) "${it.number}=${it.longValue}" else "${it.number}:${it.wireType}"
                        }
                }
                for (id in listOf(120, 121, 55, 106, 157, 9, 10)) {
                    val reply = media.channel.command(8, CameraMessages.buildGetOptions(intArrayOf(id)))
                    report("option $id: " + (reply.getOrNull()?.payload?.let { shape(it) } ?: "rejected"))
                }
                val modes = mutableListOf<ShootingMode>()
                for (candidate in ShootingMode.entries) {
                    val fields = CameraSettings.common(candidate)
                    val response = media.channel.command(10, CameraCommands.getPhotography(candidate.function, fields), 2000)
                    val payload = response.getOrNull()?.payload
                    report("$candidate: " + (payload?.let { shape(it) } ?: "rejected"))
                    if (payload != null && CameraSettings.matchesFunction(payload, candidate) &&
                        CameraSettings.readProperties(payload, candidate).isNotEmpty()) modes += candidate
                }
                report("Responded to mode queries: $modes")
                val info = control.options(intArrayOf(OptionType.REMAINING_PICTURES, OptionType.REMAINING_CAPTURE_TIME))
                report("Capacity fields: ${info.numbers.filterKeys { it == 9 || it == 10 }}")
            }
            if (name == null) return
            ui.runOnUiThread { CameraManager.loadFiles() }
            ui.waitUntil(15000) { !state.filesLoading }
            report("Files: ${state.files.size}/${state.filesTotal}")
            val clip = state.files.single { it.name == name }
            val mini = runBlocking {
                media.channel.command(MessageCode.GET_MINI_THUMBNAIL, CameraCommands.thumbnail(clip.uri), 3500)
            }
            val bytes = mini.getOrNull()?.payload.orEmptyArray()
            val jpeg = bytes.indices.firstOrNull { it + 1 < bytes.size && bytes[it].toInt() == -1 && bytes[it + 1].toInt() == -40 }
            report("Thumbnail status=${mini.isSuccess} size=${bytes.size} jpegOffset=$jpeg code=${mini.exceptionOrNull()?.message}")
            val requestCount = AtomicInteger()
            val counting = CameraHttp(media.http.url(clip.uri).host, openConnection = {
                requestCount.incrementAndGet()
                it.openConnection() as HttpURLConnection
            })
            val surfaceReady = CountDownLatch(1)
            var output: Surface? = null
            var ratio by mutableFloatStateOf(16f / 9)
            ui.runOnUiThread {
                ui.activity.setContent {
                    AndroidView(factory = { ctx ->
                        CameraView(ctx, attach = { output = it; surfaceReady.countDown() }, fallback = { surfaceReady.countDown() })
                    }, update = { it.update(Viewport(ratio = ratio)) }, modifier = Modifier.fillMaxSize())
                }
            }
            ui.waitForIdle()
            ui.waitUntil(12000) { surfaceReady.count == 0L }
            val source = CameraVideoSource(counting, clip.uri)
            val player = MediaPlayer()
            val done = CountDownLatch(1)
            val started = SystemClock.elapsedRealtime()
            var first = 0L
            var ok = false
            try {
                player.setSurface(requireNotNull(output))
                player.setVolume(0f, 0f)
                player.setOnInfoListener { _, code, _ ->
                    if (code == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                        first = SystemClock.elapsedRealtime()
                        report("First video frame in ${first - started} ms, requests=${requestCount.get()}")
                    }
                    false
                }
                player.setOnErrorListener { _, what, extra -> report("Player error $what, $extra"); done.countDown(); true }
                player.setOnCompletionListener { ok = true; done.countDown() }
                player.setDataSource(source)
                player.prepare()
                ratio = player.videoWidth.toFloat() / player.videoHeight.coerceAtLeast(1)
                report("Ready in ${SystemClock.elapsedRealtime() - started} ms, ${player.videoWidth}x${player.videoHeight}, duration=${player.duration} ms")
                player.start()
                assertTrue(done.await(60, TimeUnit.SECONDS))
                val now = SystemClock.elapsedRealtime()
                report("Complete=$ok, elapsed=${now - started} ms, playback=${now - first} ms, requests=${requestCount.get()}")
                assertTrue(ok && first > 0)
            } finally {
                source.close()
                player.release()
            }
        } finally {
            ui.runOnUiThread { CameraManager.disconnect() }
        }
    }

    private fun ByteArray?.orEmptyArray(): ByteArray = this ?: byteArrayOf()
}
