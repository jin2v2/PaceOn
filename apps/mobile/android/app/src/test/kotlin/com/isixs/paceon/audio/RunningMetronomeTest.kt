package com.isixs.paceon.audio

import android.os.Looper
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class RunningMetronomeTest {
    private fun advance(milliseconds: Long) =
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(milliseconds))

    @Test fun transientStaleObservationKeepsBeatUntilExplicitStop() {
        val beats = mutableListOf<MetronomeStep>()
        val metronome = RunningMetronome(RuntimeEnvironment.getApplication()) { beats.add(it) }
        metronome.configure(true, 120)
        metronome.observeActive(true)
        advance(0)
        assertEquals(listOf(MetronomeStep.MAIN), beats)
        advance(500)
        assertEquals(listOf(MetronomeStep.MAIN, MetronomeStep.SOFTER), beats)
        metronome.setMuted(true)
        advance(500)
        assertEquals(2, beats.size)
        metronome.setMuted(false)
        advance(500)
        assertEquals(listOf(MetronomeStep.MAIN, MetronomeStep.SOFTER, MetronomeStep.MAIN), beats)
        metronome.observeActive(false)
        advance(1000)
        assertEquals(5, beats.size)
        metronome.observeActive(true)
        advance(0)
        assertEquals(
            listOf(MetronomeStep.MAIN, MetronomeStep.SOFTER, MetronomeStep.MAIN, MetronomeStep.SOFTER, MetronomeStep.MAIN),
            beats,
        )
        metronome.stop()
        advance(1000)
        assertEquals(5, beats.size)
        metronome.configure(false, 120)
        advance(1000)
        assertEquals(5, beats.size)
        metronome.release()
    }

    @Test fun staleObservationsStopTheBeat() {
        val beats = mutableListOf<MetronomeStep>()
        val metronome = RunningMetronome(RuntimeEnvironment.getApplication()) { beats.add(it) }
        metronome.configure(true, 120)
        metronome.observeActive(true)
        advance(11_000)
        val stoppedAt = beats.size
        advance(1000)
        assertEquals(stoppedAt, beats.size)
        metronome.release()
    }
}
