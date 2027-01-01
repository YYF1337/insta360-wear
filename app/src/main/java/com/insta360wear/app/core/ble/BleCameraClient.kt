package com.insta360wear.app.core.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.insta360wear.app.core.protocol.CameraMessages
import com.insta360wear.app.core.protocol.CameraOptions
import com.insta360wear.app.core.protocol.MessageCode
import com.insta360wear.app.core.protocol.OptionType
import com.insta360wear.app.core.protocol.Proto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class BleCameraDevice(
    val name: String,
    val address: String,
    val rssi: Int,
)

/**
 * Insta360 X5 BLE direct-control client (BE80 GATT service).
 *
 * Transport uses the same length-prefixed "network frames" as the Wi-Fi TCP
 * channel: [u32 total len LE][payload], where payload starts with the packet
 * type (0x04 message, 0x05 keepalive, 0x06 sync).
 */
object BleCameraClient {
    private const val TAG = "InstaWearBle"
    private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val SERVICE_BE80: UUID = UUID.fromString("0000be80-0000-1000-8000-00805f9b34fb")
    private val WRITE_BE81: UUID = UUID.fromString("0000be81-0000-1000-8000-00805f9b34fb")
    private val NOTIFY_BE82: UUID = UUID.fromString("0000be82-0000-1000-8000-00805f9b34fb")
    private const val CHUNK = 20
    private const val SWITCH_NEED_SCAN = 2

    data class BleResponse(val code: Int, val seq: Int, val body: ByteArray)

    private val main = Handler(Looper.getMainLooper())
    private val seqGen = AtomicInteger(0)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<BleResponse>>()
    private val rxBuffer = ByteArrayOutputStream()
    private val writeQueue = ArrayDeque<ByteArray>()
    private val writeLock = Any()

    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var writeChar: BluetoothGattCharacteristic? = null
    @Volatile private var notifyChar: BluetoothGattCharacteristic? = null
    @Volatile private var connected: Boolean = false
    @Volatile private var keepAliveRunning = false
    private var notifLogged = 0
    private val discoverStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    private var connectDeferred: CompletableDeferred<Boolean>? = null
    private var discoverDeferred: CompletableDeferred<Boolean>? = null
    private var notifyDeferred: CompletableDeferred<Boolean>? = null
    private var scanner: android.bluetooth.le.BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null

    // ------------------------------------------------------------------ scan

