package com.insta360wear.app.core.tools

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

data class TrackUi(val stats: TrackStats = TrackStats(), val active: Boolean = false, val notice: String = "")

/** Only records while the app is in the foreground and the user has started a track. */
object ActivityTrack : LocationListener {
    private var manager: LocationManager? = null
    private var track = GpxTrack()
    private val mutable = MutableStateFlow(TrackUi())
    val state = mutable.asStateFlow()

    fun start(app: Application) {
        if (mutable.value.active || track.full) return
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            pause("Location permission is required")
            return
        }
        val lm = app.getSystemService(LocationManager::class.java)
        val provider = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        if (provider == null) {
            pause("No location provider enabled")
            return
        }
        try {
            track.newSegment()
            manager = lm
            lm.requestLocationUpdates(provider, 1000L, 0f, this, Looper.getMainLooper())
            mutable.value = TrackUi(track.stats, true, "Waiting for GPS fix")
        } catch (_: SecurityException) {
            pause("Location permission is required")
        } catch (_: IllegalArgumentException) {
            pause("No location provider enabled")
        }
    }

    fun pause(notice: String = "Paused") {
        runCatching { manager?.removeUpdates(this) }
        manager = null
        mutable.value = TrackUi(track.stats, false, notice)
    }

    fun reset() {
        pause()
        track = GpxTrack()
        mutable.value = TrackUi()
    }

    override fun onLocationChanged(location: Location) {
        if (!mutable.value.active) return
        val elapsed = location.elapsedRealtimeNanos / 1000000
        if (SystemClock.elapsedRealtime() - elapsed !in 0..15000) return
        val point = Fix(location.latitude, location.longitude, location.altitude.takeIf { location.hasAltitude() },
            location.accuracy, location.time, elapsed, location.speed.takeIf { location.hasSpeed() })
        if (track.add(point)) mutable.value = TrackUi(track.stats, true, "GPS active")
        if (track.full) pause("Track is full. Export GPX to save it.")
    }

    override fun onProviderDisabled(provider: String) { pause("No location provider enabled") }
    override fun onProviderEnabled(provider: String) = Unit
    @Deprecated("Legacy Android callback")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    fun route() = track.route()

    suspend fun export(directory: File): File {
        check(!mutable.value.active && track.stats.samples > 0)
        val saved = track.snapshot()
        return withContext(Dispatchers.IO) { TrackArchive.save(directory, saved) }
    }
}
