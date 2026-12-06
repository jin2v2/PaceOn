package com.isixs.paceon.watch.health

internal data class RunningSpeedGuardResult(
    val overLimit: Boolean,
    val shouldPause: Boolean,
) {
    companion object {
        val withinLimit = RunningSpeedGuardResult(overLimit = false, shouldPause = false)
    }
}

internal class RunningSpeedGuard(
    private val maxRunningSpeedMetersPerSecond: Double = MAX_RUNNING_SPEED_METERS_PER_SECOND,
    private val confirmationMs: Long = OVERSPEED_CONFIRMATION_MS,
    private val maxObservationGapMs: Long = MAX_OBSERVATION_GAP_MS,
) {
    private var overLimitSinceMs: Long? = null
    private var lastOverLimitAtMs: Long? = null
    private var pauseIssued = false

    fun update(
        speedMetersPerSecond: Double?,
        nowMs: Long,
    ): RunningSpeedGuardResult {
        val validSpeed = speedMetersPerSecond?.takeIf { it.isFinite() && it >= 0.0 }
        if (validSpeed == null) {
            if (lastOverLimitAtMs?.let { nowMs - it > maxObservationGapMs } == true) {
                clearConfirmation()
            }
            return RunningSpeedGuardResult.withinLimit
        }
        if (validSpeed <= maxRunningSpeedMetersPerSecond) {
            clearConfirmation()
            return RunningSpeedGuardResult.withinLimit
        }

        val previousObservation = lastOverLimitAtMs
        val observationIsContinuous =
            previousObservation != null &&
                nowMs >= previousObservation &&
                nowMs - previousObservation <= maxObservationGapMs
        if (!observationIsContinuous || overLimitSinceMs == null) {
            overLimitSinceMs = nowMs
        }
        lastOverLimitAtMs = nowMs
        val confirmed = nowMs - overLimitSinceMs!! >= confirmationMs
        if (pauseIssued || !confirmed) {
            return RunningSpeedGuardResult(overLimit = true, shouldPause = false)
        }

        pauseIssued = true
        return RunningSpeedGuardResult(overLimit = true, shouldPause = true)
    }

    fun reset() {
        clearConfirmation()
        pauseIssued = false
    }

    private fun clearConfirmation() {
        overLimitSinceMs = null
        lastOverLimitAtMs = null
    }

    private companion object {
        const val MAX_RUNNING_SPEED_METERS_PER_SECOND = 7.0
        const val OVERSPEED_CONFIRMATION_MS = 5_000L
        const val MAX_OBSERVATION_GAP_MS = 2_000L
    }
}
