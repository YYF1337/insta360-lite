package com.insta360lite.app.core.location

import android.annotation.SuppressLint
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
import kotlin.math.*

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
    val enabled: Boolean = true,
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
    private val _state = MutableStateFlow(GpsLiveState(enabled = loadGpsEnabled()))
    val state: StateFlow<GpsLiveState> = _state.asStateFlow()

    private var appCtx: Context? = null
    private var lm: LocationManager? = null
    private var lastLoc: Location? = null
    private var trackingSinceMs: Long = 0L
    private var sessionMaxSpeed = 0f
    private val history = mutableListOf<GpsSession>()
    private var prefsLoaded = false

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        if (!prefsLoaded) {
            prefsLoaded = true
            val prefs = ctx.getSharedPreferences("insta_lite_gps", Context.MODE_PRIVATE)
            val saved = prefs.getString("history", "") ?: ""
            saved.split("\n").filter { it.isNotBlank() }.forEach { line ->
                val p = line.split("|")
                if (p.size >= 8) {
                    runCatching {
                        history.add(
                            GpsSession(
                                dateText = p[0],
                                durationSec = p[1].toLong(),
                                distanceKm = p[2].toDouble(),
                                maxSpeedKmh = p[3].toFloat(),
                                avgSpeedKmh = p[4].toFloat(),
                                startLat = p[5].toDouble(),
                                startLng = p[6].toDouble(),
                            ),
                        )
                    }
                }
            }
        }
    }

    fun isGpsEnabledPref(ctx: Context): Boolean = loadGpsEnabled()
    private fun loadGpsEnabled(): Boolean {
        val ctx = appCtx ?: return true
        return ctx.getSharedPreferences("insta_lite_gps", Context.MODE_PRIVATE).getBoolean("gps_enabled", true)
    }

    fun setGpsEnabled(ctx: Context, on: Boolean) {
        init(ctx)
        ctx.getSharedPreferences("insta_lite_gps", Context.MODE_PRIVATE).edit().putBoolean("gps_enabled", on).apply()
        _state.value = _state.value.copy(enabled = on)
    }

    private val listener = object : LocationListener {
        override fun onLocationChanged(loc: Location) {
            handleLocation(loc)
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    private fun handleLocation(loc: Location) {
        val prev = lastLoc
        val s = _state.value
        var dist = s.distanceKm
        var maxSp = s.maxSpeedKmh
        if (s.tracking && prev != null) {
            val dtSec = (loc.time - prev.time) / 1000.0
            val d = prev.distanceTo(loc) / 1000.0
            if (dtSec > 0.2 && d < 2.0) dist += d
            if (dtSec > 0) {
                val sp = ((d * 3600.0) / dtSec).toFloat()
                if (sp < 200f && sp > maxSp) maxSp = sp
            }
        }
        if (s.tracking && loc.hasSpeed()) {
            val sp = loc.speed * 3.6f
            if (sp < 200f && sp > sessionMaxSpeed) sessionMaxSpeed = sp
        }
        lastLoc = loc
        val dur = if (s.tracking && trackingSinceMs > 0) (System.currentTimeMillis() - trackingSinceMs) / 1000L else s.durationSec
        _state.value = s.copy(
            hasFix = true,
            latitude = loc.latitude,
            longitude = loc.longitude,
            altitude = if (loc.hasAltitude()) loc.altitude else 0.0,
            speedKmh = (loc.speed.takeIf { loc.hasSpeed() } ?: 0f) * 3.6f,
            accuracyM = if (loc.hasAccuracy()) loc.accuracy else 0f,
            distanceKm = dist,
            maxSpeedKmh = maxOf(maxSp, sessionMaxSpeed),
            durationSec = dur,
        )
    }

    @SuppressLint("MissingPermission")
    fun startUpdates(ctx: Context) {
        init(ctx)
        val manager = ctx.getSystemService(LocationManager::class.java) ?: return
        lm = manager
        try {
            val last = manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (last != null && _state.value.latitude == 0.0) handleLocation(last)
            if (manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener)
            }
            if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 0f, listener)
            }
        } catch (_: Throwable) {}
    }

    fun stopUpdates() {
        try { lm?.removeUpdates(listener) } catch (_: Throwable) {}
    }

    fun startSession() {
        lastLoc = null
        sessionMaxSpeed = 0f
        trackingSinceMs = System.currentTimeMillis()
        _state.value = _state.value.copy(tracking = true, distanceKm = 0.0, maxSpeedKmh = 0f, durationSec = 0L, speedKmh = 0f)
    }

    fun stopSession() {
        val s = _state.value
        if (s.tracking) {
            val avg = if (s.durationSec > 0) (s.distanceKm * 3600.0 / s.durationSec).toFloat() else 0f
            val entry = GpsSession(
                durationSec = s.durationSec,
                distanceKm = s.distanceKm,
                maxSpeedKmh = maxOf(s.maxSpeedKmh, sessionMaxSpeed),
                avgSpeedKmh = avg,
                startLat = s.latitude,
                startLng = s.longitude,
            )
            history.add(0, entry)
            persistHistory()
        }
        trackingSinceMs = 0L
        _state.value = _state.value.copy(tracking = false)
    }

    private fun persistHistory() {
        val ctx = appCtx ?: return
        val raw = history.take(50).joinToString("\n") { e ->
            listOf(e.dateText, e.durationSec, e.distanceKm, e.maxSpeedKmh, e.avgSpeedKmh, e.startLat, e.startLng, 0).joinToString("|")
        }
        ctx.getSharedPreferences("insta_lite_gps", Context.MODE_PRIVATE).edit().putString("history", raw).apply()
    }

    fun historySnapshot(): List<GpsSession> = history.toList()

    fun tickDuration() {
        if (_state.value.tracking && trackingSinceMs > 0) {
            _state.value = _state.value.copy(durationSec = (System.currentTimeMillis() - trackingSinceMs) / 1000L)
        }
    }

    fun currentGpsInfo(): GpsInfo? {
        val s = _state.value
        if (!s.enabled || !s.hasFix) return null
        return GpsInfo(s.latitude, s.longitude, s.altitude, System.currentTimeMillis())
    }
}
