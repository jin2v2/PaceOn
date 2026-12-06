package com.isixs.paceon.health

import android.app.Activity
import android.content.Intent
import android.net.Uri
import com.samsung.android.sdk.health.data.HealthDataService
import com.samsung.android.sdk.health.data.error.ErrorCode
import com.samsung.android.sdk.health.data.error.HealthDataException
import com.samsung.android.sdk.health.data.permission.AccessType
import com.samsung.android.sdk.health.data.permission.Permission
import com.samsung.android.sdk.health.data.request.DataTypes
import com.samsung.android.sdk.health.data.request.InstantTimeFilter
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.Instant

/** Samsung's on-phone data store. No Health Connect or cloud sync dependency. */
class SamsungHealthBridge(private val activity: Activity) {
    private val cache = ImportedRunStore(activity.applicationContext, "samsung-health-imports.db")
    private val lifetime = HealthBridgeLifetime { cache.close() }
    private val scope = lifetime.scope
    private val permissions = setOf(Permission.of(DataTypes.EXERCISE, AccessType.READ))
    private var requesting = false
    private fun health() = HealthDataService.getStore(activity.applicationContext)
    private suspend fun status(): Map<String, Any?> {
        var availability = "available"
        var granted = false
        try { granted = health().getGrantedPermissions(permissions).containsAll(permissions) }
        catch (error: HealthDataException) { availability = availability(error.errorCode) }
        return mapOf("availability" to availability, "exercise" to granted,
            "distance" to granted, "heartRate" to granted,
            "history" to granted, "historySupported" to true,
            "lastSync" to withContext(Dispatchers.IO) { cache.lastSync() })
    }

    fun handle(call: MethodCall, result: MethodChannel.Result) {
        if (lifetime.isClosed) { result.error("CANCELLED", "Activity closed", null); return }
        scope.launch {
            try {
                when (call.method) {
                    "status" -> result.success(status())
                    "listRuns" -> result.success(withContext(Dispatchers.IO) { cache.all() })
                    "requestPermissions" -> {
                        if (requesting) { result.error("BUSY", "Permission request open", null); return@launch }
                        requesting = true
                        try { health().requestPermissions(permissions, activity); result.success(status()) }
                        finally { requesting = false }
                    }
                    "importRuns" -> {
                        if (!lock.tryLock()) { result.error("BUSY", "Import in progress", null); return@launch }
                        try { result.success(importRuns(call.argument<Int>("days") ?: 365)) }
                        finally { lock.unlock() }
                    }
                    "clear" -> { lock.withLock { withContext(Dispatchers.IO) { cache.clear() } }; result.success(null) }
                    // This SDK has no permission-revocation API. Never report fake disconnection.
                    "disconnect", "openSettings", "openSamsungHealth" -> {
                        val needsInstall = status()["availability"] == "installRequired"
                        val intent = (if (needsInstall) null else activity.packageManager.getLaunchIntentForPackage(HealthConnectBridge.SAMSUNG))
                            ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${HealthConnectBridge.SAMSUNG}"))
                        activity.startActivity(intent)
                        result.success(null)
                    }
                    "showRationale" -> {
                        activity.startActivity(Intent(activity, HealthRationaleActivity::class.java).putExtra("direct", true))
                        result.success(null)
                    }
                    else -> result.notImplemented()
                }
            } catch (error: CancellationException) { throw error }
            catch (error: HealthDataException) {
                result.error(if (error.errorCode == ErrorCode.ERR_NO_USER_PERMISSION) "PERMISSION_REQUIRED"
                    else "SAMSUNG_${availability(error.errorCode).uppercase()}", "Samsung Health error ${error.errorCode}", null)
            } catch (_: SecurityException) { result.error("PERMISSION_REQUIRED", "Exercise read permission required", null) }
            catch (_: Exception) { result.error("SAMSUNG_READ_FAILED", "Samsung Health operation failed", null) }
        }
    }

    private suspend fun importRuns(days: Int): Map<String, Any?> {
        require(days in setOf(0, 30, 90, 365))
        val store = health()
        if (!store.getGrantedPermissions(permissions).containsAll(permissions)) throw SecurityException()
        val end = Instant.now()
        // Keep historical coverage; even a successful paged read is not proof of
        // a complete source snapshot. mergeWindow never deletes missing rows.
        val start = if (days == 0) Instant.EPOCH else end.minus(Duration.ofDays(days.toLong()))
        val rows = mutableListOf<org.json.JSONObject>()
        var page: String? = null
        val seenPages = mutableSetOf<String>()
        do {
            currentCoroutineContext().ensureActive()
            val builder = DataTypes.EXERCISE.readDataRequestBuilder
                .setInstantTimeFilter(InstantTimeFilter.of(start, end)).setPageSize(200)
            page?.let { builder.setPageToken(it) }
            val response = store.readData(builder.build())
            for (point in response.dataList) rows.addAll(SamsungRunMapper.map(point, start, end))
            page = response.pageToken?.takeIf { it.isNotEmpty() }
            check(page == null || seenPages.add(page!!)) { "Repeated page token" }
        } while (page != null)
        if (!store.getGrantedPermissions(permissions).containsAll(permissions)) throw SecurityException()
        currentCoroutineContext().ensureActive()
        val counts = withContext(Dispatchers.IO) { cache.mergeWindow(start.toEpochMilli(), end.toEpochMilli(), rows, end.toEpochMilli()) }
        return counts + mapOf("lastSync" to end.toEpochMilli())
    }

    fun close() {
        lifetime.close()
    }
    companion object {
        private val lock = Mutex()
        fun availability(code: Int?): String = when (code) {
            ErrorCode.ERR_NO_USER_PERMISSION -> "available"
            ErrorCode.ERR_PLATFORM_NOT_INSTALLED, ErrorCode.ERR_OLD_VERSION_PLATFORM -> "installRequired"
            ErrorCode.ERR_PLATFORM_DISABLED, ErrorCode.ERR_PLATFORM_NOT_INITIALIZED -> "setupRequired"
            ErrorCode.ERR_ACCESS_CONTROL, ErrorCode.ERR_INVALID_CALLER -> "partnerRequired"
            else -> "connectionFailed"
        }
    }
}
