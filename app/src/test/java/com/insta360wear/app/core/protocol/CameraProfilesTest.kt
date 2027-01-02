package com.insta360wear.app.core.protocol

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CameraProfilesTest {
    private fun lens(sphere: Boolean) = """
      {
        "video_sub_mode":["VIDEO_NORMAL","VIDEO_TIMELAPSE","VIDEO_FUTURE"],
        "photo_sub_mode":["PHOTO_SINGLE"],
        "VIDEO_NORMAL":{
            "support_attrs":["record_resolution","exposure_program","exposure_iso","exposure_shutter_speed","hdr_switch","hdr_support","color_mode","i_log_switch"],
            "record_resolution":{"list":{"default":["${if (sphere) "7680_3840_30" else "3840_3840_30"}","5760_2880_30","bad"]}},
            "exposure_program":{"list":{"default":["FULL_AUTO","MANUAL"]}},
            "exposure_iso":{"list":{"default":["100","200","400","-1","999999999"]}},
            "exposure_shutter_speed":{"list":{"default":["1/60","1/30","1/15","1/0","NaN"]}},
            "hdr_support":{"list":{"default":["5760_2880_30"]}},
            "hdr_switch":{"list":{"default":["false","true"]}},
            "i_log_switch":{"depend_on":["hdr_switch","record_resolution"],"list":{"default":["false"],"true|5760_2880_30":["false","true"]}},
            "color_mode":{"depend_on":["i_log_switch"],"list":{"default":[],"false":["STANDARD","VIVID","FLAT"]}}
        },
        "PHOTO_SINGLE":{"support_attrs":["photo_resolution"],"photo_resolution":{"list":{"default":["5984_5984","2976_2976"]}}},
        "VIDEO_TIMELAPSE":{
            "support_attrs":["record_resolution","lapse_time"],
            "record_resolution":{"list":{"default":["7680_3840_30","5760_2880_30"]}},
            "lapse_time":{"depend_on":["record_resolution"],"list":{"default":["0.5","1","2","5"],"7680_3840_30":["2","5"]}}
        }
      }
    """
    private val data = """{"SphereTest":${lens(true)},"FisheyesTest":${lens(false)}}""".toByteArray()

    private fun zip(json: ByteArray, name: String = "camera_params.json"): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { it.putNextEntry(ZipEntry(name)); it.write(json); it.closeEntry() }
        return out.toByteArray()
    }

    @Test fun compressedProfileUsesActiveLensForReusedResolutionIds() {
        val profiles = requireNotNull(CameraProfiles.parse(zip(data)))
        for (dual in listOf(false, true)) {
            val modes = requireNotNull(profiles.forLens(dual)).modes
            assertEquals(setOf(ShootingMode.VIDEO, ShootingMode.PHOTO, ShootingMode.TIMELAPSE), modes.keys)
            val video = modes.getValue(ShootingMode.VIDEO)
            val properties = mapOf(31 to 167, 63 to 0, 72 to 0, 18 to 0, -1 to 5, -2 to 200)
            val choices = ProfileSettings.choices(video, properties)
            assertEquals(if (dual) "8K  30 fps" else "3840×3840  30 fps", choices[31]?.get(167))
            assertFalse(choices.containsKey(63))
            assertFalse(choices.containsKey(CameraSettings.ISO))
            assertEquals(setOf(0, 2, 3), choices[18]?.keys)
            val advanced = ProfileSettings.choices(video, properties + mapOf(31 to 10, 63 to 1, 72 to 1, -1 to 3, -3 to 16667))
            assertEquals(setOf(100, 200, 400), advanced[CameraSettings.ISO]?.keys)
            assertEquals(setOf(16667, 33333), advanced[CameraSettings.SHUTTER_US]?.keys)
            assertEquals(setOf(0, 1), advanced[CameraSettings.VIDEO_HDR]?.keys)
            assertEquals(setOf(0, 1), advanced[CameraSettings.I_LOG]?.keys)
            assertFalse(advanced.containsKey(18))
            assertTrue(ProfileSettings.types(ShootingMode.VIDEO, video).all { it > 0 })
        }
    }

    @Test fun acceptsDeclaredVideoModesOnlyInTheCorrectLensAndGroup() {
        val profile = """{"Sphere":{
            "photo_sub_mode":["PHOTO_SINGLE","VIDEO_HDR"],
            "video_sub_mode":["VIDEO_NORMAL","VIDEO_DASHCAM","VIDEO_GIMBAL","PHOTO_STARLAPSE","VIDEO_LIVEVIEW"],
            "PHOTO_SINGLE":{},"VIDEO_NORMAL":{},"VIDEO_HDR":{},"VIDEO_DASHCAM":{},"VIDEO_GIMBAL":{},
            "PHOTO_STARLAPSE":{},"VIDEO_LIVEVIEW":{}},"Fisheyes":${lens(false)}}"""
        val parsed = requireNotNull(CameraProfiles.parse(profile.toByteArray()))
        assertEquals(setOf(ShootingMode.PHOTO, ShootingMode.VIDEO, ShootingMode.DASH_CAM, ShootingMode.GIMBAL),
            parsed.forLens(true)?.modes?.keys)
        assertTrue(parsed.forLens(false)!!.modes.keys.none { it.requiresProfile })
    }

    @Test fun presetTimerUsesSecondsAndDoesNotWriteTheGlobalTimer() {
        val profile = ModeProfile(mapOf("photography_self_timer" to ParameterRule(emptyList(),
            mapOf("default" to listOf("0", "3", "5", "10", "15", "-1", "NaN", "61", "3000")))))
        assertEquals(listOf(26), ProfileSettings.types(ShootingMode.PHOTO, profile))
        assertFalse(26 in ProfileSettings.types(ShootingMode.VIDEO, profile))
        assertTrue(ProfileSettings.choices(profile, emptyMap()).isEmpty())
        assertTrue(ProfileSettings.choices(profile, mapOf(26 to 1024)).isEmpty())
        val choices = ProfileSettings.choices(profile, mapOf(26 to 0)).getValue(26)
        assertEquals(listOf(0, 3, 5, 10, 15), choices.keys.toList())
        assertEquals("Off", choices[0])
        val props = Photography(mapOf(26 to 0), null)
        val body = props.change(ShootingMode.PHOTO, 26, 15, choices)
        assertArrayEquals(byteArrayOf(26), Proto.decodeFields(body).first().bytes)
        assertEquals(mapOf(26 to 15), CameraMessages.readNumbers(body, listOf(23, 26)))
        assertEquals(6L, Proto.decodeFields(body).last().longValue)
        assertThrows(IllegalArgumentException::class.java) { props.change(ShootingMode.VIDEO, 26, 5, choices) }
        assertThrows(IllegalArgumentException::class.java) { props.change(ShootingMode.PHOTO, 26, 1, choices) }
    }

    @Test fun capacityOptionsDistinguishAnExplicitZeroFromUnsupported() {
        val payload = Proto.Writer().packedVarints(1, listOf(9, 20))
            .bytesField(2, Proto.Writer().bytesField(20, byteArrayOf(8, 2)).toByteArray()).toByteArray()
        val options = requireNotNull(CameraMessages.parseGetOptionsResp(payload))
        assertEquals(2, options.storageCardState)
        assertEquals(0, options.numbers[9])
        assertNull(options.numbers[10])
    }

    @Test fun intervalChoicesFollowResolutionAndPreserveDuration() {
        val lens = requireNotNull(CameraProfiles.parse(data)?.forLens(true))
        val profile = lens.modes.getValue(ShootingMode.TIMELAPSE)
        fun intervals(size: Int) = ProfileSettings.choices(profile, mapOf(31 to size, -4 to 2000))[-4]!!.keys
        assertEquals(setOf(2000, 5000), intervals(167))
        assertEquals(setOf(500, 1000, 2000, 5000), intervals(10))
        val raw = Proto.Writer().varintField(1, 600).varintField(2, 3000).varintField(4, 10).toByteArray()
        val options = TimelapseOptions.read(Proto.Writer().bytesField(1, raw).toByteArray())!!
        val body = Proto.decodeFields(options.setInterval(ShootingMode.INTERVAL, 5000))
        assertEquals(2L, body.last().longValue)
        assertEquals(listOf(600L, 5000L, 10L), Proto.decodeFields(body.first().bytes).map { it.longValue })
        assertThrows(IllegalArgumentException::class.java) { options.setInterval(ShootingMode.PHOTO, 1000) }
    }

    @Test fun rejectUnrecognizedAndOversizedProfiles() {
        assertNull(CameraProfiles.parse(byteArrayOf()))
        assertNull(CameraProfiles.parse(zip(data, "../camera_params.json")))
        assertNull(CameraProfiles.parse(zip(ByteArray(700000) { 32 } + data)))
        assertNull(CameraProfiles.parse(("{".repeat(128) + "}").toByteArray()))
        assertNull(CameraProfiles.parse(zip(data).copyOf(50)))
        assertNull(CameraProfiles.parse("""{"Sphere":{"video_sub_mode":["VIDEO_NORMAL"]}}""".toByteArray()))
        val single = """{"FisheyesTest":${lens(false)}}""".toByteArray()
        assertNull(CameraProfiles.parse(single)?.forLens(true))
    }

    @Test fun exposureWritePreservesCompanionValuesAndNeverUsesSyntheticIds() {
        val expected = Exposure(3, 200, 1.0 / 240)
        val options = Proto.Writer().bytesField(20, expected.encode()).varintField(7, -7).toByteArray()
        val payload = Proto.Writer().bytesField(2, options).varintField(3, 6).toByteArray()
        val photo = Photography.read(payload, ShootingMode.PHOTO, listOf(20, 7))
        assertEquals(expected, photo.exposure)
        assertEquals(-7, photo.values[7])
        val body = photo.change(ShootingMode.PHOTO, CameraSettings.ISO, 400, mapOf(400 to "400"))
        val fields = Proto.decodeFields(body)
        assertArrayEquals(byteArrayOf(20, 21), fields.first().bytes)
        for (f in Proto.decodeFields(fields[1].bytes)) assertEquals(expected.copy(iso = 400), Exposure.read(f.bytes))
        assertThrows(IllegalArgumentException::class.java) { photo.change(ShootingMode.PHOTO, -2, 800, mapOf(400 to "400")) }
        assertThrows(IllegalStateException::class.java) { Photography.read(payload, ShootingMode.VIDEO, listOf(21)) }
    }

    @Test fun activeSensorTakesPriorityOverFocusAndRejectsInvalidResponses() {
        assertEquals(2, CameraCommands.parseActiveSensor(byteArrayOf(8, 2)))
        assertNull(CameraCommands.parseActiveSensor(byteArrayOf(8, 4)))
        assertNull(CameraCommands.parseActiveSensor(byteArrayOf(8, 1, 8, 3)))
        assertTrue(CameraMode(100, 0, 2, 3).dualLens)
        assertFalse(CameraMode(100, 0, 3, 2).dualLens)
    }
}
