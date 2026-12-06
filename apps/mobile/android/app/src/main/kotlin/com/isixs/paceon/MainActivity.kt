package com.isixs.paceon

import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.isixs.paceon.wear.WearSyncContract
import com.isixs.paceon.wear.WearSyncEventBus
import com.isixs.paceon.wear.WearRunRepository
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import org.json.JSONObject
import android.content.Intent
import com.isixs.paceon.media.RunPhotoBridge
import com.isixs.paceon.preferences.OnboardingBridge
import com.isixs.paceon.audio.RunningAudioBridge
import com.isixs.paceon.health.HealthConnectBridge
import com.isixs.paceon.health.SamsungHealthBridge
import java.nio.charset.StandardCharsets

class MainActivity : FlutterActivity() {
    private var photos: RunPhotoBridge? = null
    private var onboarding: OnboardingBridge? = null
    private var audio: RunningAudioBridge? = null
    private var health: HealthConnectBridge? = null
    private var samsungHealth: SamsungHealthBridge? = null
    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        photos = RunPhotoBridge(this)
        onboarding = OnboardingBridge(this)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "com.isixs.paceon/api-configuration")
            .setMethodCallHandler { call, result ->
                if (call.method == "get") result.success(mapOf(
                    "apiBaseUrl" to BuildConfig.PACEON_API_BASE_URL,
                    "googleOAuthServerClientId" to BuildConfig.GOOGLE_OAUTH_SERVER_CLIENT_ID,
                )) else result.notImplemented()
            }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "com.isixs.paceon/onboarding")
            .setMethodCallHandler { call, result -> onboarding!!.handle(call, result) }
        audio = RunningAudioBridge(this)
        health = HealthConnectBridge(this)
        samsungHealth = SamsungHealthBridge(this)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "com.isixs.paceon/samsung-health")
            .setMethodCallHandler { call, result -> samsungHealth!!.handle(call, result) }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "com.isixs.paceon/health-connect")
            .setMethodCallHandler { call, result -> health!!.handle(call, result) }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "com.isixs.paceon/run-audio")
            .setMethodCallHandler { call, result -> audio!!.handle(call, result) }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "com.isixs.paceon/maps")
            .setMethodCallHandler { call, result ->
                if (call.method != "isConfigured") result.notImplemented()
                else {
                    @Suppress("DEPRECATION")
                    val key = packageManager.getApplicationInfo(packageName, android.content.pm.PackageManager.GET_META_DATA)
                        .metaData?.getString("com.google.android.geo.API_KEY").orEmpty()
                    result.success(key.isNotBlank() && key != "your_google_maps_api_key")
                }
            }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "com.isixs.paceon/run-photo")
            .setMethodCallHandler { call, result -> photos!!.handle(call, result) }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "com.isixs.paceon/running")
            .setMethodCallHandler { call, result ->
                if (call.method !in listOf("loadSession", "saveSession", "rawSession", "listSessions", "sessionById")) {
                    result.notImplemented()
                } else {
                    WearRunRepository.get(this).document(call.method, call.argument("json"), call.argument("sessionId")) { value, error ->
                        runOnUiThread {
                            if (error == null) result.success(value)
                            else result.error("STORAGE_FAILED", "러닝 기록을 저장하거나 읽지 못했습니다.", null)
                        }
                    }
                }
            }

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, WearSyncContract.METHOD_CHANNEL)
            .setMethodCallHandler(::handleWearMethod)
        EventChannel(flutterEngine.dartExecutor.binaryMessenger, WearSyncContract.EVENT_CHANNEL)
            .setStreamHandler(
                object : EventChannel.StreamHandler {
                    override fun onListen(arguments: Any?, events: EventChannel.EventSink) {
                        WearSyncEventBus.attach(events)
                    }

                    override fun onCancel(arguments: Any?) {
                        WearSyncEventBus.detach()
                    }
                },
            )
    }

    private fun handleWearMethod(
        call: MethodCall,
        result: MethodChannel.Result,
    ) {
        if (call.method == "isWatchConnected") {
            reachablePaceOnWatch()
                .addOnSuccessListener { result.success(it != null) }
                .addOnFailureListener { result.success(false) }
            return
        }
        if (call.method == "getConnectedWatch") {
            reachablePaceOnWatch()
                .addOnSuccessListener { node ->
                    result.success(
                        node?.let {
                            mapOf(
                                "id" to it.id,
                                "name" to it.displayName,
                                "isNearby" to it.isNearby,
                            )
                        },
                    )
                }.addOnFailureListener { result.success(null) }
            return
        }
        if (
            call.method == WearSyncContract.METHOD_GET_RUN_RESULT ||
                call.method == WearSyncContract.METHOD_GET_LATEST_RUN_RESULT
        ) {
            val sessionId =
                if (call.method == WearSyncContract.METHOD_GET_RUN_RESULT) {
                    call.argument<String>("sessionId")
                } else {
                    null
                }
            WearRunRepository.get(this).getRunResult(sessionId) { runResult ->
                runOnUiThread { result.success(runResult) }
            }
            return
        }

        val path =
            when (call.method) {
                WearSyncContract.METHOD_PREPARE -> {
                    WearSyncEventBus.clearLatestMetrics()
                    WearSyncContract.PATH_PREPARE
                }
                WearSyncContract.METHOD_CANCEL_START -> WearSyncContract.PATH_CANCEL_START
                WearSyncContract.METHOD_START -> {
                    WearSyncEventBus.clearLatestMetrics()
                    WearSyncContract.PATH_START
                }
                WearSyncContract.METHOD_PAUSE -> WearSyncContract.PATH_PAUSE
                WearSyncContract.METHOD_RESUME -> WearSyncContract.PATH_RESUME
                WearSyncContract.METHOD_END -> {
                    WearSyncEventBus.clearLatestMetrics()
                    WearSyncContract.PATH_END
                }
                else -> {
                    result.notImplemented()
                    return
                }
            }

        val payload = JSONObject(call.arguments as? Map<*, *> ?: emptyMap<Any, Any>())
        if (path == WearSyncContract.PATH_CANCEL_START) {
            persistStartCancellation(payload)
        }
        sendToWatch(path, payload, result)
    }

    override fun onDestroy() {
        health?.close()
        samsungHealth?.close()
        audio?.close()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (audio?.onPermissionResult(requestCode) == true) return
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    @Deprecated("Android activity result bridge for FlutterActivity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (health?.onResult(requestCode) == true) return
        if (photos?.onResult(requestCode, resultCode, data) == true) return
        super.onActivityResult(requestCode, resultCode, data)
    }

    private fun sendToWatch(
        path: String,
        payload: JSONObject,
        result: MethodChannel.Result,
    ) {
        reachablePaceOnWatch()
            .addOnSuccessListener { node ->
                if (node == null) {
                    result.error("WATCH_NOT_CONNECTED", "연결된 Wear OS 기기가 없습니다.", null)
                    return@addOnSuccessListener
                }

                Wearable.getMessageClient(this)
                    .sendMessage(
                        node.id,
                        path,
                        payload.toString().toByteArray(StandardCharsets.UTF_8),
                    ).addOnSuccessListener {
                        result.success(mapOf("nodeId" to node.id, "isNearby" to node.isNearby))
                    }.addOnFailureListener { throwable ->
                        result.error("MESSAGE_FAILED", throwable.message, null)
                    }
            }.addOnFailureListener { throwable ->
                result.error("NODE_LOOKUP_FAILED", throwable.message, null)
            }
    }

    private fun reachablePaceOnWatch() =
        Wearable.getCapabilityClient(this)
            .getCapability(
                WearSyncContract.CAPABILITY_RUN,
                com.google.android.gms.wearable.CapabilityClient.FILTER_REACHABLE,
            ).continueWith { task ->
                val nodes = task.result.nodes
                nodes.firstOrNull(Node::isNearby) ?: nodes.firstOrNull()
            }

    /** Keeps cancellation pending while the watch app is missing or updating. */
    private fun persistStartCancellation(payload: JSONObject) {
        val sessionId = payload.optString("sessionId")
        if (sessionId.isBlank()) return
        val request = PutDataMapRequest.create(WearSyncContract.PATH_CANCEL_START).apply {
            dataMap.putString("sessionId", sessionId)
            dataMap.putLong("requestedAtEpochMs", System.currentTimeMillis())
        }
        Wearable.getDataClient(this).putDataItem(request.asPutDataRequest().setUrgent())
    }
}
