package com.isixs.paceon.wear

import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.isixs.paceon.audio.RunningAudioService
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

class WearDataLayerListenerService : WearableListenerService() {
    private val reader = Executors.newSingleThreadExecutor()

    override fun onDataChanged(events: DataEventBuffer) {
        for (event in events) {
            if (event.type != DataEvent.TYPE_CHANGED) continue
            when {
                event.dataItem.uri.path?.startsWith(
                    WearSyncContract.PATH_PERSISTED_STATE_PREFIX,
                ) == true -> handlePersistedState(event)

                event.dataItem.uri.path?.startsWith(
                    WearSyncContract.PATH_PERSISTED_METRICS_PREFIX,
                ) == true -> handlePersistedMetrics(event)
            }
        }
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        runCatching {
            val payload = JSONObject(String(messageEvent.data, StandardCharsets.UTF_8))
            when (messageEvent.path) {
                WearSyncContract.PATH_METRICS -> {
                    val sample = payload.toWearRunSample()
                    RunningAudioService.dispatch(sample.toFlutterEvent())
                    WearRunRepository.get(this).store(sample) { storedSample ->
                        WearSyncEventBus.emit(storedSample.toFlutterEvent())
                    }
                }
                WearSyncContract.PATH_STATE -> {
                    dispatchState(payload.toWearState())
                }
                else -> super.onMessageReceived(messageEvent)
            }
        }.onFailure { throwable ->
            Log.e(TAG, "Invalid Wear OS message: ${messageEvent.path}", throwable)
        }
    }

    override fun onDestroy() {
        reader.shutdown()
        super.onDestroy()
    }

    private fun handlePersistedState(event: DataEvent) {
        runCatching {
            val dataMap = DataMapItem.fromDataItem(event.dataItem).dataMap
            val uri = event.dataItem.uri
            val state =
                WearState(
                    sessionId = requireNotNull(dataMap.getString(WearSyncContract.KEY_SESSION_ID)),
                    value = requireNotNull(dataMap.getString(WearSyncContract.KEY_STATE)),
                )
            dispatchState(state) {
                Wearable.getDataClient(this).deleteDataItems(uri)
            }
        }.onFailure { error ->
            Log.e(TAG, "Unable to read persisted watch state", error)
        }
    }

    private fun handlePersistedMetrics(event: DataEvent) {
        val uri = event.dataItem.uri
        val asset =
            DataMapItem.fromDataItem(event.dataItem)
                .dataMap
                .getAsset(WearSyncContract.KEY_PACKET)
                ?: return
        val client = Wearable.getDataClient(this)
        client.getFdForAsset(asset).addOnSuccessListener { response ->
            reader.execute {
                try {
                    val payload =
                        response.inputStream.use {
                            JSONObject(String(it.readBytes(), StandardCharsets.UTF_8))
                        }
                    WearRunRepository.get(this).store(payload.toWearRunSample()) { storedSample ->
                        WearSyncEventBus.emit(storedSample.toFlutterEvent())
                        client.deleteDataItems(uri)
                    }
                } catch (error: Exception) {
                    Log.e(TAG, "Unable to commit watch packet", error)
                } finally {
                    response.release()
                }
            }
        }
    }

    private fun dispatchState(
        state: WearState,
        onHandled: () -> Unit = {},
    ) {
        if (state.value != WearSyncContract.STATE_RECOVERED_ENDED) {
            emitState(state)
            onHandled()
            return
        }
        WearRunRepository.get(this).finalizeRecoveredRun(state.sessionId) { finalSample ->
            finalSample?.toFlutterEvent()?.let(WearSyncEventBus::emit)
            emitState(state.copy(value = STATE_ENDED))
            onHandled()
        }
    }

    private fun emitState(state: WearState) {
        val payload =
            mapOf<String, Any?>(
                "type" to "state",
                "sessionId" to state.sessionId,
                "state" to state.value,
            )
        RunningAudioService.dispatch(payload)
        WearSyncEventBus.emit(payload)
    }

    private fun JSONObject.toWearRunSample(): WearRunSample =
        WearRunSample(
            sessionId = getString("sessionId"),
            sequence = getLong("sequence"),
            measuredAtEpochMs = getLong("measuredAtEpochMs"),
            displayAtEpochMs = getLong("displayAtEpochMs"),
            heartRateBpm = nullableDouble("heartRateBpm"),
            distanceMeters = getDouble("distanceMeters"),
            speedMetersPerSecond = nullableDouble("speedMetersPerSecond"),
            paceMillisPerKilometer = nullableDouble("paceMillisPerKilometer"),
            averageHeartRateBpm = nullableDouble("averageHeartRateBpm"),
            averageSpeedMetersPerSecond = nullableDouble("averageSpeedMetersPerSecond"),
            averagePaceMillisPerKilometer = nullableDouble("averagePaceMillisPerKilometer"),
            stepsPerMinute = nullableLong("stepsPerMinute"),
            activeDurationSeconds = getLong("activeDurationSeconds"),
            isMoving = optBoolean("isMoving", false),
            isFinal = optBoolean("isFinal", false),
            rawJson = optJSONObject("raw")?.toString(),
        )

    private fun JSONObject.toWearState(): WearState =
        WearState(
            sessionId = getString(WearSyncContract.KEY_SESSION_ID),
            value = getString(WearSyncContract.KEY_STATE),
        )

    private fun JSONObject.nullableDouble(key: String): Double? =
        if (has(key) && !isNull(key)) getDouble(key) else null

    private fun JSONObject.nullableLong(key: String): Long? =
        if (has(key) && !isNull(key)) getLong(key) else null

    private companion object {
        const val TAG = "MobileWearListener"
        const val STATE_ENDED = "ended"
    }

    private data class WearState(
        val sessionId: String,
        val value: String,
    )
}
