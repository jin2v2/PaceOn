package com.isixs.paceon.health

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.Duration
import java.time.Instant

class HealthConnectBridge(private val activity: Activity) {
    private val store = ImportedRunStore(activity.applicationContext)
    private val lifetime = HealthBridgeLifetime { store.close() }
    private val scope = lifetime.scope
    private var permissionResult: MethodChannel.Result? = null
    private fun client() = HealthConnectClient.getOrCreate(activity)
    private fun available() = HealthConnectClient.getSdkStatus(activity) == HealthConnectClient.SDK_AVAILABLE
    private fun historySupported() = client().features.getFeatureStatus(
        HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE

    private suspend fun status(): Map<String, Any?> {
        val sdk = HealthConnectClient.getSdkStatus(activity)
        val permissions = if (sdk == HealthConnectClient.SDK_AVAILABLE) client().permissionController.getGrantedPermissions() else emptySet()
        return mapOf(
            "availability" to when (sdk) {
                HealthConnectClient.SDK_AVAILABLE -> "available"
                HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "installRequired"
                else -> "unavailable"
            },
            "exercise" to (EXERCISE in permissions), "distance" to (DISTANCE in permissions),
            "heartRate" to (HEART_RATE in permissions), "history" to (HISTORY in permissions),
            "historySupported" to (sdk == HealthConnectClient.SDK_AVAILABLE && historySupported()),
            "lastSync" to withContext(Dispatchers.IO) { store.lastSync() },
        )
    }

    fun handle(call: MethodCall, result: MethodChannel.Result) {
        if (lifetime.isClosed) { result.error("CANCELLED", "Activity closed", null); return }
        if (call.method == "requestPermissions" && permissionResult != null) {
            result.error("BUSY", "Permission request already open", null)
            return
        }
        scope.launch {
            try {
                when (call.method) {
                    "status" -> result.success(status())
                    "listRuns" -> result.success(withContext(Dispatchers.IO) { store.all() })
                    "requestPermissions" -> {
                        checkAvailable()
                        val permissions = mutableSetOf(EXERCISE, DISTANCE, HEART_RATE)
                        if (call.argument<Boolean>("history") == true && historySupported()) permissions.add(HISTORY)
                        permissionResult = result
                        @Suppress("DEPRECATION")
                        activity.startActivityForResult(Intent(activity, HealthPermissionActivity::class.java)
                            .putExtra("permissions", permissions.toTypedArray()), PERMISSION_REQUEST)
                    }
                    "importRuns" -> {
                        if (!importLock.tryLock()) { result.error("BUSY", "Import already in progress", null); return@launch }
                        try { result.success(importRuns(call.argument<Int>("days") ?: 30)) }
                        finally { importLock.unlock() }
                    }
                    "clear" -> { importLock.withLock { withContext(Dispatchers.IO) { store.clear() } }; result.success(null) }
                    "disconnect" -> {
                        importLock.withLock { if (available()) client().permissionController.revokeAllPermissions() }
                        result.success(status())
                    }
                    "openSettings" -> {
                        val intent = if (available()) Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)
                            else Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.apps.healthdata"))
                        activity.startActivity(intent)
                        result.success(null)
                    }
                    "openSamsungHealth" -> {
                        val intent = activity.packageManager.getLaunchIntentForPackage(SAMSUNG)
                            ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$SAMSUNG"))
                        activity.startActivity(intent)
                        result.success(null)
                    }
                    "showRationale" -> { activity.startActivity(Intent(activity, HealthRationaleActivity::class.java)); result.success(null) }
                    else -> result.notImplemented()
                }
            } catch (error: CancellationException) { throw error }
            catch (error: SecurityException) {
                if (permissionResult === result) permissionResult = null
                result.error("PERMISSION_REQUIRED", "Health permission was denied or revoked", null)
            }
            catch (error: Exception) {
                if (permissionResult === result) permissionResult = null
                result.error("HEALTH_CONNECT_FAILED", error.message, null)
            }
        }
    }

    private fun checkAvailable() { check(available()) { "Health Connect is unavailable or needs an update" } }

