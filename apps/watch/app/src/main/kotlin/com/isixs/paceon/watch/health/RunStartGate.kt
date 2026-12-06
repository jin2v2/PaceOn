package com.isixs.paceon.watch.health

/** Pure start protocol: preparation and a future schedule must both be accepted. */
internal class RunStartGate {
    var preparedSessionId: String? = null
        private set
    var ready = false
        private set
    var scheduledAt: Long? = null
        private set
    var startIssued = false
        private set

    fun prepare(id: String) {
        check(preparedSessionId == null) { "Preparation already pending" }
        preparedSessionId = id
        ready = false
        scheduledAt = null
        startIssued = false
    }

    fun ready(id: String) {
        check(preparedSessionId == id)
        ready = true
    }

    fun schedule(id: String, at: Long, now: Long): Boolean {
        if (preparedSessionId != id || !ready || startIssued) return false
        if (scheduledAt != null) return scheduledAt == at
        if (at - now !in 500L..10_000L) return false
        scheduledAt = at
        return true
    }

    fun issueStart(id: String, now: Long): Boolean {
        val at = scheduledAt ?: return false
        if (preparedSessionId != id || startIssued || now < at) return false
        startIssued = true
        return true
    }

    fun cancel(id: String): Boolean {
        if (preparedSessionId != id || startIssued) return false
        clear()
        return true
    }

    fun clear() {
        preparedSessionId = null
        ready = false
        scheduledAt = null
        startIssued = false
    }
}
