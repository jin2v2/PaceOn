package com.isixs.paceon.watch.health

import org.junit.Assert.*
import org.junit.Test

class RunTimeLimitTest {
    @Test fun freeRunNeverSchedulesAnEnd() {
        assertNull(remainingRunMillis(0, 86400, true))
    }
    @Test fun timedRunEndsAtOrBeyondItsLimit() {
        assertEquals(1000L, remainingRunMillis(360, 359, true))
        assertEquals(0L, remainingRunMillis(360, 360, true))
        assertEquals(0L, remainingRunMillis(360, 400, true))
    }
    @Test fun pausedRunResumesWithRemainingActiveTime() {
        assertNull(remainingRunMillis(1200, 400, false))
        assertEquals(800000L, remainingRunMillis(1200, 400, true))
    }
}
