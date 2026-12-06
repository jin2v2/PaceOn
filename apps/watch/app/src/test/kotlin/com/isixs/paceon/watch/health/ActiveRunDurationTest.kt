package com.isixs.paceon.watch.health

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class ActiveRunDurationTest {
    private val checkpoint = Instant.ofEpochSecond(1000)

    @Test
    fun `ending after a long pause does not add paused wall time`() {
        assertEquals(72L, activeRunDurationSeconds(checkpoint, Duration.ofSeconds(72),
            checkpoint.plusSeconds(89), inactive = false, ending = true, previousSeconds = 72))
    }

    @Test
    fun `paused and final checkpoints correct an overestimated live timer`() {
        assertEquals(72L, activeRunDurationSeconds(checkpoint, Duration.ofSeconds(72),
            checkpoint.plusSeconds(89), inactive = true, ending = false, previousSeconds = 161))
    }

    @Test
    fun `active timer advances from the Health Services checkpoint`() {
        assertEquals(85L, activeRunDurationSeconds(checkpoint, Duration.ofSeconds(72),
            checkpoint.plusSeconds(13), inactive = false, ending = false, previousSeconds = 75))
    }
}