    @SuppressLint("MissingPermission")
    fun startScan(
        ctx: Context,
        timeoutMs: Long = 6000,
        onDevice: (BleCameraDevice) -> Unit,
        onFinished: () -> Unit,
        onError: (String) -> Unit = {},
    ) {
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        Log.d(TAG, "startScan adapter=${adapter != null} enabled=${adapter?.isEnabled}")
        if (adapter == null || !adapter.isEnabled) {
            onFinished(); return
        }
        val sc = adapter.bluetoothLeScanner
        Log.d(TAG, "startScan scanner=${sc != null}")
        if (sc == null) { onFinished(); return }
        stopScan()
        val seen = HashSet<String>()
        var rawCount = 0
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                rawCount++
                val name = runCatching { dev.name }.getOrNull().orEmpty()
                if (rawCount <= 15) Log.d(TAG, "raw #$rawCount ${dev.address} name=$name rssi=${result.rssi}")
                val hasService = result.scanRecord?.serviceUuids?.any { it.uuid == SERVICE_BE80 } == true
                val up = name.uppercase()
                val nameHit = Regex("^(X[3-6]|ONE|ACE|GO|INSTA360|SPHERE|NANO)(\\s|\\d|$|[-_])").containsMatchIn(up)
                if (!hasService && !nameHit) return
                if (seen.add(dev.address)) {
                    Log.d(TAG, "found ${dev.address} name=$name rssi=${result.rssi} svc=$hasService")
                    main.post { onDevice(BleCameraDevice(name.ifBlank { "Insta360 Camera" }, dev.address, result.rssi)) }
                }
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "scan failed errorCode=$errorCode")
                if (finished.compareAndSet(false, true)) {
                    val msg = if (errorCode == 6) "BLE 扫描过于频繁，请稍后再试" else "BLE scan failed ($errorCode)"
                    onError(msg)
                }
            }
        }
        scanner = sc
        scanCallback = cb
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        runCatching { sc.startScan(null, settings, cb) }
        main.postDelayed({
            if (finished.compareAndSet(false, true)) {
                Log.d(TAG, "scan finished rawCount=$rawCount matched=${seen.size}")
                stopScan()
                onFinished()
            }
        }, timeoutMs)
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        val sc = scanner
        val cb = scanCallback
        scanner = null
        scanCallback = null
        if (sc != null && cb != null) runCatching { sc.stopScan(cb) }
    }

    // --------------------------------------------------------------- connect

    @SuppressLint("MissingPermission")
    suspend fun connectAndPrepare(ctx: Context, address: String): Result<Unit> = withContext(Dispatchers.Main) {
        disconnect()
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: return@withContext Result.failure(IllegalStateException("Bluetooth unavailable"))
        if (!adapter.isEnabled) return@withContext Result.failure(IllegalStateException("Bluetooth is off"))
        val device: BluetoothDevice = adapter.getRemoteDevice(address)
        val connectD = CompletableDeferred<Boolean>()
        connectDeferred = connectD

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                Log.d(TAG, "conn state status=$status state=$newState")
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    connectDeferred?.complete(true)
                    discoverStarted.set(false)
                    runCatching { g.requestMtu(256) }
                    main.postDelayed({ startDiscoverIfNeeded(g) }, 1500)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    connectDeferred?.complete(false)
                    discoverDeferred?.complete(false)
                    notifyDeferred?.complete(false)
                    if (connected) {
                        connected = false
                        failPending("BLE disconnected")
                    }
                }
            }

            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                Log.d(TAG, "mtu changed mtu=$mtu status=$status")
                startDiscoverIfNeeded(g)
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val ok = status == BluetoothGatt.GATT_SUCCESS
                Log.d(TAG, "services discovered status=$status")
                if (ok) {
                    val svc = g.getService(SERVICE_BE80) ?: g.services.firstOrNull { it.uuid.toString().contains("be80", true) }
                    if (svc != null) {
                        for (c in svc.characteristics) {
                            val p = c.properties
                            if (c.uuid == WRITE_BE81 || ((p and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0 &&
                                    (p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0)) writeChar = c
                            if (c.uuid == NOTIFY_BE82 || (p and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) notifyChar = c
                        }
                    } else {
                        Log.w(TAG, "be80 service not found")
                    }
                }
                discoverDeferred?.complete(ok && writeChar != null && notifyChar != null)
            }

            override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                Log.d(TAG, "descriptor write status=$status")
                if (descriptor.uuid == CCCD_UUID) notifyDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }

            override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                val data = characteristic.value ?: return
                if (notifLogged < 40) {
                    notifLogged++
                    Log.d(TAG, "notif#$notifLogged len=${data.size} ${data.joinToString("") { String.format("%02x", it) }}")
                }
                synchronized(rxBuffer) {
                    rxBuffer.write(data)
                    drainFrames()
                }
            }

            override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) Log.w(TAG, "write status=$status")
                sendNextChunk()
            }
        }

        val g = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(ctx.applicationContext, false, callback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(ctx.applicationContext, false, callback)
        }
        gatt = g
        val connectedOk = withTimeoutOrNull(8000) { connectD.await() } ?: false
        if (!connectedOk) {
            disconnect()
            return@withContext Result.failure(IllegalStateException("BLE connect timeout"))
        }

        val discoverD = CompletableDeferred<Boolean>()
        discoverDeferred = discoverD
        val discovered = withTimeoutOrNull(6000) { discoverD.await() } ?: false
        if (!discovered) {
            disconnect()
            return@withContext Result.failure(IllegalStateException("BLE service discovery failed"))
        }

        val nc = notifyChar!!
        g.setCharacteristicNotification(nc, true)
        val desc = nc.getDescriptor(CCCD_UUID)
        if (desc != null) {
            val notifyD = CompletableDeferred<Boolean>()
            notifyDeferred = notifyD
            desc.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            g.writeDescriptor(desc)
            val notifyOk = withTimeoutOrNull(4000) { notifyD.await() } ?: false
            if (!notifyOk) {
                Log.w(TAG, "enabling notifications timed out, continuing anyway")
            }
        } else {
            Log.w(TAG, "no CCCD descriptor on notify characteristic")
        }

        connected = true
        startKeepAlive()
        // Sync handshake (echoed verbatim on this service).
        sendFrame(byteArrayOf(0x06, 0x00, 0x00) + "syNceNdinS".toByteArray(Charsets.US_ASCII))
        kotlinx.coroutines.delay(350)
        Result.success(Unit)
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        keepAliveRunning = false
        connected = false
        discoverStarted.set(false)
        synchronized(writeQueue) { writeQueue.clear() }
        synchronized(rxBuffer) { rxBuffer.reset() }
        failPending("BLE closed")
        val g = gatt
        gatt = null
        writeChar = null
        notifyChar = null
        if (g != null) {
            runCatching { g.disconnect() }
            runCatching { g.close() }
        }
    }

    val isConnected: Boolean get() = connected

    // ---------------------------------------------------------- transactions

    fun buildMessageFrame(code: Int, seq: Int, body: ByteArray): ByteArray {
        val hdr = ByteArray(12)
        hdr[0] = 0x04
        hdr[1] = 0x00
        hdr[2] = 0x00
        hdr[3] = (code and 0xFF).toByte()
        hdr[4] = ((code ushr 8) and 0xFF).toByte()
        hdr[5] = 0x02
        hdr[6] = (seq and 0xFF).toByte()
        hdr[7] = ((seq ushr 8) and 0xFF).toByte()
        hdr[8] = ((seq ushr 16) and 0xFF).toByte()
        hdr[9] = 0x80.toByte()
        hdr[10] = 0x00
        hdr[11] = 0x00
        return hdr + body
    }

    fun sendFrame(payload: ByteArray): Boolean {
        if (!connected) return false
        val total = payload.size + 4
        val frame = ByteArray(total)
        frame[0] = (total and 0xFF).toByte()
        frame[1] = ((total ushr 8) and 0xFF).toByte()
        frame[2] = ((total ushr 16) and 0xFF).toByte()
        frame[3] = ((total ushr 24) and 0xFF).toByte()
        System.arraycopy(payload, 0, frame, 4, payload.size)
        synchronized(writeQueue) {
            var i = 0
            while (i < frame.size) {
                val n = minOf(CHUNK, frame.size - i)
                writeQueue.addLast(frame.copyOfRange(i, i + n))
                i += n
            }
        }
        sendNextChunk()
        return true
    }

    @SuppressLint("MissingPermission")
    private fun sendNextChunk() {
        val chunk = synchronized(writeQueue) { writeQueue.removeFirstOrNull() } ?: return
        val g = gatt ?: return
        val c = writeChar ?: return
        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { g.writeCharacteristic(c, chunk, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) }
        } else {
            @Suppress("DEPRECATION")
            run {
                c.value = chunk
                runCatching { g.writeCharacteristic(c) }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startDiscoverIfNeeded(g: BluetoothGatt) {
        if (discoverStarted.compareAndSet(false, true)) {
            Log.d(TAG, "discoverServices")
            runCatching { g.discoverServices() }
        }
    }

    private fun drainFrames() {
        while (true) {
            val data = rxBuffer.toByteArray()
            if (data.size < 4) return
            val total = (data[0].toInt() and 0xFF) or ((data[1].toInt() and 0xFF) shl 8) or
                ((data[2].toInt() and 0xFF) shl 16) or ((data[3].toInt() and 0xFF) shl 24)
            if (total < 4 || total > 1024 * 1024) {
                rxBuffer.reset(); return
            }
            if (data.size < total) return
            val payload = data.copyOfRange(4, total)
            rxBuffer.reset()
            if (data.size > total) rxBuffer.write(data, total, data.size - total)
            handleFrame(payload)
        }
    }

    private fun handleFrame(p: ByteArray) {
        if (p.isEmpty()) return
        when (p[0].toInt() and 0xFF) {
            0x04 -> if (p.size >= 12) {
                val code = (p[3].toInt() and 0xFF) or ((p[4].toInt() and 0xFF) shl 8)
                val seq = (p[6].toInt() and 0xFF) or ((p[7].toInt() and 0xFF) shl 8) or ((p[8].toInt() and 0xFF) shl 16)
                val body = p.copyOfRange(12, p.size)
                Log.d(TAG, "ble rx code=$code seq=$seq len=${body.size}")
                pending.remove(seq)?.complete(BleResponse(code, seq, body))
            }
            0x05, 0x06, 0x09 -> { /* keepalive / sync echo / unknown */ }
            else -> Log.d(TAG, "ble unknown type ${p[0]}")
        }
    }

    suspend fun command(code: Int, body: ByteArray, timeoutMs: Long = 5000, seqOverride: Int? = null): Result<BleResponse> {
        if (!connected) return Result.failure(IllegalStateException("BLE not connected"))
        val seq = seqOverride ?: (seqGen.getAndIncrement() and 0xFFFFFF)
        val d = CompletableDeferred<BleResponse>()
        pending[seq] = d
        if (!sendFrame(buildMessageFrame(code, seq, body))) {
            pending.remove(seq)
            return Result.failure(IllegalStateException("BLE write failed"))
        }
        val resp = withTimeoutOrNull(timeoutMs) { d.await() }
        if (resp == null) {
            pending.remove(seq)
            return Result.failure(IllegalStateException("BLE command $code timed out"))
        }
        Log.d(TAG, "ble cmd code=$code -> resp ${resp.code}")
        return if (resp.code == 200) Result.success(resp) else Result.failure(IllegalStateException("BLE error ${resp.code}"))
    }

    private fun startKeepAlive() {
        if (keepAliveRunning) return
        keepAliveRunning = true
        Thread {
            while (keepAliveRunning && connected) {
                runCatching { sendFrame(byteArrayOf(0x05, 0x00, 0x00)) }
                try { Thread.sleep(2000) } catch (_: InterruptedException) { break }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun failPending(reason: String) {
        pending.keys.toList().forEach { pending.remove(it)?.completeExceptionally(IllegalStateException(reason)) }
    }

    // ------------------------------------------------------- camera commands

    /** Reads SSID / password / channel via GET_OPTIONS(WIFI_INFO) over BLE. */
    suspend fun readWifiInfo(): Result<CameraOptions> {
        val body = CameraMessages.buildGetOptions(intArrayOf(OptionType.WIFI_INFO))
        val r = command(MessageCode.GET_OPTIONS, body, 8000)
        r.onFailure { Log.w(TAG, "readWifiInfo failed", it) }
        val bodyBytes = r.getOrNull()?.body ?: return Result.failure(r.exceptionOrNull() ?: IllegalStateException("no response"))
        Log.d(TAG, "wifi info body=${bodyBytes.joinToString("") { String.format("%02x", it) }}")
        val opt = CameraMessages.parseGetOptionsResp(bodyBytes)
        Log.d(TAG, "wifi info parsed ssid=${opt?.wifiSsid} pwd=${opt?.wifiPassword} ch=${opt?.wifiChannel}")
        if (opt == null || opt.wifiSsid.isNullOrEmpty()) return Result.failure(IllegalStateException("wifi info missing"))
        return Result.success(opt)
    }

    /**
     * Restarts the camera Wi-Fi on the given channel using RESET_CAMERA_WIFI
     * (message code 0x7D / 125) with RestartWifi{ restart_channel = field 1 }.
     * This one works for 2.4 GHz channels (1-13) and is ACKed with 200.
     */
    suspend fun openCameraWifiOnChannel(channel: Int): Result<Unit> {
        val body = Proto.Writer().varintField(1, channel.toLong()).toByteArray()
        val r = runCatching { command(125, body, 6000) }
        Log.d(TAG, "RESET_CAMERA_WIFI ch=$channel result=${r.getOrNull()?.getOrNull()?.code ?: r.getOrNull()?.exceptionOrNull()?.message}")
        return if (r.isSuccess) Result.success(Unit) else Result.failure(r.exceptionOrNull() ?: IllegalStateException("reset wifi failed"))
    }

    suspend fun sendRestartWifi(code: Int, channel: Int): Result<Unit> {
        val body = Proto.Writer().varintField(1, channel.toLong()).toByteArray()
        val r = runCatching { command(code, body, 6000) }
        Log.d(TAG, "RESTART_WIFI code=$code ch=$channel result=${r.getOrNull()?.getOrNull()?.code} err=${r.getOrNull()?.exceptionOrNull()?.message} body=${r.getOrNull()?.getOrNull()?.body?.joinToString("") { String.format("%02x", it) }}")
        return if (r.isSuccess) Result.success(Unit) else Result.failure(r.exceptionOrNull() ?: IllegalStateException("restart wifi failed"))
    }

    suspend fun sendSwitchRaw(f1: Int, f2: Int): Result<Unit> {
        val body = Proto.Writer().varintField(1, f1.toLong()).varintField(2, f2.toLong()).toByteArray()
        val r = runCatching { command(222, body, 5000) }
        Log.d(TAG, "SWITCH_RAW f1=$f1 f2=$f2 result=${r.getOrNull()?.getOrNull()?.code} body=${r.getOrNull()?.getOrNull()?.body?.joinToString("") { String.format("%02x", it) }}")
        return if (r.isSuccess) Result.success(Unit) else Result.failure(r.exceptionOrNull() ?: IllegalStateException("switch failed"))
    }

}
