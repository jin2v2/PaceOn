package com.isixs.paceon.watch.health

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunningSpeedGuardTest {
    @Test
    fun `brief speed spike is marked invalid without pausing`() {
        val guard = RunningSpeedGuard()

        val spike = guard.update(speedMetersPerSecond = 8.0, nowMs = 0L)
        val recovered = guard.update(speedMetersPerSecond = 3.0, nowMs = 4_999L)

        assertTrue(spike.overLimit)
        assertFalse(spike.shouldPause)
        assertFalse(recovered.overLimit)
        assertFalse(recovered.shouldPause)
    }

    @Test
    fun `sustained implausible running speed pauses once`() {
        val guard = RunningSpeedGuard()

        guard.update(speedMetersPerSecond = 7.1, nowMs = 1_000L)
        guard.update(speedMetersPerSecond = 7.3, nowMs = 3_000L)
        guard.update(speedMetersPerSecond = 7.4, nowMs = 5_000L)
        val beforeConfirmation = guard.update(speedMetersPerSecond = 7.5, nowMs = 5_999L)
        val confirmed = guard.update(speedMetersPerSecond = 7.2, nowMs = 6_000L)
        val duplicate = guard.update(speedMetersPerSecond = 8.0, nowMs = 7_000L)

        assertFalse(beforeConfirmation.shouldPause)
        assertTrue(confirmed.overLimit)
        assertTrue(confirmed.shouldPause)
        assertFalse(duplicate.shouldPause)
    }

    @Test
    fun `resume resets speed confirmation`() {
        val guard = RunningSpeedGuard()
        guard.update(speedMetersPerSecond = 8.0, nowMs = 0L)
        guard.update(speedMetersPerSecond = 8.0, nowMs = 2_000L)
        guard.update(speedMetersPerSecond = 8.0, nowMs = 4_000L)
        assertTrue(guard.update(speedMetersPerSecond = 8.0, nowMs = 5_000L).shouldPause)

        guard.reset()

        assertFalse(guard.update(speedMetersPerSecond = 8.0, nowMs = 6_000L).shouldPause)
    }

    @Test
    fun `maximum allowed speed remains a valid running sample`() {
        val result = RunningSpeedGuard().update(speedMetersPerSecond = 7.0, nowMs = 0L)

        assertFalse(result.overLimit)
        assertFalse(result.shouldPause)
    }

    @Test
    fun `separated speed spikes do not count as sustained overspeed`() {
        val guard = RunningSpeedGuard()

        guard.update(speedMetersPerSecond = 8.0, nowMs = 0L)
        guard.update(speedMetersPerSecond = null, nowMs = 2_001L)
        val nextSpike = guard.update(speedMetersPerSecond = 8.0, nowMs = 6_000L)

        assertTrue(nextSpike.overLimit)
        assertFalse(nextSpike.shouldPause)
    }
}
