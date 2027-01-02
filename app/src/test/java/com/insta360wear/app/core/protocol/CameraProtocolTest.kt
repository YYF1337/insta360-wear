package com.insta360wear.app.core.protocol

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger

class CameraProtocolTest {
    @Test fun byteExactPacketAndFragmentedBle() {
        val message = CameraFrames.message(0x1234, 0xabcde0, byteArrayOf(5))
        assertArrayEquals(byteArrayOf(4, 0, 0, 0x34, 0x12, 2, -32, -51, -85, -128, 0, 0, 5), message)
        val bytes = CameraFrames.encode(message) + CameraFrames.encode(CameraFrames.heartbeat)
        assertEquals(17, bytes.first().toInt())
        for (split in 1..bytes.size) {
            val output = mutableListOf<ByteArray>()
            val assembler = CameraFrames.Assembler()
            bytes.toList().chunked(split).forEach { assembler.append(it.toByteArray(), output::add) }
            assertEquals(2, output.size)
            assertArrayEquals(message, output[0])
            assertArrayEquals(CameraFrames.heartbeat, output[1])
        }
    }

    @Test fun rejectInvalidFrameLengths() {
        for (size in listOf(0, 3, 4, 6, -1, Int.MAX_VALUE)) {
            val bytes = ByteArray(4) { (size ushr (it * 8)).toByte() }
            assertThrows(IOException::class.java) { CameraFrames.read(DataInputStream(ByteArrayInputStream(bytes))) }
            assertThrows(IOException::class.java) { CameraFrames.Assembler().append(bytes) {} }
        }
    }

    private fun Socket.frame(payload: ByteArray) {
        getOutputStream().write(CameraFrames.encode(payload))
    }

    private fun Socket.handshake(): DataInputStream {
        soTimeout = 4000
        val input = DataInputStream(getInputStream())
        assertArrayEquals(CameraFrames.sync, CameraFrames.read(input))
        assertArrayEquals(CameraFrames.heartbeat, CameraFrames.read(input))
        frame(CameraFrames.sync)
        return input
    }

    @Test(timeout = 10000) fun outOfOrderConcurrentCommandsAndInterleavedVideo(): Unit = runBlocking {
        ServerSocket(0).use { server ->
            val disconnected = AtomicInteger()
            val protocol = CameraProtocol("127.0.0.1", server.localPort) { disconnected.incrementAndGet() }
            val stream = CompletableDeferred<Int>()
            protocol.streamListener = { stream.complete(it.size) }
            val remote = async(Dispatchers.IO) {
                server.accept().use { socket ->
                    val input = socket.handshake()
                    val requests = List(2) { CameraFrames.response(CameraFrames.read(input))!! }
                    socket.frame(byteArrayOf(1, 0, 0, 32, 1))
                    socket.frame(CameraFrames.message(0x2001, requests[0].seq, byteArrayOf()))
                    for (request in requests.reversed()) {
                        socket.frame(CameraFrames.message(200, request.seq, request.payload))
                    }
                    while (input.read() != -1) { /* client closes */ }
                }
            }
            assertTrue(protocol.openWithHandshake().isSuccess)
            val results = listOf(12, 23).map { n -> async { protocol.command(8, byteArrayOf(n.toByte())).getOrThrow() } }
            assertEquals(listOf(12, 23), results.awaitAll().map { it.payload.single().toInt() })
            assertEquals(5, stream.await())
            protocol.close()
            remote.await()
            assertEquals(0, disconnected.get())
        }
    }

    @Test(timeout = 10000) fun aLateAnswerCannotCompleteAnotherRequest(): Unit = runBlocking {
        ServerSocket(0).use { server ->
            val protocol = CameraProtocol("127.0.0.1", server.localPort)
            val remote = async(Dispatchers.IO) {
                server.accept().use { socket ->
                    val input = socket.handshake()
                    val first = CameraFrames.response(CameraFrames.read(input))!!
                    val second = CameraFrames.response(CameraFrames.read(input))!!
                    socket.frame(CameraFrames.message(200, first.seq, byteArrayOf(55)))
                    socket.frame(CameraFrames.message(400, second.seq, byteArrayOf(8)))
                    CameraFrames.read(input)
                }
            }
            protocol.openWithHandshake().getOrThrow()
            assertTrue(protocol.command(3, timeoutMs = 120).exceptionOrNull() is SocketTimeoutException)
            val error = protocol.command(8).exceptionOrNull() as CameraCommandException
            assertEquals(400, error.code)
            assertEquals(8, error.body.single().toInt())
            assertTrue(protocol.command(8).exceptionOrNull() is IOException)
            remote.await()
            assertFalse(protocol.isConnected)
        }
    }

    @Test(timeout = 10000) fun reconnectRequiresFreshHandshake(): Unit = runBlocking {
        ServerSocket(0).use { server ->
            val protocol = CameraProtocol("127.0.0.1", server.localPort)
            val remote = async(Dispatchers.IO) {
                server.accept().use { socket -> val input = socket.handshake(); input.read() }
                server.accept().use { socket ->
                    val input = DataInputStream(socket.getInputStream())
                    CameraFrames.read(input)
                    CameraFrames.read(input)
                    input.read()
                }
            }
            protocol.openWithHandshake().getOrThrow()
            protocol.close()
            assertTrue(protocol.openWithHandshake(150).isFailure)
            remote.await()
            assertFalse(protocol.isConnected)
        }
    }
}
