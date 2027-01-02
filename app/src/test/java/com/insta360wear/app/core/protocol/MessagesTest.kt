package com.insta360wear.app.core.protocol

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class MessagesTest {
    @Test fun varintRoundTrip() {
        for (value in listOf(0L, 1L, 127L, 128L, 255L, 256L, 65535L, Long.MIN_VALUE, Long.MAX_VALUE, -1L)) {
            val bytes = Proto.Writer().varint(value).toByteArray()
            assertEquals(value to bytes.size, Proto.readVarint(bytes, 0))
        }
        val random = Random(27)
        repeat(1000) {
            val bytes = Proto.Writer().varintField(127, random.nextLong()).stringField(128, "相机").toByteArray()
            val fields = Proto.decodeFields(bytes)
            assertEquals(127, fields.first().number)
            assertEquals("相机", fields.last().bytes.decodeToString())
        }
    }

    @Test fun rejectPartialProtobufFields() {
        for (invalid in listOf(
            byteArrayOf(8), byteArrayOf(9, 0), byteArrayOf(13, 1, 2, 3), byteArrayOf(0),
            byteArrayOf(10, 99, 0), byteArrayOf(10, -1, -1, -1, -1, 7), byteArrayOf(8) + ByteArray(12) { -1 },
        )) assertThrows(IllegalArgumentException::class.java) { Proto.decodeFields(invalid) }
    }

    @Test fun readDeviceInfoAndLargeCardSizes() {
        val battery = Proto.Writer().varintField(1, 1).varintField(2, 67).varintField(3, 100).toByteArray()
        val sd = Proto.Writer().varintField(2, 90000000000).varintField(3, 128000000000).toByteArray()
        val opts = Proto.Writer().bytesField(11, battery).bytesField(20, sd).stringField(48, "Insta360 GO 3S")
            .varintField(19, 1700000000).varintField(82, 1).toByteArray()
        val data = CameraMessages.parseGetOptionsResp(Proto.Writer().bytesField(2, opts).toByteArray())!!
        assertEquals(67, data.batteryLevel)
        assertEquals(true, data.charging)
        assertEquals(90000000000L, data.storageFreeBytes)
        assertEquals(128000000000L, data.storageTotalBytes)
        assertEquals(1700000000L, data.activateTime)
        assertEquals("Insta360 GO 3S", data.cameraType)
        assertEquals(1, data.numbers[82])
    }

    @Test fun onlyReturnedOptionsGetDefaultZeros() {
        val opts = Proto.Writer().varintField(40, 100).varintField(82, 3).toByteArray()
        val data = Proto.Writer().packedVarints(1, listOf(40, 41)).bytesField(2, opts).toByteArray()
        val mode = CameraMode.parse(data)!!
        assertTrue(mode.dualLens)
        assertEquals(ShootingMode.VIDEO, mode.mode)
        assertNull(CameraMessages.readNumbers(data, listOf(42))[42])
        val sparse = Proto.Writer().varintField(1, 121).bytesField(2, byteArrayOf()).toByteArray()
        assertEquals(mapOf(121 to 0), CameraMessages.readNumbers(sparse, listOf(120, 121)))
    }

    @Test fun x5MissingFunctionIdRequiresEchoedOptionIdsAndSize() {
        val options = Proto.Writer().varintField(31, 167).varintField(39, 0).toByteArray()
        val fields = Proto.Writer().varintField(1, 13).varintField(1, 14).varintField(1, 31).bytesField(2, options)
        val mode = ShootingMode.TIMELAPSE
        assertTrue(CameraSettings.matchesFunction(fields.toByteArray(), mode))
        assertFalse(CameraSettings.matchesFunction(fields.toByteArray(), ShootingMode.HDR_PHOTO))
        assertFalse(CameraSettings.matchesFunction(Proto.Writer().bytesField(2, options).toByteArray(), mode))
        assertFalse(CameraSettings.matchesFunction(fields.varintField(3, 7).toByteArray(), mode))
    }

    @Test fun statusAndModeWireMapping() {
        for (mode in ShootingMode.entries) {
            val body = Proto.Writer().varintField(1, mode.status.toLong()).varintField(2, 17).toByteArray()
            val result = CameraCommands.parseCaptureStatus(Proto.Writer().bytesField(1, body).toByteArray())!!
            assertEquals(mode, result.mode)
            assertEquals(17, result.captureTime)
            if (!mode.oneShot) {
                val stop = Proto.decodeFields(mode.stopBody()).single()
                assertEquals(if (mode.kind == ShootingMode.Kind.LAPSE) 1 else 2, stop.number)
                assertEquals(mode.argument, stop.longValue.toInt())
            }
        }
        assertTrue(CameraCommands.parseCaptureStatus(byteArrayOf(10, 0))!!.idle)
        assertNull(CameraCommands.parseCaptureStatus(byteArrayOf()))
        assertArrayEquals(byteArrayOf(8, 2), ShootingMode.INTERVAL.startBody())
        assertArrayEquals(byteArrayOf(16, 4), ShootingMode.TIME_SHIFT.stopBody())
    }
}
