package com.insta360wear.app.core.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.insta360wear.app.core.data.BleDeviceUi
import com.insta360wear.app.core.protocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.UUID

/** BLE callbacks, writes and state transitions are confined to the main looper. */
@SuppressLint("MissingPermission")
object BleCameraClient : CameraChannel {
    private fun uuid(s: String) = UUID.fromString("0000$s-0000-1000-8000-00805f9b34fb")
    private val service = uuid("be80")
    private val writeId = uuid("be81")
    private val notifyId = uuid("be82")
    private val cccd = uuid("2902")
    private val handler = Handler(Looper.getMainLooper())
    private var endScan: (() -> Unit)? = null
    private var link: Link? = null
    override val isConnected get() = link?.ready == true

    fun stopScan() {
        endScan?.invoke()
        endScan = null
    }

    /** Also used by the generic nearby-devices tool, which does not initiate GATT writes. */
    fun startScan(
        ctx: Context,
        timeoutMs: Long = 6000,
        camerasOnly: Boolean = true,
        onDevice: (BleDeviceUi) -> Unit,
        onFinished: () -> Unit,
        onError: (String) -> Unit,
    ) {
        stopScan()
        try {
            val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter == null || !adapter.isEnabled) return onError("Bluetooth is off")
            val scanner = adapter.bluetoothLeScanner ?: return onError("Bluetooth unavailable")
            var active = true
            val seen = mutableMapOf<String, BleDeviceUi>()
            val cb = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    if (!active) return
                    try {
                        val device = result.device
                        val name = result.scanRecord?.deviceName?.takeIf { it.isNotBlank() }
                            ?: device.name.orEmpty()
                        val advertised = result.scanRecord?.serviceUuids?.any { it.uuid == service } == true
                        if (camerasOnly && !advertised && !CameraNames.matches(name)) return
                        val label = name.ifBlank { if (camerasOnly) "Insta360 Camera" else "Unknown" }
                        val item = BleDeviceUi(label, device.address, result.rssi)
                        val prev = seen[item.address]
                        if (prev == null && seen.size >= 100) return
                        if (prev != null && prev.name == label && kotlin.math.abs(prev.rssi - item.rssi) < 6) return
                        seen[item.address] = item
                        onDevice(item)
                    } catch (_: SecurityException) {
                        stopScan()
                        onError("Bluetooth permission is required")
                    }
                }

