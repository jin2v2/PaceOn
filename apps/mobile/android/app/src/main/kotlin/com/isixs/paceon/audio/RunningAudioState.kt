package com.isixs.paceon.audio

/** Running evidence controls lifetime; only fresh observations may play cues. */
internal class RunningAudioState {
    var started = false
        private set
    var hasRun = false
        private set
    private var lastState = ""

    fun markRunning() { hasRun = true }

    fun observe(state: String, fresh: Boolean): String? {
        if (state in setOf("ACTIVE", "USER_PAUSING", "USER_PAUSED", "USER_RESUMING",
                "AUTO_PAUSING", "AUTO_PAUSED", "AUTO_RESUMING")) markRunning()
        val action = if (!fresh) null else when {
            state == "ACTIVE" && !started -> {
                started = true
                "RUN_STARTED"
            }
            state == lastState -> null
            state == "ACTIVE" && lastState in setOf("USER_PAUSED", "USER_RESUMING") -> "RUN_RESUMED"
            state == "USER_PAUSED" -> "RUN_PAUSED"
            state in setOf("AUTO_PAUSING", "AUTO_PAUSED") -> "CANCEL"
            else -> null
        }
        lastState = state
        return action
    }
}
