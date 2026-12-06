package com.isixs.paceon.wear

data class RawSampleIndex(val sequence: Long, val isFinal: Boolean, val hasRaw: Boolean)

/** Fail closed. A finished UI or successful model report is not an upload receipt. */
object RunRawCleanupPolicy {
    fun eligible(
        sessionId: String,
        ended: Boolean,
        completed: Boolean,
        endAccepted: Boolean,
        durable: Boolean,
        transferSequence: Long,
        artifactsSequence: Long,
        artifactsReady: Boolean,
        chunkKeys: Set<String>,
        durableAcked: Set<String>,
        samples: List<RawSampleIndex>,
    ): Boolean {
        if (sessionId.isBlank() || !ended || !completed || !endAccepted || !durable || !artifactsReady) return false
        if (samples.isEmpty() || !samples.last().isFinal) return false
        val last = samples.last().sequence
        if (last != transferSequence || last != artifactsSequence) return false
        if (samples.withIndex().any { (index, sample) -> sample.sequence != index + 1L || !sample.hasRaw }) return false
        val expected = samples.chunked(30).map { "$sessionId:${it.first().sequence}-${it.last().sequence}" }.toSet()
        return chunkKeys == expected && durableAcked.containsAll(expected)
    }
}
