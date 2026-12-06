package com.isixs.paceon.wear

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunRawCleanupPolicyTest {
    private val samples = (1L..31L).map { RawSampleIndex(it, it == 31L, true) }
    private val keys = setOf("run:1-30", "run:31-31")
    private fun eligible(
        ended: Boolean = true, completed: Boolean = true, endAccepted: Boolean = true,
        durable: Boolean = true, artifactsReady: Boolean = true, transfer: Long = 31L,
        artifacts: Long = 31L, chunks: Set<String> = keys, acked: Set<String> = keys,
        records: List<RawSampleIndex> = samples,
    ) = RunRawCleanupPolicy.eligible("run", ended, completed, endAccepted, durable,
        transfer, artifacts, artifactsReady, chunks, acked, records)

    @Test fun completeDurableTransferAndArtifactsAllowCleanup() { assertTrue(eligible()) }
    @Test fun completionOrReportAloneNeverDeletesRaw() {
        assertFalse(eligible(durable = false))
        assertFalse(eligible(endAccepted = false))
        assertFalse(eligible(ended = false))
    }
    @Test fun photoEditingOrMissingRouteProjectionBlocksCleanup() {
        assertFalse(eligible(completed = false))
        assertFalse(eligible(artifactsReady = false))
    }
    @Test fun missingAndWrongSessionReceiptsBlockCleanup() {
        assertFalse(eligible(acked = setOf("run:1-30")))
        assertFalse(eligible(chunks = setOf("another:1-31")))
    }
    @Test fun sequenceGapsAndNonFinalPacketsBlockCleanup() {
        assertFalse(eligible(records = samples.drop(1)))
        assertFalse(eligible(records = samples.dropLast(1)))
        assertFalse(eligible(records = samples.map { it.copy(isFinal = false) }))
    }
    @Test fun mismatchedArtifactsAndTransferCannotDeleteNewRaw() {
        assertFalse(eligible(transfer = 30))
        assertFalse(eligible(artifacts = 30))
    }
    @Test fun oldMetadataWithoutRawIsNeverMistakenForUploadedData() {
        assertFalse(eligible(records = samples.map { it.copy(hasRaw = false) }))
        assertFalse(eligible(records = emptyList()))
    }
}
