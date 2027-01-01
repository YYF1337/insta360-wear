package com.insta360wear.app.core.protocol

import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class CameraCommandException(val code: Int, val body: ByteArray) :
    IOException("camera command failed (code=$code)")

/**
 * Insta360 camera control channel over TCP (default port 6666).
 *
 * Packet layout on the wire:
 *   [4B total length LE][payload]
 * payload:
 *   sync      06 00 00 "syNceNdinS"
 *   keepalive 05 00 00                         (every 2 s)
 *   command   04 00 00 [code:2 LE] 02 [seq:3 LE] 80 00 00 [protobuf]
 *   response  04 00 00 [code:2 LE] 02 [seq:3 LE] [flags:2]   [protobuf]
 *   stream    01 00 00 ...
 */
class CameraProtocol(
    val host: String,
    val port: Int = 6666,
    private val onDisconnected: (String) -> Unit = {},
) {
    data class Response(val code: Int, val seq: Int, val payload: ByteArray)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<Response>>()
    private val sendLock = Any()
    private val seqGen = AtomicInteger(0)
    private val streamLogged = AtomicInteger(0)
    private val otherLogged = AtomicInteger(0)

    @Volatile
    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: OutputStream? = null
    private var readJob: Job? = null
    private var keepAliveJob: Job? = null

    @Volatile
    var isConnected: Boolean = false
        private set

    @Volatile
    var streamListener: ((ByteArray) -> Unit)? = null

    suspend fun open(connectTimeoutMs: Int = 4000): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            closeInternal()
            val s = Socket()
            try {
                s.connect(InetSocketAddress(host, port), connectTimeoutMs)
            } catch (t: Throwable) {
                runCatching { s.close() }
                throw IOException("connect $host:$port failed: ${t.message}", t)
            }
            s.tcpNoDelay = true
            socket = s
            input = DataInputStream(BufferedInputStream(s.getInputStream()))
            output = BufferedOutputStream(s.getOutputStream())
            isConnected = true
            sendRaw(SYNC)
            sendRaw(KEEPALIVE)
            readJob = scope.launch { readLoop(s, input!!) }
            keepAliveJob = scope.launch {
                while (isActive && isConnected) {
                    delay(KEEPALIVE_INTERVAL_MS)
                    runCatching { sendRaw(KEEPALIVE) }
                }
            }
        }
    }

    suspend fun openWithHandshake(timeoutMs: Long = 4000): Result<Unit> {
        val openResult = open()
        if (openResult.isFailure) return openResult
        // The camera echoes the sync packet; wait for any inbound bytes to confirm liveness.
        val confirmed = withTimeoutOrNull(timeoutMs) {
            while (isConnected) {
                if (lastRxAt > 0L) return@withTimeoutOrNull true
                delay(20)
            }
            false
        } ?: false
        return if (confirmed) {
            Result.success(Unit)
        } else {
            closeInternal()
            Result.failure(IOException("camera did not answer the handshake"))
        }
    }

    suspend fun command(code: Int, payload: ByteArray, timeoutMs: Long = 5000): Result<Response> {
        if (!isConnected) return Result.failure(IOException("not connected"))
        val seq = seqGen.getAndIncrement() and 0xFFFFFF
        val deferred = CompletableDeferred<Response>()
        pending[seq] = deferred
        val header = ByteArray(12)
        header[0] = 0x04
        header[1] = 0x00
        header[2] = 0x00
        header[3] = (code and 0xFF).toByte()
        header[4] = ((code ushr 8) and 0xFF).toByte()
        header[5] = 0x02
        header[6] = (seq and 0xFF).toByte()
        header[7] = ((seq ushr 8) and 0xFF).toByte()
        header[8] = ((seq ushr 16) and 0xFF).toByte()
        header[9] = 0x80.toByte()
        header[10] = 0x00
        header[11] = 0x00
        Log.d(TAG, "tx code=$code seq=$seq len=${payload.size} hex=${hex(payload)}")
        val packet = ByteArray(12 + payload.size)
        System.arraycopy(header, 0, packet, 0, 12)
        System.arraycopy(payload, 0, packet, 12, payload.size)
        return try {
            withContext(Dispatchers.IO) { sendRaw(packet) }
            val response = withTimeoutOrNull(timeoutMs) { deferred.await() }
            Log.d(TAG, "cmd code=$code seq=$seq resp=${response?.code}")
            if (response == null) {
                pending.remove(seq)
                Result.failure(IOException("command $code timed out"))
            } else if (response.code == 200) {
                Result.success(response)
            } else {
                Result.failure(CameraCommandException(response.code, response.payload))
            }
        } catch (t: Throwable) {
            pending.remove(seq)
            Result.failure(t)
        }
    }

    fun close() {
        closeInternal()
    }

    private fun closeInternal() {
        val wasConnected = isConnected
        isConnected = false
        keepAliveJob?.cancel(); keepAliveJob = null
        readJob?.cancel(); readJob = null
        runCatching { socket?.close() }
        socket = null; input = null; output = null
        failPending("disconnected")
        if (wasConnected) onDisconnected("disconnected")
    }

    private fun failPending(reason: String) {
        val keys = pending.keys.toList()
        keys.forEach { k -> pending.remove(k)?.completeExceptionally(IOException(reason)) }
    }

    private fun sendRaw(payload: ByteArray) {
        synchronized(sendLock) {
            val out = output ?: throw IOException("not connected")
            val total = payload.size + 4
            val frame = ByteArray(4)
            frame[0] = (total and 0xFF).toByte()
            frame[1] = ((total ushr 8) and 0xFF).toByte()
            frame[2] = ((total ushr 16) and 0xFF).toByte()
            frame[3] = ((total ushr 24) and 0xFF).toByte()
            out.write(frame)
            out.write(payload)
            out.flush()
        }
    }

    @Volatile
    private var lastRxAt: Long = 0L

    private suspend fun readLoop(s: Socket, inp: DataInputStream) {
        try {
            while (scope.isActive && isConnected && !s.isClosed) {
                val total = readIntLe(inp)
                if (total < 4 || total > 8 * 1024 * 1024) throw IOException("bad packet length $total")
                val payload = ByteArray(total - 4)
                inp.readFully(payload)
                lastRxAt = System.currentTimeMillis()
                handlePacket(payload)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "readLoop ended: ${t.javaClass.simpleName}: ${t.message}")
            if (isConnected && socket === s) {
                isConnected = false
                runCatching { s.close() }
                keepAliveJob?.cancel(); keepAliveJob = null
                failPending("connection lost")
                onDisconnected(t.message ?: "connection lost")
            }
        }
    }

    private fun handlePacket(p: ByteArray) {
        if (p.size >= 3 && p[0] == 0x01.toByte() && p[1] == 0x00.toByte() && p[2] == 0x00.toByte()) {
            val n = streamLogged.getAndIncrement()
            if (n < 6) Log.d(TAG, "stream #$n size=${p.size} head=${hex(p.copyOfRange(0, minOf(p.size, 40)))}")
            streamListener?.invoke(p)
            return
        }
        if (p.size < 3 || p[0] != 0x04.toByte()) {
            val n = otherLogged.getAndIncrement()
            if (n < 6) Log.d(TAG, "other pkt size=${p.size} head=${hex(p.copyOfRange(0, minOf(p.size, 40)))}")
            return
        }
        if (p.size >= 3 && p[0] == 0x04.toByte() && p[1] == 0x00.toByte() && p[2] == 0x00.toByte() && p.size >= 12) {
            val code = (p[3].toInt() and 0xFF) or ((p[4].toInt() and 0xFF) shl 8)
            val seq = (p[6].toInt() and 0xFF) or ((p[7].toInt() and 0xFF) shl 8) or ((p[8].toInt() and 0xFF) shl 16)
            val body = p.copyOfRange(12, p.size)
            Log.d(TAG, "rx code=$code seq=$seq len=${body.size} hex=${hex(body)}")
            pending.remove(seq)?.complete(Response(code, seq, body))
        }
    }

    private fun hex(b: ByteArray): String {
        val sb = StringBuilder()
        for (i in 0 until minOf(b.size, 64)) sb.append(String.format("%02x", b[i]))
        return sb.toString()
    }

    private fun readIntLe(inp: InputStream): Int {
        val b = ByteArray(4)
        var off = 0
        while (off < 4) {
            val n = inp.read(b, off, 4 - off)
            if (n < 0) throw IOException("EOF")
            off += n
        }
        return (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8) or
            ((b[2].toInt() and 0xFF) shl 16) or ((b[3].toInt() and 0xFF) shl 24)
    }

    companion object {
        private const val TAG = "InstaWearProto"
        const val DEFAULT_PORT = 6666
        private const val KEEPALIVE_INTERVAL_MS = 2000L
        private val SYNC = byteArrayOf(0x06, 0x00, 0x00) + "syNceNdinS".toByteArray(Charsets.US_ASCII)
        private val KEEPALIVE = byteArrayOf(0x05, 0x00, 0x00)
    }
}
