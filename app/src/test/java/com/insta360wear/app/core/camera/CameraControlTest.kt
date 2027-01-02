package com.insta360wear.app.core.camera

import com.insta360wear.app.core.protocol.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

class CameraControlTest {
    private class SimulatedCamera : CameraChannel {
        override val isConnected = true
        var mode = ShootingMode.VIDEO
        val sent = mutableListOf<Pair<Int, ByteArray>>()
        var timeoutCode = -1
        var rejectCode = -1
        var acceptMode = true
        var sensor: Int? = null
        var acceptSensor = true
        var enabled = 0
        var lastTimeout = 0L
        override suspend fun command(code: Int, payload: ByteArray, timeoutMs: Long): Result<CameraProtocol.Response> {
            sent += code to payload
            lastTimeout = timeoutMs
            if (code == timeoutCode) return Result.failure(SocketTimeoutException("timeout"))
            if (code == rejectCode) return Result.failure(CameraCommandException(400, byteArrayOf()))
            var data = byteArrayOf()
            if (code == MessageCode.GET_ACTIVE_SENSOR) sensor?.let { data = CameraCommands.activeSensor(it) }
            if (code == MessageCode.SET_ACTIVE_SENSOR && acceptSensor) sensor = CameraCommands.parseActiveSensor(payload)
            if (code == MessageCode.GET_OPTIONS) {
                val options = Proto.Writer().varintField(40, if (mode.isPhotoMode) mode.subMode.toLong() else 100)
                    .varintField(41, if (mode.isPhotoMode) 100 else mode.subMode.toLong())
                    .varintField(82, 3).varintField(120, enabled.toLong()).toByteArray()
                data = Proto.Writer().bytesField(2, options).toByteArray()
            }
            if (code == MessageCode.SET_OPTIONS && acceptMode) {
                val numbers = CameraMessages.readNumbers(payload, listOf(40, 41, 120))
                ShootingMode.fromOptions(numbers)?.let { mode = it }
                numbers[120]?.let { enabled = it }
            }
            return Result.success(CameraProtocol.Response(200, sent.size, data))
        }
    }

    @Test fun shutterWaitIncludesTheCameraDelayAndIsNeverRepeated(): Unit = runBlocking {
        val camera = SimulatedCamera().apply { mode = ShootingMode.PHOTO }
        val control = CameraControl(camera, 0)
        var sent = 0
        control.start(ShootingMode.PHOTO, timerSeconds = 15) { sent++ }
        assertEquals(30000L, camera.lastTimeout)
        assertEquals(1, sent)
        assertTrue(runCatching { control.start(ShootingMode.PHOTO, timerSeconds = 61) }.isFailure)
        assertTrue(runCatching { control.start(ShootingMode.VIDEO, timerSeconds = 5) }.isFailure)
        assertEquals(1, camera.sent.count { it.first == MessageCode.TAKE_PICTURE })
    }

    @Test fun loopAndSuperUseCameraModeAndStatusIds(): Unit = runBlocking {
        val camera = SimulatedCamera()
        val control = CameraControl(camera, 0)
        for ((mode, id) in listOf(ShootingMode.SUPER_VIDEO to 5, ShootingMode.LOOP to 6)) {
            assertEquals(12 + id, mode.status)
            assertEquals(11 + id, mode.function)
            control.start(mode)
            control.stop(mode)
            val commands = camera.sent.takeLast(2)
            assertEquals(listOf(4, 5), commands.map { it.first })
            assertArrayEquals(byteArrayOf(8, id.toByte()), commands[0].second)
            assertArrayEquals(byteArrayOf(16, id.toByte()), commands[1].second)
            assertEquals(mode, camera.mode)
        }
    }

