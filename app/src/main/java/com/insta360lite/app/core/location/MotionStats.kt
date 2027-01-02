package com.insta360lite.app.core.location

import kotlin.math.max

/** Distances use Android's Location.distanceTo. Time comes from the monotonic location clock. */
internal const val FIX_TTL_MS = 15_000L

internal fun validFix(latitude: Double, longitude: Double, ageMs: Long, accuracyM: Float): Boolean =
    latitude in -90.0..90.0 && longitude in -180.0..180.0 && (latitude != 0.0 || longitude != 0.0) &&
        ageMs in 0..FIX_TTL_MS && accuracyM.isFinite() && accuracyM > 0f

internal enum class Movement { IGNORE, REBASE, COUNT }

internal fun movement(distanceM: Float, deltaMs: Long, previousAccuracy: Float, accuracy: Float): Movement = when {
    !distanceM.isFinite() || distanceM < 0f || deltaMs <= 0L || accuracy > 50f -> Movement.IGNORE
    deltaMs > 30_000L -> Movement.REBASE
    distanceM < max(2f, (previousAccuracy + accuracy) * .5f) -> Movement.IGNORE
    distanceM / (deltaMs / 1000f) > 120f -> Movement.IGNORE
    else -> Movement.COUNT
}

/** Only count foreground recording time. Pauses keep fractional seconds across app switches. */
internal class ActivityTimer {
    private var activeSince: Long? = null
    private var recordedMs = 0L

    fun start(nowMs: Long) {
        recordedMs = 0L
        activeSince = nowMs
    }

    fun pause(nowMs: Long) {
        val since = activeSince ?: return
        recordedMs += (nowMs - since).coerceAtLeast(0L)
        activeSince = null
    }

    fun resume(nowMs: Long) {
        if (activeSince == null) activeSince = nowMs
    }

    fun seconds(nowMs: Long): Long {
        val current = activeSince?.let { (nowMs - it).coerceAtLeast(0L) } ?: 0L
        return (recordedMs + current) / 1000L
    }
}
