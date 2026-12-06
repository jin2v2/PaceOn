package com.isixs.paceon.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RunningVoicePackTest {
    @Test fun elapsedTimeUsesCompleteSentencesOrAnAtomicHourMinutePair() {
        assertTrue(elapsedClipIds(59).isEmpty())
        assertEquals(listOf("elapsed_m_37"), elapsedClipIds(37 * 60L + 59))
        assertEquals(listOf("elapsed_h_2"), elapsedClipIds(2 * 3600L))
        assertEquals(listOf("elapsed_seq_h_2", "elapsed_seq_m_5"), elapsedClipIds(2 * 3600L + 5 * 60L))
        assertTrue(elapsedClipIds(601 * 60L).isEmpty())
    }

}
