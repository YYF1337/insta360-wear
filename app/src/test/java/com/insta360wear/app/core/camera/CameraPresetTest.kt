package com.insta360wear.app.core.camera

import com.insta360wear.app.core.data.DeviceUiState
import com.insta360wear.app.core.data.LinkType
import com.insta360wear.app.core.protocol.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CameraPresetTest {
    private fun list(vararg options: String) = ParameterRule(emptyList(), mapOf("default" to options.toList()))
    private val profile = ModeProfile(mapOf(
        "record_resolution" to list("3840_2160_60", "3840_2160_30"),
        "white_balance" to list("0", "4000"),
        "exposure_program" to list("FULL_AUTO", "MANUAL"),
        "exposure_iso" to list("100", "400"),
        "exposure_shutter_speed" to list("1/30", "1/60", "1/120"),
    ))
    private val values = mapOf(31 to 24, 39 to 4000, -1 to 3, -2 to 400, -3 to 33333, 41 to 321)
    private val state = DeviceUiState(link = LinkType.WIFI, initialized = true, profiled = true, model = "Fixture",
        firmware = "1.0", serialNumber = "fixture-camera-A", activeSensor = 2, properties = values,
        settingChoices = ProfileSettings.choices(profile, values))
    private val preset = requireNotNull(CameraPreset.current(state))

    @Test fun slotsRequireAMatchingIdentifiedLensFirmwareAndMode() {
        assertNull(CameraPreset.current(state.copy(link = LinkType.BLE)))
        assertNull(CameraPreset.current(state.copy(serialNumber = "unknown")))
        assertNull(CameraPreset.current(state.copy(activeSensor = null)))
        assertNull(CameraPreset.current(state.copy(profiled = false)))
        assertEquals(preset.scope, CameraPreset.scope(state.copy(battery = 20)))
        for (other in listOf(state.copy(activeSensor = 1), state.copy(serialNumber = "fixture-camera-B"),
            state.copy(mode = ShootingMode.PHOTO), state.copy(firmware = "1.1"))) {
            assertNotEquals(preset.scope, CameraPreset.scope(other))
        }
        assertFalse(preset.scope.contains(state.serialNumber))
        assertFalse(preset.encode().contains(state.serialNumber))
        assertFalse(41 in preset.fields)
        assertTrue(preset.matches(values + (41 to 12)))
    }

    @Test fun savedFieldsRoundTripButUnknownOrCorruptDataIsRejected() {
        assertEquals(preset, CameraPreset.decode(preset.scope, preset.encode()))
        for (bad in listOf("", "[]", "[[41,10,\"10\"]]", "[[31,24,\"a\"],[31,23,\"b\"]]",
            "[[31,3000000000,\"x\"]]", "[[31,1.0,\"x\"]]", "[[26,false,\"x\"]]", "[[31,1,\"\"]]")) {
            assertNull(bad, CameraPreset.decode(preset.scope, bad))
        }
    }

    @Test fun preflightChecksExposureAndFrameRateDependenciesWithoutTrustingDisplayedFallbacks() {
        val live = mapOf(31 to 23, 39 to 0, -1 to 5, -2 to 100, -3 to 8333)
        val plan = requireNotNull(preset.plan(profile, live))
        assertEquals(5, plan.size)
        assertTrue(plan.indexOf(-1) < plan.indexOf(-2))
        assertTrue(plan.indexOf(31) < plan.indexOf(-3))
        assertEquals(emptyList<Int>(), preset.plan(profile, values))
        assertNull(preset.plan(profile, live - 39))
        val badSize = preset.copy(fields = preset.fields + (31 to CameraPreset.Field(23, "4K  60 fps")))
        assertNull(badSize.plan(profile, live))
        val invalid = preset.copy(fields = preset.fields + (39 to CameraPreset.Field(5000, "5000 K")))
        assertTrue(5000 in ProfileSettings.choices(profile, values + (39 to 5000)).getValue(39))
        assertNull(invalid.plan(profile, live))
    }

    private class Peer : CameraChannel {
        override val isConnected = true
        val actual = mutableMapOf(31 to 23, 39 to 0)
        val writes = mutableListOf<Int>()
        var reject = false
        override suspend fun command(code: Int, payload: ByteArray, timeoutMs: Long): Result<CameraProtocol.Response> {
            val response = Proto.Writer()
            when (code) {
                MessageCode.GET_PHOTOGRAPHY_OPTIONS -> response.bytesField(2, Proto.Writer()
                    .varintField(31, actual.getValue(31).toLong()).varintField(39, actual.getValue(39).toLong()).toByteArray())
                MessageCode.SET_PHOTOGRAPHY_OPTIONS -> {
                    val requested = CameraMessages.readNumbers(payload, listOf(31, 39))
                    writes += requested.keys.single()
                    if (!reject) actual.putAll(requested)
                }
                else -> error("Unexpected command $code")
            }
            return Result.success(CameraProtocol.Response(200, 1, response.toByteArray()))
        }
    }

    @Test fun aReportedButUnlistedWhiteBalanceIsShownWithoutPoisoningTheRestOfThePreset() = runBlocking {
        val peer = Peer().apply { actual[39] = 5000 }
        val read = CameraControl(peer, 0).readProfile(ShootingMode.VIDEO, profile)
        val choices = read.choices.getValue(39)
        assertFalse(5000 in choices)
        assertEquals("5000 K", ProfileSettings.forDisplay(39, 5000, choices)[5000])
        val saved = requireNotNull(CameraPreset.current(state.copy(properties = read.values, settingChoices = read.choices)))
        assertEquals(setOf(31), saved.fields.keys)
        assertEquals(listOf(31), saved.plan(profile, read.values + (31 to 24)))
        assertTrue(peer.writes.isEmpty())
    }

    @Test fun aRejectedSettingOrBodyChangeStopsRemainingWritesAndNeverFiresCapture() = runBlocking {
        val settings = preset.copy(fields = preset.fields.filterKeys { it in listOf(31, 39) })
        suspend fun restore(peer: Peer, guard: () -> Unit = {}) {
            val control = CameraControl(peer, settleMs = 0)
            control.restorePreset(ShootingMode.VIDEO, profile, settings, mapOf(31 to 23, 39 to 0),
                guard = { guard() }, observe = {})
        }
        val success = Peer()
        restore(success)
        assertTrue(settings.matches(success.actual))
        assertEquals(listOf(31, 39), success.writes)
        val rejected = Peer().apply { reject = true }
        assertTrue(runCatching { restore(rejected) }.isFailure)
        assertEquals(listOf(31), rejected.writes)
        val changed = Peer()
        assertTrue(runCatching { restore(changed) { if (changed.writes.isNotEmpty()) error("Body changed") } }.isFailure)
        assertEquals(listOf(31), changed.writes)
        val stale = Peer().apply { actual[39] = 4000 }
        assertTrue(runCatching { restore(stale) }.isFailure)
        assertTrue(stale.writes.isEmpty())
    }
}
