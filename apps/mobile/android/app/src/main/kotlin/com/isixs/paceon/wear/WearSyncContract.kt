package com.isixs.paceon.wear

object WearSyncContract {
    const val CAPABILITY_RUN = "paceon_run"
    const val METHOD_CHANNEL = "com.isixs.paceon/wear-methods"
    const val EVENT_CHANNEL = "com.isixs.paceon/wear-events"

    const val METHOD_START = "startRun"
    const val METHOD_PREPARE = "prepareRun"
    const val METHOD_CANCEL_START = "cancelRunStart"
    const val PATH_PREPARE = "/paceon/run/prepare"
    const val PATH_CANCEL_START = "/paceon/run/cancel-start"
    const val METHOD_PAUSE = "pauseRun"
    const val METHOD_RESUME = "resumeRun"
    const val METHOD_END = "endRun"
    const val METHOD_GET_RUN_RESULT = "getRunResult"
    const val METHOD_GET_LATEST_RUN_RESULT = "getLatestRunResult"

    const val PATH_START = "/paceon/run/start"
    const val PATH_PAUSE = "/paceon/run/pause"
    const val PATH_RESUME = "/paceon/run/resume"
    const val PATH_END = "/paceon/run/end"
    const val PATH_METRICS = "/paceon/run/metrics"
    const val PATH_STATE = "/paceon/run/state"
    const val PATH_PERSISTED_METRICS_PREFIX = "/paceon/run/persist/"
    const val PATH_PERSISTED_STATE_PREFIX = "/paceon/run/persist-state"

    const val KEY_SESSION_ID = "sessionId"
    const val KEY_STATE = "state"
    const val KEY_PACKET = "packet"

    const val STATE_RECOVERED_ENDED = "recovered_ended"
}
