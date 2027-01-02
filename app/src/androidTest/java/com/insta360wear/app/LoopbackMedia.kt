package com.insta360wear.app

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** An HTTP camera file with Range support and an optional one-time interruption. */
internal class LoopbackMedia(
    private val data: ByteArray, interruptFirst: Boolean = false,
) : Closeable {
    private val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
    val port get() = server.localPort
    private val clients = CopyOnWriteArrayList<Socket>()
    val requested = CopyOnWriteArrayList<Long>()
    val ranges = CopyOnWriteArrayList<LongRange>()
    val paths = CopyOnWriteArrayList<String>()
    val heads = CopyOnWriteArrayList<String>()
    @Volatile var tag = "\"movie-v1\""
    val validators = CopyOnWriteArrayList<String>()
    private val interrupt = AtomicBoolean(interruptFirst)
    @Volatile var slow = false
    private val worker = thread(isDaemon = true, name = "camera-http") {
        while (!server.isClosed) {
            val client = runCatching { server.accept() }.getOrNull() ?: break
            clients.add(client)
            thread(isDaemon = true, name = "camera-http-body") {
                try { runCatching { client.use { reply(it) } } } finally { clients.remove(client) }
            }
        }
    }

    private fun reply(client: Socket) {
        client.soTimeout = 5000
        val reader = client.getInputStream().bufferedReader(Charsets.US_ASCII)
        val headers = mutableMapOf<String, String>()
        val request = reader.readLine().orEmpty()
        val head = request.startsWith("HEAD ")
        check(head || request.startsWith("GET "))
        val path = request.substringAfter(' ').substringBefore(' ')
        if (head) heads += path else paths += path
        while (true) {
            val line = reader.readLine() ?: return
            if (line.isBlank()) break
            headers[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
        }
        val range = headers["range"]?.substringAfter("bytes=")
        val start = range?.substringBefore('-')?.toIntOrNull()
        val limit = range?.substringAfter('-')?.toIntOrNull()?.coerceAtMost(data.lastIndex)?.plus(1) ?: data.size
        if (start != null) ranges.add(start.toLong() until limit.toLong())
        if (!head) requested += start?.toLong() ?: -1L
        headers["if-range"]?.let { validators.add(it) }
        val output = client.getOutputStream()
        val offset = start ?: 0
        val header = buildString {
            if (start == null) append("HTTP/1.1 200 OK\r\n")
            else {
                append("HTTP/1.1 206 Partial Content\r\n")
                append("Content-Range: bytes $start-${limit - 1}/${data.size}\r\n")
            }
            append("Accept-Ranges: bytes\r\nContent-Type: video/mp4\r\nETag: $tag\r\n")
            append("Content-Length: ${limit - offset}\r\nConnection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.US_ASCII))
        if (head) { output.flush(); return }
        val end = if (interrupt.compareAndSet(true, false)) offset + (limit - offset) / 2 else limit
        var pos = offset
        while (pos < end) {
            val n = minOf(end - pos, if (slow) 2048 else 65536)
            output.write(data, pos, n)
            pos += n
            if (slow) Thread.sleep(60)
        }
        output.flush()
    }

    override fun close() {
        server.close()
        worker.join(1000)
        clients.forEach { runCatching { it.close() } }
    }
}
