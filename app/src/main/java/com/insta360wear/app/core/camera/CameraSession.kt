package com.insta360wear.app.core.camera

import android.os.SystemClock
import android.view.Surface
import com.insta360wear.app.core.data.*
import com.insta360wear.app.core.preview.PreviewDecoder
import com.insta360wear.app.core.protocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.SocketTimeoutException

/** Owned by exactly one connection. Scope cancellation prevents stale UI updates after reconnects. */
internal class CameraSession(
    private val channel: CameraChannel,
    private val onUnresponsive: () -> Unit,
    private val onFilesChanged: () -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val control = CameraControl(channel, querySensors = channel is CameraProtocol)
    private val lock = Mutex()
    private val state get() = AppState.state.value
    private var refreshJob: Job? = null
    private var settingsJob: Job? = null
    private var pendingRead: Boolean? = null
    private var captureJob: Job? = null
    private var surface: Surface? = null
    private var decoder: PreviewDecoder? = null
    private var previewJob: Job? = null
    private var watchdog: Job? = null
    private var largeStreamAttempts = 0
    private var lastMode: CameraMode? = null
    private var profiles: CameraProfiles? = null
    private val lensProfile get() = profiles?.forLens(state.dualLens)
    private var lastCommandAt = 0L
    private var statusSupported: Boolean? = null
    private val initialized get() = state.initialized
    private var closing = false

    private fun update(change: (DeviceUiState) -> DeviceUiState) {
        if (!closing) AppState.update(change)
    }

    fun begin() {
        scope.launch {
            lock.withLock {
                attempt { readStatus() }
                attempt { applyInfo(control.deviceInfo()) }.onFailure { error ->
                    if (error is SocketTimeoutException) {
                        attempt { applyInfo(control.options(intArrayOf(OptionType.BATTERY_STATUS, OptionType.STORAGE_STATE))) }
                            .onFailure { update { it.copy(message = error.userMessage()) } }
                    } else update { it.copy(message = error.userMessage()) }
                }
                attempt { control.readMode() }.getOrNull()?.let { info ->
                    lastMode = info
                    update { st ->
                        val mode = if (st.recording) st.mode else info.mode ?: st.mode
                        st.copy(dualLens = info.dualLens, activeSensor = info.sensor, mode = mode,
                            supportedModes = st.supportedModes + mode)
                    }
                }
                if (state.wifi) profiles = attempt { control.profiles() }.getOrNull()
                val profile = lensProfile
                update { it.copy(initialized = true, profiled = profile != null,
                    supportedModes = profile?.modes?.keys ?: it.supportedModes) }
            }
            if (decoder != null && previewJob?.isActive != true) beginPreview()
            pendingRead?.let { readSettings(it) }
            var missed = 0
            var tick = 0
            while (isActive) {
                delay(if (state.recording || state.cameraBusy) 3000 else 6000)
                if (lock.isLocked || state.captureBusy) continue
                val poll = attempt {
                    lock.withLock {
                        if (statusSupported != false) readStatus()
                        if (++tick % 4 == 0 || statusSupported == false) {
                            applyInfo(control.capacity())
                        }
                    }
                }
                missed = if (poll.exceptionOrNull() is SocketTimeoutException) missed + 1 else 0
                if (missed >= 3) {
                    onUnresponsive()
                    break
                }
            }
        }
    }

    private suspend fun readStatus(force: Boolean = false, restartPreview: Boolean = true) {
        if (statusSupported == false && !force) return
        val status = try {
            control.status()
        } catch (e: CameraCommandException) {
            if (statusSupported == true) throw e
            null
        }
        if (status == null) {
            check(statusSupported != true) { "Cannot confirm the camera status" }
            statusSupported = false
            return
        }
        statusSupported = true
        val mode = status.mode
        val now = SystemClock.elapsedRealtime()
        val wasRecording = state.recording
        when {
            status.idle -> {
                if (!force && wasRecording && now - lastCommandAt < 2000) return
                update { it.copy(recording = false, recordingSince = null, recordingStartedAt = null, cameraBusy = false, shotCount = null,
                    captureMessage = if (wasRecording) "Recording stopped" else it.captureMessage) }
                if (wasRecording) {
                    onFilesChanged()
                    if (restartPreview && !state.captureBusy && !state.settingBusy) beginPreview()
                }
            }
            mode != null && !mode.oneShot -> {
                control.forgetPreviewMode()
                val interval = mode == ShootingMode.INTERVAL || mode == ShootingMode.STARLAPSE
                val elapsed = if (interval) 0L else status.captureTime * 1000L
                val since = state.recordingSince.takeIf { state.mode == mode }
                // Use the wall clock for the history label only. Measure marks against monotonic time.
                val start = state.recordingStartedAt?.takeIf { since != null } ?: (System.currentTimeMillis() - elapsed)
                update {
                    it.copy(
                        recording = true, mode = mode, cameraBusy = false, supportedModes = it.supportedModes + mode,
                        shotCount = status.shotCount, properties = if (it.mode == mode) it.properties else emptyMap(),
                        settingChoices = if (it.mode == mode) it.settingChoices else emptyMap(),
                        recordingStartedAt = start,
                        recordingSince = if (since == null || (!interval && kotlin.math.abs(now - since - elapsed) > 2500))
                            now - elapsed else since,
                    )
                }
            }
            else -> {
                // Do not send a stop for the old mode during a camera-side transition or unknown activity.
                update { it.copy(cameraBusy = true, recording = false, recordingSince = null, recordingStartedAt = null, shotCount = null) }
                if (wasRecording) onFilesChanged()
            }
        }
    }

    /** Check again inside the command lock. Camera buttons can change state during a countdown. */
    private suspend fun checkStatus() {
        if (statusSupported != false) readStatus(force = true, restartPreview = false)
    }

    private suspend fun requireIdle() {
        checkStatus()
        check(!state.recording && !state.cameraBusy) { "Camera busy" }
    }

    private fun adoptLens(actual: CameraMode) {
        lastMode = actual
        val profile = profiles?.forLens(actual.dualLens)
        update { previous ->
            val mode = if (previous.recording) previous.mode else actual.mode ?: previous.mode
            previous.copy(activeSensor = actual.sensor, dualLens = actual.dualLens, mode = mode, properties = emptyMap(),
                settingChoices = emptyMap(), profiled = profile != null,
                supportedModes = profile?.modes?.keys ?: setOf(ShootingMode.PHOTO, ShootingMode.VIDEO, mode),
                previewWidth = 0, previewHeight = 0)
        }
    }

    private suspend fun checkLens() {
        val expected = state.activeSensor ?: return
        val actual = try {
            control.checkedMode()
        } catch (change: SelectionChanged) {
            adoptLens(change.current)
            throw change
        }
        if (actual?.sensor == expected) return
        if (actual?.sensor != null) {
            control.forgetPreviewMode()
            adoptLens(actual)
        }
        error("Camera state changed. Check before shooting.")
    }

    private suspend fun restoreTemporaryMode() {
        if (!control.hasTemporaryMode) return
        requireIdle()
        val restored = control.restorePreviewMode() ?: return
        lastMode = restored
        val mode = restored.mode ?: return
        update { if (it.mode == mode) it else it.copy(mode = mode, properties = emptyMap(), settingChoices = emptyMap()) }
    }

    fun syncStatus() {
        if (!initialized || state.captureBusy || lock.isLocked) return
        scope.launch { attempt { lock.withLock { readStatus(true); syncSelection() } } }
    }

    private suspend fun syncSelection() {
        if (!state.canChangeMode || !state.wifi) return
        try {
            control.checkedMode()
        } catch (change: SelectionChanged) {
            adoptLens(change.current)
            if (surface != null) beginPreview()
        }
    }

    fun refresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = scope.launch {
            update { it.copy(message = "Reading device info…") }
            attempt {
                lock.withLock {
                    applyInfo(control.deviceInfo())
                    attempt { readStatus(true) }
                    syncSelection()
                }
            }.onSuccess { update { it.copy(message = "Device info updated") } }
                .onFailure { error -> update { it.copy(message = error.userMessage()) } }
        }
    }

    private fun applyInfo(info: CameraOptions) {
        update { st ->
            val model = info.cameraType?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { if (it.startsWith("Insta360", true)) it else "Insta360 $it" } ?: st.model
            val level = info.batteryLevel?.let {
                (it.toLong() * 100 / (info.batteryScale?.takeIf { scale -> scale > 0 } ?: 100)).coerceIn(0, 100).toInt()
            }
            val noCard = (info.storageCardState ?: st.cardState) == 1
            st.copy(
                shortName = model.removePrefix("Insta360 ").ifBlank { st.shortName },
                model = model, firmware = info.firmware ?: st.firmware,
                serialNumber = info.serialNumber ?: st.serialNumber,
                uuid = info.uuid ?: st.uuid, activateTime = info.activateTime ?: st.activateTime,
                battery = level ?: st.battery, charging = info.charging ?: st.charging,
                storageFreeGb = if (noCard) null else info.storageFreeBytes?.div(1073741824.0) ?: st.storageFreeGb,
                storageTotalGb = if (noCard) null else info.storageTotalBytes?.div(1073741824.0) ?: st.storageTotalGb,
                cardState = info.storageCardState ?: st.cardState,
                remainingPictures = if (noCard) null else info.numbers.getOrDefault(OptionType.REMAINING_PICTURES,
                    st.remainingPictures ?: -1).takeIf { it >= 0 },
                remainingSeconds = if (noCard) null else info.numbers.getOrDefault(OptionType.REMAINING_CAPTURE_TIME,
                    st.remainingSeconds ?: -1).takeIf { it >= 0 },
                wifiSsid = info.wifiSsid ?: st.wifiSsid,
                wifiChannel = info.wifiChannel ?: st.wifiChannel,
            )
        }
    }

    suspend fun readPhotoTimer() {
        lock.withLock {
            if (closing || !state.canChangeMode || !state.mode.isPhotoMode) return
            val mode = state.mode
            val profile = lensProfile?.modes?.get(mode) ?: return
            val seconds = attempt { control.photoTimer(mode, profile) }.getOrNull() ?: return
            if (state.mode == mode && profile === lensProfile?.modes?.get(mode)) {
                update { it.copy(properties = it.properties + (CameraSettings.PHOTO_TIMER to seconds)) }
            }
        }
    }

    fun readSettings(discoverModes: Boolean) {
        if (state.settingBusy || !initialized) {
            pendingRead = discoverModes || pendingRead == true
            return
        }
        if (settingsJob?.isActive == true) return
        pendingRead = null
        val previous = settingsJob
        settingsJob = scope.launch {
            previous?.join()
            update { it.copy(readingSettings = true) }
            try {
                val mode = lock.withLock { state.mode }
                val switches = attempt { lock.withLock { control.switches() } }
                switches.getOrNull()?.let { values -> update { it.copy(switches = values) } }
                val profile = lensProfile?.modes?.get(mode)
                if (state.profiled || mode.requiresProfile) {
                    val result = profile?.let { attempt { lock.withLock { control.readProfile(mode, it) } } }
                    if (state.mode == mode && !state.settingBusy) {
                        val snapshot = result?.getOrNull()
                        if (snapshot != null) applySnapshot(snapshot)
                        else update { it.copy(properties = emptyMap(), settingChoices = emptyMap(),
                            message = "Settings unavailable on this camera") }
                    }
                    return@launch
                }
                val props = attempt { lock.withLock { control.properties(mode) } }
                if (mode == state.mode && !state.settingBusy) update { it.copy(properties = props.getOrDefault(emptyMap())) }
                if (switches.isFailure && props.isFailure) update { it.copy(message = "Settings unavailable on this camera") }
                if (!discoverModes || !state.canChangeMode || props.exceptionOrNull() is SocketTimeoutException) return@launch
                for (candidate in ShootingMode.entries) {
                    if (candidate in state.supportedModes) continue
                    if (!state.canChangeMode) break
                    val result = attempt { lock.withLock { control.supports(candidate) } }
                    if (result.exceptionOrNull() is SocketTimeoutException) break
                    if (result.getOrNull() == true) {
                        update { it.copy(supportedModes = it.supportedModes + candidate) }
                    }
                    delay(100)
                }
            } finally {
                update { it.copy(readingSettings = false) }
            }
        }
    }

    fun stopReadingSettings() {
        pendingRead = null
        settingsJob?.cancel()
    }

    private fun applySnapshot(snapshot: ProfileSnapshot) {
        update { st ->
            val remaining = snapshot.values[CameraSettings.REMAINING_TIME]?.takeIf { it >= 0 }
            st.copy(properties = snapshot.values, settingChoices = snapshot.choices,
                remainingSeconds = if (st.mode.isPhotoMode || st.cardState == 1) st.remainingSeconds else remaining ?: st.remainingSeconds)
        }
    }

    fun selectMode(mode: ShootingMode) {
        if (!state.canChangeMode || mode !in state.supportedModes || mode == state.mode) return
        if (mode.requiresProfile && lensProfile?.modes?.containsKey(mode) != true) return
        val previous = state.mode
        val switchStream = surface != null && state.profiled && state.activeSensor in 1..2 &&
            (mode == ShootingMode.PHOTO || mode == ShootingMode.VIDEO)
        stopReadingSettings()
        update { it.copy(mode = mode, properties = emptyMap(), settingChoices = emptyMap(),
            settingBusy = switchStream, captureMessage = if (switchStream) "Switching mode…" else "") }
        if (!switchStream) return
        watchdog?.cancel()
        previewJob?.cancel()
        scope.launch {
            val result = attempt {
                lock.withLock {
                    requireIdle()
                    control.stopStream()
                    decoder?.resetStream()
                    update { it.copy(preview = PreviewStatus.PAUSED) }
                    if (control.liveView) control.restorePreviewMode()
                    lastMode = control.previewMode(mode, state.activeSensor)
                }
            }
            var failure = result.exceptionOrNull()
            if (failure != null && !state.recording && !state.cameraBusy) {
                attempt { lock.withLock {
                    restoreTemporaryMode()
                    control.readMode()?.let { if (it.sensor != null) adoptLens(it) }
                } }.onFailure { failure = it }
            }
            update { st -> st.copy(settingBusy = false,
                mode = if (result.isFailure && !st.recording) lastMode?.mode ?: previous else st.mode,
                captureMessage = failure?.userMessage().orEmpty()) }
            pendingRead?.let { readSettings(it) }
            largeStreamAttempts = 0
            if (surface != null) beginPreview()
        }
    }

    fun selectLens(value: Int) {
        if (!state.wifi || !state.canChangeMode || state.activeSensor !in 1..3 || value !in 1..3 || value == state.activeSensor) return
        stopReadingSettings()
        watchdog?.cancel()
        previewJob?.cancel()
        scope.launch {
            update { it.copy(settingBusy = true, message = "Switching lens…") }
            val changed = attempt {
                lock.withLock {
                    requireIdle()
                    control.stopStream()
                    decoder?.resetStream()
                    control.restorePreviewMode()
                    control.setSensor(value, state.activeSensor)
                }
            }
            val actual = changed.getOrNull() ?: attempt { lock.withLock { control.readMode() } }.getOrNull()
            if (actual?.sensor != null) adoptLens(actual)
            update { it.copy(settingBusy = false, message = changed.exceptionOrNull()?.userMessage() ?: "Lens switched") }
            largeStreamAttempts = 0
            if (surface != null) beginPreview()
            if (actual != null && state.canChangeMode || pendingRead != null) readSettings(pendingRead == true)
        }
    }

    fun changeSetting(id: Int, value: Int, photography: Boolean) {
        if (!state.canChangeMode || !initialized) return
        val mode = state.mode
        if (photography && id !in state.properties || !photography && id !in state.switches) return
        stopReadingSettings()
        scope.launch {
            update { it.copy(settingBusy = true, message = "Applying…") }
            attempt {
                lock.withLock {
                    requireIdle()
                    checkLens()
                    check(state.mode == mode) { "Camera busy" }
                    if (photography && state.profiled) {
                        val profile = checkNotNull(lensProfile?.modes?.get(mode)) { "Settings unavailable on this camera" }
                        val actual = control.changeProfile(mode, profile, id, value)
                        applySnapshot(actual)
                        check(actual.values[id] == value) { "Camera did not confirm the setting" }
                    } else if (photography) {
                        val confirmed = control.setProperty(mode, id, value)
                        update { it.copy(properties = confirmed) }
                    } else {
                        control.setSwitch(id, value != 0)
                        update { it.copy(switches = it.switches + (id to value)) }
                    }
                }
            }.onSuccess { update { it.copy(message = "Setting saved") } }
                .onFailure { e -> update { it.copy(message = e.userMessage()) } }
            update { it.copy(settingBusy = false) }
            pendingRead?.let { readSettings(it) }
            if (surface != null && state.preview == PreviewStatus.OFF) beginPreview()
        }
    }

    fun applyPreset(preset: CameraPreset) {
        if (!state.canChangeMode || state.readingSettings || preset.scope != CameraPreset.scope(state)) return
        val mode = state.mode
        val profile = lensProfile?.modes?.get(mode) ?: return
        val shown = state.properties.filterKeys { it in state.settingChoices }
        if (shown.isEmpty()) return
        stopReadingSettings()
        scope.launch {
            update { it.copy(settingBusy = true, message = "Applying…") }
            val result = attempt {
                lock.withLock {
                    control.restorePreset(mode, profile, preset, shown, guard = {
                        requireIdle()
                        check(statusSupported == true) { "Cannot confirm the camera status" }
                        checkLens()
                        check(CameraPreset.scope(state) == preset.scope && !closing) {
                            "Camera state changed. Check before shooting."
                        }
                    }, observe = ::applySnapshot)
                }
            }
            update { it.copy(settingBusy = false, message = result.exceptionOrNull()?.userMessage() ?: "Preset applied") }
            pendingRead?.let { readSettings(it) }
            if (surface != null && state.preview == PreviewStatus.OFF) beginPreview()
        }
    }

    fun shutter(confirmedMode: ShootingMode? = null) {
        // A confirmation can arrive just as the camera changes mode or starts recording.
        if (confirmedMode != null && (state.mode != confirmedMode || !state.canChangeMode)) return
        if (state.countdown > 0) return cancelCountdown()
        if (!initialized || captureJob?.isActive == true || state.busy || state.deleting) return
        val stop = state.recording
        val mode = state.mode
        if (!stop && mode.mayOverwrite && confirmedMode != mode) return
        if (!stop && mode.requiresProfile && lensProfile?.modes?.containsKey(mode) != true) {
            update { it.copy(captureMessage = "Mode not confirmed by camera") }
            return
        }
        val cardError = state.cardError
        if (!stop && cardError != null) {
            update { it.copy(captureMessage = cardError) }
            refresh()
            return
        }
        val watchTimer = if (stop) 0 else SettingsPrefs.state.value.timerSeconds
        val expectedTimer = state.cameraTimer
        captureJob = scope.launch {
            if (watchTimer > 0) {
                val deadline = SystemClock.elapsedRealtime() + watchTimer * 1000L
                while (true) {
                    val left = deadline - SystemClock.elapsedRealtime()
                    if (left <= 0) break
                    val seconds = ((left + 999) / 1000).toInt()
                    update { it.copy(countdown = seconds, captureMessage = "") }
                    delay(left - (seconds - 1) * 1000L)
                    if (state.recording || state.cameraBusy || state.cardError != null || state.mode != mode) {
                        update { it.copy(countdown = 0,
                            captureMessage = it.cardError ?: "Camera state changed. Check before shooting.") }
                        return@launch
                    }
                }
            }
            val message = when {
                stop -> "Stopping recording…"
                mode.oneShot -> "Capturing photo…"
                else -> "Starting recording…"
            }
            update { it.copy(captureBusy = true, countdown = 0, photoSaving = mode.oneShot, captureMessage = message) }
            watchdog?.cancel()
            previewJob?.cancel()
            try {
                lock.withLock {
                    if (watchTimer > 0 && state.cardState != null) {
                        applyInfo(control.capacity())
                        state.cardError?.let { error -> update { it.copy(captureMessage = error) }; return@withLock }
                    }
                    val profile = lensProfile?.modes?.get(mode)
                    val timer = if (!stop && mode.isPhotoMode && profile != null) {
                        val current = attempt { control.photoTimer(mode, profile) }.getOrNull()
                        if (current != null) update { it.copy(properties = it.properties + (CameraSettings.PHOTO_TIMER to current)) }
                        if (expectedTimer != null && current != expectedTimer) {
                            update { it.copy(captureMessage = "Settings changed. Refresh and try again.") }
                            return@withLock
                        }
                        current ?: 0
                    } else 0
                    checkStatus()
                    if (stop != state.recording || state.cameraBusy || mode != state.mode ||
                        (!stop && mode.requiresProfile && (statusSupported != true || lensProfile?.modes?.containsKey(mode) != true))) {
                        update { it.copy(captureMessage = "Camera state changed. Check before shooting.") }
                        return@withLock
                    }
                    control.stopStream()
                    decoder?.resetStream()
                    update { it.copy(preview = PreviewStatus.PAUSED) }
                    var issued = 0L
                    if (stop) control.stop(mode)
                    else control.start(mode, verifyBasic = state.profiled, expectedSensor = state.activeSensor, timerSeconds = timer) {
                        issued = SystemClock.elapsedRealtime()
                        if (timer > 0) update { it.copy(captureMessage = "Waiting for camera timer…") }
                    }
                    // Some cameras acknowledge the request before the physical self-timer has elapsed.
                    if (mode.oneShot && timer > 0) {
                        delay((issued + timer * 1000L - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                        attempt { checkStatus() }
                        if (state.recording) {
                            update { it.copy(captureMessage = "Recording") }
                            onFilesChanged()
                            return@withLock
                        }
                    }
                    lastCommandAt = SystemClock.elapsedRealtime()
                    val recording = !stop && !mode.oneShot
                    val result = when {
                        stop -> "Recording stopped"
                        mode.oneShot && timer > 0 -> "Shutter sent. Check the album."
                        mode.oneShot -> "Photo captured"
                        else -> "Recording"
                    }
                    update {
                        it.copy(
                            recording = recording, recordingSince = if (recording) lastCommandAt else null,
                            recordingStartedAt = if (recording) System.currentTimeMillis() else null,
                            shotCount = null, captureMessage = result, message = result,
                        )
                    }
                    if (!recording) onFilesChanged()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is SelectionChanged) adoptLens(e.current)
                if (e is SocketTimeoutException || stop) attempt { lock.withLock { readStatus(true) } }
                if (!stop && state.activeSensor != null) attempt { lock.withLock { checkLens() } }
                val message = when {
                    e is SocketTimeoutException && mode.oneShot -> "Photo unconfirmed. Check the album."
                    e is SocketTimeoutException -> "Recording state uncertain. Check the camera."
                    else -> e.userMessage()
                }
                update { it.copy(captureMessage = message, message = message) }
            } finally {
                update { it.copy(captureBusy = false, photoSaving = false) }
                if (!closing) beginPreview()
            }
        }
    }

    fun cancelCountdown() {
        if (state.countdown > 0) {
            captureJob?.cancel()
            update { it.copy(countdown = 0, captureMessage = "") }
        }
    }

    fun attach(output: Surface) {
        if (channel !is CameraProtocol || surface === output) return
        detach()
        surface = output
        val d = PreviewDecoder(output)
        decoder = d
        d.onLargeStream = { scope.launch { if (decoder === d) recoverLargeStream() } }
        d.onFrame = { width, height ->
            scope.launch {
                if (decoder === d && !state.captureBusy) update {
                    it.copy(preview = PreviewStatus.PLAYING, previewWidth = width, previewHeight = height,
                        dualLens = lastMode?.lens?.let { it == 3 } ?: (width == height * 2),
                        previewError = "")
                }
            }
        }
        d.onError = { scope.launch { if (decoder === d) previewFailed("Decoder unavailable") } }
        d.start()
        channel.streamListener = d::feed
        largeStreamAttempts = 0
        if (initialized && !state.captureBusy && !state.settingBusy) beginPreview()
    }

    fun detach(output: Surface? = null) {
        if (output != null && surface !== output) return
        if (surface == null) return
        surface = null
        watchdog?.cancel()
        previewJob?.cancel()
        (channel as? CameraProtocol)?.streamListener = null
        decoder?.stop()
        decoder = null
        update { it.copy(preview = PreviewStatus.OFF, previewError = "") }
        if (!closing) scope.launch {
            lock.withLock {
                if (surface != null) return@withLock
                control.stopStream()
                if (!state.recording && !state.cameraBusy) attempt { restoreTemporaryMode() }.onFailure { e ->
                    update { it.copy(message = e.userMessage(), captureMessage = e.userMessage()) }
                }
            }
        }
    }

    fun retryPreview() {
        if (state.busy || !initialized) return
        largeStreamAttempts = 0
        beginPreview()
    }

    private fun beginPreview(forceLive: Boolean = false, recoverPhoto: Boolean = false) {
        val d = decoder ?: return
        previewJob?.cancel()
        watchdog?.cancel()
        previewJob = scope.launch {
            update { it.copy(preview = PreviewStatus.STARTING, previewError = "") }
            attempt {
                lock.withLock {
                    if (decoder !== d || state.captureBusy) return@withLock
                    control.stopStream(force = !state.recording && !state.cameraBusy)
                    d.resetStream()
                    if (!state.recording && !state.cameraBusy) {
                        delay(300)
                        if (!control.liveView) {
                            val actual = try {
                                control.checkedMode()
                            } catch (change: SelectionChanged) {
                                adoptLens(change.current)
                                change.current
                            }
                            if (actual?.sensor != null && actual.sensor != state.activeSensor) adoptLens(actual)
                            lastMode = actual
                        }
                        val mode = lastMode
                        if (forceLive || (mode?.dualLens == true && mode.mode != null && !control.liveView)) {
                            requireIdle()
                            largeStreamAttempts++
                            try {
                                control.useLiveView(mode)
                            } catch (unsupported: CameraCommandException) {
                                // Dual-lens cameras predating LIVEVIEW can still support their native stream.
                                control.restorePreviewMode()
                                if (forceLive) throw unsupported
                                largeStreamAttempts = 2
                            }
                        } else if (recoverPhoto && mode != null && !control.liveView) {
                            requireIdle()
                            control.useVideoForPreview(mode)
                        }
                    }
                    control.startPreview()
                }
            }.onFailure { error ->
                if (d.hasFrame()) return@onFailure
                previewFailed(error.userMessage())
                return@launch
            }
            if (decoder === d) watchFrames(d, recoverPhoto)
        }
    }

    private fun watchFrames(d: PreviewDecoder, alreadyRetried: Boolean) {
        watchdog = scope.launch {
            delay(4000)
            if (!d.hasFrame() && !alreadyRetried && !control.liveView && !state.recording &&
                lastMode?.mode?.isPhotoMode == true && !state.cameraBusy
            ) {
                beginPreview(recoverPhoto = true)
                return@launch
            }
            while (isActive && decoder === d) {
                if (!d.hasFrame() || d.stalled()) {
                    previewFailed(if (state.recording) "Preview unavailable while recording" else "No preview frames")
                    break
                }
                delay(2500)
            }
        }
    }

    private fun recoverLargeStream() {
        if (state.captureBusy) return
        if (state.recording || state.cameraBusy || largeStreamAttempts >= 2) {
            previewFailed(if (state.recording) "Preview unavailable while recording" else "Preview resolution too high")
        } else beginPreview(forceLive = true)
    }

    private fun previewFailed(message: String) {
        watchdog?.cancel()
        update { it.copy(preview = PreviewStatus.FAILED, previewError = message) }
    }

    /** Stop rendering immediately. Restore a temporary camera mode before releasing a live link. */
    suspend fun close(graceful: Boolean, wasRecording: Boolean = state.recording) {
        closing = true
        detach()
        scope.cancel()
        if (graceful && channel.isConnected) {
            withTimeoutOrNull(6000) {
                lock.withLock {
                    attempt { control.stopStream() }
                    if (!wasRecording && control.hasTemporaryMode) attempt {
                        // The public UI may already belong to a different session while this one is closing.
                        if (statusSupported == false || control.status()?.idle == true) control.restorePreviewMode()
                    }
                }
            }
        }
    }
}
