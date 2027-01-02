package com.insta360wear.app.core.protocol

import com.insta360wear.app.core.protocol.CameraSettings as Setting
import kotlin.math.roundToInt

/** Converts the firmware's symbolic choices into a bounded list of known, writable values. */
internal object ProfileSettings {
    private val programs = listOf("AUTO", "ISO_PRIORITY", "SHUTTER_PRIORITY", "MANUAL", "ADAPTIVE", "FULL_AUTO")
    private val hdrModes = listOf("OFF", "ON", "AEB")
    private val fields = linkedMapOf(
        Setting.VIDEO_SIZE to "record_resolution", Setting.PHOTO_RESOLUTION to "photo_resolution",
        Setting.PHOTO_TIMER to "photography_self_timer",
        Setting.FOV to "fov_type", Setting.LOOP_SECONDS to "record_duration",
        Setting.CAPTURE_SECONDS to "record_duration", Setting.INTERVAL_MS to "lapse_time",
        Setting.TIME_SHIFT_SPEED to "accelerate_frequency", Setting.BURST_PAIR to "burst_capture_params",
        Setting.RAW_TYPE to "raw_capture_type", Setting.PHOTO_HDR to "hdr_photo_mode",
        Setting.VIDEO_HDR to "hdr_switch", Setting.AEB_COUNT to "aeb_capture_num",
        Setting.PROGRAM to "exposure_program", Setting.ISO to "exposure_iso",
        Setting.SHUTTER_US to "exposure_shutter_speed", Setting.EV to "exposure_bias",
        Setting.ISO_LIMIT to "video_iso_top_limit", Setting.KELVIN to "white_balance",
        Setting.PANO_EXPOSURE to "exposure_individual", Setting.GAMMA to "color_mode",
        Setting.I_LOG to "i_log_switch", Setting.PURE_ENHANCE to "pure_video_enhance_switch",
    )
    private val enums = mapOf(
        Setting.PROGRAM to programs.zip(listOf("Auto", "ISO priority", "Shutter priority", "Manual", "Adaptive", "Full auto")),
        Setting.PHOTO_HDR to hdrModes.zip(listOf("Off", "On", "AEB")),
        Setting.GAMMA to listOf("STANDARD" to "Standard", "LOG" to "LOG", "VIVID" to "Vivid", "FLAT" to "Flat"),
        Setting.PANO_EXPOSURE to listOf("off" to "Off", "light_individual" to "Balanced", "individual" to "Independent"),
    )
    private val fov = mapOf("WIDE" to 0, "LINEAR" to 1, "ULTRAWIDE" to 2, "NARROW" to 3, "POV" to 4,
        "LINEARPLUS" to 5, "FPV" to 7, "SUPER" to 8, "DEWARP" to 13, "MEGA_VIEW" to 14)
    private val raw = mapOf("OFF" to 0, "DNG" to 1, "RAW" to 1, "PURESHOT" to 3, "PURESHOT_RAW" to 4,
        "INSP" to 5, "INSP_RAW" to 6)

    fun types(mode: ShootingMode, profile: ModeProfile) = buildSet {
        for ((id, key) in fields) {
            if (!profile.has(key)) continue
            when (id) {
                Setting.PROGRAM, Setting.ISO, Setting.SHUTTER_US -> add(if (mode.isPhotoMode) Setting.STILL_EXPOSURE else Setting.VIDEO_EXPOSURE)
                Setting.INTERVAL_MS -> Unit
                Setting.PHOTO_TIMER -> if (mode.isPhotoMode) add(id)
                Setting.CAPTURE_SECONDS -> if (mode != ShootingMode.LOOP) add(id)
                Setting.LOOP_SECONDS -> if (mode == ShootingMode.LOOP) add(id)
                Setting.BURST_PAIR -> { add(Setting.BURST_COUNT); add(Setting.BURST_SECONDS) }
                else -> add(id)
            }
        }
        if (!mode.isPhotoMode) add(Setting.REMAINING_TIME)
    }.toList()

    fun choices(profile: ModeProfile, values: Map<Int, Int>, includeCurrent: Boolean = true): Map<Int, Map<Int, String>> {
        val resolution = profile.options("record_resolution").firstOrNull { CameraSizes.video[it] == values[Setting.VIDEO_SIZE] }
        val program = values[Setting.PROGRAM]
        val current = buildMap {
            resolution?.let { put("record_resolution", it) }
            program?.let { programs.getOrNull(it) }?.let { put("exposure_program", it) }
            values[Setting.PHOTO_HDR]?.let { hdrModes.getOrNull(it) }?.let { put("hdr_photo_mode", it) }
            values[Setting.AEB_COUNT]?.let { put("aeb_capture_num", it.toString()) }
            for (id in listOf(Setting.VIDEO_HDR, Setting.I_LOG, Setting.PURE_ENHANCE)) {
                values[id]?.let { put(fields.getValue(id), (it == 1).toString()) }
            }
        }
        return buildMap {
            for ((id, key) in fields) {
                val actual = values[id] ?: continue
                when (id) {
                    Setting.PHOTO_TIMER -> if (actual !in 0..60) continue
                    Setting.ISO -> if (program != 1 && program != 3) continue
                    Setting.SHUTTER_US -> if (program != 2 && program != 3) continue
                    Setting.ISO_LIMIT -> if (program == 1 || program == 3) continue
                    Setting.EV -> if (program == 3 && current["hdr_photo_mode"] != "AEB") continue
                    Setting.VIDEO_HDR -> if (profile.has("hdr_support") && resolution !in profile.options("hdr_support")) continue
                }
                val options = linkedMapOf<Int, String>()
                for (token in profile.options(key, current)) {
                    val pair = option(id, token) ?: continue
                    if (id == Setting.SHUTTER_US && resolution != null && pair.first > 0) {
                        val fps = resolution.split('_').getOrNull(2)?.toIntOrNull()
                        if (fps != null && fps > 0 && pair.first > (1_000_000.0 / fps).roundToInt()) continue
                    }
                    options[pair.first] = pair.second
                }
                if (options.isEmpty()) continue
                put(id, if (includeCurrent) forDisplay(id, actual, options) else options)
            }
        }
    }

