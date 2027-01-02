package com.insta360wear.app.core.protocol

/**
 * These are four different SDK enums. A sub-mode ID, function ID, capture
 * command argument and status ID are not interchangeable, even for normal video.
 */
enum class ShootingMode(
    val label: String,
    val kind: Kind,
    val subMode: Int,
    val function: Int,
    val argument: Int,
    val status: Int,
) {
    PHOTO("Photo", Kind.PICTURE, 0, 6, 0, 4),
    VIDEO("Video", Kind.RECORD, 0, 7, 1, 1),
    HDR_PHOTO("HDR Photo", Kind.PICTURE, 1, 8, 1, 5),
    BURST("Burst", Kind.PICTURE, 3, 5, 3, 10),
    NIGHT("Night Shot", Kind.PICTURE, 4, 13, 4, 14),
    TIMELAPSE("Timelapse", Kind.LAPSE, 2, 2, 1, 2),
    INTERVAL("Interval", Kind.LAPSE, 2, 3, 2, 3),
    STARLAPSE("Starlapse", Kind.LAPSE, 7, 18, 5, 19),
    HDR_VIDEO("HDR Video", Kind.RECORD, 3, 9, 3, 9),
    TIME_SHIFT("TimeShift", Kind.RECORD, 4, 12, 4, 13),
    BULLET_TIME("Bullet Time", Kind.RECORD, 1, 4, 2, 7),
    SUPER_VIDEO("Super Video", Kind.RECORD, 5, 16, 5, 17),
    LOOP("Loop recording", Kind.RECORD, 6, 17, 6, 18),
    SLOW_MOTION("Slow Motion", Kind.RECORD, 9, 21, 9, 22),
    SELFIE("Me Mode", Kind.RECORD, 10, 22, 10, 23),
    PURE_VIDEO("PureVideo", Kind.RECORD, 11, 27, 11, 24),
    // Capture arguments 12/13 must never be used as video sub-modes. Sub-mode 12 is LIVEVIEW.
    DASH_CAM("Dashcam", Kind.RECORD, 14, 63, 12, 29),
    GIMBAL("Gimbal video", Kind.RECORD, 15, 64, 13, 30);

    enum class Kind { PICTURE, RECORD, LAPSE }
    val isPhotoMode get() = kind == Kind.PICTURE || this == INTERVAL || this == STARLAPSE
    val oneShot get() = kind == Kind.PICTURE
    val requiresProfile get() = this == DASH_CAM || this == GIMBAL
    val mayOverwrite get() = this == LOOP || this == DASH_CAM
    val startCode get() = when (kind) {
        Kind.PICTURE -> MessageCode.TAKE_PICTURE
        Kind.RECORD -> MessageCode.START_CAPTURE
        Kind.LAPSE -> MessageCode.START_TIMELAPSE
    }
    val stopCode get() = if (kind == Kind.LAPSE) MessageCode.STOP_TIMELAPSE else MessageCode.STOP_CAPTURE
    fun startBody() = Proto.Writer().varintField(1, argument.toLong()).toByteArray()
    fun stopBody(): ByteArray {
        check(!oneShot)
        return Proto.Writer().varintField(if (kind == Kind.LAPSE) 1 else 2, argument.toLong()).toByteArray()
    }
    fun selectBody() = if (isPhotoMode) CameraCommands.buildSetPhotoSubMode(subMode)
        else CameraCommands.buildSetVideoSubMode(subMode)

    companion object {
        fun fromOptions(options: Map<Int, Int>): ShootingMode? {
            val photo = options[OptionType.PHOTO_SUB_MODE]
            val video = options[OptionType.VIDEO_SUB_MODE]
            return when {
                photo != null && photo != 100 -> entries.find { it.isPhotoMode && it.subMode == photo }
                video != null -> entries.find { !it.isPhotoMode && it.subMode == video }
                else -> null
            }
        }
    }
}

