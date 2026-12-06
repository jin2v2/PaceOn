package com.isixs.paceon.watch.sync

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.PutDataMapRequest
import com.isixs.paceon.watch.health.HealthMetrics
import org.json.JSONObject
import java.nio.charset.StandardCharsets

class WearDataLayerClient(context: Context) {
    private val appContext = context.applicationContext
    private val nodeClient = Wearable.getNodeClient(appContext)
    private val messageClient = Wearable.getMessageClient(appContext)
    private val dataClient = Wearable.getDataClient(appContext)

    @Volatile
    private var cachedNodeIds: List<String> = emptyList()

    fun sendMetrics(
        sessionId: String,
        sequence: Long,
        measuredAtEpochMs: Long,
        displayAtEpochMs: Long,
        metrics: HealthMetrics,
        isFinal: Boolean,
        raw: JSONObject? = null,
    ) {
        val payload =
            JSONObject()
                .put(WearRunContract.KEY_SESSION_ID, sessionId)
                .put(WearRunContract.KEY_SEQUENCE, sequence)
                .put(WearRunContract.KEY_MEASURED_AT_EPOCH_MS, measuredAtEpochMs)
                .put(WearRunContract.KEY_DISPLAY_AT_EPOCH_MS, displayAtEpochMs)
                .put(WearRunContract.KEY_DISTANCE_METERS, metrics.distanceMeters)
                .put(WearRunContract.KEY_ACTIVE_DURATION_SECONDS, metrics.activeDurationSeconds)
                .put(WearRunContract.KEY_IS_MOVING, metrics.isMoving)
                .put(WearRunContract.KEY_IS_FINAL, isFinal)
        if (raw != null) payload.put("raw", raw)

        metrics.heartRateBpm?.let {
            payload.put(WearRunContract.KEY_HEART_RATE_BPM, it)
        }
        metrics.speedMetersPerSecond?.let {
            payload.put(WearRunContract.KEY_SPEED_METERS_PER_SECOND, it)
        }
        metrics.paceMillisPerKilometer?.let {
            payload.put(WearRunContract.KEY_PACE_MILLIS_PER_KILOMETER, it)
        }
        metrics.averageHeartRateBpm?.let {
            payload.put(WearRunContract.KEY_AVERAGE_HEART_RATE_BPM, it)
        }
        metrics.averageSpeedMetersPerSecond?.let {
            payload.put(WearRunContract.KEY_AVERAGE_SPEED_METERS_PER_SECOND, it)
        }
        metrics.averagePaceMillisPerKilometer?.let {
            payload.put(WearRunContract.KEY_AVERAGE_PACE_MILLIS_PER_KILOMETER, it)
        }
        metrics.stepsPerMinute?.let {
            payload.put(WearRunContract.KEY_STEPS_PER_MINUTE, it)
        }

        send(WearRunContract.PATH_METRICS, payload)
        // DataItems survive a disconnected phone. Phone removes them only after Room commit.
        val request = PutDataMapRequest.create("/paceon/run/persist/$sessionId/$sequence")
        request.dataMap.putAsset("packet", Asset.createFromBytes(payload.toString().toByteArray(StandardCharsets.UTF_8)))
        Wearable.getDataClient(appContext).putDataItem(request.asPutDataRequest().setUrgent())
            .addOnFailureListener { Log.e(TAG, "Unable to persist watch packet", it) }
    }

    fun sendState(sessionId: String, state: String) {
        val payload =
            JSONObject()
                .put(WearRunContract.KEY_SESSION_ID, sessionId)
                .put(WearRunContract.KEY_STATE, state)
        send(WearRunContract.PATH_STATE, payload)

        // State messages are normally immediate, but the process can stop right
        // after reporting a preparation failure. Keep the latest state durable so
        // the phone can still recover instead of remaining on "preparing".
        val request =
            PutDataMapRequest.create(
                "${WearRunContract.PATH_PERSISTED_STATE_PREFIX}/$sessionId",
            )
        request.dataMap.putString(WearRunContract.KEY_SESSION_ID, sessionId)
        request.dataMap.putString(WearRunContract.KEY_STATE, state)
        request.dataMap.putLong("sentAtEpochMs", System.currentTimeMillis())
        dataClient.putDataItem(request.asPutDataRequest().setUrgent())
            .addOnFailureListener { Log.e(TAG, "Unable to persist watch state", it) }
    }

    private fun send(path: String, payload: JSONObject) {
        val data = payload.toString().toByteArray(StandardCharsets.UTF_8)
        val cachedTargets = cachedNodeIds
        if (cachedTargets.isNotEmpty()) {
            sendToNodes(cachedTargets, path, data)
            return
        }

        nodeClient.connectedNodes
            .addOnSuccessListener { nodes ->
                val targets = nodes.sortedByDescending { it.isNearby }.map { it.id }
                cachedNodeIds = targets
                sendToNodes(targets, path, data)
            }.addOnFailureListener { throwable ->
                Log.w(TAG, "Unable to resolve connected phone", throwable)
            }
    }

    private fun sendToNodes(
        nodeIds: List<String>,
        path: String,
        data: ByteArray,
    ) {
        nodeIds.forEach { nodeId ->
            messageClient.sendMessage(nodeId, path, data)
                .addOnFailureListener { throwable ->
                    cachedNodeIds = emptyList()
                    Log.w(TAG, "Data Layer message failed: $path", throwable)
                }
        }
    }

    private companion object {
        const val TAG = "WearDataLayerClient"
    }
}
