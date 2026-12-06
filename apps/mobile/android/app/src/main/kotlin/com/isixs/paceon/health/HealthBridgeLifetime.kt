package com.isixs.paceon.health

import kotlinx.coroutines.*

/** Owns bridge work and closes its database only after all children have unwound. */
internal class HealthBridgeLifetime(
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val closeStore: () -> Unit,
) {
    private val job = SupervisorJob()
    val scope = CoroutineScope(job + dispatcher)
    val isClosed: Boolean get() = !job.isActive
    private var closing: Job? = null

    @Synchronized
    fun close(): Job {
        closing?.let { return it }
        job.cancel()
        // Independent of the cancelled scope; join includes blocking IO transactions
        // and their finally/endTransaction blocks. Never block the activity thread.
        return CoroutineScope(Dispatchers.IO).launch {
            job.join()
            closeStore()
        }.also { closing = it }
    }
}