    @Test fun dashAndGimbalHaveSeparateSelectionCaptureAndStatusCodes(): Unit = runBlocking {
        val camera = SimulatedCamera()
        val control = CameraControl(camera, 0)
        assertNull(CameraMode(100, 12, 3).mode) // live preview, not dashcam
        assertNull(CameraMode(100, 13, 3).mode)
        for ((mode, arg) in listOf(ShootingMode.DASH_CAM to 12, ShootingMode.GIMBAL to 13)) {
            camera.sent.clear()
            assertFalse(control.supports(mode))
            assertTrue(camera.sent.isEmpty())
            control.start(mode)
            control.stop(mode)
            val options = camera.sent.single { it.first == MessageCode.SET_OPTIONS }.second
            assertEquals(arg + 2, CameraMessages.readNumbers(options, listOf(41))[41])
            assertArrayEquals(byteArrayOf(24, (arg + 51).toByte()),
                camera.sent.single { it.first == MessageCode.SET_PHOTOGRAPHY_OPTIONS }.second)
            assertArrayEquals(byteArrayOf(8, arg.toByte()), camera.sent.single { it.first == MessageCode.START_CAPTURE }.second)
            assertArrayEquals(byteArrayOf(16, arg.toByte()), camera.sent.single { it.first == MessageCode.STOP_CAPTURE }.second)
            assertEquals(mode, CameraCommands.parseCaptureStatus(byteArrayOf(10, 2, 8, (arg + 17).toByte()))?.mode)
        }
    }

    @Test fun fallbackOnlyQueriesSmallerReadSetsAndCachesResult(): Unit = runBlocking {
        var rejected = 0
        val camera = object : CameraChannel {
            override val isConnected = true
            override suspend fun command(code: Int, payload: ByteArray, timeoutMs: Long): Result<CameraProtocol.Response> {
                assertTrue(code == 8 || code == 10)
                val ids = Proto.decodeFields(payload).first { it.number == 1 }.bytes
                if (ids.size > 3 || 82.toByte() in ids || 55.toByte() in ids || 121.toByte() in ids && ids.size > 1) {
                    rejected++
                    return Result.failure(CameraCommandException(400, byteArrayOf()))
                }
                val response = Proto.Writer().bytesField(2, Proto.Writer().stringField(48, "camera")
                    .varintField(40, 100).varintField(41, 0).varintField(13, 2)
                    .varintField(120, 1).varintField(121, 0).toByteArray())
                return Result.success(CameraProtocol.Response(200, 1, response.toByteArray()))
            }
        }
        val control = CameraControl(camera, 0)
        repeat(2) {
            assertEquals("camera", control.deviceInfo().cameraType)
            assertEquals(ShootingMode.VIDEO, control.readMode()?.mode)
            assertEquals(2, control.properties(ShootingMode.VIDEO)[13])
        }
        assertEquals(3, rejected)
        assertFalse(control.supports(ShootingMode.SELFIE))
        assertEquals(mapOf(120 to 1, 121 to 0), control.switches())
    }

    @Test fun noAutomaticRetryAfterPhotoTimeout() {
        val camera = SimulatedCamera().apply { timeoutCode = MessageCode.TAKE_PICTURE }
        val control = CameraControl(camera, 0)
        assertThrows(SocketTimeoutException::class.java) { runBlocking { control.start(ShootingMode.PHOTO) } }
        assertEquals(1, camera.sent.count { it.first == MessageCode.TAKE_PICTURE })
    }

    @Test fun sensorReadbackOverridesFocusAndLegacyPeersNeverGetSensorWrites(): Unit = runBlocking {
        val camera = SimulatedCamera().apply { sensor = 2 }
        val control = CameraControl(camera, 0)
        assertFalse(control.readMode()!!.dualLens)
        for (id in listOf(1, 3, 2)) assertEquals(id, control.setSensor(id).sensor)
        assertEquals(3, camera.sent.count { it.first == MessageCode.SET_ACTIVE_SENSOR })
        assertFalse(camera.sent.any { it.first == MessageCode.SET_OPTIONS })
        camera.acceptSensor = false
        assertTrue(runCatching { control.setSensor(1) }.isFailure)
        assertEquals(2, camera.sensor)
        val basic = SimulatedCamera()
        val unsupported = CameraControl(basic, 0)
        assertTrue(unsupported.readMode()!!.dualLens)
        assertTrue(runCatching { unsupported.setSensor(2) }.isFailure)
        assertEquals(1, basic.sent.count { it.first == MessageCode.GET_ACTIVE_SENSOR })
        assertFalse(basic.sent.any { it.first == MessageCode.SET_ACTIVE_SENSOR })
    }

