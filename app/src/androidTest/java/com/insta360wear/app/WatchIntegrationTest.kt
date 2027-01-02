package com.insta360wear.app

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.data.PreviewStatus
import com.insta360wear.app.core.data.SettingsPrefs
import com.insta360wear.app.core.i18n.trStatic
import com.insta360wear.app.core.media.*
import com.insta360wear.app.core.preview.CameraView
import com.insta360wear.app.core.protocol.MessageCode
import com.insta360wear.app.core.protocol.ShootingMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class WatchIntegrationTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val state get() = AppState.state.value
    private val cache get() = ui.activity.cacheDir

    @Test fun exportVideoAndPhotoCopies() {
        val dir = File(cache, "export-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val source = File(dir, "generated.mp4")
            SampleVideo.make(source)
            val originalSize = source.length()
            val meta = VideoEditor.info(source)
            assertTrue("Duration was ${meta.durationMs}", meta.durationMs in 2800..3200)
            assertEquals(640, meta.width)
            val cuts = listOf(VideoClip(source, 0, 1000), VideoClip(source, 1000, 2000))
            val output = runBlocking { VideoEditor.export(cuts, dir, mute = true) }
            assertTrue(VideoEditor.info(output).durationMs in 1800..3100)
            val fast = runBlocking { VideoEditor.export(listOf(VideoClip(source, 0, 3000)), dir, true, 2f, 90) }
            assertTrue(VideoEditor.info(fast).durationMs in 1350..1700)
            assertEquals(originalSize, source.length())
            val photo = File(dir, "sample.jpg")
            val generated = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
            photo.outputStream().use { generated.compress(Bitmap.CompressFormat.JPEG, 93, it) }
            val edited = runBlocking { PhotoEditor.export(photo, PhotoEdit(90, 1, 2), dir) }
            val result = requireNotNull(MediaPreview.decode(edited, 480))
            assertEquals(270, result.width)
            assertEquals(270, result.height)
            val color = result.getPixel(100, 100)
            assertTrue(kotlin.math.abs(Color.red(color) - Color.blue(color)) <= 3)
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun recoveryNeverRepeatsShutterAndKeepsUpdatedMode() {
        val old = SettingsPrefs.state.value
        LoopbackCamera(emptyList(), true).use { peer ->
            peer.rejectExtras = true
            try {
                ui.runOnUiThread {
                    SettingsPrefs.update { it.copy(timerSeconds = 0, autoReconnect = true) }
                    CameraManager.connectDirect("127.0.0.1", port = peer.port)
                }
                await("camera info fallback") { state.initialized && state.battery == 81 }
                ui.runOnUiThread { CameraManager.readSettings(modes = true) }
                await("settings") { !state.readingSettings && ShootingMode.LOOP in state.supportedModes }
                assertEquals(1, state.properties[13])
                assertEquals(1, state.switches[120])
                for (lens in listOf(1, 2, 3)) {
                    ui.runOnUiThread { CameraManager.selectLens(lens) }
                    await("lens $lens") { !state.settingBusy && state.activeSensor == lens && !state.readingSettings }
                    assertEquals(lens == 3, state.dualLens)
                }
                ui.runOnUiThread { CameraManager.readSettings(modes = true) }
                await("lens modes") { !state.readingSettings && ShootingMode.LOOP in state.supportedModes }
                ui.runOnUiThread { CameraManager.changeSetting(120, 0, false) }
                await("read back") { !state.settingBusy && state.switches[120] == 0 }
                ui.runOnUiThread { CameraManager.selectMode(ShootingMode.LOOP); CameraManager.shutter(ShootingMode.LOOP) }
                await("loop") { state.recording && peer.cameraState == 18 }
                peer.drop()
                await("reconnect") { peer.connections == 2 && state.initialized && state.recording }
                assertEquals(ShootingMode.LOOP, state.mode)
                assertEquals(1, peer.commands.count { it == 4 })
                ui.runOnUiThread { CameraManager.shutter() }
                await("stop loop") { !peer.capturing && !state.recording && !state.captureBusy }
                assertEquals(1, peer.commands.count { it == 5 })
            } finally {
                ui.runOnUiThread { CameraManager.disconnect(); SettingsPrefs.update { old } }
            }
        }
    }

    @Test fun cancelTimerAndRejectFailedPhoto() {
        val old = SettingsPrefs.state.value
        LoopbackCamera(emptyList(), false).use { peer ->
            try {
                ui.runOnUiThread {
                    SettingsPrefs.update { it.copy(timerSeconds = 3) }
                    CameraManager.connectDirect("127.0.0.1", port = peer.port)
                }
                await("connected") { state.initialized }
                ui.runOnUiThread { CameraManager.selectMode(ShootingMode.PHOTO); CameraManager.shutter() }
                await("countdown") { state.countdown == 3 }
                ui.runOnUiThread { CameraManager.setForeground(false) }
                assertEquals(0, state.countdown)
                assertFalse(peer.commands.contains(3))
                peer.failPhoto = true
                ui.runOnUiThread {
                    SettingsPrefs.update { it.copy(timerSeconds = 0) }
                    CameraManager.setForeground(true)
                    CameraManager.shutter()
                }
                await("rejected") { peer.commands.contains(3) && !state.captureBusy }
                assertEquals(0, peer.shots)
                assertEquals(1, peer.commands.count { it == 3 })
                assertEquals("Command not supported or camera busy", state.captureMessage)
                peer.cameraState = 100
                ui.runOnUiThread { CameraManager.refresh() }
                await("unknown state") { state.cameraBusy }
                ui.runOnUiThread { CameraManager.shutter() }
                assertEquals(1, peer.commands.count { it == 3 })
                peer.cameraState = 0
                ui.runOnUiThread { CameraManager.refresh() }
                await("back to idle") { !state.cameraBusy }
            } finally {
                ui.runOnUiThread { CameraManager.disconnect(); SettingsPrefs.update { old } }
            }
        }
    }

    @Test fun physicalButtonsDuringCountdownAndSettingsTakePrecedence() {
        val old = SettingsPrefs.state.value
        LoopbackCamera(emptyList(), true).use { peer ->
            peer.activeSensor = 2
            try {
                ui.runOnUiThread {
                    SettingsPrefs.update { it.copy(timerSeconds = 3) }
                    CameraManager.connectDirect("127.0.0.1", port = peer.port)
                }
                await("connected") { state.initialized }
                ui.runOnUiThread { CameraManager.selectMode(ShootingMode.PHOTO); CameraManager.shutter() }
                await("countdown") { state.countdown > 0 }
                peer.cameraState = ShootingMode.VIDEO.status
                await("physical recording") { state.countdown == 0 && state.recording && !state.captureBusy }
                assertEquals(ShootingMode.VIDEO, state.mode)
                assertEquals(0, peer.shots)
                peer.cameraState = ShootingMode.TIMELAPSE.status
                ui.runOnUiThread { CameraManager.shutter() }
                await("recording changed") { !state.captureBusy && state.mode == ShootingMode.TIMELAPSE }
                peer.cameraState = 0
                ui.runOnUiThread { CameraManager.shutter() }
                await("physical stop") { !state.captureBusy && !state.recording }
                peer.cameraState = ShootingMode.LOOP.status
                ui.runOnUiThread { CameraManager.selectLens(3) }
                await("lens locked") { !state.settingBusy && state.recording }
                assertEquals(2, state.activeSensor)
                assertFalse(peer.commands.contains(MessageCode.SET_ACTIVE_SENSOR))
                peer.cameraState = 0
                ui.runOnUiThread { CameraManager.refresh() }
                await("idle") { !state.recording }
                peer.rejectStatus = true
                ui.runOnUiThread {
                    SettingsPrefs.update { it.copy(timerSeconds = 0) }
                    CameraManager.selectMode(ShootingMode.VIDEO)
                    CameraManager.shutter()
                }
                await("rejected status") { !state.captureBusy && state.captureMessage == "Command not supported or camera busy" }
                peer.rejectStatus = false
                peer.activeSensor = 1
                ui.runOnUiThread { CameraManager.shutter() }
                await("physical lens") { !state.captureBusy && state.activeSensor == 1 }
                assertFalse(peer.commands.any { it in 3..5 || it in 22..23 })
            } finally {
                ui.runOnUiThread { CameraManager.disconnect(); SettingsPrefs.update { old } }
            }
        }
    }

    @Test fun sameLensPresetChangeInvalidatesCountdownAndDoesNotOverwriteTheBodyMode() {
        val old = SettingsPrefs.state.value
        LoopbackCamera(emptyList(), true).use { peer ->
            peer.activeSensor = 2
            try {
                ui.runOnUiThread {
                    SettingsPrefs.update { it.copy(timerSeconds = 3) }
                    CameraManager.connectDirect("127.0.0.1", port = peer.port)
                }
                await("connected") { state.initialized }
                ui.runOnUiThread { CameraManager.selectMode(ShootingMode.PHOTO); CameraManager.shutter() }
                await("countdown") { state.countdown > 0 }
                peer.selectOnBody(ShootingMode.HDR_VIDEO)
                await("changed") { !state.captureBusy && state.countdown == 0 && state.mode == ShootingMode.HDR_VIDEO }
                assertEquals(2, state.activeSensor)
                assertEquals(ShootingMode.HDR_VIDEO, peer.selectedMode)
                assertFalse(peer.commands.any { it in 3..5 || it in 22..23 || it == MessageCode.SET_OPTIONS })
                peer.selectOnBody(ShootingMode.NIGHT)
                ui.runOnUiThread { CameraManager.refresh() }
                await("manual refresh") { state.mode == ShootingMode.NIGHT }
                assertEquals(ShootingMode.NIGHT, peer.selectedMode)
            } finally {
                ui.runOnUiThread { CameraManager.disconnect(); SettingsPrefs.update { old } }
            }
        }
    }

    @Test fun delayedPhotoRechecksStorageAndPresetAndAcceptsOnlyOneSimulatedShutter() {
        val old = SettingsPrefs.state.value
        val profile = """{"FisheyesTest":{"photo_sub_mode":["PHOTO_SINGLE"],"video_sub_mode":["VIDEO_NORMAL"],
            "PHOTO_SINGLE":{"support_attrs":["photography_self_timer"],
                "photography_self_timer":{"list":{"default":["0","3","5"]}}},"VIDEO_NORMAL":{}}}"""
        LoopbackCamera(emptyList(), false, profile.toByteArray()).use { peer ->
            peer.selectOnBody(ShootingMode.PHOTO)
            peer.timer = 5
            try {
                ui.runOnUiThread {
                    SettingsPrefs.update { it.copy(timerSeconds = 3) }
                    CameraManager.connectDirect("127.0.0.1", port = peer.port)
                }
                await("connected") { state.profiled && state.initialized }
                ui.runOnUiThread { CameraManager.readSettings() }
                await("read timer") { state.cameraTimer == 5 && !state.readingSettings }
                ui.runOnUiThread { CameraManager.shutter() }
                await("countdown") { state.countdown == 3 }
                peer.cardState = 2
                await("card full") { state.cardError == "Card full" && state.countdown == 0 && !state.captureBusy }
                peer.cardState = 1
                ui.runOnUiThread { CameraManager.refresh() }
                await("missing card") { state.cardError == "No card" }
                assertNull(state.remainingPictures)
                assertNull(state.remainingSeconds)
                peer.cardState = 0
                ui.runOnUiThread { CameraManager.refresh() }
                await("card replaced") { state.cardError == null && state.remainingPictures == 1240 }
                ui.runOnUiThread { CameraManager.shutter() }
                await("countdown again") { state.countdown == 3 }
                peer.timer = 3
                await("changed timer") { state.cameraTimer == 3 && !state.captureBusy && state.countdown == 0 }
                assertEquals(0, peer.shots)
                ui.runOnUiThread {
                    SettingsPrefs.update { it.copy(timerSeconds = 0) }
                    CameraManager.shutter()
                }
                await("camera delay") { peer.shots == 1 && state.captureBusy }
                ui.runOnUiThread { CameraManager.cancelCountdown(); CameraManager.shutter() }
                assertTrue(state.captureBusy)
                await("acknowledged") { !state.captureBusy }
                assertEquals("Shutter sent. Check the album.", state.captureMessage)
                assertEquals(1, peer.commands.count { it == MessageCode.TAKE_PICTURE })
            } finally {
                ui.runOnUiThread { CameraManager.disconnect(); SettingsPrefs.update { old } }
            }
        }
    }

    @Test fun singleLensPhotoPreviewRestoresTheOriginalModeOnExit() {
        val profile = """{"FisheyesTest":{"photo_sub_mode":["PHOTO_SINGLE"],"video_sub_mode":["VIDEO_NORMAL"],
            "PHOTO_SINGLE":{},"VIDEO_NORMAL":{}}}""".toByteArray()
        val source = File.createTempFile("preview-", ".mp4", cache)
        val packets = try { SampleVideo.make(source, 320, 320) } finally { source.delete() }
        LoopbackCamera(packets, true, profile).use { peer ->
            peer.activeSensor = 2
            try {
                ui.runOnUiThread { CameraManager.connectDirect("127.0.0.1", port = peer.port) }
                await("connected") { state.initialized && state.profiled }
                repeat(2) { n ->
                    ui.onNodeWithContentDescription(trStatic("Capture")).performClick()
                    await("initial video") { state.preview == PreviewStatus.PLAYING }
                    assertEquals(ShootingMode.VIDEO, state.mode)
                    ui.onNodeWithText(trStatic("Photo")).performClick()
                    await("photo preview") { !state.settingBusy && peer.selectedMode == ShootingMode.PHOTO &&
                        state.mode == ShootingMode.PHOTO && state.preview == PreviewStatus.PLAYING }
                    if (n == 0) {
                        ui.onNodeWithText(trStatic("Video")).performClick()
                        await("video preview") { !state.settingBusy && peer.selectedMode == ShootingMode.VIDEO &&
                            state.mode == ShootingMode.VIDEO && state.preview == PreviewStatus.PLAYING }
                    }
                    ui.onNodeWithContentDescription(trStatic("Back")).performClick()
                    await("restored on exit") { state.preview == PreviewStatus.OFF &&
                        peer.selectedMode == ShootingMode.VIDEO && state.mode == ShootingMode.VIDEO }
                }
                assertFalse(peer.commands.any { it in 3..5 || it in 22..23 })
            } finally { ui.runOnUiThread { CameraManager.disconnect() } }
        }
    }

    @Test fun fullSizeHevcPreviewResumesAfterMultipleScreenChanges() {
        val assets = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.assets
        val stream = assets.open("dual.hevc").use { it.readBytes() }
        val units = com.insta360wear.app.core.preview.VideoBitstream.split(stream)
        val packets = mutableListOf<ByteArray>()
        for (unit in units) {
            if (packets.isEmpty() || (unit[0].toInt() shr 1 and 63) == 35) packets.add(byteArrayOf())
            packets[packets.lastIndex] += com.insta360wear.app.core.preview.VideoBitstream.annexB(unit)
        }
        assertEquals(24, packets.size)
        val old = SettingsPrefs.state.value
        LoopbackCamera(packets, true).use { peer ->
            try {
                ui.runOnUiThread {
                    SettingsPrefs.update { it.copy(panoramicPreview = true, haptics = false) }
                    CameraManager.connectDirect("127.0.0.1", port = peer.port)
                }
                await("connection") { state.initialized }
                repeat(3) { cycle ->
                    ui.onNodeWithContentDescription(trStatic("Capture")).performClick()
                    ui.waitForIdle()
                    await("HEVC $cycle") { state.preview == PreviewStatus.PLAYING }
                    assertEquals(1920, state.previewWidth)
                    assertEquals(960, state.previewHeight)
                    val a = brightness()
                    ui.onNodeWithContentDescription(trStatic("Flip lens")).performClick()
                    ui.waitForIdle()
                    val b = brightness()
                    assertTrue("Cycle $cycle front / rear were $a / $b", b > a + 60)
                    if (cycle == 0) {
                        val directory = File(cache, "frame-${System.nanoTime()}").apply { check(mkdirs()) }
                        try {
                            val view = ui.runOnUiThread { requireNotNull(camera(ui.activity.window.decorView)) }
                            val file = runBlocking { FrameGrab.save(view, directory) }
                            val copy = requireNotNull(MediaPreview.decode(file, 480))
                            val value = Color.red(copy.getPixel(copy.width / 2, copy.height / 2))
                            assertTrue(kotlin.math.abs(value - b) < 16)
                        } finally {
                            directory.listFiles()?.forEach { it.delete() }
                            directory.delete()
                        }
                    }
                    ui.onNodeWithContentDescription(trStatic("Back")).performClick()
                    ui.waitForIdle()
                    await("released $cycle") { state.preview == PreviewStatus.OFF }
                }
            } finally {
                ui.runOnUiThread { CameraManager.disconnect(); SettingsPrefs.update { old } }
            }
        }
    }

    @Test fun fittedPreviewMetersExcludeLetterboxAndStayOutOfFrameGrabs() {
        val dir = File(cache, "meter-${System.nanoTime()}").apply { check(mkdirs()) }
        val old = SettingsPrefs.state.value
        try {
            val frames = SampleVideo.make(File(dir, "meter.mp4"), 576, 320) { yuv, _ ->
                for (y in 0 until 320) {
                    yuv.fill((45 + y / 4).toByte(), y * 576, y * 576 + 288)
                    yuv.fill(235.toByte(), y * 576 + 288, y * 576 + 576)
                }
            }
            LoopbackCamera(frames, false).use { peer ->
                ui.runOnUiThread {
                    SettingsPrefs.update { it.copy(haptics = false, histogram = true, zebra = true, levelGauge = false,
                        gridOverlay = true, timerSeconds = 0) }
                    CameraManager.connectDirect("127.0.0.1", port = peer.port)
                }
                await("meter camera") { state.initialized && state.battery == 81 }
                ui.onNodeWithContentDescription(trStatic("Capture")).performClick()
                await("meter frame") { state.preview == PreviewStatus.PLAYING }
                ui.waitUntil(12000) { ui.onAllNodesWithContentDescription(trStatic("Zebra stripes")).fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithContentDescription(trStatic("Histogram")).assertIsDisplayed()
                ui.waitUntil(6000) { ui.onAllNodesWithText("50%").fetchSemanticsNodes().isNotEmpty() }
                val surface = ui.runOnUiThread { requireNotNull(camera(ui.activity.window.decorView)) }
                val copy = runBlocking { FrameGrab.save(surface, dir) }
                val saved = requireNotNull(MediaPreview.decode(copy, 512))
                assertEquals(1.8, saved.width.toDouble() / saved.height, .02)
                assertTrue(Color.red(saved.getPixel(saved.width * 3 / 4, 1)) > 225)
                assertTrue(Color.red(saved.getPixel(saved.width * 3 / 4, saved.height - 2)) > 225)
                for (y in 44..56) {
                    val pixel = saved.getPixel(saved.width * 3 / 4, y * saved.height / 100)
                    assertTrue(Color.red(pixel) > 235 && Color.blue(pixel) > 235 && Color.green(pixel) > 235)
                }
                saved.recycle()
                val registry = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                val automation = registry.uiAutomation
                val expected = ui.activity.packageName
                ui.waitUntil(6000) { automation.rootInActiveWindow?.packageName?.toString() == expected }
                val picture = requireNotNull(automation.takeScreenshot())
                var warning = 0
                for (x in picture.width * 2 / 3 until picture.width * 5 / 6) for (y in picture.height * 2 / 5 until picture.height * 3 / 5) {
                    val pixel = picture.getPixel(x, y)
                    if (Color.red(pixel) > Color.green(pixel) + 55) warning++
                }
                assertTrue("No high-luminance stripes on screen", warning > 25)
                if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("screenshots") == "true") {
                    File(cache, "check-meter.png").outputStream().use { check(picture.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                }
                picture.recycle()
                val live = ui.onNodeWithContentDescription(trStatic("Hide controls"))
                live.performTouchInput { click() }
                ui.waitUntil(6000) { ui.onAllNodesWithContentDescription(trStatic("Show controls")).fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithContentDescription(trStatic("Shutter")).assertDoesNotExist()
                val clear = ui.onNodeWithContentDescription(trStatic("Show controls"))
                clear.performTouchInput {
                    pinch(start0 = center.copy(x = width * .40f), end0 = center.copy(x = width * .15f),
                        start1 = center.copy(x = width * .60f), end1 = center.copy(x = width * .85f), durationMillis = 450)
                }
                clear.performTouchInput { swipe(centerLeft, centerRight, 400) }
                val dark = brightness()
                repeat(3) { clear.performTouchInput { swipe(centerRight, centerLeft, 400) } }
                val light = brightness()
                assertTrue("Expected movement across both halves: $dark, $light", dark < 140 && light > 235)
                clear.performTouchInput { doubleClick() }
                ui.waitUntil(6000) { ui.onAllNodesWithText("50%").fetchSemanticsNodes().isNotEmpty() }
                clear.performTouchInput { click() }
                ui.waitUntil(6000) { ui.onAllNodesWithContentDescription(trStatic("Shutter")).fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithContentDescription(trStatic("Shutter")).assertIsDisplayed()
                assertEquals(0, peer.shots)
                assertFalse(peer.capturing)
                ui.onNodeWithContentDescription(trStatic("Back")).performClick()
                await("meter stopped") { state.preview == PreviewStatus.OFF }
            }
        } finally {
            ui.runOnUiThread { CameraManager.disconnect(); SettingsPrefs.update { old } }
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun dualLensRemoteAndCapture() = checkCamera(dual = true)
    @Test fun singleLensRemoteAndCapture() = checkCamera(dual = false)

    private fun checkCamera(dual: Boolean) {
        val source = File.createTempFile("sample-", ".mp4", cache)
        val frames = try { SampleVideo.make(source, if (dual) 640 else 576, 320) } finally { source.delete() }
        LoopbackCamera(frames, dual).use { peer ->
            val old = SettingsPrefs.state.value
            try {
                ui.runOnUiThread {
                    SettingsPrefs.update { it.copy(timerSeconds = 0, haptics = false, panoramicPreview = true) }
                    CameraManager.connectDirect("127.0.0.1", port = peer.port)
                }
                await("established") { state.wifi && state.battery == 81 }
                ui.onNodeWithContentDescription(trStatic("Capture")).performClick()
                ui.waitForIdle()
                ui.onNodeWithContentDescription(trStatic("Settings")).assertIsDisplayed()
                await("first video") { state.preview == PreviewStatus.PLAYING }
                assertEquals(dual, state.dualLens)
                assertEquals(if (dual) 640 else 576, state.previewWidth)
                if (dual) {
                    val first = brightness()
                    ui.onNodeWithContentDescription(trStatic("Flip lens")).performClick()
                    ui.waitForIdle()
                    SystemClock.sleep(550)
                    val second = brightness()
                    assertTrue("Lens averages were $first / $second", second > first + 45)
                } else {
                    assertFalse("Single lens preview should not change mode", peer.commands.contains(7))
                }
                ui.onNodeWithText(trStatic("Photo")).performClick()
                ui.onNodeWithContentDescription(trStatic("Shutter")).performClick()
                await("saved") { peer.shots == 1 && !state.captureBusy && state.preview == PreviewStatus.PLAYING }
                assertEquals("Photo captured", state.captureMessage)
                ui.runOnUiThread { CameraManager.selectMode(ShootingMode.VIDEO); CameraManager.shutter(); CameraManager.shutter() }
                await("recording") { state.recording && peer.capturing && !state.captureBusy }
                assertEquals(1, peer.commands.count { it == 4 })
                ui.runOnUiThread { CameraManager.shutter() }
                await("stopped") { !state.recording && !peer.capturing && !state.captureBusy }
                ui.runOnUiThread { CameraManager.loadFiles() }
                await("first page") { state.files.size == 50 && state.filesHaveMore }
                ui.runOnUiThread { CameraManager.loadFiles(more = true) }
                await("second page") { state.files.size == 64 && !state.filesHaveMore }
                ui.onNodeWithContentDescription(trStatic("Back")).performClick()
                await("remote closed") { state.preview == PreviewStatus.OFF }
                assertTrue(peer.commands.contains(2))
            } finally {
                ui.runOnUiThread {
                    CameraManager.disconnect()
                    SettingsPrefs.update { old }
                }
            }
        }
    }

    private fun await(label: String, condition: () -> Boolean) {
        val limit = SystemClock.elapsedRealtime() + 18000
        while (!condition()) {
            if (SystemClock.elapsedRealtime() >= limit) fail("$label timed out: ${state.message}, ${state.preview}, ${state.previewError}, ${state.captureMessage}")
            ui.mainClock.advanceTimeByFrame()
            SystemClock.sleep(50)
        }
    }

    private fun camera(v: View): CameraView? {
        if (v is CameraView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) camera(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun brightness(): Int {
        SystemClock.sleep(350)
        val done = CountDownLatch(1)
        val result = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        var code = -1
        ui.runOnUiThread {
            val preview = requireNotNull(camera(ui.activity.window.decorView))
            PixelCopy.request(preview, result, { code = it; done.countDown() }, Handler(Looper.getMainLooper()))
        }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(PixelCopy.SUCCESS, code)
        return (8 until 24).map { Color.red(result.getPixel(16, it)) }.average().toInt()
    }
}
