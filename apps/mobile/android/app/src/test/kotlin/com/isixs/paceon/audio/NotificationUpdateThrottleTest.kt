package com.isixs.paceon.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationUpdateThrottleTest {
    @Test
    fun `live metric notifications are limited to once per second`() {
        val throttle = NotificationUpdateThrottle()

        assertEquals(0L, throttle.delayUntilNext(10_000L))
        throttle.markDelivered(10_000L)
        assertEquals(900L, throttle.delayUntilNext(10_100L))
        assertEquals(1L, throttle.delayUntilNext(10_999L))
        assertEquals(0L, throttle.delayUntilNext(11_000L))
    }

    @Test
    fun `state changes bypass the live metric interval`() {
        val throttle = NotificationUpdateThrottle()
        throttle.markDelivered(10_000L)

        assertEquals(0L, throttle.delayUntilNext(10_100L, force = true))
    }
}
