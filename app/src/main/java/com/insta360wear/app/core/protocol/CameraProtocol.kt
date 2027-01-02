package com.insta360wear.app.core.protocol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.InetAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class CameraCommandException(val code: Int, val body: ByteArray) :
    IOException("Camera rejected the command ($code)")

interface CameraChannel {
    val isConnected: Boolean
    suspend fun command(code: Int, payload: ByteArray = byteArrayOf(), timeoutMs: Long = 5000): Result<CameraProtocol.Response>
}

/** A new session owns its own socket, waiters, handshake and heartbeat on every attempt. */
class CameraProtocol(
    val host: String,
    val port: Int = DEFAULT_PORT,
    private val createSocket: () -> Socket = { Socket() },
    private val resolve: (String) -> InetAddress = InetAddress::getByName,
    private val onDisconnected: (String) -> Unit = {},
) : CameraChannel {
    data class Response(val code: Int, val seq: Int, val payload: ByteArray)

    private class Session(val socket: Socket) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pending = ConcurrentHashMap<Int, CompletableDeferred<Response>>()
        val handshake = CompletableDeferred<Boolean>()
        val sequence = AtomicInteger()
        lateinit var out: OutputStream
        @Volatile var ready = false

        fun send(payload: ByteArray) = synchronized(out) {
            out.write(CameraFrames.encode(payload))
            out.flush()
        }

        fun close() {
            ready = false
            scope.cancel()
            runCatching { socket.close() }
            handshake.complete(false)
            pending.values.forEach { it.completeExceptionally(IOException("Disconnected")) }
            pending.clear()
        }
    }

    @Volatile private var session: Session? = null
    @Volatile var streamListener: ((ByteArray) -> Unit)? = null
    override val isConnected get() = session?.ready == true

    suspend fun openWithHandshake(timeoutMs: Long = 4000): Result<Unit> {
        close()
        val s = try {
            Session(createSocket())
        } catch (e: IOException) {
            return Result.failure(e)
        }
        session = s
        return try {
            withContext(Dispatchers.IO) {
                s.socket.connect(InetSocketAddress(resolve(host), port), timeoutMs.coerceIn(1, 30000).toInt())
                s.socket.tcpNoDelay = true
                s.out = s.socket.getOutputStream()
                val input = DataInputStream(BufferedInputStream(s.socket.getInputStream(), 32 * 1024))
                s.send(CameraFrames.sync)
                s.send(CameraFrames.heartbeat)
                s.scope.launch { readLoop(s, input) }
                s.scope.launch {
                    while (isActive) {
                        delay(2000)
                        try {
                            s.send(CameraFrames.heartbeat)
                        } catch (e: IOException) {
                            lost(s, e)
                            break
                        }
                    }
                }
            }
            if (withTimeoutOrNull(timeoutMs) { s.handshake.await() } != true) {
                throw SocketTimeoutException("Camera handshake timed out")
            }
            synchronized(this) {
                if (session !== s) throw IOException("Disconnected")
                s.ready = true
            }
            Result.success(Unit)
        } catch (e: Exception) {
            detach(s)
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    override suspend fun command(code: Int, payload: ByteArray, timeoutMs: Long): Result<Response> {
        val s = session?.takeIf { it.ready } ?: return Result.failure(IOException("Disconnected"))
        val seq = s.sequence.getAndIncrement() and 0xFFFFFF
        val deferred = CompletableDeferred<Response>()
        s.pending[seq] = deferred
        return try {
            withContext(Dispatchers.IO) {
                if (session !== s) throw IOException("Disconnected")
                s.send(CameraFrames.message(code, seq, payload))
            }
            val response = withTimeoutOrNull(timeoutMs) { deferred.await() }
                ?: return Result.failure(SocketTimeoutException("Camera command timed out"))
            if (response.code == 200) Result.success(response)
            else Result.failure(CameraCommandException(response.code, response.payload))
        } catch (e: IOException) {
            lost(s, e)
            Result.failure(e)
        } finally {
            s.pending.remove(seq, deferred)
        }
    }

    fun close() {
        session?.let { detach(it) }
    }

    private fun detach(s: Session): Boolean {
        val notify = synchronized(this) {
            if (session !== s) return false
            session = null
            s.ready
        }
        s.close()
        return notify
    }

    private fun lost(s: Session, e: IOException) {
        if (detach(s)) onDisconnected(e.message ?: "Connection lost")
    }

    private suspend fun readLoop(s: Session, input: DataInputStream) {
        try {
            while (session === s) {
                currentCoroutineContext().ensureActive()
                val packet = CameraFrames.read(input)
                when {
                    CameraFrames.isType(packet, 1) -> {
                        s.handshake.complete(true)
                        if (session === s) streamListener?.invoke(packet)
                    }
                    CameraFrames.isType(packet, 4) -> {
                        s.handshake.complete(true)
                        CameraFrames.response(packet)?.let { s.pending.remove(it.seq)?.complete(it) }
                    }
                    CameraFrames.isType(packet, 5) || CameraFrames.isType(packet, 6) -> s.handshake.complete(true)
                }
            }
        } catch (e: IOException) {
            lost(s, e)
        }
    }

    companion object {
        const val DEFAULT_PORT = 6666
    }
}