data class CameraMode(val photo: Int?, val video: Int?, val focus: Int?, val sensor: Int? = null) {
    // A dual-lens camera may focus one lens while capturing both.
    val lens get() = sensor ?: focus?.takeIf { it in 1..3 }
    val dualLens get() = lens == 3
    val selectionKnown get() = (photo != null && photo != 100) || video != null
    fun sameSelection(other: CameraMode): Boolean {
        if (sensor != null && other.sensor != null && sensor != other.sensor) return false
        val still = photo?.takeUnless { it == 100 }
        val otherStill = other.photo?.takeUnless { it == 100 }
        return if (still != null || otherStill != null) still == otherStill else video == other.video
    }
    val mode get() = ShootingMode.fromOptions(buildMap {
        photo?.let { put(OptionType.PHOTO_SUB_MODE, it) }
        video?.let { put(OptionType.VIDEO_SUB_MODE, it) }
    })

    /** Restore unknown sub-modes too, without guessing an unrelated function value. */
    fun restoreCommands(): List<Pair<Int, ByteArray>> = buildList {
        val photoActive = photo != null && photo != 100
        if (video == CameraCommands.VIDEO_SUB_MODE_LIVEVIEW && !photoActive) return@buildList
        if (photoActive) add(MessageCode.SET_OPTIONS to CameraCommands.buildSetVideoSubMode(0))
        else add(MessageCode.SET_OPTIONS to CameraCommands.buildSetVideoSubMode(video?.takeUnless { it == 100 } ?: 0))
        mode?.let { add(MessageCode.SET_PHOTOGRAPHY_OPTIONS to CameraCommands.buildSetFunctionMode(it.function)) }
        if (photoActive) add(MessageCode.SET_OPTIONS to CameraCommands.buildSetPhotoSubMode(requireNotNull(photo)))
    }

    companion object {
        val fields = listOf(OptionType.PHOTO_SUB_MODE, OptionType.VIDEO_SUB_MODE, OptionType.FOCUS_SENSOR)
        fun parse(payload: ByteArray): CameraMode? {
            val values = CameraMessages.readNumbers(payload, fields)
            if (values.isEmpty()) return null
            return CameraMode(values[fields[0]], values[fields[1]], values[fields[2]])
        }
    }
}

object CameraSettings {
    val switches = linkedMapOf(
        OptionType.LED_SWITCH to "Status LED",
        OptionType.BEEP_SWITCH to "Camera sounds",
        OptionType.QUICK_CAPTURE to "QuickCapture",
        OptionType.VOICE_CONTROL to "Voice control",
        OptionType.TIME_WATERMARK to "Time watermark",
    )
    const val EV = 7
    const val WHITE_BALANCE = 13
    const val FLICKER = 14
    const val GAMMA = 18
    const val STILL_EXPOSURE = 20
    const val VIDEO_EXPOSURE = 21
    const val ISO_LIMIT = 24
    const val RAW_TYPE = 25
    // Seconds for one photography preset. Global option 23 is a separate setting.
    const val PHOTO_TIMER = 26
    const val AEB_COUNT = 27
    const val LOOP_SECONDS = 29
    const val PHOTO_SIZE = 30
    const val VIDEO_SIZE = 31
    const val FOV = 33
    const val STABILIZATION = 34
    const val TIME_SHIFT_SPEED = 37
    const val KELVIN = 39
    const val PHOTO_RESOLUTION = 40
    const val REMAINING_TIME = 41
    const val FLOW_LEVEL = 43
    const val BURST_COUNT = 44
    const val BURST_SECONDS = 51
    const val CAPTURE_SECONDS = 54
    const val PANO_EXPOSURE = 61
    const val VIDEO_HDR = 63
    const val HORIZON = 70
    const val PURE_ENHANCE = 71
    const val I_LOG = 72
    const val COLOR_RECOVERY = 73
    const val PHOTO_HDR = 77
    // Local controls. Never include these IDs in a wire-level option list.
    const val PROGRAM = -1
    const val ISO = -2
    const val SHUTTER_US = -3
    const val INTERVAL_MS = -4
    const val BURST_PAIR = -5

