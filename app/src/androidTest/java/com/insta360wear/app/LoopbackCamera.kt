package com.insta360wear.app

import com.insta360wear.app.core.protocol.*
import java.io.Closeable
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Test-only loopback peer, intentionally independent of the physical camera and BLE stack. */
internal class LoopbackCamera(
    private val frames: List<ByteArray>, private val dual: Boolean, private val profile: ByteArray = byteArrayOf(),
) : Closeable {
    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    val port get() = server.localPort
    val commands = CopyOnWriteArrayList<Int>()
    @Volatile var connections = 0
        private set
    @Volatile var rejectExtras = false
    @Volatile var activeSensor = if (dual) 3 else 1
    @Volatile var acceptPropertyChanges = true
    @Volatile var rejectStatus = false
    @Volatile var acceptModeChanges = true
    @Volatile var selectedMode: ShootingMode? = ShootingMode.VIDEO
        private set
    @Volatile var resolution = 24
    @Volatile var kelvin = 0
    @Volatile var timer = 0
    @Volatile var cardState = 0
    @Volatile var lapseMs = 2000L
    @Volatile var catalog: List<String> = List(64) { "/DCIM/TEST_$it.mp4" }
    @Volatile var afterListSnapshot: (() -> Unit)? = null
    @Volatile var rejectListFrom: Int? = null
    val listOffsets = java.util.concurrent.CopyOnWriteArrayList<Int>()
    fun drop() { client?.close() }
    private val options = mutableMapOf(40 to 100, 41 to 0, 82 to if (dual) 3 else 1, 120 to 1, 121 to 0)
    @Volatile private var streaming = false
    @Volatile private var closed = false
    @Volatile private var client: Socket? = null
    @Volatile var capturing = false
        private set
    @Volatile var failPhoto = false
    @Volatile var cameraState = 0
    @Volatile var shots = 0
        private set
    @Volatile var testSerial = ""
    @Synchronized
    fun selectOnBody(value: ShootingMode) {
        options[40] = if (value.isPhotoMode) value.subMode else 100
        options[41] = if (value.isPhotoMode) 100 else value.subMode
        selectedMode = value
    }
    private val worker = thread(isDaemon = true, name = "loop-camera") {
        while (!closed) {
            val incoming = runCatching { server.accept() }.getOrNull() ?: break
            runCatching {
                incoming.use { connection ->
                    client = connection
                    connections++
                    val input = DataInputStream(connection.getInputStream())
                    while (!closed) {
                        val packet = CameraFrames.read(input)
                        if (CameraFrames.isType(packet, 5) || CameraFrames.isType(packet, 6)) {
                            send(packet)
                            continue
                        }
                        val request = CameraFrames.response(packet) ?: continue
                        commands.add(request.code)
                        val refusedPage = request.code == MessageCode.GET_FILE_LIST && run {
                            val offset = Proto.decodeFields(request.payload).single { it.number == 2 }.longValue.toInt()
                            listOffsets.add(offset)
                            rejectListFrom?.let { offset >= it } == true
                        }
                        val reject = rejectExtras && request.code in listOf(8, 10) &&
                            Proto.decodeFields(request.payload).firstOrNull { it.number == 1 }?.bytes?.size?.let { it > 3 } == true
                        val code = if (reject || refusedPage || failPhoto && request.code == 3 ||
                            rejectStatus && request.code == MessageCode.GET_CURRENT_CAPTURE_STATUS) 400 else 200
                        val response = if (code == 200) respond(request) else byteArrayOf()
                        send(CameraFrames.message(code, request.seq, response))
                    }
                }
            }
            streaming = false
            client = null
        }
    }
    private val feed = thread(isDaemon = true, name = "loop-stream") {
        runCatching {
            var index = 0
            while (!closed) {
                if (streaming && frames.isNotEmpty()) {
                    val packet = ByteArray(12)
                    packet[0] = 1
                    packet[3] = 0x20
                    runCatching { send(packet + frames[index]) }
                    index = (index + 1) % frames.size
                } else index = 0
                Thread.sleep(50)
            }
        }
    }

    @Synchronized
    private fun send(data: ByteArray) { client?.getOutputStream()?.write(CameraFrames.encode(data)) }

    @Synchronized
    private fun respond(request: CameraProtocol.Response): ByteArray {
        val out = Proto.Writer()
        when (request.code) {
            MessageCode.GET_CAMERA_PARAMS_JSON -> return profile
            MessageCode.GET_TIMELAPSE_OPTIONS -> return Proto.Writer().bytesField(1,
                Proto.Writer().varintField(2, lapseMs).toByteArray()).toByteArray()
            MessageCode.SET_TIMELAPSE_OPTIONS -> {
                if (acceptPropertyChanges) lapseMs = TimelapseOptions.read(request.payload)!!.intervalMs.toLong()
            }
            MessageCode.GET_ACTIVE_SENSOR -> if (dual) out.varintField(1, activeSensor.toLong())
            MessageCode.SET_ACTIVE_SENSOR -> if (dual) {
                activeSensor = requireNotNull(CameraCommands.parseActiveSensor(request.payload))
            }
            MessageCode.GET_OPTIONS -> {
                val data = Proto.Writer().stringField(48, if (dual) "Insta360 X5" else "Insta360 Ace Pro 2")
                    .bytesField(11, Proto.Writer().varintField(2, 81).varintField(3, 100).toByteArray())
                    .varintField(9, 4321).varintField(10, 1240)
                    .bytesField(20, Proto.Writer().varintField(1, cardState.toLong()).varintField(2, 90000000000L)
                        .varintField(3, 128000000000L).toByteArray())
                if (testSerial.isNotEmpty()) data.stringField(15, testSerial)
                for ((n, value) in options) data.varintField(n, value.toLong())
                out.bytesField(2, data.toByteArray())
            }
            MessageCode.SET_OPTIONS -> if (acceptModeChanges) {
                val values = CameraMessages.readNumbers(request.payload, options.keys)
                if (40 in values) options[41] = 100
                if (41 in values) options[40] = 100
                options.putAll(values)
                selectedMode = ShootingMode.fromOptions(options)
            }
            MessageCode.GET_PHOTOGRAPHY_OPTIONS -> {
                val function = Proto.decodeFields(request.payload).first { it.number == 2 }.longValue
                out.bytesField(2, Proto.Writer().varintField(13, 1).varintField(31, resolution.toLong())
                    .varintField(26, timer.toLong()).varintField(39, kelvin.toLong()).varintField(40, 10).varintField(41, 4321).toByteArray())
                out.varintField(3, function)
            }
            MessageCode.SET_PHOTOGRAPHY_OPTIONS -> if (acceptPropertyChanges && profile.isNotEmpty()) {
                val mode = Proto.decodeFields(request.payload).firstOrNull { it.number == 3 }?.longValue
                CameraMessages.readNumbers(request.payload, listOf(39))[39]?.let { kelvin = it }
                if (mode != 1L) CameraMessages.readNumbers(request.payload, listOf(31))[31]?.let { resolution = it }
                if (mode == 6L) CameraMessages.readNumbers(request.payload, listOf(26))[26]?.let { timer = it }
            }
            MessageCode.GET_CURRENT_CAPTURE_STATUS -> out.bytesField(1, Proto.Writer()
                .varintField(1, cameraState.toLong()).varintField(2, 1).toByteArray())
            MessageCode.START_LIVE_STREAM -> streaming = true
            MessageCode.STOP_LIVE_STREAM -> streaming = false
            MessageCode.TAKE_PICTURE -> if (!failPhoto) shots++
            MessageCode.START_CAPTURE, MessageCode.START_TIMELAPSE -> {
                val id = Proto.decodeFields(request.payload).first { it.number == 1 }.longValue.toInt()
                val mode = ShootingMode.entries.single { it.startCode == request.code && it.argument == id }
                cameraState = mode.status
                capturing = true
            }
            MessageCode.STOP_CAPTURE, MessageCode.STOP_TIMELAPSE -> { capturing = false; cameraState = 0 }
            MessageCode.GET_FILE_LIST -> {
                val offset = Proto.decodeFields(request.payload).single { it.number == 2 }.longValue.toInt()
                val files = catalog
                afterListSnapshot?.invoke()
                for (path in files.drop(offset).take(50)) out.stringField(1, path)
                out.varintField(2, files.size.toLong())
            }
        }
        return out.toByteArray()
    }

    override fun close() {
        closed = true
        server.close()
        client?.close()
        feed.join(1000)
        worker.join(1000)
    }
}
