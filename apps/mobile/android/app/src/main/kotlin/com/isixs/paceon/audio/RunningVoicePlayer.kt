package com.isixs.paceon.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper

data class VoiceRequest(val key: String, val sessionId: String, val trigger: String, val selection: VoiceSelection) {
    val priority: Int get() = when (trigger) {
        "RUN_ENDED" -> 7
        "RUN_PAUSED" -> 6
        "GOAL_REACHED" -> 5
        "RUN_RESUMED" -> 3
        "RUN_STARTED" -> 2
        else -> 1
    }
}

/** Owns focus and complete-utterance playback, not run state or distance. */
class RunningVoicePlayer(private val context: Context, private val pack: RunningVoicePack,
    private val completed: (VoiceRequest, String, String?, List<String>) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private var request: VoiceRequest? = null
    val isPlaying: Boolean get() = request != null
    private var player: MediaPlayer? = null
    private val played = mutableListOf<String>()
    private var started = false
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change -> if (change < 0) cancel("AUDIO_FOCUS_LOSS") }
    private val focus = if (Build.VERSION.SDK_INT >= 26) AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes).setOnAudioFocusChangeListener(focusListener).build() else null

    fun play(value: VoiceRequest) {
        if (request != null && request!!.priority >= value.priority) {
            completed(value, "TTS_SKIPPED", "PRIORITY_PREEMPTED", emptyList())
            return
        }
        cancel("PRIORITY_PREEMPTED")
        request = value
        if (value.selection.clips.isEmpty()) { finish("TTS_SKIPPED", value.selection.reason ?: "CLIP_MISSING"); return }
        val granted = if (Build.VERSION.SDK_INT >= 26) manager.requestAudioFocus(focus!!)
            else @Suppress("DEPRECATION") manager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        if (granted != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { finish("TTS_SKIPPED", "AUDIO_FOCUS_DENIED"); return }
        next(0)
    }
    private fun next(index: Int) {
        val current = request ?: return
        val clip = current.selection.clips.getOrNull(index)
        if (clip == null) {
            finish(if (current.selection.reason == null) "TTS_PLAYED" else "TTS_PARTIAL", current.selection.reason)
            return
        }
        try {
            player = MediaPlayer().apply {
                setAudioAttributes(attributes)
                context.assets.openFd(clip.path).use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                setOnPreparedListener { if (request === current) { started = true; it.start() } }
                setOnErrorListener { _, _, _ -> finish(if (started) "TTS_PARTIAL" else "TTS_SKIPPED", "DECODE_FAILED"); true }
                setOnCompletionListener {
                    played.add(clip.id)
                    it.release()
                    player = null
                    val delay = if (index + 1 < current.selection.clips.size)
                        current.selection.gapAfterMs.getOrNull(index) ?: pack.gapMs else 0L
                    handler.postDelayed({ if (request === current) next(index + 1) }, delay)
                }
                prepareAsync()
            }
        } catch (_: Exception) {
            finish(if (started) "TTS_PARTIAL" else "TTS_SKIPPED", "CLIP_MISSING")
        }
    }
    fun cancel(reason: String = "INTERRUPTED") {
        if (request != null) finish(if (started) "TTS_PARTIAL" else "TTS_SKIPPED", if (started) "INTERRUPTED" else reason)
    }
    private fun finish(type: String, reason: String?) {
        val current = request ?: return
        val clips = played.toList()
        request = null
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        if (Build.VERSION.SDK_INT >= 26) manager.abandonAudioFocusRequest(focus!!)
        else @Suppress("DEPRECATION") manager.abandonAudioFocus(focusListener)
        played.clear()
        started = false
        completed(current, type, reason, clips)
    }
}
