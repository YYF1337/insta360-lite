package com.insta360lite.app.core.location

import androidx.core.content.edit
import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.SystemClock
import com.insta360lite.app.core.data.SettingsPrefs
import kotlinx.coroutines.flow.update
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import com.arashivision.sdk.camera.api.param.gps.GpsInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


data class GpsSession(
    val id: String = System.currentTimeMillis().toString(),
    val dateText: String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date()),
    val durationSec: Long = 0L,
    val distanceKm: Double = 0.0,
    val maxSpeedKmh: Float = 0f,
    val avgSpeedKmh: Float = 0f,
    val startLat: Double = 0.0,
    val startLng: Double = 0.0,
)

data class GpsLiveState(
    val enabled: Boolean = false,
    val hasAltitude: Boolean = false,
    val tracking: Boolean = false,
    val hasFix: Boolean = false,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val altitude: Double = 0.0,
    val speedKmh: Float = 0f,
    val accuracyM: Float = 0f,
    val distanceKm: Double = 0.0,
    val maxSpeedKmh: Float = 0f,
    val durationSec: Long = 0L,
)

object GpsTracker {
    private val _state = MutableStateFlow(GpsLiveState())
    val state: StateFlow<GpsLiveState> = _state.asStateFlow()
    private var app: Application? = null
    private var registered = false
    private var foreground = true
    private var lastLoc: Location? = null
    private var anchor: Location? = null
    private var start: Location? = null
    private val timer = ActivityTimer()
    private var trackingSinceMs = 0L
    private var startedAt = 0L
    private val history = mutableListOf<GpsSession>()
    private val manager get() = app?.getSystemService(LocationManager::class.java)

    fun init(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext as Application
        _state.value = GpsLiveState(enabled = SettingsPrefs.state.value.gpsEnabled)
        val saved = ctx.getSharedPreferences("insta_lite_gps", Context.MODE_PRIVATE).getString("history", "").orEmpty()
        saved.lineSequence().filter(String::isNotBlank).take(50).forEach { line ->
            val fields = line.split('|')
            if (fields.size >= 7) runCatching {
                history.add(GpsSession(
                    dateText = fields[0], durationSec = fields[1].toLong(),
                    distanceKm = fields[2].toDouble(), maxSpeedKmh = fields[3].toFloat(),
                    avgSpeedKmh = fields[4].toFloat(), startLat = fields[5].toDouble(),
                    startLng = fields[6].toDouble(),
                ))
            }
        }
    }