    val advancedLabels = linkedMapOf(
        VIDEO_SIZE to "Resolution", PHOTO_RESOLUTION to "Photo size", FOV to "Field of view",
        PHOTO_TIMER to "Camera self-timer", INTERVAL_MS to "Shot interval",
        LOOP_SECONDS to "Loop length", CAPTURE_SECONDS to "Duration",
        TIME_SHIFT_SPEED to "TimeShift speed", BURST_PAIR to "Burst rate", RAW_TYPE to "RAW capture",
        PHOTO_HDR to "Photo HDR", VIDEO_HDR to "Active HDR", AEB_COUNT to "Exposure bracket",
        PROGRAM to "Exposure mode", ISO to "ISO", SHUTTER_US to "Shutter speed", EV to "Exposure compensation",
        ISO_LIMIT to "ISO limit", KELVIN to "White balance", PANO_EXPOSURE to "Lens exposure",
        GAMMA to "Color", I_LOG to "I-Log", PURE_ENHANCE to "PureVideo enhancement",
    )
    val properties = mapOf(
        WHITE_BALANCE to "White balance", FLICKER to "Anti-flicker", GAMMA to "Color",
        PHOTO_SIZE to "Photo size", VIDEO_SIZE to "Resolution", FOV to "Field of view",
        STABILIZATION to "Stabilization", FLOW_LEVEL to "Stabilization strength",
        HORIZON to "Horizon lock", RAW_TYPE to "RAW capture", AEB_COUNT to "Exposure bracket",
        BURST_COUNT to "Shots per burst", PURE_ENHANCE to "PureVideo enhancement",
        I_LOG to "I-Log", COLOR_RECOVERY to "Color recovery",
    )
    val choices = mapOf(
        WHITE_BALANCE to listOf("Auto", "2700 K", "4000 K", "5000 K", "6500 K", "7500 K"),
        FLICKER to listOf("Auto", "60 Hz", "50 Hz"),
        GAMMA to listOf("Standard", "LOG", "Vivid", "Flat"),
        FOV to listOf("Wide", "Linear", "UltraWide", "Narrow", "POV", "Linear+", "45°", "FPV",
            "Super", "Tiny planet", "InfinityWide", "360°", "22°", "Dewarp", "Mega"),
        STABILIZATION to listOf("Off", "On"),
        FLOW_LEVEL to listOf("Off", "Low", "Standard", "High"),
        HORIZON to listOf("Off", "On", "Auto"),
        RAW_TYPE to listOf("Off", "DNG", "RAW", "PureShot", "PureShot + RAW", "INSP", "INSP + RAW"),
        PURE_ENHANCE to listOf("Off", "On"),
        I_LOG to listOf("Off", "On"),
        COLOR_RECOVERY to listOf("Off", "On"),
    )

    fun types(mode: ShootingMode) = properties.keys.filter { id ->
        when (id) {
            PHOTO_SIZE, RAW_TYPE -> mode.isPhotoMode
            AEB_COUNT -> mode == ShootingMode.HDR_PHOTO
            BURST_COUNT -> mode == ShootingMode.BURST
            PURE_ENHANCE -> mode == ShootingMode.PURE_VIDEO
            VIDEO_SIZE, STABILIZATION, FLOW_LEVEL, HORIZON, I_LOG, COLOR_RECOVERY -> !mode.isPhotoMode
            else -> true
        }
    }

    /** Sparse read for older firmware and capability discovery, without querying model-specific extras. */
    fun common(mode: ShootingMode) = listOf(WHITE_BALANCE, FLICKER, if (mode.isPhotoMode) PHOTO_SIZE else VIDEO_SIZE)

    /** Some X5 firmware omits the function ID but returns the requested IDs individually.
     * An unlabelled bag of values alone is insufficient. Every candidate is verified again before capture.
     */
    fun matchesFunction(payload: ByteArray, mode: ShootingMode): Boolean {
        val reply = Proto.decodeFields(payload)
        val function = reply.firstOrNull { it.number == 3 && it.wireType == Proto.WIRE_VARINT }
        if (function != null) return function.longValue == mode.function.toLong()
        val fields = CameraMessages.returnedIds(reply)
        val size = if (mode.isPhotoMode) PHOTO_SIZE else VIDEO_SIZE
        return size in fields && WHITE_BALANCE in fields && FLICKER in fields && size in readProperties(payload, mode)
    }

    fun readProperties(payload: ByteArray, mode: ShootingMode): Map<Int, Int> {
        val function = Proto.decodeFields(payload).firstOrNull { it.number == 3 && it.wireType == Proto.WIRE_VARINT }
        if (function != null && function.longValue != mode.function.toLong()) return emptyMap()
        return CameraMessages.readNumbers(payload, types(mode))
    }
}
