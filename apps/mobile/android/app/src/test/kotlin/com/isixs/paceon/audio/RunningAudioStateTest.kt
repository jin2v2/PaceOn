package com.isixs.paceon.audio

import org.junit.Assert.*
import org.junit.Test

class RunningAudioStateTest {
    @Test fun staleFirstActiveCanStartOnNextFreshActiveOnlyOnce() {
        val state = RunningAudioState()
        assertNull(state.observe("ACTIVE", false))
        assertFalse(state.started)
        assertTrue(state.hasRun)
        assertEquals("RUN_STARTED", state.observe("ACTIVE", true))
        assertTrue(state.started)
        assertNull(state.observe("ACTIVE", true))
    }

    @Test fun repeatedStaleActivityKeepsLifetimeWithoutReplayingCues() {
        val state = RunningAudioState()
        repeat(150) { assertNull(state.observe("ACTIVE", false)) }
        assertTrue(state.hasRun)
        assertFalse(state.started)
    }

    @Test fun runningAckDoesNotConsumeFirstFreshStartCue() {
        val state = RunningAudioState()
        state.markRunning()
        assertTrue(state.hasRun)
        assertFalse(state.started)
        assertEquals("RUN_STARTED", state.observe("ACTIVE", true))
    }

    @Test fun pauseAndResumeRemainDeduplicatedAfterDelayedStart() {
        val state = RunningAudioState()
        state.observe("ACTIVE", false)
        state.observe("ACTIVE", true)
        assertEquals("RUN_PAUSED", state.observe("USER_PAUSED", true))
        assertNull(state.observe("USER_PAUSED", true))
        assertEquals("RUN_RESUMED", state.observe("ACTIVE", true))
        assertNull(state.observe("ACTIVE", true))
    }
}