    private suspend fun importRuns(days: Int): Map<String, Any?> {
        require(days in setOf(30, 90, 365))
        checkAvailable()
        val health = client()
        val permissions = health.permissionController.getGrantedPermissions()
        if (EXERCISE !in permissions) throw SecurityException()
        if (days > 30 && (!historySupported() || HISTORY !in permissions)) throw SecurityException()
        val end = Instant.now()
        val start = end.minus(Duration.ofDays(days.toLong()))
        val origin = setOf(DataOrigin(SAMSUNG))
        val runs = mutableListOf<JSONObject>()
        var page: String? = null
        do {
            currentCoroutineContext().ensureActive()
            val response = health.readRecords(ReadRecordsRequest(
                recordType = ExerciseSessionRecord::class,
                timeRangeFilter = TimeRangeFilter.between(start, end),
                dataOriginFilter = origin, pageSize = 200, pageToken = page,
            ))
            for (session in response.records) {
                if (session.metadata.dataOrigin.packageName != SAMSUNG ||
                    session.exerciseType !in RUNNING_TYPES || session.startTime < start || session.startTime >= end ||
                    session.endTime > end) continue
                val range = TimeRangeFilter.between(session.startTime, session.endTime)
                // Metrics come from the same origin and session time window, not from the watch upload schema.
                val distance = if (DISTANCE in permissions) health.aggregate(AggregateRequest(
                    metrics = setOf(DistanceRecord.DISTANCE_TOTAL), timeRangeFilter = range, dataOriginFilter = origin,
                ))[DistanceRecord.DISTANCE_TOTAL]?.inMeters else null
                val heartRate = if (HEART_RATE in permissions) health.aggregate(AggregateRequest(
                    metrics = setOf(HeartRateRecord.BPM_AVG), timeRangeFilter = range, dataOriginFilter = origin,
                ))[HeartRateRecord.BPM_AVG] else null
                runs.add(JSONObject().apply {
                    put("id", "health-connect:$SAMSUNG:${session.metadata.id}")
                    put("source", SAMSUNG)
                    put("sourceRecordId", session.metadata.id)
                    put("sourceClientRecordId", session.metadata.clientRecordId ?: JSONObject.NULL)
                    put("sourceModifiedAt", session.metadata.lastModifiedTime.toEpochMilli())
                    put("startedAt", session.startTime.toEpochMilli())
                    put("endedAt", session.endTime.toEpochMilli())
                    put("startZoneOffsetSeconds", session.startZoneOffset?.totalSeconds ?: JSONObject.NULL)
                    put("exerciseType", session.exerciseType)
                    put("title", session.title ?: JSONObject.NULL)
                    put("elapsedSeconds", Duration.between(session.startTime, session.endTime).seconds)
                    put("distanceMeters", distance ?: JSONObject.NULL)
                    put("averageHeartRate", heartRate ?: JSONObject.NULL)
                    put("importedAt", end.toEpochMilli())
                })
            }
            page = response.pageToken
        } while (page != null)
        // A revoked permission or failed later page must not commit a partial window.
        if (!health.permissionController.getGrantedPermissions().containsAll(permissions)) throw SecurityException()
        currentCoroutineContext().ensureActive()
        val counts = withContext(Dispatchers.IO) { store.mergeWindow(start.toEpochMilli(), end.toEpochMilli(), runs, end.toEpochMilli()) }
        return counts + mapOf("lastSync" to end.toEpochMilli())
    }

    fun onResult(requestCode: Int): Boolean {
        if (requestCode != PERMISSION_REQUEST) return false
        val result = permissionResult ?: return true
        permissionResult = null
        scope.launch {
            try { result.success(status()) }
            catch (_: Exception) { result.error("HEALTH_CONNECT_FAILED", "Could not check permissions", null) }
        }
        return true
    }

    fun close() {
        permissionResult?.error("CANCELLED", "Activity closed", null)
        permissionResult = null
        // Wait for any IO transaction to finish before closing its database.
        lifetime.close()
    }

    companion object {
        const val SAMSUNG = "com.sec.android.app.shealth"
        private const val PERMISSION_REQUEST = 7482
        private val importLock = Mutex()
        val EXERCISE = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
        val DISTANCE = HealthPermission.getReadPermission(DistanceRecord::class)
        val HEART_RATE = HealthPermission.getReadPermission(HeartRateRecord::class)
        val HISTORY = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY
        val RUNNING_TYPES = setOf(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL)
    }
}
