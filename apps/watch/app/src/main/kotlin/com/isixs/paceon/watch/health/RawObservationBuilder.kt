package com.isixs.paceon.watch.health

import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.ExerciseState
import androidx.health.services.client.data.ExerciseUpdate
import androidx.health.services.client.data.LocationAccuracy
import androidx.health.services.client.data.SampleDataPoint
import org.json.JSONArray
import org.json.JSONObject

internal data class LocationCaptureState(
    val permissionGranted: Boolean,
    val locationEnabled: Boolean,
    val supported: Boolean?,
    val requested: Boolean?,
)

/** Builds the lossless sensor payload independently from service lifecycle. */
internal class RawObservationBuilder {
    private var routeBreak = true

    fun resetRoute() {
        routeBreak = true
    }

    fun build(
        update: ExerciseUpdate,
        metrics: HealthMetrics,
        bootEpochMs: Long,
        locationCapture: LocationCaptureState,
    ): JSONObject {
        val data = update.latestMetrics
        val state = update.exerciseStateInfo.state
        if (state != ExerciseState.ACTIVE) routeBreak = true

        val locations = JSONArray(data.getData(DataType.LOCATION).map { point ->
            val accuracy = point.accuracy as? LocationAccuracy
            val movementKnown =
                metrics.speedMetersPerSecond != null || metrics.stepsPerMinute != null
            val elapsedMs = point.timeDurationFromBoot.toMillis()
            val breakBefore = routeBreak || state != ExerciseState.ACTIVE
            if (state == ExerciseState.ACTIVE) routeBreak = false
            JSONObject()
                .put(
                    "latitude",
                    point.value.latitude.takeIf(Double::isFinite) ?: JSONObject.NULL,
                )
                .put(
                    "longitude",
                    point.value.longitude.takeIf(Double::isFinite) ?: JSONObject.NULL,
                )
                .put("elapsedRealtimeMs", elapsedMs)
                .put("epochMs", bootEpochMs + elapsedMs)
                .put(
                    "horizontalAccuracyMeters",
                    accuracy?.horizontalPositionErrorMeters
                        ?.takeIf { it.isFinite() && it >= 0.0 }
                        ?: JSONObject.NULL,
                )
                .put("isMoving", if (movementKnown) metrics.isMoving else JSONObject.NULL)
                .put("breakBefore", breakBefore)
        })
        val distance = data.getData(DataType.DISTANCE_TOTAL)
        return JSONObject()
            .put("schema", "paceon.watch.observation.v1")
            .put("state", stateName(state))
            .put("observedAtEpochMs", System.currentTimeMillis())
            .put("bootEpochMs", bootEpochMs)
            .put("heartRateBpm", samples(data.getData(DataType.HEART_RATE_BPM), bootEpochMs))
            .put("speedMetersPerSecond", samples(data.getData(DataType.SPEED), bootEpochMs))
            .put("paceMillisPerKilometer", samples(data.getData(DataType.PACE), bootEpochMs))
            .put(
                "distanceTotal",
                distance?.let {
                    JSONObject()
                        .put("meters", it.total)
                        .put("startEpochMs", it.start.toEpochMilli())
                        .put("endEpochMs", it.end.toEpochMilli())
                } ?: JSONObject.NULL,
            )
            .put(
                "activeDurationCheckpoint",
                update.activeDurationCheckpoint?.let {
                    JSONObject()
                        .put("epochMs", it.time.toEpochMilli())
                        .put("durationMs", it.activeDuration.toMillis())
                } ?: JSONObject.NULL,
            )
            .put("locations", locations)
            .put("locationCapture", locationCapture.toJson())
    }

    private fun samples(
        points: List<SampleDataPoint<Double>>,
        bootEpochMs: Long,
    ): JSONArray = JSONArray(
        points.map { point ->
            val elapsedMs = point.timeDurationFromBoot.toMillis()
            JSONObject()
                .put("value", point.value.takeIf(Double::isFinite) ?: JSONObject.NULL)
                .put("elapsedRealtimeMs", elapsedMs)
                .put("epochMs", bootEpochMs + elapsedMs)
        },
    )

    private fun stateName(state: ExerciseState): String = when (state) {
        ExerciseState.PREPARING -> "PREPARING"
        ExerciseState.USER_STARTING -> "USER_STARTING"
        ExerciseState.ACTIVE -> "ACTIVE"
        ExerciseState.USER_PAUSING -> "USER_PAUSING"
        ExerciseState.USER_PAUSED -> "USER_PAUSED"
        ExerciseState.USER_RESUMING -> "USER_RESUMING"
        ExerciseState.AUTO_PAUSING -> "AUTO_PAUSING"
        ExerciseState.AUTO_PAUSED -> "AUTO_PAUSED"
        ExerciseState.AUTO_RESUMING -> "AUTO_RESUMING"
        else -> when {
            state.isEnded -> "ENDED"
            state.isEnding -> "ENDING"
            else -> "UNKNOWN"
        }
    }

    private fun LocationCaptureState.toJson(): JSONObject = JSONObject()
        .put("permissionGranted", permissionGranted)
        .put("locationEnabled", locationEnabled)
        .put("supported", supported ?: JSONObject.NULL)
        .put("requested", requested ?: JSONObject.NULL)
}
