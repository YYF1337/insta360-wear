package com.insta360wear.app.core.protocol

/** Message codes for the phone -> camera command channel. */
object MessageCode {
    const val START_LIVE_STREAM = 1
    const val STOP_LIVE_STREAM = 2
    const val TAKE_PICTURE = 3
    const val START_CAPTURE = 4
    const val STOP_CAPTURE = 5
    const val CANCEL_CAPTURE = 6
    const val SET_OPTIONS = 7
    const val GET_OPTIONS = 8
    const val SET_PHOTOGRAPHY_OPTIONS = 9
    const val GET_PHOTOGRAPHY_OPTIONS = 10
    const val GET_FILE_EXTRA = 11
    const val DELETE_FILES = 12
    const val GET_FILE_LIST = 13
    const val GET_CURRENT_CAPTURE_STATUS = 15
    const val GET_TIMELAPSE_OPTIONS = 17
    const val SET_TIMELAPSE_OPTIONS = 18
    const val START_TIMELAPSE = 22
    const val STOP_TIMELAPSE = 23
    const val GET_MINI_THUMBNAIL = 30
    const val SET_ACTIVE_SENSOR = 65
    const val GET_ACTIVE_SENSOR = 66
    const val GET_CAMERA_PARAMS_JSON = 216
    const val RESET_WIFI = 125
}

/** Option type ids used by GetOptions / SetOptions. */
object OptionType {
    const val VIDEO_RESOLUTION = 1
    const val REMAINING_CAPTURE_TIME = 9
    const val REMAINING_PICTURES = 10
    const val BATTERY_STATUS = 11
    const val LOCAL_TIME = 12
    const val TIME_ZONE = 13
    const val MUTE = 14
    const val SERIAL_NUMBER = 15
    const val UUID = 16
    const val ACTIVATE_TIME = 19
    const val STORAGE_STATE = 20
    const val SELF_TIMER = 23
    const val FIRMWAREREVISION = 30
    const val WIFI_INFO = 36
    const val WIFI_CHANNEL_LIST = 37
    const val PHOTO_SUB_MODE = 40
    const val VIDEO_SUB_MODE = 41
    const val CAMERA_TYPE = 48
    const val TELEVISION_SYSTEM = 57
    const val FOCUS_SENSOR = 82
    const val CAMERA_POSTURE = 93
    const val LED_SWITCH = 120
    const val BEEP_SWITCH = 121
    const val QUICK_CAPTURE = 55
    const val VOICE_CONTROL = 106
    const val TIME_WATERMARK = 157
}

data class CameraOptions(
    val batteryLevel: Int? = null,
    val batteryScale: Int? = null,
    val charging: Boolean? = null,
    val serialNumber: String? = null,
    val uuid: String? = null,
    val firmware: String? = null,
    val cameraType: String? = null,
    val activateTime: Long? = null,
    val storageFreeBytes: Long? = null,
    val storageTotalBytes: Long? = null,
    val storageCardState: Int? = null,
    val wifiSsid: String? = null,
    val wifiPassword: String? = null,
    val wifiChannel: Int? = null,
    val numbers: Map<Int, Int> = emptyMap(),
)

data class CameraFileEntry(
    val uri: String,
    val name: String,
    val isVideo: Boolean,
)

data class CaptureStatus(
    val state: Int,
    val captureTime: Int,
    val shotCount: Int? = null,
) {
    val mode get() = ShootingMode.entries.firstOrNull { it.status == state }
    val idle get() = state == 0
}

object CameraCommands {
    const val CAPTURE_MODE_NORMAL = 1
    const val MEDIA_TYPE_VIDEO = 0
    const val MEDIA_TYPE_PHOTO = 1
    const val MEDIA_TYPE_ALL = 2

    fun buildTakePicture(mode: Int = 0): ByteArray = Proto.Writer().varintField(1, mode.toLong()).toByteArray()

    const val FUNCTION_MODE_LIVE_STREAM = 1
    const val FUNCTION_MODE_NORMAL_IMAGE = 6
    const val FUNCTION_MODE_NORMAL_VIDEO = 7

