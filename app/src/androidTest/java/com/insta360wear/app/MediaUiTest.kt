package com.insta360wear.app

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.insta360wear.app.core.i18n.LocalIsZh
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.media.LocalWork
import com.insta360wear.app.core.media.LocalLibrary
import com.insta360wear.app.core.media.DownloadIndex
import com.insta360wear.app.core.media.VideoEditor
import com.insta360wear.app.core.media.FrameGrab
import com.insta360wear.app.core.media.MediaPreview
import com.insta360wear.app.core.media.PhotoCover
import com.insta360wear.app.core.protocol.MessageCode
import kotlinx.coroutines.runBlocking
import com.insta360wear.app.core.preview.Layout360
import com.insta360wear.app.core.preview.Reframe
import com.insta360wear.app.ui.screens.*
import com.insta360wear.app.ui.theme.Insta360WearTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class MediaUiTest {
    @Test fun twoLensDetailCreatesASwappedCopyAndEntersProjection() {
        val dir = File(ui.activity.cacheDir, "dual-watch-${System.nanoTime()}").apply { check(mkdirs()) }
        val baseline = LocalLibrary.directory.listFiles().orEmpty().map { it.name }.toSet()
        var output: File? = null
        try {
            fun lens(side: String, gray: Int): AlbumItem.Local {
                val file = File(dir, "VID_20261216_112233_${side}_016.insv")
                SampleVideo.make(file, 320, 320) { data, _ -> data.fill(gray.toByte(), 0, 320 * 320) }
                return AlbumItem.Local(LocalWork(file, file.length(), file.lastModified(), false))
            }
            val first = lens("00", 46)
            val rear = lens("10", 177)
            var selected by mutableStateOf(first)
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides true) {
                        Insta360WearTheme(true) {
                            androidx.compose.runtime.key(selected) {
                                AlbumDetail(selected, {}, {}, {}, false, pairedLens = if (selected == first) rear else null,
                                    onLocalCopy = { name -> selected = AlbumItem.Local(LocalLibrary.state.value.works.single { it.name == name }) })
                            }
                        }
                    }
                }
            }
            ui.onNodeWithText("视频轨道").performScrollTo().performClick()
            ui.waitUntil(15000) { ui.onAllNodesWithText("生成双鱼眼副本").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("交换左右镜头").performScrollTo().performClick()
            ui.onNodeWithText("生成双鱼眼副本").performScrollTo().performClick()
            ui.waitUntil(60000) { !LocalLibrary.state.value.processing && LocalLibrary.state.value.message.isNotEmpty() }
            val message = LocalLibrary.state.value.message
            assertTrue(message, message.startsWith("Saved to DUAL_"))
            val name = message.removePrefix("Saved to ")
            assertFalse(name in baseline)
            val copy = File(LocalLibrary.directory, name)
            output = copy
            ui.waitUntil(10000) { ui.onAllNodesWithText("打开已保存的副本").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("打开已保存的副本").performClick()
            ui.waitUntil(12000) { ui.onAllNodesWithText("360°").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("360°").performClick()
            ui.onNodeWithText("双鱼眼").performScrollTo().performClick()
            ui.waitForIdle()
            assertEquals(copy, selected.work.file)
            val reader = android.media.MediaMetadataRetriever()
            try {
                reader.setDataSource(copy.path)
                val frame = requireNotNull(reader.getFrameAtTime(1000000L))
                assertTrue(android.graphics.Color.red(frame.getPixel(100, 120)) > android.graphics.Color.red(frame.getPixel(500, 120)) + 70)
            } finally { reader.release() }
        } finally {
            ui.runOnUiThread { ui.activity.setContent {} }
            output?.delete()
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
            ui.runOnUiThread { LocalLibrary.refresh() }
        }
    }

    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun editorShowsRotationAndSilentSpeedOnlyWhenPlaying() {
        val dir = File(ui.activity.cacheDir, "rate-${System.nanoTime()}").apply { check(mkdirs()) }
        val file = File(dir, "movie.mp4")
        try {
            SampleVideo.make(file, 320, 180)
            val item = AlbumItem.Local(LocalWork(file, file.length(), file.lastModified(), false))
            val head = Playhead()
            var turn by mutableIntStateOf(90)
            var rate by mutableFloatStateOf(2f)
            var silence by mutableStateOf(false)
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides false) {
                        Insta360WearTheme(true) {
                            VideoPlayer(item, Modifier.fillMaxSize(), head, Reframe(), {}, editing = true,
                                turn = turn, speed = rate, silent = silence)
                        }
                    }
                }
            }
            ui.waitUntil(8000) { head.ready && head.screen != null && head.ratio > 1.5f }
            ui.onNodeWithText("Muted").assertIsDisplayed()
            ui.onNodeWithText("Unmute").assertDoesNotExist()
            fun contrast(): Int {
                ui.waitForIdle()
                android.os.SystemClock.sleep(550)
                val jpg = runBlocking { FrameGrab.save(requireNotNull(head.screen), dir) }
                val frame = requireNotNull(android.graphics.BitmapFactory.decodeFile(jpg.path))
                assertTrue(frame.height > frame.width)
                val a = android.graphics.Color.red(frame.getPixel(frame.width / 2, frame.height / 4))
                val b = android.graphics.Color.red(frame.getPixel(frame.width / 2, frame.height * 3 / 4))
                frame.recycle()
                return b - a
            }
            assertTrue("Clockwise", contrast() > 75)
            ui.runOnUiThread { turn = 270; rate = .5f }
            assertTrue("Counterclockwise", contrast() < -75)
            assertEquals(0L, head.position)
            assertFalse(head.playing)
            ui.runOnUiThread { rate = 2f; turn = 0 }
            ui.onNodeWithContentDescription("Play").performClick()
            ui.waitUntil(5000) { head.playing && head.position > 60L }
            val started = android.os.SystemClock.elapsedRealtime()
            val first = head.position
            ui.waitUntil(5000) { head.position >= first + 1400 }
            val elapsed = android.os.SystemClock.elapsedRealtime() - started
            assertTrue("Expected 2x, playback took $elapsed ms", elapsed < 1150)
            ui.waitUntil(6000) { !head.playing }
            ui.runOnUiThread { rate = 1f; silence = true }
            ui.onNodeWithText("Muted").assertExists()
            ui.runOnUiThread { silence = false }
            ui.onNodeWithText("Unmute").assertIsDisplayed()
            assertFalse(head.playing)
        } finally {
            ui.runOnUiThread { ui.activity.setContent {} }
            dir.listFiles().orEmpty().forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun playSeekAndEditPanorama() {
        val source = File.createTempFile("play-", ".mp4", ui.activity.cacheDir)
        try {
            SampleVideo.make(source)
            val item = AlbumItem.Local(LocalWork(source, source.length(), source.lastModified(), false))
            val timeline = Playhead()
            var plan by mutableStateOf(Reframe())
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides false) {
                        Insta360WearTheme(darkTheme = false) {
                            Column(Modifier.fillMaxSize()) {
                                VideoPlayer(item, Modifier.fillMaxWidth().height(174.dp), timeline,
                                    plan, { plan = it }, editing = true)
                                FrameControls(plan, { plan = it }, timeline, editor = true)
                            }
                        }
                    }
                }
            }
            ui.waitUntil(15000) { timeline.ratio > 0f }
            ui.waitForIdle()
            assertEquals(2f, timeline.ratio, .01f)
            ui.onNodeWithText("Dual fisheye").performClick()
            ui.waitForIdle()
            assertEquals(Layout360.FISHEYE, plan.layout)
            ui.onNodeWithText("Add keyframe").performClick()
            ui.runOnUiThread { timeline.seek(2100) }
            ui.waitForIdle()
            ui.onNodeWithText("Flip lens").performClick()
            ui.onNodeWithText("Add keyframe").performClick()
            assertEquals(2, plan.keys.size)
            ui.runOnUiThread { timeline.seek(100) }
            ui.onNodeWithContentDescription("Play").performClick()
            ui.waitUntil(5000) { timeline.playing && timeline.position > 650 }
            assertFalse(timeline.fallback)
            ui.runOnUiThread { ui.activity.setContent { } }
            ui.waitForIdle()
            assertFalse(timeline.playing)
        } finally { source.delete() }
    }

    @Test fun gridFetchesOnlyAnEmbeddedCoverThenUsesVerifiedLocalPhotoWithoutNetwork() {
        val name = "fixture-cover-${System.nanoTime()}.jpg"
        val path = "/DCIM/$name"
        val file = File(LocalLibrary.directory, name)
        check(!file.exists())
        val bitmap = android.graphics.Bitmap.createBitmap(480, 240, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.DKGRAY)
        val stream = java.io.ByteArrayOutputStream()
        check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, stream))
        bitmap.recycle()
        val block = 40 + 320 * 160 * 3 / 2
        val data = java.nio.ByteBuffer.allocate(2 * 1024 * 1024).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put(stream.toByteArray())
            position(capacity() - block - 78)
            putInt(1).putInt(block).putInt(1).putInt(0).putInt(320).putInt(160)
            position(position() + 16)
            put(ByteArray(320 * 160) { 192.toByte() })
            put(ByteArray(320 * 80) { 128.toByte() })
            put(0).put(2).putInt(block)
            position(capacity() - 40)
            putInt(block + 78).putInt(3).put("8db42d694ccc418790edff439fe026bf".toByteArray())
        }.array()
        try {
            LoopbackMedia(data).use { http ->
                LoopbackCamera(emptyList(), true).use { camera ->
                    camera.catalog = listOf(path)
                    camera.testSerial = "fixture-${System.nanoTime()}"
                    ui.runOnUiThread { CameraManager.connectDirect("127.0.0.1", http.port, camera.port) }
                    ui.waitUntil(12000) { AppState.state.value.initialized }
                    ui.runOnUiThread { CameraManager.loadFiles() }
                    ui.waitUntil(12000) { AppState.state.value.files.singleOrNull()?.uri == path }
                    val tile = requireNotNull(runBlocking { MediaPreview.loadPhoto(path) })
                    assertEquals(220 to 110, tile.width to tile.height)
                    assertTrue(android.graphics.Color.red(tile.getPixel(4, 4)) in 184..200)
                    assertTrue(camera.commands.containsAll(listOf(MessageCode.GET_MINI_THUMBNAIL, MessageCode.GET_FILE_EXTRA)))
                    assertEquals(3, http.paths.size)
                    assertEquals(PhotoCover.PREFIX + 4096L + block, http.ranges.sumOf { it.last - it.first + 1 })
                    assertTrue(http.heads.isEmpty() && !file.exists())
                    ui.runOnUiThread { CameraManager.downloadFiles(listOf(path)) }
                    ui.waitUntil(15000) { path in AppState.state.value.downloaded &&
                        LocalLibrary.state.value.works.any { it.file == file } }
                    assertArrayEquals(data, file.readBytes())
                    MediaPreview.clear()
                    val requests = http.paths.size
                    val commands = camera.commands.count { it == MessageCode.GET_MINI_THUMBNAIL }
                    val local = requireNotNull(runBlocking { MediaPreview.loadPhoto(path) })
                    val original = requireNotNull(runBlocking { MediaPreview.loadPhoto(path, 1280) })
                    assertEquals(220 to 110, local.width to local.height)
                    assertEquals(480 to 240, original.width to original.height)
                    assertTrue(android.graphics.Color.red(original.getPixel(4, 4)) in 55..72)
                    assertEquals(requests, http.paths.size)
                    assertEquals(commands, camera.commands.count { it == MessageCode.GET_MINI_THUMBNAIL })
                    LocalLibrary.downloadIndex.forget(DownloadIndex.identity(AppState.state.value), listOf(path))
                }
            }
        } finally {
            ui.runOnUiThread { CameraManager.disconnect() }
            if (file.isFile && file.readBytes().contentEquals(data)) file.delete()
            ui.runOnUiThread { LocalLibrary.refresh() }
        }
    }

    @Test fun remoteMoviePlaysOnCameraNetwork() {
        val source = File.createTempFile("remote-", ".mp4", ui.activity.cacheDir)
        try {
            val frames = SampleVideo.make(source)
            LoopbackMedia(source.readBytes()).use { http ->
                LoopbackCamera(frames, true).use { camera ->
                    ui.runOnUiThread { CameraManager.connectDirect("127.0.0.1", http.port, camera.port) }
                    ui.waitUntil(10000) { AppState.state.value.wifi }
                    ui.runOnUiThread { CameraManager.loadFiles() }
                    ui.waitUntil(10000) { AppState.state.value.files.size == 50 }
                    val item = AlbumItem.Remote(AppState.state.value.files.first())
                    val timeline = Playhead()
                    ui.runOnUiThread {
                        ui.activity.setContent {
                            CompositionLocalProvider(LocalIsZh provides false) {
                                Insta360WearTheme(darkTheme = true) {
                                    VideoPlayer(item, Modifier.fillMaxSize(), timeline, Reframe(), {})
                                }
                            }
                        }
                    }
                    ui.waitUntil(15000) { ui.onAllNodesWithContentDescription("Play").fetchSemanticsNodes().isNotEmpty() }
                    ui.onNodeWithContentDescription("Play").performClick()
                    ui.waitUntil(9000) { timeline.position > 600 }
                    assertTrue(http.requested.isNotEmpty())
                    ui.runOnUiThread { ui.activity.setContent { } }
                    ui.waitForIdle()
                    ui.runOnUiThread { CameraManager.disconnect() }
                }
            }
        } finally {
            ui.runOnUiThread { CameraManager.disconnect() }
            source.delete()
        }
    }

    @Test fun albumPairsOnlyTheMatchingProxyAndDownloadsTheOriginal() {
        val source = File.createTempFile("pair-", ".mp4", ui.activity.cacheDir)
        val number = (System.nanoTime() % 900000 + 100000).toString()
        val original = "/DCIM/VID_20260305_234512_00_$number.mp4"
        val proxy = "/DCIM/LRV_20260305_234512_01_$number.lrv"
        val expected = LocalLibrary.directory.resolve(original.substringAfterLast('/'))
        check(!expected.exists())
        var opened: String? = null
        var savedClip: File? = null
        try {
            val frames = SampleVideo.make(source)
            LoopbackMedia(source.readBytes()).use { http ->
                LoopbackCamera(frames, true).use { camera ->
                    camera.catalog = listOf(proxy, original)
                    camera.testSerial = "fixture-${System.nanoTime()}"
                    ui.runOnUiThread { CameraManager.connectDirect("127.0.0.1", http.port, camera.port) }
                    ui.waitUntil(12000) { AppState.state.value.initialized }
                    ui.runOnUiThread {
                        ui.activity.setContent {
                            CompositionLocalProvider(LocalIsZh provides false) {
                                Insta360WearTheme(true) {
                                    AlbumScreen(false, null, {}, {}, {}, {}, { opened = it })
                                }
                            }
                        }
                    }
                    ui.waitUntil(12000) { AppState.state.value.files.size == 2 }
                    ui.waitForIdle()
                    ui.onNodeWithText("+ LRV").assertIsDisplayed()
                    ui.onNodeWithText("By date").performScrollTo().performClick()
                    ui.onNodeWithText("2026-03-05").assertIsDisplayed()
                    ui.onNodeWithText("+ LRV").performClick()
                    ui.waitForIdle()
                    ui.onNodeWithText("Play original").assertIsDisplayed()
                    ui.waitUntil(12000) { http.paths.isNotEmpty() ||
                        ui.onAllNodesWithText("Download to play this video").fetchSemanticsNodes().isNotEmpty() }
                    assertTrue("LRV playback requests: ${http.paths}", http.paths.any { it.endsWith(".lrv") })
                    assertFalse(http.paths.any { it.endsWith(".mp4") })
                    ui.waitUntil(12000) { ui.onAllNodesWithText("Save clip").fetchSemanticsNodes().isNotEmpty() }
                    ui.onNodeWithText("Save clip").performScrollTo().performClick()
                    ui.onNodeWithText("Save LRV clip").performScrollTo().performClick()
                    ui.waitUntil(15000) { !CameraManager.downloads.value.running && CameraManager.downloads.value.message.isNotBlank() }
                    val cut = CameraManager.downloads.value
                    val name = requireNotNull(cut.savedClip) { cut.message }
                    assertTrue(name.startsWith("CLIP_LRV_"))
                    val copy = LocalLibrary.directory.resolve(name)
                    savedClip = copy
                    assertTrue(VideoEditor.info(copy).durationMs > 2400)
                    assertEquals(proxy, cut.clipSource)
                    assertTrue(AppState.state.value.downloaded.isEmpty())
                    assertTrue(http.paths.all { it.endsWith(".lrv") })
                    ui.waitUntil(10000) { ui.onAllNodesWithText("Open saved clip").fetchSemanticsNodes().isNotEmpty() }
                    ui.onNodeWithText("Play original").performClick()
                    ui.waitUntil(10000) { http.paths.any { it.endsWith(".mp4") } }
                    ui.onNodeWithText("Play LRV").performClick()
                    ui.onNodeWithText("Download original").performScrollTo().performClick()
                    ui.waitUntil(15000) { AppState.state.value.downloaded[original] != null &&
                        LocalLibrary.state.value.works.any { it.file == expected } }
                    assertArrayEquals(source.readBytes(), expected.readBytes())
                    assertNull(AppState.state.value.downloaded[proxy])
                    ui.onNodeWithText("Open local copy").performScrollTo().performClick()
                    ui.waitForIdle()
                    assertEquals(expected.name, opened)
                    ui.runOnUiThread { ui.activity.setContent { }; CameraManager.disconnect() }
                    assertTrue(AppState.state.value.downloaded.isEmpty())
                    val getCount = http.paths.size
                    ui.runOnUiThread { CameraManager.connectDirect("127.0.0.1", http.port, camera.port) }
                    ui.waitUntil(12000) { AppState.state.value.initialized }
                    ui.runOnUiThread { CameraManager.loadFiles() }
                    ui.waitUntil(12000) { AppState.state.value.downloaded[original] != null }
                    assertEquals(listOf(original), http.heads.toList())
                    assertEquals(getCount, http.paths.size)
                    assertNull(AppState.state.value.downloaded[proxy])
                    ui.runOnUiThread { CameraManager.downloadFiles(listOf(original)) }
                    assertEquals("Already saved on watch", CameraManager.downloads.value.message)
                    assertEquals(getCount, http.paths.size)
                    http.tag = "\"changed\""
                    ui.runOnUiThread { CameraManager.loadFiles(force = true) }
                    ui.waitUntil(10000) { http.heads.size == 2 && !AppState.state.value.filesLoading }
                    assertTrue(AppState.state.value.downloaded.isEmpty())
                    LocalLibrary.downloadIndex.forget(DownloadIndex.identity(AppState.state.value), listOf(original))
                }
            }
        } finally {
            ui.runOnUiThread { CameraManager.disconnect() }
            if (expected.isFile && expected.readBytes().contentEquals(source.readBytes())) expected.delete()
            savedClip?.delete()
            source.delete()
            ui.runOnUiThread { LocalLibrary.refresh() }
        }
    }

    @Test fun aChangeWhileLoadingDiscardsTheStaleResponse() {
        val released = java.util.concurrent.CountDownLatch(1)
        val snapshot = java.util.concurrent.CountDownLatch(1)
        LoopbackCamera(emptyList(), false).use { camera ->
            try {
                camera.afterListSnapshot = {
                    snapshot.countDown()
                    released.await(5, java.util.concurrent.TimeUnit.SECONDS)
                }
                ui.runOnUiThread { CameraManager.connectDirect("127.0.0.1", 80, camera.port) }
                ui.waitUntil(12000) { AppState.state.value.initialized }
                ui.runOnUiThread { CameraManager.loadFiles() }
                check(snapshot.await(5, java.util.concurrent.TimeUnit.SECONDS))
                camera.catalog = listOf("/DCIM/new.jpg")
                ui.runOnUiThread { requireNotNull(CameraManager.media).invalidate() }
                released.countDown()
                ui.waitUntil(10000) { !AppState.state.value.filesLoading }
                assertEquals(camera.catalog, AppState.state.value.files.map { it.uri })
                assertFalse(AppState.state.value.filesHaveMore)
            } finally {
                released.countDown()
                ui.runOnUiThread { CameraManager.disconnect() }
            }
        }
    }

    @Test fun paginationSkipsAlreadyCheckedRemoteVersionsAndRefreshRechecksThem() {
        val data = ByteArray(4096) { it.toByte() }
        val sample = File.createTempFile("versions-", ".mp4", LocalLibrary.directory)
        sample.writeBytes(data)
        val paths = List(52) { "/DCIM/DAY_${it}.mp4" }
        var id: String? = null
        try {
            LoopbackMedia(data).use { http ->
                LoopbackCamera(emptyList(), true).use { camera ->
                    camera.catalog = paths
                    camera.testSerial = "fixture-${System.nanoTime()}"
                    ui.runOnUiThread { CameraManager.connectDirect("127.0.0.1", http.port, camera.port) }
                    ui.waitUntil(12000) { AppState.state.value.initialized }
                    id = requireNotNull(DownloadIndex.identity(AppState.state.value))
                    val index = LocalLibrary.downloadIndex
                    index.save(id, paths[0], sample, "\"previous\"")
                    index.save(id, paths[49], sample, http.tag)
                    index.save(id, paths[50], sample, http.tag)
                    ui.runOnUiThread { CameraManager.loadFiles() }
                    ui.waitUntil(10000) { paths[49] in AppState.state.value.downloaded }
                    ui.runOnUiThread { CameraManager.loadFiles(more = true) }
                    ui.waitUntil(10000) { paths[50] in AppState.state.value.downloaded }
                    assertEquals(listOf(paths[0], paths[49], paths[50]), http.heads.toList())
                    assertFalse(paths[0] in AppState.state.value.downloaded)
                    http.tag = "\"previous\""
                    ui.runOnUiThread { CameraManager.loadFiles(force = true) }
                    ui.waitUntil(10000) { paths[0] in AppState.state.value.downloaded }
                    assertEquals(setOf(paths[0]), AppState.state.value.downloaded.keys)
                    assertTrue(http.paths.isEmpty())
                }
            }
        } finally {
            ui.runOnUiThread { CameraManager.disconnect() }
            LocalLibrary.downloadIndex.forget(id, paths)
            sample.delete()
            ui.runOnUiThread { LocalLibrary.refresh() }
        }
    }

    @Test fun fullscreenSwipeRespectsPhotoZoomVideoControlsAndPanorama() {
        val dir = File(ui.activity.cacheDir, "browse-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val still = File(dir, "landscape.png")
            val image = android.graphics.Bitmap.createBitmap(600, 300, android.graphics.Bitmap.Config.ARGB_8888)
            image.eraseColor(android.graphics.Color.rgb(88, 156, 183))
            still.outputStream().use { check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
            image.recycle()
            val movie = File(dir, "clip.mp4")
            SampleVideo.make(movie)
            val items = listOf(still, movie).map { AlbumItem.Local(LocalWork(it, it.length(), it.lastModified(), false)) }
            var position by mutableIntStateOf(0)
            var changes = 0
            val expanded = mutableStateOf(false)
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides false) {
                        Insta360WearTheme(true) {
                            key(position) {
                                AlbumDetail(items[position], {}, {}, {}, false, position = position, total = items.size,
                                    expanded = expanded, move = { position += it; changes++ })
                            }
                        }
                    }
                }
            }
            val photo = ui.onNodeWithContentDescription("landscape.png")
            val swipe = ui.onNodeWithContentDescription("Swipe to browse")
            ui.waitUntil(10000) { ui.onAllNodesWithContentDescription("landscape.png").fetchSemanticsNodes().isNotEmpty() }
            photo.performTouchInput { doubleClick() }
            swipe.assertDoesNotExist()
            photo.performTouchInput { swipeLeft() }
            ui.waitForIdle()
            assertEquals(0, changes)
            photo.performTouchInput { doubleClick() }
            swipe.assertIsDisplayed()
            photo.performTouchInput { click() }
            ui.waitUntil(6000) { expanded.value }
            ui.onNodeWithContentDescription("Exit full screen").assertIsDisplayed()
            swipe.performTouchInput { swipeRight() }
            ui.waitForIdle()
            assertEquals(0, changes)
            swipe.performTouchInput { swipeLeft() }
            ui.waitUntil(10000) { ui.onAllNodesWithContentDescription("Play").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(1, position)
            assertEquals(1, changes)
            ui.onNodeWithContentDescription("Exit full screen").performClick()
            ui.onNodeWithText("clip.mp4").assertIsDisplayed()
            ui.onNode(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.SetProgress))
                .performTouchInput { swipeLeft() }
            ui.waitForIdle()
            assertEquals(1, changes)
            ui.onNodeWithText("360°").performClick()
            ui.onNodeWithText("Panorama").performClick()
            swipe.assertDoesNotExist()
            ui.onNodeWithText("Flat").performClick()
            swipe.performTouchInput { swipeRight() }
            ui.waitUntil(8000) { position == 0 && ui.onAllNodesWithContentDescription("landscape.png").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(2, changes)
        } finally {
            ui.runOnUiThread { ui.activity.setContent {} }
            dir.listFiles().orEmpty().forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun chineseAlbumOffersPanoramaAndCloses() {
        val source = File.createTempFile("album-", ".mp4", ui.activity.cacheDir)
        try {
            SampleVideo.make(source)
            val item = AlbumItem.Local(LocalWork(source, source.length(), source.lastModified(), false))
            var open by mutableStateOf(true)
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides true) {
                        Insta360WearTheme(darkTheme = true) {
                            if (open) AlbumDetail(item, { open = false }, {}, {}, false)
                        }
                    }
                }
            }
            ui.waitUntil(12000) { ui.onAllNodesWithText("360°").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("360°").performClick()
            ui.onNodeWithText("全景").performClick()
            ui.onNodeWithText("小行星").performClick()
            ui.onNodeWithText("透视").assertIsDisplayed()
            ui.onNodeWithContentDescription("关闭").performClick()
            ui.waitForIdle()
            assertFalse(open)
        } finally { source.delete() }
    }
}
