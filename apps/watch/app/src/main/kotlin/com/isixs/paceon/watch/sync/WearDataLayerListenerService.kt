package com.isixs.paceon.watch.sync

import android.annotation.SuppressLint
import android.content.Intent
import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.isixs.paceon.watch.MainActivity
import com.isixs.paceon.watch.health.ExerciseSessionService
import org.json.JSONObject
import java.nio.charset.StandardCharsets

class WearDataLayerListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        when (messageEvent.path) {
            WearRunContract.PATH_PREPARE -> prepareRemoteRun(messageEvent)
            WearRunContract.PATH_START -> runCatching {
                val payload = JSONObject(String(messageEvent.data, StandardCharsets.UTF_8))
                ExerciseSessionService.scheduleRunning(this, payload.getString("sessionId"), payload.getLong("startAtEpochMs"), payload.optLong("limitSeconds", 0L))
            }.onFailure { Log.w(TAG, "Invalid start schedule", it) }
            WearRunContract.PATH_CANCEL_START -> runCatching {
                cancelRemoteStart(
                    JSONObject(String(messageEvent.data, StandardCharsets.UTF_8))
                        .getString(WearRunContract.KEY_SESSION_ID),
                )
            }.onFailure { Log.w(TAG, "Invalid start cancellation", it) }
            WearRunContract.PATH_PAUSE -> if (matchesSession(messageEvent)) ExerciseSessionService.pause(this)
            WearRunContract.PATH_RESUME -> if (matchesSession(messageEvent)) ExerciseSessionService.resume(this)
            WearRunContract.PATH_END -> if (matchesSession(messageEvent)) ExerciseSessionService.endRunning(this)
            else -> super.onMessageReceived(messageEvent)
        }
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        dataEvents.forEach { event ->
            if (
                event.type == DataEvent.TYPE_CHANGED &&
                event.dataItem.uri.path == WearRunContract.PATH_CANCEL_START
            ) {
                runCatching {
                    val id =
                        DataMapItem.fromDataItem(event.dataItem)
                            .dataMap
                            .getString(WearRunContract.KEY_SESSION_ID)
                            ?: return@runCatching
                    cancelRemoteStart(id)
                    Wearable.getDataClient(this).deleteDataItems(event.dataItem.uri)
                }.onFailure { Log.w(TAG, "Invalid persisted start cancellation", it) }
            }
        }
    }

    private fun cancelRemoteStart(id: String) {
        val preferences = getSharedPreferences("run-session", MODE_PRIVATE)
        val cancelled =
            preferences
                .getStringSet("cancelledStarts", emptySet())!!
                .toMutableSet()
                .apply { add(id) }
                .toList()
                .takeLast(64)
                .toSet()
        preferences.edit().putStringSet("cancelledStarts", cancelled).commit()
        ExerciseSessionService.cancelStart(this, id)
    }

    private fun matchesSession(event: MessageEvent): Boolean = runCatching {
        val id = JSONObject(String(event.data, StandardCharsets.UTF_8)).getString("sessionId")
        id == getSharedPreferences("run-session", MODE_PRIVATE).getString("id", null)
    }.getOrDefault(false)

    @SuppressLint("WearRecents")
    private fun prepareRemoteRun(messageEvent: MessageEvent) {
        runCatching {
            val payload =
                JSONObject(String(messageEvent.data, StandardCharsets.UTF_8))
            val sessionId = payload.getString(WearRunContract.KEY_SESSION_ID)
            if (payload.optInt("protocolVersion") != 2) return
            if (getSharedPreferences("run-session", MODE_PRIVATE).getStringSet("cancelledStarts", emptySet())!!.contains(sessionId)) {
                WearDataLayerClient(this).sendState(sessionId, "cancelled")
                return
            }
            // Permission prompts and foreground location startup belong to the activity.
            val sessionAlreadyStarted = false

            getSharedPreferences("run-session", MODE_PRIVATE).edit()
                .putString("pendingRemoteId", sessionId).commit()

            startActivity(
                Intent(this, MainActivity::class.java)
                    .setAction(ACTION_REMOTE_START)
                    .putExtra(WearRunContract.EXTRA_SESSION_ID, sessionId)
                    .putExtra(
                        WearRunContract.EXTRA_SESSION_ALREADY_STARTED,
                        sessionAlreadyStarted,
                    )
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP,
                    ),
            )
        }.onFailure { throwable ->
            Log.e(TAG, "Invalid remote start request", throwable)
        }
    }

    companion object {
        const val ACTION_REMOTE_START = "com.isixs.paceon.watch.action.REMOTE_START"
        private const val TAG = "WearDataLayerListener"
    }
}
