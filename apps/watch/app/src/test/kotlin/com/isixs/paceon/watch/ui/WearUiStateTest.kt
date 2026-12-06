package com.isixs.paceon.watch.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class WearUiStateTest {
    @Test
    fun metricPagesCycleInFigmaOrder() {
        assertEquals(WearMetricPage.HeartRate, WearMetricPage.Character.next())
        assertEquals(WearMetricPage.Distance, WearMetricPage.HeartRate.next())
        assertEquals(WearMetricPage.Pace, WearMetricPage.Distance.next())
        assertEquals(WearMetricPage.Character, WearMetricPage.Pace.next())
    }

    @Test
    fun countdownIncludesGoUntilTheSensorIsActive() {
        assertEquals(3, WearUiState.Countdown(3).seconds)
        assertEquals(0, WearUiState.Countdown(0).seconds)
        assertThrows(IllegalArgumentException::class.java) {
            WearUiState.Countdown(-1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            WearUiState.Countdown(4)
        }
    }

    @Test
    fun liveMetricsDoNotPretendToHaveSensorReadings() {
        val metrics = WearUiState.Live().metrics

        assertNull(metrics.heartRateBpm)
        assertEquals(0.0, metrics.distanceKm, 0.0)
        assertEquals("—", metrics.pace)
        assertNull(metrics.stepsPerMinute)
        assertEquals(0L, metrics.activeDurationSeconds)
        assertFalse(metrics.isMoving)
    }
}
