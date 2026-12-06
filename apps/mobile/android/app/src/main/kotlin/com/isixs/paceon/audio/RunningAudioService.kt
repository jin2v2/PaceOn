package com.isixs.paceon.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.isixs.paceon.MainActivity
import com.isixs.paceon.R

/** Lives independently of Flutter; only live watch events can trigger cues. */
class RunningAudioService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var sessionId = ""
    private var gate = DistanceReminderGate(1000)
    private var pack: RunningVoicePack? = null
    private var player: RunningVoicePlayer? = null
    private val metronome = RunningMetronome(this)
    private lateinit var journal: VoicePlaybackJournal
    private var audioState = RunningAudioState()
    private val startupTimeout = Runnable { if (!audioState.hasRun) stopSelf() }
    private var ended = false
    private var lastSequence = -1L
    private var goalMeters: Double? = null
    private var goalSpoken = false
    private var notificationState = NotificationState.PREPARING
    private var latestNotificationEvent: Map<String, Any?>? = null
    private val notificationThrottle = NotificationUpdateThrottle()
    private var notificationUpdatePending = false
    private val notificationUpdate = Runnable { notifyNow() }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        instance = this
        journal = VoicePlaybackJournal(this)
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    getString(R.string.run_audio_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { description = getString(R.string.run_notification_channel_description) },
            )
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        notificationThrottle.markDelivered(SystemClock.elapsedRealtime())
        runCatching {
            pack = RunningVoicePack(this)
            player = RunningVoicePlayer(this, pack!!) { request, type, reason, played ->
                metronome.setMuted(player?.isPlaying == true)
                journal.record(request.key, request.sessionId, request.trigger, type, reason, played)
                if (com.isixs.paceon.BuildConfig.DEBUG) android.util.Log.d("PaceOnVoice", "trigger=${request.trigger} result=$type reason=$reason")
                if (request.trigger == "RUN_ENDED") stopSelf()
            }
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_VOICE) {
            cancelPendingNotificationUpdate()
            stopSelf()
            return START_NOT_STICKY
        }
        val id = intent?.getStringExtra("sessionId") ?: return START_NOT_STICKY
        val preferences = getSharedPreferences("running-audio", Context.MODE_PRIVATE)
        metronome.configure(preferences.getBoolean("metronomeEnabled", false),
            preferences.getInt("metronomeBpm", 170))
        handler.removeCallbacks(startupTimeout)
        if (!audioState.hasRun || sessionId != id) handler.postDelayed(startupTimeout, 120_000)
        // Re-arming the same session must not reset deduplication or distance progress.
        if (sessionId == id) return START_NOT_STICKY
        player?.cancel()
        sessionId = id
        gate = DistanceReminderGate(intent.getIntExtra("meters", 1000))
        goalMeters = intent.getDoubleExtra("goalMeters", Double.NaN).takeIf { it.isFinite() && it > 0 }
        audioState = RunningAudioState()
        ended = false; goalSpoken = false; lastSequence = -1
        notificationState = NotificationState.PREPARING
        latestNotificationEvent = null
        updateNotification(force = true)
        return START_NOT_STICKY
    }
    internal fun event(event: Map<String, Any?>) {
        if (event["sessionId"] != sessionId || ended) return
        if (event["type"] == "state") {
            when (event["state"]) {
                "cancelled" -> {
                    ended = true
                    handler.removeCallbacks(startupTimeout)
                    cancelPendingNotificationUpdate()
                    metronome.stop()
                    stopSelf()
                }
                "ended", "completed" -> {
                    notificationState = NotificationState.ENDING
                    updateNotification(force = true)
                    endRun()
                }
                "running", "paused" -> {
                    audioState.markRunning()
                    handler.removeCallbacks(startupTimeout)
                    notificationState = if (event["state"] == "paused") {
                        NotificationState.PAUSED
                    } else {
                        NotificationState.RUNNING
                    }
                    updateNotification(force = true)
                    if (event["state"] == "paused") metronome.stop()
                }
                "pausing" -> {
                    notificationState = NotificationState.PAUSED
                    updateNotification(force = true)
                    metronome.stop()
                }
                "resuming" -> {
                    notificationState = NotificationState.RUNNING
                    updateNotification(force = true)
                }
                "ending" -> {
                    notificationState = NotificationState.ENDING
                    updateNotification(force = true)
                    metronome.stop()
                }
            }
            return
        }
        val sequence = (event["sequence"] as? Number)?.toLong() ?: return
        if (sequence <= lastSequence) return
        lastSequence = sequence
        latestNotificationEvent = event
        notificationState = when (event["exerciseState"]) {
            "USER_PAUSING", "USER_PAUSED", "AUTO_PAUSING", "AUTO_PAUSED" -> NotificationState.PAUSED
            "ENDING", "ENDED" -> NotificationState.ENDING
            "ACTIVE", "USER_RESUMING", "AUTO_RESUMING" -> NotificationState.RUNNING
            else -> notificationState
        }
        updateNotification()
        if (event["isFinal"] == true) { endRun(); return }
        val state = event["exerciseState"] as? String ?: return
        when (state) {
            "USER_PAUSING", "USER_PAUSED", "AUTO_PAUSING", "AUTO_PAUSED", "ENDING", "ENDED" ->
                metronome.stop()
        }
        val measuredAt = (event["measuredAtEpochMs"] as? Number)?.toLong() ?: return
        val fresh = System.currentTimeMillis() - measuredAt in -2000..15000
        if (state == "ACTIVE") metronome.observeActive(fresh)
        when (audioState.observe(state, fresh)) {
            "RUN_STARTED" -> staticCue("RUN_STARTED", "$sessionId:start")
            "RUN_RESUMED" -> staticCue("RUN_RESUMED", "$sessionId:resume:$sequence")
            "RUN_PAUSED" -> staticCue("RUN_PAUSED", "$sessionId:pause:$sequence")
            "CANCEL" -> player?.cancel()
        }
        if (audioState.hasRun) handler.removeCallbacks(startupTimeout)
        val meters = (event["distanceMeters"] as? Number)?.toDouble() ?: return
        val seconds = (event["activeDurationSeconds"] as? Number)?.toLong() ?: return
        val heartRateBpm = (event["heartRateBpm"] as? Number)?.toDouble()
        val reminder = gate.observe(sequence, meters, seconds, state == "ACTIVE", fresh, heartRateBpm)
        if (fresh && state == "ACTIVE" && !goalSpoken && goalMeters != null && meters >= goalMeters!!) {
            goalSpoken = true
            staticCue("GOAL_REACHED", "$sessionId:goal")
        }
        if (reminder != null) cue(VoiceRequest("$sessionId:distance:${reminder.index}", sessionId,
            "DISTANCE_REMINDER_DUE", pack?.distance(reminder, seconds) ?: VoiceSelection(emptyList(), "CLIP_MISSING")))
    }
    private fun staticCue(trigger: String, key: String) = cue(VoiceRequest(key, sessionId, trigger,
        VoiceSelection(listOfNotNull(pack?.clip(trigger)))))
    private fun cue(request: VoiceRequest) {
        if (journal.contains(request.key)) {
            if (request.trigger == "RUN_ENDED") stopSelf()
            return
        }
        // Claim before playback: a killed process never repeats an old cue.
        journal.record(request.key, request.sessionId, request.trigger, "TTS_SKIPPED", "INTERRUPTED", emptyList())
        if (player == null) {
            journal.record(request.key, request.sessionId, request.trigger, "TTS_SKIPPED", "CLIP_MISSING", emptyList())
            if (request.trigger == "RUN_ENDED") stopSelf()
        } else {
            player!!.play(request)
            metronome.setMuted(player!!.isPlaying)
        }
    }
    private fun endRun() {
        if (ended) return
        ended = true
        notificationState = NotificationState.ENDING
        updateNotification(force = true)
        metronome.stop()
        if (audioState.started) staticCue("RUN_ENDED", "$sessionId:end") else stopSelf()
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopVoice = PendingIntent.getService(
            this,
            1,
            Intent(this, RunningAudioService::class.java).setAction(ACTION_STOP_VOICE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val live = latestNotificationEvent?.let(RunningNotificationFormatter::from)
        val title = when (notificationState) {
            NotificationState.PREPARING -> getString(R.string.run_notification_preparing)
            NotificationState.RUNNING -> getString(R.string.run_notification_running)
            NotificationState.PAUSED -> getString(R.string.run_notification_paused)
            NotificationState.ENDING -> getString(R.string.run_notification_ending)
        }
        val contentTitle = live?.let { "$title  ·  ${it.elapsed}" } ?: title
        val summary = live?.summary ?: getString(R.string.run_audio_body)
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        builder
            .setSmallIcon(R.drawable.ic_stat_paceon)
            .setColor(getColor(R.color.notification_accent))
            .setContentTitle(contentTitle)
            .setContentText(summary)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(
                Notification.Action.Builder(
                    null,
                    getString(R.string.run_audio_stop),
                    stopVoice,
                ).build(),
            )
        if (Build.VERSION.SDK_INT >= 36) {
            builder.addExtras(
                Bundle().apply {
                    putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
                    live?.criticalText?.let { putString(EXTRA_SHORT_CRITICAL_TEXT, it) }
                },
            )
        }
        return builder.build()
    }

    private fun updateNotification(force: Boolean = false) {
        val delayMillis =
            notificationThrottle.delayUntilNext(
                nowMs = SystemClock.elapsedRealtime(),
                force = force,
            )
        if (force) {
            handler.removeCallbacks(notificationUpdate)
            notificationUpdatePending = false
        }
        if (delayMillis > 0L) {
            if (!notificationUpdatePending) {
                notificationUpdatePending = true
                handler.postDelayed(notificationUpdate, delayMillis)
            }
            return
        }
        notifyNow()
    }

    private fun notifyNow() {
        notificationUpdatePending = false
        notificationThrottle.markDelivered(SystemClock.elapsedRealtime())
        runCatching {
            getSystemService(NotificationManager::class.java).notify(
                NOTIFICATION_ID,
                buildNotification(),
            )
        }
    }

    private fun cancelPendingNotificationUpdate() {
        handler.removeCallbacks(notificationUpdate)
        notificationUpdatePending = false
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        cancelPendingNotificationUpdate()
        handler.removeCallbacksAndMessages(null)
        player?.cancel()
        metronome.release()
        if (::journal.isInitialized) journal.close()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    companion object {
        private const val CHANNEL = "running-voice"
        private const val NOTIFICATION_ID = 7102
        internal const val ACTION_STOP_VOICE = "com.isixs.paceon.STOP_VOICE"
        private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
        private const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"
        private var instance: RunningAudioService? = null
        private val main = Handler(Looper.getMainLooper())
        fun start(context: Context, id: String, meters: Int, goalMeters: Double?) {
            val intent = Intent(context, RunningAudioService::class.java).putExtra("sessionId", id)
                .putExtra("meters", meters).putExtra("goalMeters", goalMeters ?: Double.NaN)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }
        fun dispatch(event: Map<String, Any?>) { main.post { instance?.event(event) } }
        fun configureMetronome(enabled: Boolean, bpm: Int) {
            main.post { instance?.metronome?.configure(enabled, bpm) }
        }
    }

    private enum class NotificationState { PREPARING, RUNNING, PAUSED, ENDING }
}
