package com.insta360wear.app.core.protocol

import java.io.ByteArrayOutputStream

/**
 * Minimal protobuf wire-format helpers (no native or runtime dependencies).
 */
object Proto {
    const val WIRE_VARINT = 0
    const val WIRE_FIXED64 = 1
    const val WIRE_BYTES = 2
    const val WIRE_FIXED32 = 5

    data class Field(
        val number: Int,
        val wireType: Int,
        val longValue: Long = 0L,
        val bytes: ByteArray = ByteArray(0),
    )

    class Writer {
        private val out = ByteArrayOutputStream()

        fun varint(value: Long): Writer {
            var v = value
            while (true) {
                if ((v and 0x7FL.inv()) == 0L) {
                    out.write(v.toInt())
                    return this
                }
                out.write(((v and 0x7F) or 0x80).toInt())
                v = v ushr 7
            }
        }

        fun tag(fieldNumber: Int, wireType: Int): Writer = varint(((fieldNumber.toLong() shl 3) or wireType.toLong()))

        fun varintField(fieldNumber: Int, value: Long): Writer {
            tag(fieldNumber, WIRE_VARINT)
            return varint(value)
        }

        fun bytesField(fieldNumber: Int, value: ByteArray): Writer {
            tag(fieldNumber, WIRE_BYTES)
            varint(value.size.toLong())
            out.write(value)
            return this
        }

        fun stringField(fieldNumber: Int, value: String): Writer = bytesField(fieldNumber, value.toByteArray(Charsets.UTF_8))

        /** Packs repeated scalar values as one length-delimited field (proto3 default). */
        fun packedVarints(fieldNumber: Int, values: Iterable<Int>): Writer {
            val inner = Writer()
            values.forEach { inner.varint(it.toLong() and 0xFFFFFFFFL) }
            return bytesField(fieldNumber, inner.toByteArray())
        }

        fun toByteArray(): ByteArray = out.toByteArray()
    }

    fun decodeFields(data: ByteArray): List<Field> {
        val result = ArrayList<Field>()
        var pos = 0
        while (pos < data.size) {
            val (tag, p1) = readVarint(data, pos)
            pos = p1
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7L).toInt()
            when (wire) {
                WIRE_VARINT -> {
                    val (v, p2) = readVarint(data, pos)
                    pos = p2
                    result.add(Field(field, wire, longValue = v))
                }
                WIRE_FIXED64 -> {
                    if (pos + 8 > data.size) break
                    var v = 0L
                    for (i in 0 until 8) v = v or ((data[pos + i].toLong() and 0xFF) shl (8 * i))
                    pos += 8
                    result.add(Field(field, wire, longValue = v))
                }
                WIRE_BYTES -> {
                    val (len, p2) = readVarint(data, pos)
                    val n = len.toInt()
                    if (n < 0 || p2 + n > data.size) break
                    pos = p2 + n
                    result.add(Field(field, wire, bytes = data.copyOfRange(p2, p2 + n)))
                }
                WIRE_FIXED32 -> {
                    if (pos + 4 > data.size) break
                    var v = 0L
                    for (i in 0 until 4) v = v or ((data[pos + i].toLong() and 0xFF) shl (8 * i))
                    pos += 4
                    result.add(Field(field, wire, longValue = v))
                }
                else -> break
            }
        }
        return result
    }

    fun readVarint(data: ByteArray, start: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var pos = start
        while (pos < data.size && shift < 64) {
            val b = data[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) break
            shift += 7
        }
        return result to pos
    }
}
