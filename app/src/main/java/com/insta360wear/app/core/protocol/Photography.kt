package com.insta360wear.app.core.protocol

import com.insta360wear.app.core.protocol.CameraSettings as Setting
import kotlin.math.roundToInt

/** Retain the exact shutter value and the rest of the current tuple when editing a single control. */
internal data class Exposure(val program: Int, val iso: Int, val seconds: Double) {
    init {
        require(program in 0..5 && iso in 0..409600 && seconds in 0.0..1200.0)
    }
    val micros get() = (seconds * 1e6).roundToInt()
    fun encode(): ByteArray = Proto.Writer().varintField(1, program.toLong()).varintField(2, iso.toLong())
        .doubleField(3, seconds).toByteArray()

    companion object {
        fun read(data: ByteArray): Exposure? {
            val fields = Proto.decodeFields(data)
            val program = fields.lastOrNull { it.number == 1 && it.wireType == Proto.WIRE_VARINT }?.longValue ?: 0
            val iso = fields.lastOrNull { it.number == 2 && it.wireType == Proto.WIRE_VARINT }?.longValue ?: 0
            val seconds = fields.lastOrNull { it.number == 3 && it.wireType == Proto.WIRE_FIXED64 }
                ?.let { Double.fromBits(it.longValue) } ?: 0.0
            if (program !in 0L..5L || iso !in 0L..409600L || seconds !in 0.0..1200.0) return null
            return Exposure(program.toInt(), iso.toInt(), seconds)
        }
    }
}

internal data class Photography(val values: Map<Int, Int>, val exposure: Exposure?) {
    fun change(mode: ShootingMode, id: Int, value: Int, choices: Map<Int, String>): ByteArray {
        require(id in values && value in choices)
        return when (id) {
            Setting.ISO, Setting.PROGRAM, Setting.SHUTTER_US -> {
                val tuple = requireNotNull(exposure)
                val updated = when (id) {
                    Setting.ISO -> tuple.copy(iso = value)
                    Setting.PROGRAM -> tuple.copy(program = value)
                    else -> {
                        val label = choices.getValue(value).removeSuffix(" s")
                        val seconds = if (value == 0) 0.0 else requireNotNull(ProfileSettings.shutterSeconds(label))
                        require((seconds * 1e6).roundToInt() == value)
                        tuple.copy(seconds = seconds)
                    }
                }
                val fields = if (mode.isPhotoMode) listOf(Setting.STILL_EXPOSURE, Setting.VIDEO_EXPOSURE)
                    else listOf(Setting.VIDEO_EXPOSURE)
                val body = Proto.Writer()
                for (field in fields) body.bytesField(field, updated.encode())
                CameraCommands.setPhotography(mode.function, fields, body.toByteArray())
            }
            Setting.BURST_PAIR -> {
                require(mode == ShootingMode.BURST)
                val pair = Proto.Writer().varintField(Setting.BURST_COUNT, value / 1000L)
                    .varintField(Setting.BURST_SECONDS, value % 1000L)
                CameraCommands.setPhotography(mode.function, listOf(Setting.BURST_COUNT, Setting.BURST_SECONDS), pair.toByteArray())
            }
            else -> {
                require(id > 0 && id in Setting.advancedLabels)
                if (id == Setting.PHOTO_TIMER) require(mode.isPhotoMode && value in 0..60)
                CameraCommands.setPhotography(mode.function, id, value)
            }
        }
    }

    companion object {
        fun read(payload: ByteArray, mode: ShootingMode, ids: List<Int>): Photography {
            val root = Proto.decodeFields(payload)
            val function = root.firstOrNull { it.number == 3 && it.wireType == Proto.WIRE_VARINT }
            check(function == null || function.longValue == mode.function.toLong()) { "Mode not confirmed by camera" }
            val values = CameraMessages.readNumbers(payload, ids).toMutableMap()
            val exposureId = if (mode.isPhotoMode) Setting.STILL_EXPOSURE else Setting.VIDEO_EXPOSURE
            val container = root.lastOrNull { it.number == 2 && it.wireType == Proto.WIRE_BYTES }
            val exposure = if (exposureId !in ids || container == null) null else Proto.decodeFields(container.bytes)
                .lastOrNull { it.number == exposureId && it.wireType == Proto.WIRE_BYTES }?.let { Exposure.read(it.bytes) }
            if (exposure != null) {
                values[Setting.PROGRAM] = exposure.program
                values[Setting.ISO] = exposure.iso
                values[Setting.SHUTTER_US] = exposure.micros
            }
            val count = values[Setting.BURST_COUNT]
            val time = values[Setting.BURST_SECONDS]
            if (count != null && time != null && count in 1..999 && time in 1..999) {
                values[Setting.BURST_PAIR] = count * 1000 + time
            }
            return Photography(values, exposure)
        }
    }
}

internal class TimelapseOptions private constructor(private val fields: Map<Int, Long>) {
    val intervalMs get() = fields.getValue(2).toInt()

    fun setInterval(mode: ShootingMode, ms: Int): ByteArray {
        require(mode.kind == ShootingMode.Kind.LAPSE && ms in 100..86400000)
        val options = Proto.Writer()
        for ((id, value) in fields) options.varintField(id, if (id == 2) ms.toLong() else value)
        return Proto.Writer().bytesField(1, options.toByteArray()).varintField(2, mode.argument.toLong()).toByteArray()
    }

    companion object {
        fun read(payload: ByteArray): TimelapseOptions? {
            val response = Proto.decodeFields(payload).singleOrNull { it.number == 1 && it.wireType == Proto.WIRE_BYTES }
                ?: return null
            val fields = Proto.decodeFields(response.bytes)
            if (fields.any { it.number !in 1..4 || it.wireType != Proto.WIRE_VARINT }) return null
            val values = fields.associate { it.number to it.longValue }
            if (values.size != fields.size || values[2] !in 100L..86400000L) return null
            return TimelapseOptions(values)
        }
    }
}
