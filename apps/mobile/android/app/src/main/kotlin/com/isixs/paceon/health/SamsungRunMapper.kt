package com.isixs.paceon.health

import com.samsung.android.sdk.health.data.data.HealthDataPoint
import com.samsung.android.sdk.health.data.request.DataType.ExerciseType
import java.time.Duration
import java.time.Instant
import org.json.JSONObject

object SamsungRunMapper {
    private val runningTypes = setOf(ExerciseType.PredefinedExerciseType.RUNNING,
        ExerciseType.PredefinedExerciseType.TRACK_RUNNING, ExerciseType.PredefinedExerciseType.TREADMILL)

    fun map(point: HealthDataPoint, start: Instant, end: Instant): List<JSONObject> {
        val uid = requireNotNull(point.uid)
        val sessions = point.getValue(ExerciseType.SESSIONS).orEmpty()
        val type = point.getValue(ExerciseType.EXERCISE_TYPE)
        return sessions.mapNotNull { session ->
            val sessionType = session.exerciseType ?: type
            if (sessionType !in runningTypes || session.startTime < start || session.startTime >= end || session.endTime > end) return@mapNotNull null
            require(session.endTime > session.startTime && !session.duration.isNegative)
            val raw = JSONObject().apply {
                put("uid", uid)
                put("clientDataId", point.clientDataId ?: JSONObject.NULL)
                put("startTime", point.startTime.toString())
                put("endTime", point.endTime.toString())
                put("updateTime", point.updateTime?.toString() ?: JSONObject.NULL)
                put("dataSource", JSONObject().put("appId", point.dataSource?.appId ?: JSONObject.NULL)
                    .put("deviceId", point.dataSource?.deviceId ?: JSONObject.NULL))
                put("exerciseType", type?.name ?: JSONObject.NULL)
                put("session", JSONObject().apply {
                    put("startTime", session.startTime.toString()); put("endTime", session.endTime.toString())
                    put("duration", session.duration.toString()); put("exerciseType", sessionType?.name ?: JSONObject.NULL)
                    put("distance", session.distance ?: JSONObject.NULL)
                    put("meanHeartRate", session.meanHeartRate ?: JSONObject.NULL)
                    put("customTitle", session.customTitle ?: JSONObject.NULL)
                })
            }
            JSONObject().apply {
                put("id", "samsung-health:$uid:${session.startTime.toEpochMilli()}")
                put("provider", "samsung-health")
                put("source", HealthConnectBridge.SAMSUNG)
                put("sourceRecordId", uid)
                put("sourceData", raw)
                put("sourceModifiedAt", point.updateTime?.toEpochMilli() ?: JSONObject.NULL)
                put("startedAt", session.startTime.toEpochMilli()); put("endedAt", session.endTime.toEpochMilli())
                put("elapsedSeconds", Duration.between(session.startTime, session.endTime).seconds)
                put("activeDurationMillis", session.duration.toMillis())
                put("distanceMeters", session.distance ?: JSONObject.NULL)
                put("averageHeartRate", session.meanHeartRate ?: JSONObject.NULL)
                put("title", session.customTitle ?: point.getValue(ExerciseType.CUSTOM_TITLE) ?: JSONObject.NULL)
                put("importedAt", end.toEpochMilli())
            }
        }
    }
}