    /** VideoSubMode.VideoSubMode_VIDEO_LIVEVIEW in the camera SDK. */
    const val VIDEO_SUB_MODE_LIVEVIEW = 12
    const val PHOTO_OPT_RECORD_RESOLUTION = 31
    const val PHOTO_OPT_VIDEO_BITRATE = 32
    const val RES_1920_960P30 = 2
    const val RES_424_240P15 = 34

    /** SetPhotographyOptions with only function_mode (field 3). */
    fun buildSetFunctionMode(mode: Int): ByteArray =
        Proto.Writer().varintField(3, mode.toLong()).toByteArray()

    const val PHOTO_SUB_MODE_SINGLE = 0

    fun buildSetVideoSubMode(mode: Int) = setOption(OptionType.VIDEO_SUB_MODE, mode)
    fun buildSetPhotoSubMode(mode: Int) = setOption(OptionType.PHOTO_SUB_MODE, mode)

    fun setOption(type: Int, value: Int): ByteArray = Proto.Writer()
        .packedVarints(1, listOf(type))
        .bytesField(2, Proto.Writer().varintField(type, value.toLong()).toByteArray())
        .toByteArray()

    fun getPhotography(mode: Int, types: List<Int>): ByteArray = Proto.Writer()
        .packedVarints(1, types)
        .varintField(2, mode.toLong()).toByteArray()

    fun setPhotography(mode: Int, type: Int, value: Int): ByteArray =
        setPhotography(mode, listOf(type), Proto.Writer().varintField(type, value.toLong()).toByteArray())

    fun setPhotography(mode: Int, fields: List<Int>, options: ByteArray): ByteArray = Proto.Writer()
        .packedVarints(1, fields)
        .bytesField(2, options)
        .varintField(3, mode.toLong()).toByteArray()

    fun thumbnail(uri: String): ByteArray = Proto.Writer().stringField(1, uri).toByteArray()

    fun extraThumbnail(uri: String): ByteArray = Proto.Writer().stringField(1, uri)
        .varintField(2, 2).toByteArray()

    fun activeSensor(device: Int): ByteArray {
        require(device in 1..3)
        return Proto.Writer().varintField(1, device.toLong()).toByteArray()
    }

    fun parseActiveSensor(payload: ByteArray): Int? = Proto.decodeFields(payload)
        .singleOrNull { it.number == 1 && it.wireType == Proto.WIRE_VARINT }
        ?.longValue?.takeIf { it in 1L..3L }?.toInt()

    /**
     * SetPhotographyOptions that puts the camera into its live-view flow:
     * function_mode = LIVE_STREAM(1), record_resolution = 1920x960@30, bitrate = 0.
     * Together with video_sub_mode = LIVEVIEW this makes X4/X5 honor the requested
     * 1920x960 preview stream instead of the fixed 2656x1328 360 stream.
     */
    fun buildLiveViewOptions(recordResolution: Int = RES_1920_960P30): ByteArray {
        val options = Proto.Writer()
            .varintField(PHOTO_OPT_RECORD_RESOLUTION, recordResolution.toLong())
            .varintField(PHOTO_OPT_VIDEO_BITRATE, 0)
            .toByteArray()
        return Proto.Writer()
            .packedVarints(1, listOf(PHOTO_OPT_RECORD_RESOLUTION, PHOTO_OPT_VIDEO_BITRATE))
            .bytesField(2, options)
            .varintField(3, FUNCTION_MODE_LIVE_STREAM.toLong())
            .toByteArray()
    }

    fun buildStartCapture(mode: Int = CAPTURE_MODE_NORMAL): ByteArray =
        Proto.Writer().varintField(1, mode.toLong()).toByteArray()

    fun buildStopCapture(mode: Int = CAPTURE_MODE_NORMAL): ByteArray =
        Proto.Writer().varintField(2, mode.toLong()).toByteArray()

