package com.insta360wear.app.core.protocol

import java.io.DataInputStream
import java.io.IOException

/** Framing shared by BE80 notifications and TCP. The length includes its own four bytes. */
internal object CameraFrames {
    const val MAX_FRAME = 8 * 1024 * 1024
    val sync = byteArrayOf(6, 0, 0) + "syNceNdinS".toByteArray(Charsets.US_ASCII)
    val heartbeat = byteArrayOf(5, 0, 0)

    fun message(code: Int, seq: Int, body: ByteArray): ByteArray {
        require(code in 0..65535 && seq in 0..0xffffff && body.size <= MAX_FRAME - 16)
        val packet = ByteArray(body.size + 12)
        packet[0] = 4
        packet[3] = code.toByte()
        packet[4] = (code ushr 8).toByte()
        packet[5] = 2
        packet[6] = seq.toByte()
        packet[7] = (seq ushr 8).toByte()
        packet[8] = (seq ushr 16).toByte()
        packet[9] = 0x80.toByte()
        body.copyInto(packet, 12)
        return packet
    }

    fun response(packet: ByteArray): CameraProtocol.Response? {
        if (packet.size < 12 || !isType(packet, 4)) return null
        val code = packet.u8(3) or (packet.u8(4) shl 8)
        // Camera notifications have their own namespace and can reuse a pending sequence.
        if (code >= 0x1000) return null
        val seq = packet.u8(6) or (packet.u8(7) shl 8) or (packet.u8(8) shl 16)
        return CameraProtocol.Response(code, seq, packet.copyOfRange(12, packet.size))
    }

    fun isType(packet: ByteArray, type: Int) = packet.size >= 3 &&
        packet.u8(0) == type && packet[1] == 0.toByte() && packet[2] == 0.toByte()

    fun encode(payload: ByteArray): ByteArray {
        require(payload.size in 3..MAX_FRAME - 4)
        val frame = ByteArray(4 + payload.size)
        for (index in 0..3) frame[index] = (frame.size ushr (8 * index)).toByte()
        payload.copyInto(frame, 4)
        return frame
    }

    fun read(input: DataInputStream): ByteArray {
        val size = Integer.reverseBytes(input.readInt())
        if (size !in 7..MAX_FRAME) throw IOException("Invalid camera frame length")
        return ByteArray(size - 4).also { input.readFully(it) }
    }

    private fun ByteArray.u8(i: Int) = this[i].toInt() and 255

    /** Consume fragments in linear time, including split headers and multiple frames per write. */
    class Assembler {
        private val header = ByteArray(4)
        private var payload = ByteArray(0)
        private var offset = 0

        fun append(part: ByteArray, receive: (ByteArray) -> Unit) {
            var start = 0
            while (start < part.size) {
                if (offset < 4) {
                    val n = minOf(4 - offset, part.size - start)
                    part.copyInto(header, offset, start, start + n)
                    offset += n
                    start += n
                    if (offset < 4) return
                    val size = (0..3).fold(0) { v, i -> v or (header.u8(i) shl (8 * i)) }
                    if (size !in 7..1024 * 1024) {
                        offset = 0
                        throw IOException("Invalid BLE frame length")
                    }
                    payload = ByteArray(size - 4)
                }
                val n = minOf(payload.size - (offset - 4), part.size - start)
                part.copyInto(payload, offset - 4, start, start + n)
                offset += n
                start += n
                if (offset == payload.size + 4) {
                    offset = 0
                    receive(payload)
                }
            }
        }
    }
}
