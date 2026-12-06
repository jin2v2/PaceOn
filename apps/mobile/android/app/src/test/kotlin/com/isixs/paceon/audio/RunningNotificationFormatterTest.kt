package com.isixs.paceon.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class RunningNotificationFormatterTest {
    @Test
    fun formatsLiveWorkoutMetricsForCompactAndExpandedNotification() {
        val text = RunningNotificationFormatter.from(
            mapOf(
                "activeDurationSeconds" to 3723L,
                "distanceMeters" to 5432.1,
                "paceMillisPerKilometer" to 315_000.0,
                "heartRateBpm" to 151.2,
                "stepsPerMinute" to 171.6,
            ),
        )

        assertEquals("1:02:03", text.elapsed)
        assertEquals("5.43 km  ·  심박 151 bpm", text.summary)
        assertEquals("1:02:03", text.criticalText)
    }

    @Test
    fun derivesPaceFromSpeedAndUsesPlaceholdersForMissingSensors() {
        val text = RunningNotificationFormatter.from(
            mapOf(
                "activeDurationSeconds" to 39L,
                "distanceMeters" to 0.0,
                "speedMetersPerSecond" to 2.5,
            ),
        )

        assertEquals("00:39", text.elapsed)
        assertEquals("0.00 km  ·  심박 측정 중", text.summary)
        assertEquals("00:39", text.criticalText)
    }
}