    @Test fun photoModePreviewIsTemporaryUntilTheUserShoots(): Unit = runBlocking {
        val camera = SimulatedCamera().apply { sensor = 2 }
        val control = CameraControl(camera, 0)
        assertEquals(ShootingMode.PHOTO, control.previewMode(ShootingMode.PHOTO).mode)
        assertEquals(ShootingMode.PHOTO, camera.mode)
        control.restorePreviewMode()
        assertEquals(ShootingMode.VIDEO, camera.mode)
        assertFalse(camera.sent.any { it.first in 3..5 })
        control.previewMode(ShootingMode.PHOTO)
        control.start(ShootingMode.PHOTO, verifyBasic = true)
        control.restorePreviewMode()
        assertEquals(ShootingMode.PHOTO, camera.mode)
        assertEquals(1, camera.sent.count { it.first == 3 })
    }

    @Test fun aRejectedModeNeverFiresEvenWithAnAcknowledgedWrite(): Unit = runBlocking {
        val camera = SimulatedCamera().apply { sensor = 2; acceptMode = false }
        val control = CameraControl(camera, 0)
        assertTrue(runCatching { control.previewMode(ShootingMode.PHOTO) }.isFailure)
        assertTrue(runCatching { control.start(ShootingMode.PHOTO, verifyBasic = true) }.isFailure)
        assertFalse(camera.sent.any { it.first == MessageCode.TAKE_PICTURE })
    }

    @Test fun failedModeSwitchNeverTriggersShutter() {
        val camera = SimulatedCamera().apply { rejectCode = MessageCode.SET_OPTIONS }
        val control = CameraControl(camera, 0)
        assertThrows(CameraCommandException::class.java) { runBlocking { control.start(ShootingMode.PHOTO) } }
        assertFalse(camera.sent.any { it.first == MessageCode.TAKE_PICTURE })
    }

    @Test fun anotherLensNeverReceivesAStalePresetOrShutter(): Unit = runBlocking {
        val camera = SimulatedCamera().apply { sensor = 2 }
        val control = CameraControl(camera, 0)
        control.previewMode(ShootingMode.PHOTO, 2)
        camera.sensor = 1
        camera.sent.clear()
        assertTrue(runCatching { control.restorePreviewMode() }.isFailure)
        assertFalse(control.hasTemporaryMode)
        assertTrue(runCatching { control.start(ShootingMode.VIDEO, true, 2) }.isFailure)
        assertTrue(runCatching { control.setSensor(3, 2) }.isFailure)
        assertTrue(runCatching { control.previewMode(ShootingMode.VIDEO, 2) }.isFailure)
        assertTrue(camera.sent.all { it.first == MessageCode.GET_OPTIONS || it.first == MessageCode.GET_ACTIVE_SENSOR })
    }

    @Test fun physicalModeChangeDuringPreviewSurvivesExitAndCancelsPendingShutter(): Unit = runBlocking {
        for (exit in listOf(true, false)) {
            val camera = SimulatedCamera().apply { sensor = 2 }
            val control = CameraControl(camera, 0)
            control.previewMode(ShootingMode.PHOTO, 2)
            camera.mode = ShootingMode.HDR_VIDEO
            camera.sent.clear()
            if (exit) assertEquals(ShootingMode.HDR_VIDEO, control.restorePreviewMode()?.mode)
            else assertTrue(runCatching { control.start(ShootingMode.PHOTO, true, 2) }.exceptionOrNull() is SelectionChanged)
            assertEquals(ShootingMode.HDR_VIDEO, camera.mode)
            assertFalse(control.hasTemporaryMode)
            assertTrue(camera.sent.all { it.first == MessageCode.GET_OPTIONS || it.first == MessageCode.GET_ACTIVE_SENSOR })
        }
    }

    @Test fun pendingPickerChangeIsDistinctFromAnExternalPreset(): Unit = runBlocking {
        val camera = SimulatedCamera().apply { sensor = 2 }
        val control = CameraControl(camera, 0)
        control.readMode()
        camera.mode = ShootingMode.NIGHT
        camera.sent.clear()
        assertTrue(runCatching { control.start(ShootingMode.VIDEO, true, 2) }.exceptionOrNull() is SelectionChanged)
        assertEquals(ShootingMode.NIGHT, camera.mode)
        assertTrue(camera.sent.all { it.first == MessageCode.GET_OPTIONS || it.first == MessageCode.GET_ACTIVE_SENSOR })
        control.start(ShootingMode.VIDEO, true, 2)
        assertEquals(1, camera.sent.count { it.first == MessageCode.START_CAPTURE })
    }

