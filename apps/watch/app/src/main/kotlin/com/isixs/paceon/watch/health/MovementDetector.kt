package com.isixs.paceon.watch.health

internal class MovementDetector(
    private val movingConfirmationMs: Long = 1_000L,
    private val stoppedConfirmationMs: Long = 2_000L,
) {
    private var isMoving = false
    private var pendingState: Boolean? = null
    private var pendingSinceMs = 0L

    fun update(
        speedMetersPerSecond: Double?,
        stepsPerMinute: Long?,
        nowMs: Long,
    ): Boolean {
        val observedState = observe(speedMetersPerSecond, stepsPerMinute)
        if (observedState == null) {
            return isMoving
        }

        if (observedState == isMoving) {
            pendingState = null
            return isMoving
        }

        if (pendingState != observedState) {
            pendingState = observedState
            pendingSinceMs = nowMs
            return isMoving
        }

        val confirmationMs = if (observedState) movingConfirmationMs else stoppedConfirmationMs
        if (nowMs - pendingSinceMs >= confirmationMs) {
            isMoving = observedState
            pendingState = null
        }
        return isMoving
    }

    fun reset() {
        isMoving = false
        pendingState = null
        pendingSinceMs = 0L
    }

    private fun observe(
        speedMetersPerSecond: Double?,
        stepsPerMinute: Long?,
    ): Boolean? {
        val validSpeed = speedMetersPerSecond?.takeIf { it.isFinite() && it >= 0.0 }
        val validCadence = stepsPerMinute?.takeIf { it >= 0L }
        if (validSpeed == null && validCadence == null) return null

        if (
            validSpeed != null && validSpeed >= MOVING_SPEED_METERS_PER_SECOND ||
            validCadence != null && validCadence >= MOVING_STEPS_PER_MINUTE
        ) {
            return true
        }

        val speedStopped = validSpeed == null || validSpeed <= STOPPED_SPEED_METERS_PER_SECOND
        val cadenceStopped = validCadence == null || validCadence <= STOPPED_STEPS_PER_MINUTE
        return if (speedStopped && cadenceStopped) false else null
    }

    private companion object {
        const val MOVING_SPEED_METERS_PER_SECOND = 0.45
        const val STOPPED_SPEED_METERS_PER_SECOND = 0.20
        const val MOVING_STEPS_PER_MINUTE = 30L
        const val STOPPED_STEPS_PER_MINUTE = 5L
    }
}