    fun forDisplay(id: Int, actual: Int, options: Map<Int, String>) =
        if (actual in options) options else options + (actual to formatActual(id, actual))

    private fun formatActual(id: Int, n: Int): String = when (id) {
        Setting.EV -> "${n / 10.0} EV"
        Setting.KELVIN -> if (n == 0) "Auto" else "$n K"
        Setting.ISO, Setting.ISO_LIMIT -> if (n == 0) "Auto" else "$n"
        Setting.SHUTTER_US -> if (n == 0) "Auto" else "${n / 1e6} s"
        Setting.INTERVAL_MS -> "${n / 1000.0} s"
        Setting.PHOTO_TIMER -> if (n == 0) "Off" else "$n s"
        Setting.CAPTURE_SECONDS, Setting.LOOP_SECONDS -> if (n == 0) "Unlimited" else "$n s"
        Setting.PROGRAM, Setting.PHOTO_HDR, Setting.GAMMA, Setting.PANO_EXPOSURE -> enums[id]?.getOrNull(n)?.second ?: "#$n"
        else -> Setting.choices[id]?.getOrNull(n) ?: "#$n"
    }

    private fun option(id: Int, token: String): Pair<Int, String>? {
        enums[id]?.let { names ->
            val index = names.indexOfFirst { it.first == token }
            return names.getOrNull(index)?.let { index to it.second }
        }
        fun integer(bounds: IntRange) = token.toIntOrNull()?.takeIf { it in bounds }
        return when (id) {
            Setting.VIDEO_SIZE -> CameraSizes.video[token]?.let { it to CameraSizes.label(token) }
            Setting.PHOTO_RESOLUTION -> CameraSizes.photo[token]?.let { it to CameraSizes.label(token) }
            Setting.FOV, Setting.RAW_TYPE -> (if (id == Setting.FOV) fov else raw)[token]?.let {
                it to Setting.choices.getValue(id)[it]
            }
            Setting.PURE_ENHANCE, Setting.VIDEO_HDR, Setting.I_LOG -> when (token) {
                "true" -> 1 to "On"
                "false" -> 0 to "Off"
                else -> null
            }
            Setting.KELVIN -> integer(0..15000)?.takeIf { it == 0 || it >= 1000 }?.let { it to formatActual(id, it) }
            Setting.ISO, Setting.ISO_LIMIT -> integer(0..409600)?.let { it to formatActual(id, it) }
            Setting.PHOTO_TIMER -> integer(0..60)?.let { it to formatActual(id, it) }
            Setting.AEB_COUNT -> integer(1..99)?.let { it to it.toString() }
            Setting.EV -> token.toDoubleOrNull()?.takeIf { it in -8.0..8.0 }?.let {
                (it * 10).roundToInt() to (if (it > 0) "+$token EV" else "$token EV")
            }
            Setting.TIME_SHIFT_SPEED -> integer(0..1000)?.let { it to if (it == 0) "Auto" else "$it×" }
            Setting.LOOP_SECONDS, Setting.CAPTURE_SECONDS -> integer(0..86400)?.let {
                it to when {
                    it == 0 -> "Unlimited"
                    it % 3600 == 0 -> "${it / 3600} h"
                    it % 60 == 0 -> "${it / 60} min"
                    else -> "$it s"
                }
            }
            Setting.INTERVAL_MS -> token.toDoubleOrNull()?.takeIf { it in 0.1..86400.0 }
                ?.let { (it * 1000).roundToInt() to "$token s" }
            Setting.BURST_PAIR -> {
                val count = token.substringBefore('/').toIntOrNull() ?: return null
                val seconds = token.substringAfter('/', "").toIntOrNull() ?: return null
                if (count in 1..999 && seconds in 1..999) (count * 1000 + seconds) to "$count / $seconds s" else null
            }
            Setting.SHUTTER_US -> shutterSeconds(token)?.let { (it * 1e6).roundToInt() to if (it == 0.0) "Auto" else "$token s" }
            else -> null
        }
    }

    fun shutterSeconds(token: String): Double? {
        val value = if (token.startsWith("1/")) {
            1.0 / (token.drop(2).toDoubleOrNull() ?: return null)
        } else token.toDoubleOrNull() ?: return null
        return value.takeIf { it == 0.0 || it in 0.000001..1200.0 }
    }
}
