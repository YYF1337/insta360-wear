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
}

/** Option type ids used by GetOptions / SetOptions. */
object OptionType {
    const val VIDEO_RESOLUTION = 1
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
)

data class CameraFileEntry(
    val uri: String,
    val name: String,
    val isVideo: Boolean,
)

data class CaptureStatus(
    val state: Int,
    val captureTime: Int,
)

object CameraCommands {
    const val CAPTURE_MODE_NORMAL = 1
    const val MEDIA_TYPE_VIDEO = 0
    const val MEDIA_TYPE_PHOTO = 1
    const val MEDIA_TYPE_ALL = 2

    fun buildTakePicture(): ByteArray =
        Proto.Writer().varintField(1, 0).toByteArray() // TakePicture.Mode.NORMAL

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

    /** SetOptions{option_types=[video_sub_mode], value={video_sub_mode=mode}}. */
    fun buildSetVideoSubMode(mode: Int): ByteArray =
        Proto.Writer()
            .packedVarints(1, listOf(OptionType.VIDEO_SUB_MODE))
            .bytesField(2, Proto.Writer().varintField(OptionType.VIDEO_SUB_MODE, mode.toLong()).toByteArray())
            .toByteArray()

    const val PHOTO_SUB_MODE_SINGLE = 0

    /** SetOptions{option_types=[photo_sub_mode], value={photo_sub_mode=mode}}. */
    fun buildSetPhotoSubMode(mode: Int): ByteArray =
        Proto.Writer()
            .packedVarints(1, listOf(OptionType.PHOTO_SUB_MODE))
            .bytesField(2, Proto.Writer().varintField(OptionType.PHOTO_SUB_MODE, mode.toLong()).toByteArray())
            .toByteArray()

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
                f.number == 2 && f.wireType == Proto.WIRE_VARINT -> total = f.longValue.toInt()
            }
        }
        val files = uris.map { uri ->
            val name = uri.substringBefore('?').substringAfterLast('/').ifBlank { uri }
            val lower = name.lowercase()
            val isVideo = lower.endsWith(".mp4") || lower.endsWith(".insv") || lower.endsWith(".lrv") ||
                lower.endsWith(".mov") || lower.endsWith(".ts")
            CameraFileEntry(uri, name, isVideo)
        }
        return files to total
    }

    fun buildDeleteFiles(uris: List<String>): ByteArray {
        val w = Proto.Writer()
        uris.forEach { w.stringField(1, it) }
        return w.toByteArray()
    }

    fun parseDeleteFilesResp(payload: ByteArray): List<String> {
        val failed = ArrayList<String>()
        for (f in Proto.decodeFields(payload)) {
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
        var state: Int? = null
        var time = 0
        for (f in Proto.decodeFields(b)) {
            when {
                f.number == 1 && f.wireType == Proto.WIRE_VARINT -> state = f.longValue.toInt()
                f.number == 2 && f.wireType == Proto.WIRE_VARINT -> time = f.longValue.toInt()
            }
        }
        return state?.let { CaptureStatus(it, time) }
    }

    /**
     * StartLiveStream payload for the live-view preview: 1920x960@30 (VideoResolution 2)
     * as the main stream, 424x240@15 (34) as the secondary stream, previewStreamNum 0.
     * 1920x960 is the lowest resolution an X5 will stream and fits the watch's 1080p
     * hardware decoder, so the preview refreshes at the full 30 fps.
     */
    @Volatile var previewResolution: Int = RES_1920_960P30
    @Volatile var previewResolution1: Int = RES_424_240P15
    @Volatile var previewVideoBitrate: Int = 40
    @Volatile var previewVideoBitrate1: Int = 40
    @Volatile var previewStreamNum: Int = 0
    @Volatile var previewIsForLive: Boolean = false
    @Volatile var previewEnableAudio: Boolean = false
    @Volatile var previewAudioBitrate: Int = 128000
    @Volatile var previewAudioSampleRate: Int = 48000
    @Volatile var previewAudioType: Int = 0

    fun startPreviewPayload(): ByteArray {
        val w = Proto.Writer()
        if (previewIsForLive) {
            w.varintField(1, 1)  // enableAudio
            w.varintField(3, previewAudioType.toLong())
            w.varintField(4, previewAudioSampleRate.toLong())
            w.varintField(5, previewAudioBitrate.toLong())
        }
        w.varintField(2, 1)   // enableVideo
        w.varintField(6, previewVideoBitrate.toLong())
        w.varintField(7, previewResolution.toLong())
        w.varintField(8, 1)   // enableGyro
        w.varintField(9, previewVideoBitrate1.toLong())
        w.varintField(10, previewResolution1.toLong())
        w.varintField(11, previewStreamNum.toLong())
        if (previewIsForLive) w.varintField(13, 1)  // isForLive
        w.varintField(14, 2)  // source = WIFI
        w.varintField(16, 2)  // client_type = ANDROID
        return w.toByteArray()
    }

    val STOP_PREVIEW_PAYLOAD: ByteArray = ByteArray(0)
}

