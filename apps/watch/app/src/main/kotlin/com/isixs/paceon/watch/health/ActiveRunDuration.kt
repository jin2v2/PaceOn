package com.isixs.paceon.watch.health

import java.time.Duration
import java.time.Instant

/** Checkpoints are authoritative when paused/ended; ENDING is not active time. */
internal fun activeRunDurationSeconds(
    checkpointTime: Instant,
    checkpointDuration: Duration,
    now: Instant,
    inactive: Boolean,
    ending: Boolean,
    previousSeconds: Long,
): Long {
    if (inactive) return checkpointDuration.seconds.coerceAtLeast(0L)
    // An ENDING update can still carry the checkpoint from the pause transition.
    // Adding wall time here counts the pause, and a monotonic max poisons the final.
    if (ending) return previousSeconds.coerceAtLeast(0L)
    val elapsed = Duration.between(checkpointTime, now).coerceAtLeast(Duration.ZERO)
    return maxOf(previousSeconds, checkpointDuration.plus(elapsed).seconds, 0L)
}
