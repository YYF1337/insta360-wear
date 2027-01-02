package com.insta360wear.app.core.media

import com.insta360wear.app.core.protocol.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

class MediaFilesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun onlyAnExactCopyCanBeReusedIncludingTheLastPartialBlock(): Unit = runBlocking {
        val dir = temp.newFolder()
        val original = ByteArray(131077) { (it * 53).toByte() }
        val updated = original.copyOf().apply { this[lastIndex] = 100 }
        val first = MediaFiles.create(dir, "clip.mp4") { it.writeBytes(original) }
        val second = MediaFiles.create(dir, "clip.mp4", reuseIdentical = true) { it.writeBytes(updated) }
        assertNotEquals(first, second)
        assertArrayEquals(original, first.readBytes())
        assertEquals(first, MediaFiles.create(dir, "clip.mp4", true) { it.writeBytes(original) })
        assertEquals(second, MediaFiles.create(dir, "clip.mp4", true) { it.writeBytes(updated) })
        assertEquals(2, dir.listFiles()!!.size)
        val extra = MediaFiles.create(dir, "clip.mp4") { it.writeBytes(original) }
        assertNotEquals(first, extra)
        assertEquals(3, dir.listFiles()!!.size)
    }

    @Test fun restrictHttpToCamera() {
        val http = CameraHttp("192.168.42.1")
        assertEquals("/DCIM/hello%20world.jpg", http.url("/DCIM/hello world.jpg").path)
        assertEquals("/DCIM/VID.mp4", http.url("http://192.168.42.1:80/DCIM/VID.mp4?x=1").path)
        for (invalid in listOf("https://other.com", "//else/", "/../outside", "http://camera:123/x", "file:///tmp",
            "/x/%2e%2e/y.mp4", "http://192.168.42.1:8080/DCIM", "/x\n")) {
            assertThrows(Exception::class.java) { http.url(invalid) }
        }
    }

    @Test fun preserveOriginalOnSuccessFailureAndCancellation() {
        val directory = temp.newFolder()
        val existing = File(directory, "camera.jpg").apply { writeText("old") }
        val copy = runBlocking { MediaFiles.create(directory, "camera.jpg") { it.writeText("copy") } }
        assertEquals("camera (1).jpg", copy.name)
        assertEquals("copy", copy.readText())
        assertThrows(IOException::class.java) {
            runBlocking {
                MediaFiles.create(directory, "camera.jpg") { file ->
                    MediaFiles.copy(ByteArrayInputStream(byteArrayOf(1)), file, 1024)
                }
            }
        }
        assertThrows(CancellationException::class.java) {
            runBlocking {
                MediaFiles.create(directory, "camera.jpg") { file ->
                    file.writeText("incomplete")
                    throw CancellationException("cancel")
                }
            }
        }
        assertEquals(2, directory.listFiles()!!.size)
        assertEquals("old", existing.readText())
    }

    @Test fun uniqueCopiesInParallel(): Unit = runBlocking {
        val directory = temp.newFolder()
        val result = (1..8).map { n ->
            async(Dispatchers.IO) { MediaFiles.create(directory, "edit.mp4") { it.writeText(n.toString()) } }
        }.awaitAll()
        assertEquals(8, result.distinct().size)
        assertEquals(8, result.map { it.readText() }.toSet().size)
    }

    @Test fun cleanNamesAndRecognizeProxyVideo() {
        assertEquals("image.jpg", MediaFiles.cleanName("../../image.jpg?size=1024"))
        assertEquals("a_b.insv", MediaFiles.cleanName("a:b.insv"))
        assertTrue(CameraCommands.isVideoFile("camera.LRV?x=1"))
        for (unsafe in listOf(".", "..", " ", "camera.apk", "a.jpg.exe", "folder/")) {
            assertThrows(IllegalArgumentException::class.java) { MediaFiles.cleanName(unsafe) }
        }
    }

    @Test fun paginationUsesRawCountAndStopsForRepeatedPages(): Unit = runBlocking {
        val offsets = mutableListOf<Int>()
        val camera = object : CameraChannel {
            override val isConnected = true
            override suspend fun command(code: Int, payload: ByteArray, timeoutMs: Long): Result<CameraProtocol.Response> {
                val start = Proto.decodeFields(payload).first { it.number == 2 }.longValue.toInt()
                offsets += start
                val body = Proto.Writer().varintField(2, 240)
                repeat(50) { i -> body.stringField(1, "/DCIM/IMG_${minOf(start, 50) + i / 2}.jpg") }
                return Result.success(CameraProtocol.Response(200, 1, body.toByteArray()))
            }
        }
        val album = CameraCatalog(camera, CameraHttp("127.0.0.1"))
        val listing = album.Listing(CameraPage())
        listing.read()
        val first = listing.snapshot()
        assertEquals(25, first.files.size)
        assertTrue(first.hasMore)
        listing.read()
        val second = listing.snapshot()
        assertEquals(50, second.files.size)
        val rest = album.Listing(second)
        rest.read()
        val last = rest.snapshot()
        assertFalse(last.hasMore)
        assertEquals(25, first.files.size)
        assertEquals(150, last.nextOffset)
        assertEquals(listOf(0, 50, 100), offsets)
    }
}