object CameraMessages {
    val QUERY_OPTION_TYPES = intArrayOf(
        OptionType.BATTERY_STATUS,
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

    /** Parses a GetOptionsResp payload (field 2 = Options). */
    fun parseGetOptionsResp(payload: ByteArray): CameraOptions? {
        var optionsBytes: ByteArray? = null
        for (f in Proto.decodeFields(payload)) {
            if (f.number == 2 && f.wireType == Proto.WIRE_BYTES) optionsBytes = f.bytes
        }
        val bytes = optionsBytes ?: return null
        var batteryLevel: Int? = null
        var batteryScale: Int? = null
        var charging: Boolean? = null
        var serial: String? = null
        var uuid: String? = null
        var firmware: String? = null
        var cameraType: String? = null
        var activateTime: Long? = null
        var storageFree: Long? = null
        var storageTotal: Long? = null
        var cardState: Int? = null
        var ssid: String? = null
        var pwd: String? = null
        var channel: Int? = null

        for (f in Proto.decodeFields(bytes)) {
            if (f.wireType != Proto.WIRE_BYTES) {
                if (f.number == 15 && f.wireType == Proto.WIRE_VARINT) {
                    // Defensive: some builds may encode strings as varint? ignore.
                }
                continue
            }
            when (f.number) {
                11 -> { // battery_status
                    for (b in Proto.decodeFields(f.bytes)) {
                        when (b.number) {
                            1 -> charging = b.longValue.toInt() == 1 // 0=BATTERY, 1=ADAPTER
                            2 -> batteryLevel = b.longValue.toInt()
                            3 -> batteryScale = b.longValue.toInt()
                        }
                    }
                }
                15 -> serial = f.bytes.toString(Charsets.UTF_8)
                16 -> uuid = f.bytes.toString(Charsets.UTF_8)
                19 -> {} // activate_time may be varint; handled below
                30 -> firmware = f.bytes.toString(Charsets.UTF_8)
                48 -> cameraType = f.bytes.toString(Charsets.UTF_8)
                20 -> { // storage_state
                    for (s in Proto.decodeFields(f.bytes)) {
                        when (s.number) {
                            1 -> cardState = s.longValue.toInt()
                            2 -> storageFree = s.longValue
                            3 -> storageTotal = s.longValue
                        }
                    }
                }
                36 -> { // wifi_info
                    for (w in Proto.decodeFields(f.bytes)) {
                        when (w.number) {
                            1 -> ssid = w.bytes.toString(Charsets.UTF_8)
                            2 -> pwd = w.bytes.toString(Charsets.UTF_8)
                            3 -> channel = w.longValue.toInt()
                        }
                    }
                }
            }
        }
        // activate_time (field 19) is a varint in Options
        for (f in Proto.decodeFields(bytes)) {
            if (f.number == 19 && f.wireType == Proto.WIRE_VARINT) activateTime = f.longValue
        }
        return CameraOptions(
            batteryLevel = batteryLevel,
            batteryScale = batteryScale,
            charging = charging,
            serialNumber = serial,
            uuid = uuid,
            firmware = firmware,
            cameraType = cameraType,
            activateTime = activateTime,
            storageFreeBytes = storageFree,
            storageTotalBytes = storageTotal,
            storageCardState = cardState,
            wifiSsid = ssid,
            wifiPassword = pwd,
            wifiChannel = channel,
        )
    }
}
