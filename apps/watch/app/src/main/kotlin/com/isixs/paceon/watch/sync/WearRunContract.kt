package com.isixs.paceon.watch.sync

object WearRunContract {
    const val PATH_PREPARE = "/paceon/run/prepare"
    const val PATH_CANCEL_START = "/paceon/run/cancel-start"
    const val PATH_START = "/paceon/run/start"
    const val PATH_PAUSE = "/paceon/run/pause"
    const val PATH_RESUME = "/paceon/run/resume"
    const val PATH_END = "/paceon/run/end"
    const val PATH_METRICS = "/paceon/run/metrics"
    const val PATH_STATE = "/paceon/run/state"
    const val PATH_PERSISTED_STATE_PREFIX = "/paceon/run/persist-state"

    const val EXTRA_SESSION_ID = "paceon.sessionId"
    const val EXTRA_START_AT_EPOCH_MS = "paceon.startAtEpochMs"
    const val EXTRA_SESSION_ALREADY_STARTED = "paceon.sessionAlreadyStarted"

    const val KEY_SESSION_ID = "sessionId"
    const val KEY_START_AT_EPOCH_MS = "startAtEpochMs"
    const val KEY_SEQUENCE = "sequence"
    const val KEY_MEASURED_AT_EPOCH_MS = "measuredAtEpochMs"
    const val KEY_DISPLAY_AT_EPOCH_MS = "displayAtEpochMs"
    const val KEY_HEART_RATE_BPM = "heartRateBpm"
    const val KEY_DISTANCE_METERS = "distanceMeters"
    const val KEY_SPEED_METERS_PER_SECOND = "speedMetersPerSecond"
    const val KEY_PACE_MILLIS_PER_KILOMETER = "paceMillisPerKilometer"
    const val KEY_AVERAGE_HEART_RATE_BPM = "averageHeartRateBpm"
    const val KEY_AVERAGE_SPEED_METERS_PER_SECOND = "averageSpeedMetersPerSecond"
    const val KEY_AVERAGE_PACE_MILLIS_PER_KILOMETER = "averagePaceMillisPerKilometer"
    const val KEY_STEPS_PER_MINUTE = "stepsPerMinute"
    const val KEY_ACTIVE_DURATION_SECONDS = "activeDurationSeconds"
    const val KEY_IS_MOVING = "isMoving"
    const val KEY_IS_FINAL = "isFinal"
    const val KEY_STATE = "state"

    const val STATE_RECOVERED_ENDED = "recovered_ended"
}
