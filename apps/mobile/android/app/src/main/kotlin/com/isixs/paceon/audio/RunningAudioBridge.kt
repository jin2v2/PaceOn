package com.isixs.paceon.audio

import android.app.Activity
import android.content.Context
import android.os.Build
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.Executors

class RunningAudioBridge(private val activity: Activity) {
    private val preferences = activity.getSharedPreferences("running-audio", Context.MODE_PRIVATE)
    private val writer = Executors.newSingleThreadExecutor()
    private var preview: RunningVoicePlayer? = null
    private var pendingPermission: (() -> Unit)? = null
    fun handle(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "loadInterval" -> result.success(preferences.getInt("intervalMeters", 1000))
            "loadMetronome" -> result.success(mapOf(
                "enabled" to preferences.getBoolean("metronomeEnabled", false),
                "bpm" to preferences.getInt("metronomeBpm", 170)))
            "saveMetronome" -> {
                val enabled = call.argument<Boolean>("enabled")
                val bpm = call.argument<Int>("bpm")
                if (enabled == null || bpm == null || bpm !in 120..200 || bpm % 5 != 0) {
                    result.error("INVALID_METRONOME", null, null); return
                }
                writer.execute {
                    val saved = preferences.edit().putBoolean("metronomeEnabled", enabled)
                        .putInt("metronomeBpm", bpm).commit()
                    activity.runOnUiThread {
                        if (saved) {
                            RunningAudioService.configureMetronome(enabled, bpm)
                            result.success(null)
                        } else result.error("SAVE_FAILED", null, null)
                    }
                }
            }
            "saveInterval" -> {
                val meters = call.argument<Int>("meters")
                if (meters !in listOf(0, 1000, 2000, 3000, 5000)) { result.error("INVALID_INTERVAL", null, null); return }
                writer.execute {
                    val saved = preferences.edit().putInt("intervalMeters", meters!!).commit()
                    activity.runOnUiThread { if (saved) result.success(null) else result.error("SAVE_FAILED", null, null) }
                }
            }
            "begin" -> {
                preview?.cancel()
                val begin = {
                    runCatching {
                        RunningAudioService.start(activity, call.argument<String>("sessionId")!!,
                            preferences.getInt("intervalMeters", 1000), call.argument<Number>("goalMeters")?.toDouble())
                    }.fold({ result.success(null) }, { result.error("VOICE_START_FAILED", null, null) })
                }
                if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
                    !preferences.getBoolean("notificationAsked", false)) {
                    pendingPermission = begin
                    preferences.edit().putBoolean("notificationAsked", true).apply()
                    activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7103)
                } else begin()
            }
            "stop" -> { activity.stopService(android.content.Intent(activity, RunningAudioService::class.java)); result.success(null) }
            "preview" -> {
                preview?.cancel()
                runCatching {
                    val pack = RunningVoicePack(activity)
                    preview = RunningVoicePlayer(activity, pack) { _, type, reason, _ ->
                        if (com.isixs.paceon.BuildConfig.DEBUG) android.util.Log.d("PaceOnVoice", "preview result=$type reason=$reason")
                        result.success(type == "TTS_PLAYED")
                    }
                    preview!!.play(VoiceRequest("preview", "preview", "RUN_STARTED", VoiceSelection(listOfNotNull(pack.clip("RUN_STARTED")))))
                }.onFailure { result.success(false) }
            }
            else -> result.notImplemented()
        }
    }
    fun onPermissionResult(requestCode: Int): Boolean {
        if (requestCode != 7103) return false
        val continuation = pendingPermission
        pendingPermission = null
        // Denial only hides the notification; it must not block run recording.
        continuation?.invoke()
        return true
    }
    fun close() { preview?.cancel(); writer.shutdown() }
}
