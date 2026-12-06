package com.isixs.paceon.audio

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

internal enum class MetronomeStep { MAIN, SOFTER }

/** A phone/earbud beat sustained by fresh, active watch observations. */
internal class RunningMetronome(
    private val context: Context,
    private val playBeat: ((MetronomeStep) -> Unit)? = null,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var soundPool: SoundPool? = null
    private var mainSoundId = 0
    private var softerSoundId = 0
    private val loadedSoundIds = mutableSetOf<Int>()
    private val loadingDescriptors = mutableMapOf<Int, AssetFileDescriptor>()
    private var lastStreamId = 0
    private var nextStep = MetronomeStep.MAIN
    private var enabled = false
    private var bpm = 170
    private var active = false
    private var muted = false
    private var lastObservationAt = 0L
    private var nextBeatAt = 0L
    private val beat = object : Runnable {
        override fun run() {
            if (!active || !enabled) return
            val now = SystemClock.uptimeMillis()
            if (now - lastObservationAt > 10_000L) {
                stop()
                return
            }
            if (!muted) playNextStep()
            val interval = 60_000L / bpm
            nextBeatAt += interval
            if (nextBeatAt <= now) nextBeatAt = now + interval
            handler.postAtTime(this, nextBeatAt)
        }
    }

    fun configure(enabled: Boolean, bpm: Int) {
        if (bpm !in 120..200 || bpm % 5 != 0) return
        val changed = this.bpm != bpm
        this.enabled = enabled
        this.bpm = bpm
        if (!enabled) {
            stop()
            return
        }
        if (playBeat == null && soundPool == null) loadSounds()
        if (active && changed) scheduleFirstBeat()
        if (active && nextBeatAt == 0L) scheduleFirstBeat()
    }

    fun observeActive(freshActive: Boolean) {
        if (!freshActive) return
        lastObservationAt = SystemClock.uptimeMillis()
        if (!active) {
            active = true
            if (enabled) scheduleFirstBeat()
        }
    }

    fun setMuted(muted: Boolean) {
        this.muted = muted
        if (muted) stopCurrentSound()
    }

    fun stop() {
        handler.removeCallbacks(beat)
        active = false
        muted = false
        nextBeatAt = 0L
        stopCurrentSound()
    }

    fun release() {
        stop()
        closeLoadingDescriptors()
        soundPool?.release()
        soundPool = null
        loadedSoundIds.clear()
        mainSoundId = 0
        softerSoundId = 0
    }

    private fun playNextStep() {
        if (playBeat != null) {
            playBeat.invoke(nextStep)
        } else {
            val soundId = if (nextStep == MetronomeStep.MAIN) mainSoundId else softerSoundId
            if (soundId !in loadedSoundIds) return
            lastStreamId = soundPool?.play(soundId, 1f, 1f, 1, 0, 1f) ?: 0
            if (lastStreamId == 0) return
        }
        nextStep = if (nextStep == MetronomeStep.MAIN) MetronomeStep.SOFTER else MetronomeStep.MAIN
    }

    private fun loadSounds() {
        val pool = SoundPool.Builder()
            .setMaxStreams(1)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            ).build()
        pool.setOnLoadCompleteListener { loadedPool, soundId, status ->
            handler.post {
                if (loadedPool !== soundPool) return@post
                loadingDescriptors.remove(soundId)?.let { runCatching { it.close() } }
                if (status == 0) loadedSoundIds.add(soundId)
            }
        }
        val ids = runCatching {
            val main = loadSound(pool, "metronome/popup_step_main.wav")
            val softer = loadSound(pool, "metronome/popup_step_softer.wav")
            main to softer
        }.getOrNull()
        if (ids == null) {
            closeLoadingDescriptors()
            pool.release()
            return
        }
        mainSoundId = ids.first
        softerSoundId = ids.second
        soundPool = pool
    }

    private fun loadSound(pool: SoundPool, path: String): Int {
        val descriptor = context.assets.openFd(path)
        try {
            val soundId = pool.load(descriptor, 1)
            require(soundId != 0)
            loadingDescriptors[soundId] = descriptor
            return soundId
        } catch (error: Throwable) {
            runCatching { descriptor.close() }
            throw error
        }
    }

    private fun closeLoadingDescriptors() {
        loadingDescriptors.values.forEach { runCatching { it.close() } }
        loadingDescriptors.clear()
    }

    private fun stopCurrentSound() {
        if (lastStreamId != 0) soundPool?.stop(lastStreamId)
        lastStreamId = 0
    }

    private fun scheduleFirstBeat() {
        handler.removeCallbacks(beat)
        nextBeatAt = SystemClock.uptimeMillis()
        handler.postAtTime(beat, nextBeatAt)
    }
}
