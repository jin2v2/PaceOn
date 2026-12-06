package com.isixs.paceon.audio

/** Bounds live notification updates while allowing state transitions immediately. */
internal class NotificationUpdateThrottle(
    private val minimumIntervalMs: Long = 1_000L,
) {
    private var lastDeliveredAtMs: Long? = null

    fun delayUntilNext(nowMs: Long, force: Boolean = false): Long {
        val previous = lastDeliveredAtMs
        if (force || previous == null || nowMs < previous || nowMs - previous >= minimumIntervalMs) {
            return 0L
        }
        return minimumIntervalMs - (nowMs - previous)
    }

    fun markDelivered(nowMs: Long) {
        lastDeliveredAtMs = nowMs
    }
}
