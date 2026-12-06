package com.isixs.paceon.audio

import org.junit.Assert.*
import org.junit.Test

class DistanceReminderGateTest {
    @Test fun eachSupportedIntervalReportsOnceAndUsesIntervalPace() {
        for (interval in listOf(1000, 2000, 3000, 5000)) {
            val gate = DistanceReminderGate(interval)
            var reminder: DistanceReminder? = null
            for (second in 0..interval * 2 / 5) {
                gate.observe(second.toLong(), second * 5.0, second.toLong(), true, true)?.let { reminder = it }
            }
            assertEquals(2, reminder!!.index)
            assertEquals(interval * 2, reminder!!.distanceMeters)
            assertEquals(200, reminder!!.paceSeconds)
            assertNull(gate.observe(0, interval * 3.0, 9999, true, true))
        }
    }
    @Test fun duplicateRollbackAndOffNeverAnnounce() {
        val gate = DistanceReminderGate(1000)
        assertNull(gate.observe(1, 0.0, 0, true, true))
        assertNull(gate.observe(2, 990.0, 198, true, true))
        assertNotNull(gate.observe(3, 1000.0, 200, true, true))
        assertNull(gate.observe(3, 1000.0, 200, true, true))
        assertNull(gate.observe(4, 900.0, 201, true, true))
        assertNull(gate.observe(5, Double.NaN, 201, true, true))
        assertNull(DistanceReminderGate(0).observe(1, 10000.0, 1000, true, true))
    }
    @Test fun reconnectSkipsPastIntervalsAndNeverUsesMissingPace() {
        val gate = DistanceReminderGate(1000)
        assertNull(gate.observe(1, 2500.0, 500, true, true))
        val reminder = gate.observe(2, 3010.0, 602, true, true)!!
        assertEquals(3, reminder.index)
        assertNull(reminder.paceSeconds)
    }
    @Test fun pauseDoesNotIncludeWallClockOrRepeatBoundary() {
        val gate = DistanceReminderGate(1000)
        gate.observe(1, 0.0, 0, true, true)
        gate.observe(2, 990.0, 198, true, true)
        gate.observe(3, 990.0, 198, false, true)
        val reminder = gate.observe(4, 1000.0, 200, true, true)!!
        assertEquals(200, reminder.paceSeconds)
    }
    @Test fun stalePacketsAdvanceSilentlyRatherThanBurstOnReconnect() {
        val gate = DistanceReminderGate(1000)
        gate.observe(1, 0.0, 0, true, true)
        assertNull(gate.observe(2, 2500.0, 500, true, false))
        assertNull(gate.observe(3, 2501.0, 501, true, true))
    }

    @Test fun reminderUsesOnlyValidHeartRatesFromTheCurrentDistanceInterval() {
        val gate = DistanceReminderGate(1000)
        gate.observe(1, 0.0, 0, true, true, 100.0)
        gate.observe(2, 500.0, 100, true, true, 150.0)
        gate.observe(3, 750.0, 150, true, true, Double.NaN)
        assertEquals(120, gate.observe(4, 1000.0, 200, true, true, 110.0)!!.heartRateBpm)
        gate.observe(5, 1500.0, 300, true, true, 230.0)
        assertEquals(180, gate.observe(6, 2000.0, 400, true, true, 180.0)!!.heartRateBpm)
        assertNull(gate.observe(7, 3000.0, 600, true, true)!!.heartRateBpm)
    }

    @Test fun staleSamplesAndSkippedIntervalsCannotSupplyAHeartRateAverage() {
        val gate = DistanceReminderGate(1000)
        gate.observe(1, 0.0, 0, true, true, 140.0)
        gate.observe(2, 900.0, 180, true, false, 150.0)
        assertEquals(160, gate.observe(3, 1000.0, 200, true, true, 160.0)!!.heartRateBpm)
        assertNull(gate.observe(4, 3000.0, 600, true, true, 170.0)!!.heartRateBpm)
    }
}