    fun hasPermission(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun setGpsEnabled(ctx: Context, on: Boolean) {
        init(ctx)
        SettingsPrefs.update { it.copy(gpsEnabled = on) }
        if (!on) {
            if (state.value.tracking) stopSession()
            stopUpdates()
        }
        _state.update { it.copy(enabled = on) }
    }

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = handleLocation(location)
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) {
            if (lastLoc?.provider == provider) clearFix()
        }
    }

    private val Location.monoMs get() = elapsedRealtimeNanos / 1_000_000L

    private fun usable(loc: Location) = loc.time > 0L && loc.elapsedRealtimeNanos > 0L && loc.hasAccuracy() &&
        validFix(loc.latitude, loc.longitude, SystemClock.elapsedRealtime() - loc.monoMs, loc.accuracy)

    private fun handleLocation(loc: Location) {
        val s = state.value
        if (!registered || !s.enabled || !foreground || !usable(loc)) return
        val previous = lastLoc
        if (previous != null) {
            val delta = loc.monoMs - previous.monoMs
            if (delta <= 0 || (delta < 5000 && loc.accuracy > previous.accuracy * 2)) return
        }
        var distance = s.distanceKm
        var speed = loc.speed.takeIf { loc.hasSpeed() && it in 0f..120f }?.times(3.6f)
        if (s.tracking && loc.accuracy <= 50f && loc.monoMs >= trackingSinceMs) {
            val prev = anchor
            if (start == null) start = loc
            if (prev == null) anchor = loc else {
                val dt = loc.monoMs - prev.monoMs
                val meters = prev.distanceTo(loc)
                when (movement(meters, dt, prev.accuracy, loc.accuracy)) {
                    Movement.REBASE -> anchor = loc
                    Movement.IGNORE -> Unit
                    Movement.COUNT -> {
                        distance += meters / 1000.0
                        if (speed == null) speed = (meters * 3600f / dt)
                        anchor = loc
                    }
                }
            }
        }
        lastLoc = loc
        _state.value = s.copy(
            hasFix = true, latitude = loc.latitude, longitude = loc.longitude,
            hasAltitude = loc.hasAltitude(), altitude = if (loc.hasAltitude()) loc.altitude else 0.0,
            speedKmh = speed ?: 0f, accuracyM = loc.accuracy, distanceKm = distance,
            maxSpeedKmh = if (s.tracking && loc.accuracy <= 50f) maxOf(s.maxSpeedKmh, speed ?: 0f) else s.maxSpeedKmh,
        )
    }

    fun startUpdates(ctx: Context) {
        init(ctx)
        if (!_state.value.enabled || !foreground || !hasPermission(ctx)) {
            stopUpdates()
            return
        }
        if (registered) return
        val manager = manager ?: return
        val fine = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return
        if (state.value.tracking) trackingSinceMs = SystemClock.elapsedRealtime()
        val providers = buildList {
            if (fine) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }
        for (provider in providers) {
            try {
                if (!manager.isProviderEnabled(provider)) continue
                manager.requestLocationUpdates(provider, if (provider == LocationManager.GPS_PROVIDER) 1000L else 3000L, 0f, listener)
                registered = true
                manager.getLastKnownLocation(provider)?.let(::handleLocation)
            } catch (_: SecurityException) {
                // The phone may provide approximate location only.
            } catch (_: IllegalArgumentException) {
                // GPS and network providers are optional on Android tablets.
            }
        }
        if (registered && state.value.tracking) timer.resume(trackingSinceMs)
    }

    private fun clearFix() {
        lastLoc = null
        anchor = null
        _state.update { it.copy(hasFix = false, hasAltitude = false, speedKmh = 0f, accuracyM = 0f,
            latitude = 0.0, longitude = 0.0, altitude = 0.0) }
    }

    fun stopUpdates() {
        if (state.value.tracking) timer.pause(SystemClock.elapsedRealtime())
        if (registered) runCatching { manager?.removeUpdates(listener) }
        registered = false
        clearFix()
    }

    fun setForeground(active: Boolean) {
        foreground = active
        if (!active) stopUpdates()
        else if (state.value.tracking) app?.let(::startUpdates)
    }

    fun startSession() {
        if (!state.value.enabled || state.value.tracking || !registered) return
        val first = lastLoc?.takeIf { usable(it) && it.accuracy <= 50f } ?: return
        start = first
        anchor = first
        startedAt = System.currentTimeMillis()
        trackingSinceMs = SystemClock.elapsedRealtime()
        timer.start(trackingSinceMs)
        _state.update { it.copy(tracking = true, distanceKm = 0.0, maxSpeedKmh = 0f, durationSec = 0L) }
    }

    fun stopSession() {
        timer.pause(SystemClock.elapsedRealtime())
        tickDuration()
        val s = _state.value
        val first = start
        if (s.tracking && first != null) {
            val avg = if (s.durationSec > 0) (s.distanceKm * 3600.0 / s.durationSec).toFloat() else 0f
            history.add(0, GpsSession(
                dateText = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(startedAt)),
                durationSec = s.durationSec, distanceKm = s.distanceKm, maxSpeedKmh = s.maxSpeedKmh,
                avgSpeedKmh = avg, startLat = first.latitude, startLng = first.longitude,
            ))
            if (history.size > 50) history.removeAt(history.lastIndex)
            persistHistory()
        }
        start = null
        trackingSinceMs = 0L
        _state.update { it.copy(tracking = false) }
    }

    fun clearHistory() {
        history.clear()
        persistHistory()
    }

    private fun persistHistory() {
        val raw = history.joinToString("\n") { e ->
            listOf(e.dateText, e.durationSec, e.distanceKm, e.maxSpeedKmh, e.avgSpeedKmh, e.startLat, e.startLng, 0).joinToString("|")
        }
        app?.getSharedPreferences("insta_lite_gps", Context.MODE_PRIVATE)?.edit { putString("history", raw) }
    }

    fun historySnapshot(): List<GpsSession> = history.toList()

    fun tickDuration() {
        if (lastLoc?.let(::usable) == false) clearFix()
        if (state.value.tracking) {
            _state.update { it.copy(durationSec = timer.seconds(SystemClock.elapsedRealtime())) }
        }
    }

    fun currentGpsInfo(): GpsInfo? {
        val loc = lastLoc ?: return null
        if (!_state.value.enabled || !foreground || app?.let(::hasPermission) != true || !usable(loc)) return null
        return GpsInfo(loc.latitude, loc.longitude, if (loc.hasAltitude()) loc.altitude else 0.0, loc.time)
    }
}
