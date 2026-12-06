package com.isixs.paceon.watch.health

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MovementDetectorTest {
    @Test
    fun `movement must persist before switching to moving`() {
        val detector = MovementDetector()

        assertFalse(detector.update(speedMetersPerSecond = 1.0, stepsPerMinute = null, nowMs = 0L))
        assertFalse(detector.update(speedMetersPerSecond = 1.1, stepsPerMinute = null, nowMs = 999L))
        assertTrue(detector.update(speedMetersPerSecond = 1.0, stepsPerMinute = null, nowMs = 1_000L))
    }

    @Test
    fun `brief stop does not interrupt the running animation`() {
        val detector = MovementDetector()
        detector.update(speedMetersPerSecond = 1.0, stepsPerMinute = 80, nowMs = 0L)
        detector.update(speedMetersPerSecond = 1.0, stepsPerMinute = 80, nowMs = 1_000L)

        assertTrue(detector.update(speedMetersPerSecond = 0.0, stepsPerMinute = 0, nowMs = 2_000L))
        assertTrue(detector.update(speedMetersPerSecond = 0.1, stepsPerMinute = 0, nowMs = 3_999L))
        assertFalse(detector.update(speedMetersPerSecond = 0.0, stepsPerMinute = 0, nowMs = 4_000L))
    }

    @Test
    fun `cadence can identify movement when speed is unavailable`() {
        val detector = MovementDetector()

        detector.update(speedMetersPerSecond = null, stepsPerMinute = 60, nowMs = 0L)

        assertTrue(detector.update(speedMetersPerSecond = null, stepsPerMinute = 62, nowMs = 1_000L))
    }

    @Test
    fun `updates without movement metrics do not cancel moving confirmation`() {
        val detector = MovementDetector()

        assertFalse(detector.update(speedMetersPerSecond = 1.0, stepsPerMinute = null, nowMs = 0L))
        assertFalse(detector.update(speedMetersPerSecond = null, stepsPerMinute = null, nowMs = 500L))
        assertTrue(detector.update(speedMetersPerSecond = 1.1, stepsPerMinute = null, nowMs = 1_000L))
    }
}
