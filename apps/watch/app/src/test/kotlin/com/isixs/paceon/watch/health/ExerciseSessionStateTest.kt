package com.isixs.paceon.watch.health

import com.isixs.paceon.watch.ui.WearMetricPage
import com.isixs.paceon.watch.ui.WearRunResult
import com.isixs.paceon.watch.ui.WearRunMode
import com.isixs.paceon.watch.ui.WearUiState
import org.junit.Assert.assertEquals
import org.junit.Test

class ExerciseSessionStateTest {
    @Test
    fun `health services pace is formatted as minutes per kilometer`() {
        assertEquals("6′15″", formatPaceMillis(375_000.0))
        assertEquals("—", formatPaceMillis(null))
        assertEquals("—", formatPaceMillis(0.0))
    }

    @Test
    fun `running session maps health metrics into live UI`() {
        val state =
            ExerciseSessionState(
                status = ExerciseSessionStatus.Running,
                metrics =
                    HealthMetrics(
                        heartRateBpm = 147.8,
                        distanceMeters = 3_020.0,
                        speedMetersPerSecond = 1_000.0 / 378.0,
                        paceMillisPerKilometer = 378_000.0,
                        stepsPerMinute = 168,
                        activeDurationSeconds = 1_122,
                        isMoving = true,
                    ),
            )

        val uiState = state.toWearUiState(WearMetricPage.Pace) as WearUiState.Live

        assertEquals(WearRunMode.Running, uiState.mode)
        assertEquals(WearMetricPage.Pace, uiState.page)
        assertEquals(147, uiState.metrics.heartRateBpm)
        assertEquals(3.02, uiState.metrics.distanceKm, 0.001)
        assertEquals("6′18″", uiState.metrics.pace)
        assertEquals(168L, uiState.metrics.stepsPerMinute)
        assertEquals(1_122, uiState.metrics.activeDurationSeconds)
        assertEquals(true, uiState.metrics.isMoving)
    }

    @Test
    fun `ended session maps health services aggregate statistics into result UI`() {
        val uiState =
            ExerciseSessionState(
                status = ExerciseSessionStatus.Ended,
                metrics =
                    HealthMetrics(
                        distanceMeters = 3_020.0,
                        averagePaceMillisPerKilometer = 378_000.0,
                        averageSpeedMetersPerSecond = 2.65,
                        averageHeartRateBpm = 147.8,
                    ),
            ).toWearUiState(WearMetricPage.Character)

        assertEquals(
            WearUiState.Completed(
                WearRunResult(
                    averagePace = "6′18″",
                    distanceKm = 3.02,
                    averageSpeedKilometersPerHour = 9.54,
                    averageHeartRateBpm = 148,
                ),
            ),
            uiState,
        )
    }

    @Test
    fun `missing aggregate speed and pace are derived from distance and active time`() {
        val metrics =
            HealthMetrics(
                distanceMeters = 4_000.0,
                activeDurationSeconds = 1_200,
            ).withDerivedAverages()

        assertEquals(4_000.0 / 1_200.0, metrics.averageSpeedMetersPerSecond!!, 0.001)
        assertEquals(300_000.0, metrics.averagePaceMillisPerKilometer!!, 0.001)
    }

    @Test
    fun `invalid sensor numbers are removed before data layer serialization`() {
        val metrics =
            HealthMetrics(
                heartRateBpm = Double.NaN,
                distanceMeters = Double.POSITIVE_INFINITY,
                speedMetersPerSecond = Double.NaN,
                paceMillisPerKilometer = Double.NEGATIVE_INFINITY,
                activeDurationSeconds = -1,
            ).withDerivedAverages()

        assertEquals(null, metrics.heartRateBpm)
        assertEquals(0.0, metrics.distanceMeters, 0.001)
        assertEquals(null, metrics.speedMetersPerSecond)
        assertEquals(null, metrics.paceMillisPerKilometer)
        assertEquals(0L, metrics.activeDurationSeconds)
    }

    @Test
    fun `scheduled session maps the shared countdown into countdown UI`() {
        val uiState =
            ExerciseSessionState(
                status = ExerciseSessionStatus.Countdown,
                countdownSeconds = 2,
            ).toWearUiState(WearMetricPage.Character)

        assertEquals(WearUiState.Countdown(2), uiState)
    }

    @Test
    fun `exercise owned by another app maps to a visible blocked state`() {
        val uiState =
            ExerciseSessionState(
                status = ExerciseSessionStatus.BlockedByOtherApp,
            ).toWearUiState(WearMetricPage.Character)

        assertEquals(WearUiState.ExerciseBlocked, uiState)
    }

    @Test
    fun `ending session maps to a pending screen that disables live controls`() {
        val uiState =
            ExerciseSessionState(
                status = ExerciseSessionStatus.Ending,
            ).toWearUiState(WearMetricPage.Character)

        assertEquals(WearUiState.EndPending, uiState)
    }
}