    @Test fun failedRestoreRequiresAConfirmedRetry(): Unit = runBlocking {
        val camera = SimulatedCamera().apply { sensor = 2 }
        val control = CameraControl(camera, 0)
        control.previewMode(ShootingMode.PHOTO)
        camera.acceptMode = false
        assertTrue(runCatching { control.restorePreviewMode() }.isFailure)
        assertTrue(control.hasTemporaryMode)
        camera.acceptMode = true
        assertEquals(ShootingMode.VIDEO, control.restorePreviewMode()?.mode)
        assertFalse(control.hasTemporaryMode)
    }

    @Test fun oneRejectedProfileFieldDoesNotHideOtherControls(): Unit = runBlocking {
        val profile = ModeProfile(mapOf(
            "record_resolution" to ParameterRule(emptyList(), mapOf("default" to listOf("3840_2160_30"))),
            "white_balance" to ParameterRule(emptyList(), mapOf("default" to listOf("0","2000"))),
        ))
        var rejected = 0
        val camera = object : CameraChannel {
            override val isConnected = true
            override suspend fun command(code: Int, payload: ByteArray, timeoutMs: Long): Result<CameraProtocol.Response> {
                assertEquals(MessageCode.GET_PHOTOGRAPHY_OPTIONS, code)
                val ids = Proto.decodeFields(payload).first { it.number == 1 }.bytes
                if (41.toByte() in ids) {
                    rejected++
                    return Result.failure(CameraCommandException(400, byteArrayOf()))
                }
                val options = Proto.Writer().varintField(31, 24).varintField(39, 0)
                val response = Proto.Writer().bytesField(2, options.toByteArray()).varintField(3, 7)
                return Result.success(CameraProtocol.Response(200, 1, response.toByteArray()))
            }
        }
        val control = CameraControl(camera, 0)
        repeat(2) {
            val snapshot = control.readProfile(ShootingMode.VIDEO, profile)
            assertEquals("4K  30 fps", snapshot.choices[31]?.get(24))
            assertEquals("2000 K", snapshot.choices[39]?.get(2000))
        }
        assertEquals(3, rejected)
    }

    @Test fun unsuccessfulReadbackCancelsAdvancedCapture() {
        val camera = SimulatedCamera().apply { acceptMode = false }
        val control = CameraControl(camera, 0)
        assertThrows(IllegalStateException::class.java) { runBlocking { control.start(ShootingMode.TIMELAPSE) } }
        assertFalse(camera.sent.any { it.first == MessageCode.START_TIMELAPSE })
    }

    @Test fun restoresPreviousModesAndDoesNotMutateNormalPreview(): Unit = runBlocking {
        val camera = SimulatedCamera()
        val control = CameraControl(camera, 0)
        control.startPreview()
        control.stopStream()
        control.restorePreviewMode()
        assertEquals(listOf(1, 2), camera.sent.map { it.first })
        for (mode in ShootingMode.entries) {
            camera.mode = mode
            val original = control.readMode()
            assertEquals(mode, original?.mode)
            control.useLiveView(original)
            assertTrue(control.liveView)
            control.restorePreviewMode()
            assertFalse(control.liveView)
            assertEquals(mode, camera.mode)
        }
    }

    @Test fun intervalAndTimelapseHaveTheirOwnStopCommands(): Unit = runBlocking {
        val camera = SimulatedCamera()
        val control = CameraControl(camera, 0)
        for (mode in listOf(ShootingMode.INTERVAL, ShootingMode.TIMELAPSE, ShootingMode.STARLAPSE)) {
            control.start(mode)
            control.stop(mode)
            assertEquals(listOf(22, 23), camera.sent.takeLast(2).map { it.first })
            assertArrayEquals(mode.stopBody(), camera.sent.last().second)
        }
    }

    @Test fun readBackSettingsAndRejectMissingConfirmation() {
        val camera = SimulatedCamera()
        val control = CameraControl(camera, 0)
        runBlocking { control.setSwitch(120, true) }
        assertEquals(1, camera.enabled)
        camera.acceptMode = false
        assertThrows(IllegalStateException::class.java) { runBlocking { control.setSwitch(120, false) } }
    }
}
