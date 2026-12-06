package com.isixs.paceon.watch.health

/** Zero means free running. Paused time never consumes the exercise limit. */
internal fun remainingRunMillis(limitSeconds: Long, activeSeconds: Long, running: Boolean): Long? {
    if (!running || limitSeconds <= 0L) return null
    return (limitSeconds - activeSeconds.coerceAtLeast(0L))
        .coerceIn(0L, Long.MAX_VALUE / 1000L) * 1000L
}