                override fun onScanFailed(errorCode: Int) {
                    if (!active) return
                    stopScan()
                    onError(if (errorCode == 6) "Please wait a moment before scanning again"
                        else "BLE scan failed (code $errorCode). Check that Bluetooth is turned on.")
                }
            }
            val timeout = Runnable { if (active) { stopScan(); onFinished() } }
            endScan = {
                active = false
                handler.removeCallbacks(timeout)
                runCatching { scanner.stopScan(cb) }
            }
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            scanner.startScan(null, settings, cb)
            handler.postDelayed(timeout, timeoutMs)
        } catch (e: RuntimeException) {
            stopScan()
            onError(if (e is SecurityException) "Bluetooth permission is required" else "Bluetooth unavailable")
        }
    }

    suspend fun connectAndPrepare(ctx: Context, address: String, onLost: () -> Unit) {
        disconnect()
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: error("Bluetooth unavailable")
        check(adapter.isEnabled) { "Bluetooth is off" }
        val session = Link(onLost)
        link = session
        try {
            session.prepare(ctx, adapter.getRemoteDevice(address))
        } catch (e: Exception) {
            if (link === session) disconnect()
            throw e
        }
    }

    fun disconnect() {
        stopScan()
        val old = link
        link = null
        old?.release()
    }

    override suspend fun command(code: Int, payload: ByteArray, timeoutMs: Long): Result<CameraProtocol.Response> =
        withContext(Dispatchers.Main.immediate) {
            val session = link ?: return@withContext Result.failure(IOException("Disconnected"))
            session.command(code, payload, timeoutMs)
        }

    suspend fun readWifiInfo(): CameraOptions {
        val response = command(MessageCode.GET_OPTIONS, CameraMessages.buildGetOptions(intArrayOf(OptionType.WIFI_INFO)), 8000)
        return response.getOrThrow().payload.let(CameraMessages::parseGetOptionsResp)
            ?.takeIf { !it.wifiSsid.isNullOrBlank() } ?: error("Reading camera Wi-Fi info failed")
    }

    suspend fun openCameraWifiOnChannel(channel: Int) {
        require(channel in 1..13)
        command(MessageCode.RESET_WIFI, Proto.Writer().varintField(1, channel.toLong()).toByteArray(), 6000)
            .getOrThrow()
    }

    private class Link(private val onLost: () -> Unit) : BluetoothGattCallback() {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val writes = Mutex()
        private val connected = CompletableDeferred<Unit>()
        private val mtu = CompletableDeferred<Unit>()
        private val services = CompletableDeferred<Unit>()
        private val notifications = CompletableDeferred<Unit>()
        private val assembler = CameraFrames.Assembler()
        private val pending = mutableMapOf<Int, CompletableDeferred<CameraProtocol.Response>>()
        private var nextSeq = 0
        private var writeDone: CompletableDeferred<Unit>? = null
        private var gatt: BluetoothGatt? = null
        private lateinit var characteristic: BluetoothGattCharacteristic
        var ready = false
            private set

        private suspend fun CompletableDeferred<Unit>.waitFor(ms: Long, message: String) {
            if (withTimeoutOrNull(ms) { await() } == null) throw SocketTimeoutException(message)
        }

        suspend fun prepare(ctx: Context, device: BluetoothDevice) {
            val g = device.connectGatt(ctx.applicationContext, false, this, BluetoothDevice.TRANSPORT_LE,
                BluetoothDevice.PHY_LE_1M_MASK, handler) ?: error("Bluetooth unavailable")
            gatt = g
            connected.waitFor(8000, "BLE connect timeout")
            if (g.requestMtu(256)) withTimeoutOrNull(1500) { mtu.await() }
            check(g.discoverServices()) { "BLE service discovery failed" }
            services.waitFor(6000, "BLE service discovery failed")
            val svc = g.getService(service) ?: error("Camera service unavailable")
            characteristic = svc.getCharacteristic(writeId) ?: error("Camera service unavailable")
            val nc = svc.getCharacteristic(notifyId) ?: error("Camera service unavailable")
            check(g.setCharacteristicNotification(nc, true)) { "BLE notifications failed" }
            nc.getDescriptor(cccd)?.let { desc ->
                val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                val started = if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(desc, value) == BluetoothStatusCodes.SUCCESS
                    else { desc.value = value; g.writeDescriptor(desc) }
                check(started) { "BLE notifications failed" }
                notifications.waitFor(4000, "BLE notifications failed")
            }
            send(CameraFrames.sync)
            delay(350)
            check(link === this && gatt === g) { "Disconnected" }
            ready = true
            scope.launch {
                while (isActive) {
                    try {
                        send(CameraFrames.heartbeat)
                    } catch (_: CancellationException) {
                        return@launch
                    } catch (_: Exception) {
                        lost()
                        return@launch
                    }
                    delay(2000)
                }
            }
        }

        private suspend fun send(payload: ByteArray) = writes.withLock {
            currentCoroutineContext().ensureActive()
            // Finish the short, already-started BLE frame even when the settings UI is dismissed.
            // Releasing the GATT still completes writeDone immediately on an actual disconnect.
            withContext(NonCancellable) { writeFrame(payload) }
        }

        private suspend fun writeFrame(payload: ByteArray) {
            val g = gatt ?: throw IOException("Disconnected")
            val frame = CameraFrames.encode(payload)
            val c = characteristic
            val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            for (offset in frame.indices step 20) {
                val chunk = frame.copyOfRange(offset, minOf(frame.size, offset + 20))
                val done = CompletableDeferred<Unit>()
                writeDone = done
                try {
                    @Suppress("DEPRECATION")
                    val sent = if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, chunk, type) == BluetoothStatusCodes.SUCCESS
                        else { c.writeType = type; c.value = chunk; g.writeCharacteristic(c) }
                    if (!sent) throw IOException("BLE write failed")
                    done.waitFor(2500, "BLE write failed")
                } finally {
                    writeDone = null
                }
            }
        }

        suspend fun command(code: Int, body: ByteArray, timeoutMs: Long): Result<CameraProtocol.Response> {
            if (!ready) return Result.failure(IOException("Disconnected"))
            val seq = nextSeq++ and 0xffffff
            val d = CompletableDeferred<CameraProtocol.Response>()
            pending[seq] = d
            try {
                try {
                    send(CameraFrames.message(code, seq, body))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A late GATT acknowledgement must never satisfy another write.
                    lost()
                    throw e
                }
                val resp = withTimeoutOrNull(timeoutMs) { d.await() }
                    ?: return Result.failure(SocketTimeoutException("Camera command timed out"))
                return if (resp.code == 200) Result.success(resp)
                    else Result.failure(CameraCommandException(resp.code, resp.payload))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return Result.failure(e)
            } finally {
                pending.remove(seq)
            }
        }

        fun release() {
            ready = false
            scope.cancel()
            val e = IOException("BLE disconnected")
            listOfNotNull(connected, mtu, services, notifications, writeDone).forEach { it.completeExceptionally(e) }
            pending.values.toList().forEach { it.completeExceptionally(e) }
            pending.clear()
            val g = gatt
            gatt = null
            runCatching { g?.disconnect() }
            runCatching { g?.close() }
        }

        private fun lost() {
            if (link !== this) return
            val report = ready
            disconnect()
            if (report) onLost()
        }

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (g !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) lost()
            else if (newState == BluetoothProfile.STATE_CONNECTED) connected.complete(Unit)
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (g === gatt) this.mtu.complete(Unit)
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g !== gatt) return
            if (status == BluetoothGatt.GATT_SUCCESS) services.complete(Unit) else lost()
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (g !== gatt || descriptor.uuid != cccd) return
            if (status == BluetoothGatt.GATT_SUCCESS) notifications.complete(Unit) else lost()
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (g !== gatt || c.uuid != writeId) return
            if (status == BluetoothGatt.GATT_SUCCESS) writeDone?.complete(Unit) else lost()
        }

        @Deprecated("Used by Android 8–12")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            onCharacteristicChanged(g, c, c.value ?: return)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (g !== gatt || c.uuid != notifyId) return
            try {
                assembler.append(value) { packet ->
                    val resp = CameraFrames.response(packet) ?: return@append
                    pending.remove(resp.seq)?.complete(resp)
                }
            } catch (_: IOException) {
                lost()
            }
        }
    }
}
