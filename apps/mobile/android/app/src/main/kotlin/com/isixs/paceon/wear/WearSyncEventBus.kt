package com.isixs.paceon.wear

import android.os.Handler
import android.os.Looper
import io.flutter.plugin.common.EventChannel

object WearSyncEventBus {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val metricsLock = Any()
    private var sink: EventChannel.EventSink? = null
    private var latestMetrics: Map<String, Any?>? = null
    private var latestState: Map<String, Any?>? = null

    fun attach(eventSink: EventChannel.EventSink) {
        sink = eventSink
        synchronized(metricsLock) { latestState }?.let(eventSink::success)
        synchronized(metricsLock) { latestMetrics }?.let(eventSink::success)
    }

    fun detach() {
        sink = null
    }

    fun emit(event: Map<String, Any?>) {
        if (event["type"] == "metrics") {
            synchronized(metricsLock) { latestMetrics = event }
        } else if (event["type"] == "state") {
            synchronized(metricsLock) { latestState = event }
        }
        mainHandler.post { sink?.success(event) }
    }

    fun clearLatestMetrics() {
        synchronized(metricsLock) {
            latestMetrics = null
            latestState = null
        }
    }
}
