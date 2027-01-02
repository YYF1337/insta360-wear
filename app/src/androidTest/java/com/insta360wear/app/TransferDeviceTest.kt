package com.insta360wear.app

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.insta360wear.app.core.media.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class TransferDeviceTest {
    @Suppress("DEPRECATION")
    @Test fun shareIntentsGrantReadOnlyAccessToExactlyTheSelectedCopies() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fake = File(context.filesDir, "camera/test-${System.nanoTime()}").apply { check(mkdirs()) }
        fun work(name: String, value: Int): LocalWork {
            val file = File(fake, name).apply { writeBytes(byteArrayOf(value.toByte())) }
            return LocalWork(file, file.length(), file.lastModified(), false)
        }
        try {
            val photo = work("sample.jpg", 4)
            val movie = work("sample.mp4", 7)
            val preview = work("sample.lrv", 15)
            val share = LibraryExport.share(context, fake, listOf(movie, movie, photo))
            assertEquals(Intent.ACTION_SEND_MULTIPLE, share.action)
            assertEquals("*/*", share.type)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, share.flags)
            val uris = requireNotNull(share.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM))
            assertEquals(2, uris.size)
            val clips = requireNotNull(share.clipData)
            assertEquals(uris, List(clips.itemCount) { clips.getItemAt(it).uri })
            for ((i, uri) in uris.withIndex()) {
                assertEquals("content", uri.scheme)
                assertEquals(if (i == 0) 7 else 4, context.contentResolver.openInputStream(uri)?.use { it.read() })
            }
            val single = LibraryExport.share(context, fake, listOf(photo))
            assertEquals(Intent.ACTION_SEND, single.action)
            assertEquals("image/jpeg", single.type)
            assertEquals(uris.last(), single.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            assertEquals("video/mp4", LibraryExport.share(context, fake, listOf(movie, preview)).type)
            assertTrue(runCatching { LibraryExport.share(context, fake, listOf(movie.copy(size = 123))) }.isFailure)
            assertTrue(runCatching { LibraryExport.share(context, context.filesDir, listOf(photo)) }.isFailure)
        } finally {
            fake.listFiles().orEmpty().forEach { it.delete() }
            fake.delete()
        }
    }

    @Test fun receiptsRequireSameCameraPathVersionLengthAndLocalCopy() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val key = "test-receipt-${System.nanoTime()}"
        val prefs = context.getSharedPreferences(key, 0)
        val dir = File(context.cacheDir, key).apply { check(mkdir()) }
        val local = File(dir, "movie (1).mp4")
        val index = DownloadIndex(prefs)
        val camera = "fixture-id"
        val path = "/DCIM/hidden-path/movie.mp4"
        try {
            val data = ByteArray(16000) { (it % 71).toByte() }
            LoopbackMedia(data).use { peer ->
                val http = CameraHttp("127.0.0.1", peer.port)
                val tag = runBlocking { CameraTransfer(http).copy(path, local) }
                assertEquals(peer.tag, tag)
                index.save(camera, path, local, tag)
                assertFalse(prefs.all.toString().contains(camera))
                assertFalse(prefs.all.toString().contains("hidden-path"))
                assertNull(index.restore("another", path, dir, http))
                assertNull(index.restore(camera, path.replace("DCIM", "folder"), dir, http))
                assertTrue(peer.heads.isEmpty())
                assertEquals(local, index.restore(camera, path, dir, http)?.file)
                assertEquals(1, peer.heads.size)
                peer.tag = "\"movie-v2\""
                assertNull(index.restore(camera, path, dir, http))
                peer.tag = "W/\"movie-v1\""
                assertNull(index.restore(camera, path, dir, http))
                peer.tag = requireNotNull(tag)
                local.appendBytes(byteArrayOf(1))
                assertNull(index.restore(camera, path, dir, http))
                index.save(camera, path, local, tag)
                assertNull(index.restore(camera, path, dir, http))
                index.save(camera, path, local, null)
                assertTrue(prefs.all.isEmpty())
                assertEquals(1, peer.paths.size)
            }
        } finally { local.delete(); dir.delete(); context.deleteSharedPreferences(key) }
    }

    @Test fun rangeClipKeepsAudioAndDoesNotPublishAbortedWork() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val dir = File(inst.targetContext.cacheDir, "cut-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val data = inst.context.assets.open("sound.mp4").use { it.readBytes() }
            val path = "/DCIM/test.mp4"
            LoopbackMedia(data).use { peer ->
                val http = CameraHttp("127.0.0.1", peer.port)
                val output = CameraVideoSource(http, path).use { video ->
                    runBlocking { VideoEditor.cutRemote(video, 300L..1400L, dir, false) }
                }
                val info = VideoEditor.info(output)
                assertTrue(info.hasAudio)
                assertTrue("duration=${info.durationMs}", info.durationMs in 1050..1500)
                assertTrue(peer.requested.isNotEmpty() && peer.requested.all { it >= 0 })
                assertTrue(output.name.startsWith("CLIP_"))
                CameraVideoSource(http, path).use { video ->
                    runBlocking {
                        val job = launch(Dispatchers.IO) {
                            VideoEditor.cutRemote(video, 0L..1500L, dir, true) { if (it in 1..99) cancel() }
                        }
                        job.join()
                        assertTrue(job.isCancelled)
                    }
                }
                assertEquals(listOf(output), dir.listFiles()!!.toList())
            }
            LoopbackMedia(data, interruptFirst = true).use { peer ->
                val http = CameraHttp("127.0.0.1", peer.port)
                CameraVideoSource(http, path).use { video ->
                    assertTrue(runCatching { runBlocking { VideoEditor.cutRemote(video, 0L..1900L, dir, true) } }.isFailure)
                }
            }
            assertEquals(1, dir.listFiles()!!.size)
        } finally { dir.listFiles()?.forEach { it.delete() }; dir.delete() }
    }

    @Test fun interleavedVideoReadsReuseWindowAndSeekLargeDistances() {
        val data = ByteArray(4 * 1024 * 1024) { (it * 43 + it / 977).toByte() }
        LoopbackMedia(data).use { peer ->
            val http = CameraHttp("127.0.0.1", peer.port)
            CameraVideoSource(http, "/DCIM/movie.mp4").use { movie ->
                val chunk = ByteArray(4096)
                fun match(offset: Int) {
                    assertEquals(chunk.size, movie.readAt(offset.toLong(), chunk, 0, chunk.size))
                    assertArrayEquals(data.copyOfRange(offset, offset + chunk.size), chunk)
                }
                for (i in 0..40) {
                    match(64 * 1024 * i)
                    match(64 * 1024 * i + 6000)
                    if (i > 0) match(64 * 1024 * (i - 1) + 417)
                }
                match(2 * 1024 * 1024 - 500)
                assertEquals(1, peer.requested.size)
                match(3 * 1024 * 1024 + 5000)
                match(0)
                assertEquals(3, peer.requested.size)
            }
        }
    }

    @Test fun rangePlaybackDownloadRetryAndCancelOnAndroid() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val dir = File(cache, "http-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val data = ByteArray(512 * 1024) { ((it * 127 + it / 401) % 239).toByte() }
            val path = "/DCIM/TEST_0.mp4"
            LoopbackMedia(data, interruptFirst = true).use { peer ->
                val client = CameraHttp("127.0.0.1", peer.port)
                val frame = runBlocking {
                    MediaFiles.create(dir, "local.mp4") { part -> CameraTransfer(client, 0).copy(path, part) }
                }
                assertArrayEquals(data, frame.readBytes())
                assertEquals(listOf(-1L, data.size / 2L), peer.requested.toList())
                assertEquals(listOf("\"movie-v1\""), peer.validators.toList())
                CameraVideoSource(client, path).use { video ->
                    assertEquals(data.size.toLong(), video.size)
                    for (offset in listOf(0, 175120, 500, data.size - 40)) {
                        val buffer = ByteArray(41)
                        val read = video.readAt(offset.toLong(), buffer, 1, 40)
                        assertEquals(40, read)
                        assertArrayEquals(data.copyOfRange(offset, offset + 40), buffer.copyOfRange(1, 41))
                    }
                    assertEquals(-1, video.readAt(data.size.toLong(), ByteArray(8), 0, 8))
                }
                peer.slow = true
                runBlocking {
                    val started = CompletableDeferred<Unit>()
                    val job = launch(Dispatchers.IO) {
                        MediaFiles.create(dir, "local.mp4") { part ->
                            CameraTransfer(client).copy(path, part) { n, _, _ -> if (n > 0) started.complete(Unit) }
                        }
                    }
                    withTimeout(5000) { started.await() }
                    val start = SystemClock.elapsedRealtime()
                    job.cancelAndJoin()
                    assertTrue("Cancellation was slow", SystemClock.elapsedRealtime() - start < 2000)
                }
                assertEquals(listOf(frame), dir.listFiles()!!.toList())
            }
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }
}
