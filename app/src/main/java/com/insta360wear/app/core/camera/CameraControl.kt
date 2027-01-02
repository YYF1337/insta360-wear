package com.insta360wear.app.core.camera

import com.insta360wear.app.core.protocol.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.SocketTimeoutException

internal class SelectionChanged(val current: CameraMode) : IllegalStateException("Camera state changed. Check before shooting.")

/** All mode-changing calls are serialized by CameraSession. No network retries for shutter commands. */
internal class CameraControl(
    private val channel: CameraChannel,
    private val settleMs: Long = 350,
    private val querySensors: Boolean = true,
) {
    private var beforePreview: CameraMode? = null
    private var previewSelection: CameraMode? = null
    private var lastObserved: CameraMode? = null
    val hasTemporaryMode get() = beforePreview != null
    var liveView = false
        private set
    var streaming = false
        private set

    private val basic = intArrayOf(OptionType.CAMERA_TYPE, OptionType.BATTERY_STATUS, OptionType.STORAGE_STATE)
    private val minimal = intArrayOf(OptionType.BATTERY_STATUS, OptionType.STORAGE_STATE)
    private var infoTypes = CameraMessages.QUERY_OPTION_TYPES
    private var modeFields = CameraMode.fields
    private var activeSensorSupported: Boolean? = null
    private val propertyFields = mutableMapOf<ShootingMode, List<Int>>()
    private val profileFields = mutableMapOf<ModeProfile, List<List<Int>>>()
    private var switchFields = CameraSettings.switches.keys.toList()

    suspend fun deviceInfo(): CameraOptions {
        val groups = listOf(infoTypes, basic, minimal).distinct()
        for ((index, group) in groups.withIndex()) {
            try {
                return options(group).also { infoTypes = group }
            } catch (failure: CameraCommandException) {
                if (index == groups.lastIndex) throw failure
            }
        }
        error("Unexpected device info response")
    }

    private var capacityFields = intArrayOf(OptionType.BATTERY_STATUS, OptionType.STORAGE_STATE,
        OptionType.REMAINING_CAPTURE_TIME, OptionType.REMAINING_PICTURES)

    suspend fun capacity(): CameraOptions = try {
        options(capacityFields)
    } catch (e: CameraCommandException) {
        if (capacityFields === minimal) throw e
        capacityFields = minimal
        options(minimal)
    }

    suspend fun options(types: IntArray = CameraMessages.QUERY_OPTION_TYPES): CameraOptions {
        val body = CameraMessages.buildGetOptions(types)
        val data = channel.command(MessageCode.GET_OPTIONS, body).getOrThrow().payload
        return CameraMessages.parseGetOptionsResp(data) ?: error("Unexpected device info response")
    }

    suspend fun readMode(): CameraMode? = queryMode()?.also { if (it.selectionKnown) lastObserved = it }

    /** The mode shown in the watch picker may be pending. Compare to the last physical reading instead. */
    suspend fun checkedMode(): CameraMode? {
        val previous = previewSelection ?: lastObserved
        val current = readMode() ?: return null
        if (previous != null && current.selectionKnown && !previous.sameSelection(current)) {
            // Some early firmwares acknowledge LIVEVIEW but continue reporting the underlying preset.
            if (liveView && beforePreview?.sameSelection(current) == true) return current
            forgetPreviewMode()
            throw SelectionChanged(current)
        }
        return current
    }

    private suspend fun queryMode(): CameraMode? {
        val payload = CameraMessages.buildGetOptions(modeFields.toIntArray())
        val result = channel.command(MessageCode.GET_OPTIONS, payload, 2000)
        if (result.exceptionOrNull() is CameraCommandException && OptionType.FOCUS_SENSOR in modeFields) {
            modeFields = modeFields - OptionType.FOCUS_SENSOR
            return queryMode()
        }
        val mode = result.getOrNull()?.let { CameraMode.parse(it.payload) } ?: return null
        if (!querySensors || mode.focus !in 1..3 || activeSensorSupported == false) return mode
        val active = channel.command(MessageCode.GET_ACTIVE_SENSOR, timeoutMs = 1500)
        val sensor = active.getOrNull()?.let { CameraCommands.parseActiveSensor(it.payload) }
        if (sensor != null) activeSensorSupported = true
        else if (activeSensorSupported == null && (active.isSuccess || active.exceptionOrNull() is CameraCommandException)) {
            activeSensorSupported = false
        }
        return mode.copy(sensor = sensor)
    }

    suspend fun setSensor(value: Int, expected: Int? = null): CameraMode {
        require(value in 1..3)
        val current = readMode()
        check(current?.sensor in 1..3) { "Lens selection unavailable" }
        check(expected == null || current?.sensor == expected) { "Camera state changed. Check before shooting." }
        if (current?.sensor == value) return current
        channel.command(MessageCode.SET_ACTIVE_SENSOR, CameraCommands.activeSensor(value), 5000)
            .getOrThrow()
        propertyFields.clear()
        repeat(6) {
            delay(settleMs)
            val confirmed = readMode()
            if (confirmed?.sensor == value) return confirmed
        }
        error("Camera did not confirm the lens")
    }

    suspend fun status(): CaptureStatus? {
        val data = channel.command(MessageCode.GET_CURRENT_CAPTURE_STATUS, timeoutMs = 2500).getOrThrow()
        return CameraCommands.parseCaptureStatus(data.payload)
    }

    suspend fun profiles(): CameraProfiles? {
        // The camera supplies a small archive for all lenses. Keep it in this session only.
        val request = Proto.Writer().varintField(1, 3).toByteArray()
        val response = channel.command(MessageCode.GET_CAMERA_PARAMS_JSON, request, 2500).getOrNull() ?: return null
        return withContext(Dispatchers.Default) { CameraProfiles.parse(response.payload) }
    }

    private suspend fun lapse(mode: ShootingMode): TimelapseOptions? {
        require(mode.kind == ShootingMode.Kind.LAPSE)
        val request = Proto.Writer().varintField(1, mode.argument.toLong()).toByteArray()
        val data = channel.command(MessageCode.GET_TIMELAPSE_OPTIONS, request, 2500).getOrThrow()
        return TimelapseOptions.read(data.payload)
    }

    suspend fun readProfile(mode: ShootingMode, profile: ModeProfile): ProfileSnapshot {
        val photography = readAvailableProperties(mode, profile)
        val lapse = if (mode.kind == ShootingMode.Kind.LAPSE && profile.has("lapse_time"))
            attempt { lapse(mode) }.getOrNull() else null
        val values = if (lapse != null) photography.values + (CameraSettings.INTERVAL_MS to lapse.intervalMs)
            else photography.values
        // The body can report an existing value that this profile no longer offers for writing.
        return ProfileSnapshot(photography, lapse, values, ProfileSettings.choices(profile, values, includeCurrent = false))
    }

    suspend fun photoTimer(mode: ShootingMode, profile: ModeProfile): Int? {
        val id = CameraSettings.PHOTO_TIMER
        if (id !in ProfileSettings.types(mode, profile)) return null
        val ids = listOf(id)
        return Photography.read(queryProperties(mode, ids), mode, ids).values[id]?.takeIf { it in 0..60 }
    }

    // A firmware can advertise a feature yet reject the whole query for the active preset.
    // Split only rejected reads, keep both burst fields together and reuse successful groups.
    private suspend fun readAvailableProperties(mode: ShootingMode, profile: ModeProfile): Photography {
        val fields = ProfileSettings.types(mode, profile)
        if (fields.isEmpty()) return Photography(emptyMap(), null)
        val pending = ArrayDeque(profileFields[profile] ?: listOf(fields))
        val accepted = mutableListOf<List<Int>>()
        val values = mutableMapOf<Int, Int>()
        var exposure: Exposure? = null
        var rejection: CameraCommandException? = null
        var attempts = 0
        while (pending.isNotEmpty() && ++attempts <= 12) {
            val ids = pending.removeFirst()
            val data = try {
                queryProperties(mode, ids)
            } catch (error: CameraCommandException) {
                rejection = error
                var half = ids.size / 2
                if (ids[half] == CameraSettings.BURST_SECONDS) half++
                if (half in 1 until ids.size) {
                    pending.addLast(ids.take(half))
                    pending.addLast(ids.drop(half))
                }
                continue
            }
            val part = Photography.read(data, mode, ids)
            accepted.add(ids)
            values.putAll(part.values)
            exposure = part.exposure ?: exposure
        }
        if (accepted.isEmpty() && rejection != null && !profile.has("lapse_time")) throw rejection
        if (accepted.isNotEmpty() && pending.isEmpty()) profileFields[profile] = accepted
        return Photography(values, exposure)
    }

    suspend fun changeProfile(mode: ShootingMode, profile: ModeProfile, id: Int, value: Int): ProfileSnapshot {
        // Dependencies may have changed on the camera while the picker was open.
        return writeProfile(mode, profile, id, value, readProfile(mode, profile))
    }

    private suspend fun writeProfile(
        mode: ShootingMode, profile: ModeProfile, id: Int, value: Int, before: ProfileSnapshot,
    ): ProfileSnapshot {
        val choices = before.choices[id].orEmpty()
        check(value in choices) { "Settings changed. Refresh and try again." }
        if (before.values[id] == value) return before
        if (id == CameraSettings.INTERVAL_MS) {
            val options = requireNotNull(before.lapse)
            channel.command(MessageCode.SET_TIMELAPSE_OPTIONS, options.setInterval(mode, value)).getOrThrow()
        } else {
            val body = before.photography.change(mode, id, value, choices)
            channel.command(MessageCode.SET_PHOTOGRAPHY_OPTIONS, body).getOrThrow()
        }
        val after = readProfile(mode, profile)
        if (after.values[id] == value) return after
        delay(settleMs)
        return readProfile(mode, profile)
    }

    suspend fun restorePreset(
        mode: ShootingMode, profile: ModeProfile, preset: CameraPreset, shown: Map<Int, Int>,
        guard: suspend () -> Unit, observe: (ProfileSnapshot) -> Unit,
    ) {
        guard()
        var current = readProfile(mode, profile).also(observe)
        check(shown.all { (id, value) -> current.values[id] == value }) { "Settings changed. Refresh and try again." }
        val plan = preset.plan(profile, current.values) ?: error("Preset unavailable with current settings")
        if (plan.isEmpty()) return
        for (id in plan) {
            guard()
            val fresh = readProfile(mode, profile).also(observe)
            // Honor changes made on the camera between writes. Never retry a setting or try to roll it back.
            check(current.choices.keys.all { current.values[it] == fresh.values[it] }) {
                "Settings changed. Refresh and try again."
            }
            val value = preset.fields.getValue(id).value
            current = writeProfile(mode, profile, id, value, fresh).also(observe)
            check(current.values[id] == value) { "Camera did not confirm the setting" }
        }
        guard()
        check(preset.matches(current.values)) { "Camera did not confirm the setting" }
    }

    suspend fun switches(): Map<Int, Int> {
        return try {
            switches(switchFields)
        } catch (rejected: CameraCommandException) {
            if (switchFields.size == 1) throw rejected
            val returned = mutableMapOf<Int, Int>()
            for (id in switchFields) {
                try {
                    returned.putAll(switches(listOf(id)))
                } catch (_: CameraCommandException) {
                    // One unsupported switch must not hide the others.
                }
            }
            if (returned.isEmpty()) throw rejected
            switchFields = returned.keys.toList()
            returned
        }
    }

    private suspend fun switches(ids: List<Int>): Map<Int, Int> {
        val body = CameraMessages.buildGetOptions(ids.toIntArray())
        val resp = channel.command(MessageCode.GET_OPTIONS, body, 2500).getOrThrow()
        return CameraMessages.readNumbers(resp.payload, ids).filterValues { it in 0..1 }
    }

    suspend fun setSwitch(id: Int, enabled: Boolean) {
        check(id in CameraSettings.switches)
        val value = if (enabled) 1 else 0
        channel.command(MessageCode.SET_OPTIONS, CameraCommands.setOption(id, value)).getOrThrow()
        check(switches(listOf(id))[id] == value) { "Camera did not confirm the setting" }
    }

    private suspend fun queryProperties(mode: ShootingMode, fields: List<Int>): ByteArray {
        val body = CameraCommands.getPhotography(mode.function, fields)
        return channel.command(MessageCode.GET_PHOTOGRAPHY_OPTIONS, body, 2500).getOrThrow().payload
    }

    suspend fun supports(mode: ShootingMode): Boolean {
        if (mode.requiresProfile) return false
        val payload = queryProperties(mode, CameraSettings.common(mode))
        // A few models ignore the requested function and return the current lens' defaults.
        return CameraSettings.matchesFunction(payload, mode) && CameraSettings.readProperties(payload, mode).isNotEmpty()
    }

    suspend fun properties(mode: ShootingMode): Map<Int, Int> {
        val fields = propertyFields[mode] ?: CameraSettings.types(mode)
        val payload = try {
            queryProperties(mode, fields)
        } catch (rejected: CameraCommandException) {
            val base = CameraSettings.common(mode)
            if (fields == base) throw rejected
            queryProperties(mode, base).also { propertyFields[mode] = base }
        }
        return CameraSettings.readProperties(payload, mode)
    }

    suspend fun setProperty(mode: ShootingMode, id: Int, value: Int): Map<Int, Int> {
        check(id in CameraSettings.types(mode))
        val body = CameraCommands.setPhotography(mode.function, id, value)
        channel.command(MessageCode.SET_PHOTOGRAPHY_OPTIONS, body).getOrThrow()
        val confirmed = properties(mode)
        check(confirmed[id] == value) { "Camera did not confirm the setting" }
        return confirmed
    }

    suspend fun startPreview() {
        // An ACK can be lost even when video is flowing. Always send a matching stop.
        streaming = true
        channel.command(MessageCode.START_LIVE_STREAM, CameraCommands.startPreviewPayload(), 5000).getOrThrow()
    }

    suspend fun stopStream(force: Boolean = false) {
        if (streaming || force) channel.command(MessageCode.STOP_LIVE_STREAM, timeoutMs = 2000)
        streaming = false
    }

    suspend fun useLiveView(mode: CameraMode?) {
        if (!liveView) {
            check(mode != null && (mode.photo != null || mode.video != null)) { "Cannot confirm the current camera mode" }
            beforePreview = beforePreview ?: mode
        }
        liveView = true
        previewSelection = CameraMode(100, CameraCommands.VIDEO_SUB_MODE_LIVEVIEW, mode?.focus, mode?.sensor)
        channel.command(
            MessageCode.SET_OPTIONS, CameraCommands.buildSetVideoSubMode(CameraCommands.VIDEO_SUB_MODE_LIVEVIEW), 2500,
        ).getOrThrow()
        delay(settleMs)
        channel.command(MessageCode.SET_PHOTOGRAPHY_OPTIONS, CameraCommands.buildLiveViewOptions(), 2500).getOrThrow()
        delay(settleMs)
    }

    suspend fun useVideoForPreview(mode: CameraMode) {
        if (mode.mode?.isPhotoMode != true) return
        beforePreview = beforePreview ?: mode
        previewSelection = mode.copy(photo = 100, video = ShootingMode.VIDEO.subMode)
        select(ShootingMode.VIDEO)
    }

    /** A single-lens X camera changes its output geometry in photo mode. No shutter command here. */
    suspend fun previewMode(target: ShootingMode, expectedSensor: Int? = null): CameraMode {
        require(target == ShootingMode.VIDEO || target == ShootingMode.PHOTO)
        val current = checkNotNull(checkedMode()) { "Cannot confirm the current camera mode" }
        check(current.sensor in 1..2 && current.mode != null) { "Cannot confirm the current camera mode" }
        check(expectedSensor == null || current.sensor == expectedSensor) { "Camera state changed. Check before shooting." }
        if (current.mode == target) return current
        beforePreview = beforePreview ?: current
        previewSelection = current.copy(photo = if (target.isPhotoMode) target.subMode else 100,
            video = if (target.isPhotoMode) 100 else target.subMode)
        select(target)
        repeat(3) { index ->
            if (index > 0) delay(settleMs)
            val actual = readMode()
            if (actual?.mode == target && actual.sensor == current.sensor) {
                if (actual == beforePreview) forgetPreviewMode()
                return actual
            }
        }
        error("Mode not confirmed by camera")
    }

    /** Only undo a temporary preview change. A recording started on the camera takes precedence. */
    suspend fun restorePreviewMode(): CameraMode? {
        val original = beforePreview ?: return null
        if (original.sensor != null || previewSelection != null) {
            val current = readMode() ?: throw IOException("Camera mode restore failed")
            if (original.sensor != null && current.sensor != original.sensor) {
                if (current.sensor != null) forgetPreviewMode()
                throw IOException("Camera mode restore failed")
            }
            if (previewSelection != null && !current.selectionKnown) throw IOException("Camera mode restore failed")
            if (previewSelection?.sameSelection(current) == false || original.sameSelection(current)) {
                // The user switched modes on the camera, or the temporary switch never took effect.
                forgetPreviewMode()
                return current
            }
        }
        var failed: Throwable? = null
        for ((code, data) in original.restoreCommands()) {
            if (!channel.isConnected) throw IOException("Camera mode restore failed")
            channel.command(code, data, 2000).onFailure { failed = it }
        }
        if (failed != null) throw IOException("Camera mode restore failed", failed)
        repeat(3) { index ->
            if (index > 0) delay(settleMs)
            val actual = readMode()
            if (actual != null && (original.sensor == null || actual.sensor == original.sensor) &&
                (if (original.photo != null && original.photo != 100) actual.photo == original.photo
                 else actual.video == original.video && (actual.photo == null || actual.photo == 100))
            ) {
                forgetPreviewMode()
                return actual
            }
        }
        throw IOException("Camera mode restore failed")
    }

    fun forgetPreviewMode() {
        beforePreview = null
        previewSelection = null
        liveView = false
    }

    private suspend fun select(mode: ShootingMode) {
        // A single-shot still should leave live-view before setting the photo sub-mode.
        if (liveView && mode.isPhotoMode) {
            channel.command(MessageCode.SET_OPTIONS, CameraCommands.buildSetVideoSubMode(0), 2500).getOrThrow()
        }
        if (!mode.isPhotoMode) channel.command(MessageCode.SET_OPTIONS, mode.selectBody(), 2500).getOrThrow()
        channel.command(MessageCode.SET_PHOTOGRAPHY_OPTIONS, CameraCommands.buildSetFunctionMode(mode.function), 2500)
            .getOrThrow()
        if (mode.isPhotoMode) channel.command(MessageCode.SET_OPTIONS, mode.selectBody(), 2500).getOrThrow()
        delay(settleMs)
    }

    suspend fun start(mode: ShootingMode, verifyBasic: Boolean = false, expectedSensor: Int? = null,
                      timerSeconds: Int = 0, onIssued: () -> Unit = {}) {
        require(timerSeconds in 0..60 && (timerSeconds == 0 || mode.isPhotoMode))
        val observed = checkedMode()
        val current = observed.takeUnless { liveView }
        if (expectedSensor != null) {
            check(observed?.sensor == expectedSensor) { "Camera state changed. Check before shooting." }
        }
        if (current?.mode != mode) {
            // Basic cameras can expose still/video but lack SET_PHOTOGRAPHY_OPTIONS.
            when {
                mode == ShootingMode.PHOTO && !liveView -> {
                    channel.command(MessageCode.SET_OPTIONS, mode.selectBody(), 2500).getOrThrow()
                    delay(settleMs)
                }
                mode == ShootingMode.VIDEO && current == null && !liveView -> Unit
                else -> select(mode)
            }
        }
        if (verifyBasic || expectedSensor != null || (mode != ShootingMode.PHOTO && mode != ShootingMode.VIDEO)) {
            val confirmed = if (current?.mode == mode) current else readMode()
            check(confirmed?.mode == mode && (expectedSensor == null || confirmed.sensor == expectedSensor)) {
                "Mode not confirmed by camera"
            }
        } else if (current?.mode != mode) lastObserved = null
        forgetPreviewMode()
        val timeout = (if (mode.oneShot) 15000L else 8000L) + timerSeconds * 1000L
        onIssued()
        channel.command(mode.startCode, mode.startBody(), timeout).getOrThrow()
    }

    suspend fun stop(mode: ShootingMode) {
        channel.command(mode.stopCode, mode.stopBody(), 12000).getOrThrow()
    }
}

internal data class ProfileSnapshot(
    val photography: Photography,
    val lapse: TimelapseOptions?,
    val values: Map<Int, Int>,
    val choices: Map<Int, Map<Int, String>>,
)

internal inline fun <T> attempt(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

internal fun Throwable.userMessage(): String {
    val msg = message.orEmpty()
    return when {
        this is CameraCommandException -> "Command not supported or camera busy"
        this is SecurityException -> "Check the app permissions"
        this is SocketTimeoutException || msg.contains("ETIMEDOUT", true) -> "Connection timed out — check the camera Wi-Fi hotspot"
        msg.contains("ECONNREFUSED", true) || msg.contains("Connection refused", true) ->
            "Connection refused — is the camera control port reachable?"
        listOf("No route to host", "ENETUNREACH", "EHOSTUNREACH").any { msg.contains(it, true) } ->
            "Camera unreachable — join the camera Wi-Fi hotspot first"
        else -> msg.ifBlank { "Unknown error" }.take(160)
    }
}
