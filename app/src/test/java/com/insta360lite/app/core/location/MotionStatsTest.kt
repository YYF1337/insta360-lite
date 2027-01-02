package com.insta360lite.app.core.location

import org.junit.Assert.*
import org.junit.Test

class MotionStatsTest {
    @Test fun invalidCoordinatesAndStaleFixesAreNotSentToCamera() {
        assertFalse(validFix(0.0, 0.0, 50, 1f))
        assertTrue(validFix(0.0, 15.0, 10, 15f))
        assertFalse(validFix(91.0, 0.0, 50, 5f))
        assertFalse(validFix(41.0, 181.0, 0, 5f))
        assertFalse(validFix(30.0, 25.0, FIX_TTL_MS + 1, 5f))
        assertFalse(validFix(30.0, 25.0, -1, 5f))
        assertFalse(validFix(30.0, 25.0, 50, Float.NaN))
    }

    @Test fun stationaryJitterAndImpossibleJumpsDoNotIncreaseDistance() {
        assertEquals(Movement.IGNORE, movement(4f, 2000L, 7f, 6f))
        assertEquals(Movement.IGNORE, movement(500f, 1000L, 5f, 5f))
        assertEquals(Movement.IGNORE, movement(9f, 0L, 5f, 5f))
        assertEquals(Movement.IGNORE, movement(85f, 5000L, 5f, 90f))
        assertEquals(Movement.COUNT, movement(12f, 4000L, 5f, 6f))
    }

    @Test fun sessionTimeCountsOnlyRecordedForegroundSegments() {
        val timer = ActivityTimer()
        timer.start(1010)
        timer.pause(1590)
        timer.pause(2000)
        assertEquals(0L, timer.seconds(20000))
        timer.resume(20000)
        timer.resume(20200)
        assertEquals(1L, timer.seconds(20420))
        timer.pause(25000)
        assertEquals(5L, timer.seconds(80000))
        timer.start(82000)
        assertEquals(0L, timer.seconds(82000))
    }

    @Test fun gapsResetTheReferencePointInsteadOfAddingAStraightLine() {
        assertEquals(Movement.REBASE, movement(1500f, 120000L, 4f, 6f))
        val timer = ActivityTimer().apply { start(3100L) }
        assertEquals(22L, timer.seconds(25700L))
        assertEquals(0L, timer.seconds(1000L))
    }
}
