package com.insta360wear.app.core.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

class LibraryExportTest {
    @get:Rule val temp = TemporaryFolder()

    private class Folder : CopyFolder {
        val files = mutableMapOf<String, ByteArrayOutputStream>()
        override val names get() = files.keys
        val discarded = mutableListOf<String>()
        var failing: String? = null
        override fun create(name: String, type: String): CopyFolder.NewDocument {
            check(name !in files)
            files[name] = ByteArrayOutputStream()
            return object : CopyFolder.NewDocument {
                override fun open(): OutputStream {
                    if (name == failing) throw IOException("no room")
                    return files.getValue(name)
                }
                override fun discard() {
                    files.remove(name)
                    discarded.add(name)
                }
            }
        }
    }

    private fun work(name: String, bytes: Int = 180000): LocalWork {
        val file = temp.newFile(name)
        file.writeBytes(ByteArray(bytes) { (it % 251).toByte() })
        return LocalWork(file, file.length(), file.lastModified(), false)
    }

    @Test fun mixedWorksReserveNewNamesAndCopyOnlyOnce() = runBlocking {
        val left = work("X5.insv")
        val right = work("照片.jpg", 1200)
        val folder = Folder()
        val existing = ByteArrayOutputStream().apply { write(12) }
        folder.files["X5.INSV"] = existing
        val progress = mutableListOf<Int>()
        assertEquals("Copied 2 file(s)", LibraryExport.copy(temp.root, listOf(left, right, left), folder, progress::add))
        assertEquals(setOf("X5.INSV", "X5 (1).insv", "照片.jpg"), folder.names)
        assertArrayEquals(byteArrayOf(12), existing.toByteArray())
        assertArrayEquals(left.file.readBytes(), folder.files.getValue("X5 (1).insv").toByteArray())
        assertArrayEquals(right.file.readBytes(), folder.files.getValue(right.name).toByteArray())
        assertTrue(folder.discarded.isEmpty())
        assertEquals(100, progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> a <= b })
    }

    @Test fun failureDiscardsOnlyNewPartialOutputAndContinuesToNextFile() = runBlocking {
        val a = work("a.lrv")
        val b = work("b.mp4")
        val c = work("c.jpg")
        val folder = Folder().apply { failing = b.name }
        assertEquals("Copied 2 of 3 file(s)", LibraryExport.copy(temp.root, listOf(a, b, c), folder) {})
        assertEquals(setOf(a.name, c.name), folder.names)
        assertEquals(listOf(b.name), folder.discarded)
        assertTrue(b.file.exists())
        assertEquals("A source file was changed or removed",
            LibraryExport.copy(temp.root, listOf(a.copy(size = a.size + 1)), folder) {})
        assertEquals(setOf(a.name, c.name), folder.names)
    }

    @Test fun cancellationAndSourceReplacementCannotPublishIncompleteOutput() = runBlocking {
        val a = work("one.mp4")
        val b = work("two.mp4")
        val folder = Folder()
        val aborted = runCatching {
            LibraryExport.copy(temp.root, listOf(a, b), folder) { if (it > 50) throw CancellationException() }
        }
        assertTrue(aborted.exceptionOrNull() is CancellationException)
        assertEquals(setOf(a.name), folder.names)
        assertEquals(listOf(b.name), folder.discarded)
        assertEquals("A source file was changed or removed", LibraryExport.copy(temp.root, listOf(b), folder) {
            if (it in 1..99) b.file.appendBytes(byteArrayOf(7))
        })
        assertEquals(setOf(a.name), folder.names)
        assertEquals(2, folder.discarded.size)
    }
}