    fun buildGetFileList(mediaType: Int = MEDIA_TYPE_ALL, start: Int = 0, limit: Int = 50): ByteArray =
        Proto.Writer()
            .varintField(1, mediaType.toLong())
            .varintField(2, start.toLong())
            .varintField(3, limit.toLong())
            .toByteArray()

    fun parseGetFileList(payload: ByteArray): Pair<List<CameraFileEntry>, Int> {
        val uris = ArrayList<String>()
        var total = 0
        for (f in Proto.decodeFields(payload)) {
            when {
                f.number == 1 && f.wireType == Proto.WIRE_BYTES -> uris.add(f.bytes.toString(Charsets.UTF_8))
                f.number == 2 && f.wireType == Proto.WIRE_VARINT -> total = f.longValue.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
            }
        }
        val files = uris.map { uri ->
            val name = uri.substringBefore('?').substringAfterLast('/').ifBlank { uri }
            CameraFileEntry(uri, name, isVideoFile(name))
        }
        return files to total
    }

    fun isVideoFile(name: String): Boolean = name.substringBefore('?').substringAfterLast('.').lowercase() in
        setOf("mp4", "insv", "lrv", "mov", "ts", "m4v", "mkv", "webm")

    fun buildDeleteFiles(uris: List<String>): ByteArray {
        val w = Proto.Writer()
        uris.forEach { w.stringField(1, it) }
        return w.toByteArray()
    }

    fun parseDeleteFilesResp(payload: ByteArray): List<String> {
        val failed = ArrayList<String>()
        for (f in Proto.decodeFields(payload)) {
            if (f.number == 2 && f.wireType == Proto.WIRE_VARINT && f.longValue != 0L) {
                throw IllegalArgumentException("Delete failed")
            }
            if (f.number == 1 && f.wireType == Proto.WIRE_BYTES) failed.add(f.bytes.toString(Charsets.UTF_8))
        }
        return failed
    }

    fun parseCaptureStatus(payload: ByteArray): CaptureStatus? {
        // GetCurrentCaptureStatusResp { status = 1: CameraCaptureStatus }
        var statusBytes: ByteArray? = null
        for (f in Proto.decodeFields(payload)) {
            if (f.number == 1 && f.wireType == Proto.WIRE_BYTES) statusBytes = f.bytes
        }
        val b = statusBytes ?: payload
        // A present, empty nested status is proto3's default idle state.
        var state: Int? = if (statusBytes != null && b.isEmpty()) 0 else null
        var time = 0
        var count: Int? = null
        for (f in Proto.decodeFields(b)) {
            when {
                f.number == 1 && f.wireType == Proto.WIRE_VARINT -> state = f.longValue.toInt()
                f.number == 2 && f.wireType == Proto.WIRE_VARINT -> time = f.longValue.toInt()
                f.number == 3 && f.wireType == Proto.WIRE_VARINT -> count = f.longValue.toInt().takeIf { it >= 0 }
            }
        }
        return state?.let { CaptureStatus(it, time.coerceAtLeast(0), count) }
    }

    /**
     * StartLiveStream payload for the live-view preview: 1920x960@30 (VideoResolution 2)
     * as the main stream, 424x240@15 (34) as the secondary stream, previewStreamNum 0.
     * 1920x960 is the lowest resolution an X5 will stream and fits the watch's 1080p
     * hardware decoder, so the preview refreshes at the full 30 fps.
     */
    fun startPreviewPayload(): ByteArray = Proto.Writer()
        .varintField(2, 1)
        .varintField(6, 40)
        .varintField(7, RES_1920_960P30.toLong())
        .varintField(8, 1)
        .varintField(9, 40)
        .varintField(10, RES_424_240P15.toLong())
        .varintField(11, 0)
        .varintField(14, 2)
        .varintField(16, 2)
        .toByteArray()

    val STOP_PREVIEW_PAYLOAD: ByteArray = ByteArray(0)
}

