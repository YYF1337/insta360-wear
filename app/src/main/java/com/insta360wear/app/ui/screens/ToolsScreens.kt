package com.insta360wear.app.ui.screens

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.ui.components.KButton
import com.insta360wear.app.ui.components.KKeyValueRow
import com.insta360wear.app.ui.components.KPanel
import com.insta360wear.app.ui.components.KText
import com.insta360wear.app.ui.components.PageShell
import com.insta360wear.app.ui.theme.LocalAppPalette
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

@Composable
fun LevelGaugeScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val palette = LocalAppPalette.current
    var pitch by remember { mutableStateOf(0f) }
    var roll by remember { mutableStateOf(0f) }

    DisposableEffect(Unit) {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val ax = event.values[0]; val ay = event.values[1]; val az = event.values[2]
                if (ax != 0f || ay != 0f || az != 0f) {
                    pitch = Math.toDegrees(atan2(ay.toDouble(), az.toDouble())).toFloat()
                    roll = Math.toDegrees(atan2(-ax.toDouble(), sqrt((ay * ay + az * az).toDouble()))).toFloat()
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (sensor != null) sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(listener) }
    }

    PageShell("Level Gauge", onBack) {
        Column(
            Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(16.dp)).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(180.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(180.dp)) {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val r = size.minDimension * 0.42f
                    val ring = palette.accentText
                    val inner = palette.textSecondary.copy(alpha = 0.4f)
                    val dot = palette.textPrimary
                    drawCircle(ring, radius = r, center = c, style = Stroke(width = 2.dp.toPx()))
                    drawCircle(inner, radius = r * 0.5f, center = c, style = Stroke(width = 1.dp.toPx()))
                    drawLine(
                        ring,
                        Offset(c.x - r, c.y),
                        Offset(c.x + r, c.y),
                        strokeWidth = 1.dp.toPx(),
                    )
                    val dx = (pitch.coerceIn(-45f, 45f) / 45f) * r * 0.8f
                    val dy = (roll.coerceIn(-45f, 45f) / 45f) * r * 0.8f
                    drawCircle(dot, radius = 8.dp.toPx(), center = Offset(c.x + dx, c.y + dy))
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                tr(String.format(Locale.US, "Pitch %+.1f°   Roll %+.1f°", pitch, roll)),
                color = KText, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                tr(if (abs(pitch) < 1.5f && abs(roll) < 1.5f) "Level" else "Tilt the watch to level"),
                color = palette.textSecondary, fontSize = 12.sp,
            )
        }
    }
}

@Composable
fun GpsStatsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val palette = LocalAppPalette.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        hasPermission = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    var enabled by remember { mutableStateOf(false) }
    var fixCount by remember { mutableStateOf(0) }
    var lat by remember { mutableStateOf(0.0) }
    var lon by remember { mutableStateOf(0.0) }
    var alt by remember { mutableStateOf(0.0) }
    var accuracy by remember { mutableStateOf(0f) }
    var distanceM by remember { mutableStateOf(0.0) }
    var lastLocation by remember { mutableStateOf<Location?>(null) }

    DisposableEffect(hasPermission) {
        if (!hasPermission) {
            launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            return@DisposableEffect onDispose {}
        }
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val listener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                fixCount++
                lat = loc.latitude
                lon = loc.longitude
                alt = loc.altitude
                accuracy = loc.accuracy
                val prev = lastLocation
                if (prev != null) distanceM += prev.distanceTo(loc).toDouble()
                lastLocation = loc
                enabled = true
            }

            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        runCatching {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper())
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 0f, listener, Looper.getMainLooper())
            }
        }
        onDispose {
            runCatching { lm.removeUpdates(listener) }
        }
    }

    PageShell("GPS Activity Stats", onBack) {
        Column(
            Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(16.dp)).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(tr(if (enabled) "GPS active" else "Waiting for GPS fix"), color = KText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                tr(if (hasPermission) "Keep the watch outdoors for a faster fix" else "Location permission is required"),
                color = palette.textSecondary, fontSize = 12.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        KKeyValueRow("Latitude", if (fixCount > 0) String.format(Locale.US, "%.6f", lat) else "—")
        KKeyValueRow("Longitude", if (fixCount > 0) String.format(Locale.US, "%.6f", lon) else "—")
        KKeyValueRow("Altitude", if (fixCount > 0) String.format(Locale.US, "%.1f m", alt) else "—")
        KKeyValueRow("Accuracy", if (fixCount > 0) String.format(Locale.US, "%.1f m", accuracy) else "—")
        KKeyValueRow("Fix count", fixCount.toString())
        KKeyValueRow("Distance", if (distanceM >= 1000) String.format(Locale.US, "%.2f km", distanceM / 1000) else String.format(Locale.US, "%.0f m", distanceM))
    }
}

@Composable
fun BleScanScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val palette = LocalAppPalette.current
    val devices = remember { mutableStateListOf<Triple<String, String, Int>>() }
    var scanning by remember { mutableStateOf(false) }
    var bluetoothOff by remember { mutableStateOf(false) }
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        hasPermission = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    DisposableEffect(hasPermission) {
        if (!hasPermission) {
            launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            return@DisposableEffect onDispose {}
        }
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            bluetoothOff = true
            return@DisposableEffect onDispose {}
        }
        val scanner = adapter.bluetoothLeScanner
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val d: BluetoothDevice = result.device
                val name = runCatching { d.name }.getOrNull().orEmpty().ifBlank { "Unknown" }
                val item = Triple(name, d.address, result.rssi)
                val idx = devices.indexOfFirst { it.second == d.address }
                if (idx >= 0) devices[idx] = item else devices.add(item)
            }
        }
        scanning = true
        runCatching { scanner?.startScan(callback) }
        onDispose {
            runCatching { scanner?.stopScan(callback) }
            scanning = false
        }
    }

    PageShell("Smart Accessories", onBack) {
        Text(
            tr(
                when {
                    bluetoothOff -> "Bluetooth is off"
                    !hasPermission -> "Location permission is required for BLE scan"
                    scanning -> "Scanning for BLE devices…"
                    else -> "BLE scan"
                },
            ),
            color = palette.textSecondary, fontSize = 12.sp,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
        )
        if (devices.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().background(KPanel, RoundedCornerShape(16.dp)).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(tr("No devices found yet"), color = KText, fontSize = 14.sp)
            }
        } else {
            // PageShell already scrolls vertically; a plain Column avoids nesting a
            // LazyColumn inside an infinite-height scroll container (which crashes).
            Column(Modifier.fillMaxWidth()) {
                devices.forEach { (name, address, rssi) ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            .background(KPanel, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                tr(name), color = KText, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                            Text(
                                address, color = palette.textSecondary, fontSize = 11.sp,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("$rssi dBm", color = palette.textSecondary, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}