object CameraMessages {
    val QUERY_OPTION_TYPES = intArrayOf(
        OptionType.BATTERY_STATUS,
        OptionType.REMAINING_CAPTURE_TIME,
        OptionType.REMAINING_PICTURES,
        OptionType.SERIAL_NUMBER,
        OptionType.UUID,
        OptionType.ACTIVATE_TIME,
        OptionType.STORAGE_STATE,
        OptionType.FIRMWAREREVISION,
        OptionType.CAMERA_TYPE,
        OptionType.WIFI_INFO,
    )

    fun buildGetOptions(types: IntArray = QUERY_OPTION_TYPES): ByteArray =
        Proto.Writer().packedVarints(1, types.toList()).toByteArray()

    internal fun returnedIds(fields: List<Proto.Field>): Set<Int> = buildSet {
        for (field in fields) {
            if (field.number != 1) continue
            when (field.wireType) {
                Proto.WIRE_VARINT -> add(field.longValue.toInt())
                Proto.WIRE_BYTES -> {
                    var index = 0
                    while (index < field.bytes.size) {
                        val (id, end) = Proto.readVarint(field.bytes, index)
                        add(id.toInt())
                        index = end
                    }
                }
            }
        }
    }

    /** Numeric options may be omitted for a zero value. Only infer zero for returned IDs. */
    fun readNumbers(payload: ByteArray, requested: Collection<Int>): Map<Int, Int> {
        val fields = Proto.decodeFields(payload)
        val values = fields.firstOrNull { it.number == 2 && it.wireType == Proto.WIRE_BYTES } ?: return emptyMap()
        val result = mutableMapOf<Int, Int>()
        for (id in returnedIds(fields)) if (id in requested) result[id] = 0
        for (f in Proto.decodeFields(values.bytes)) {
            if (f.number !in requested) continue
            if (f.wireType == Proto.WIRE_VARINT) result[f.number] = f.longValue.toInt()
            else result.remove(f.number)
        }
        return result
    }

    fun parseGetOptionsResp(payload: ByteArray): CameraOptions? {
        val bytes = Proto.decodeFields(payload).lastOrNull { it.number == 2 && it.wireType == Proto.WIRE_BYTES }
            ?.bytes ?: return null
        val fields = Proto.decodeFields(bytes)
        fun List<Proto.Field>.text(id: Int) = lastOrNull { it.number == id && it.wireType == Proto.WIRE_BYTES }
            ?.bytes?.toString(Charsets.UTF_8)
        fun List<Proto.Field>.number(id: Int) = lastOrNull { it.number == id && it.wireType == Proto.WIRE_VARINT }?.longValue
        fun nested(id: Int) = fields.lastOrNull { it.number == id && it.wireType == Proto.WIRE_BYTES }
            ?.let { Proto.decodeFields(it.bytes) }
        val battery = nested(OptionType.BATTERY_STATUS)
        val storage = nested(OptionType.STORAGE_STATE)
        val wifi = nested(OptionType.WIFI_INFO)
        return CameraOptions(
            batteryLevel = battery?.number(2)?.toInt(),
            batteryScale = battery?.number(3)?.toInt(),
            charging = battery?.let { it.number(1) == 1L },
            serialNumber = fields.text(OptionType.SERIAL_NUMBER),
            uuid = fields.text(OptionType.UUID),
            firmware = fields.text(OptionType.FIRMWAREREVISION),
            cameraType = fields.text(OptionType.CAMERA_TYPE),
            activateTime = fields.number(OptionType.ACTIVATE_TIME),
            storageFreeBytes = storage?.number(2)?.coerceAtLeast(0),
            storageTotalBytes = storage?.number(3)?.coerceAtLeast(0),
            storageCardState = storage?.let { it.number(1)?.toInt() ?: 0 },
            wifiSsid = wifi?.text(1),
            wifiPassword = wifi?.text(2),
            wifiChannel = wifi?.number(3)?.toInt(),
            numbers = fields.filter { it.wireType == Proto.WIRE_VARINT }.associate { it.number to it.longValue.toInt() } +
                readNumbers(payload, listOf(OptionType.REMAINING_CAPTURE_TIME, OptionType.REMAINING_PICTURES)),
        )
    }
}
