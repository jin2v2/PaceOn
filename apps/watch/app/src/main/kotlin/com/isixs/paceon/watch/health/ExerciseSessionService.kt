package com.isixs.paceon.watch.health

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationCompat
import androidx.health.services.client.ExerciseClient
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.HealthServices
import androidx.health.services.client.endExercise
import androidx.health.services.client.getCapabilities
import androidx.health.services.client.getCurrentExerciseInfo
import androidx.health.services.client.pauseExercise
import androidx.health.services.client.resumeExercise
import androidx.health.services.client.startExercise
import androidx.health.services.client.prepareExercise
import androidx.health.services.client.data.WarmUpConfig
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.DeltaDataType
import androidx.health.services.client.data.ExerciseConfig
import androidx.health.services.client.data.ExerciseLapSummary
import androidx.health.services.client.data.ExerciseState
import androidx.health.services.client.data.ExerciseTrackedStatus
import androidx.health.services.client.data.ExerciseType
import androidx.health.services.client.data.ExerciseUpdate
import androidx.wear.ongoing.OngoingActivity
import com.isixs.paceon.watch.MainActivity
import com.isixs.paceon.watch.R
import com.isixs.paceon.watch.sync.WearDataLayerClient
import com.isixs.paceon.watch.sync.WearRunContract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import java.time.Duration
import java.time.Instant
import kotlin.math.roundToInt
import org.json.JSONObject

@SuppressLint("RestrictedApi")
class ExerciseSessionService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val movementDetector = MovementDetector()
    private val runningSpeedGuard = RunningSpeedGuard()
    private lateinit var exerciseClient: ExerciseClient
    private lateinit var dataLayerClient: WearDataLayerClient
    private var isForeground = false
    private var sessionId = "watch-${System.currentTimeMillis()}"
    private var metricSequence = 0L
    private var heartRateTotal = 0.0
    private var heartRateSampleCount = 0L
    private var bootEpochMs = System.currentTimeMillis() - SystemClock.elapsedRealtime()
    private val rawObservationBuilder = RawObservationBuilder()
    private var hasActive = false
    private var locationSupported: Boolean? = null
    private var locationRequested: Boolean? = null
    private val startGate = RunStartGate()
    private var preparedConfig: ExerciseConfig? = null
    private var startJob: Job? = null
    private var limitJob: Job? = null
    private var limitSeconds = 0L
    private var endInFlight = false

    private val updateCallback =
        object : ExerciseUpdateCallback {
            override fun onExerciseUpdateReceived(update: ExerciseUpdate) {
                processExerciseUpdate(update)
            }

            override fun onLapSummaryReceived(lapSummary: ExerciseLapSummary) = Unit

            override fun onAvailabilityChanged(
                dataType: DataType<*, *>,
                availability: Availability,
            ) = Unit

            override fun onRegistered() = Unit

            override fun onRegistrationFailed(throwable: Throwable) {
                publishError(getString(R.string.wear_error_sensor_callback), throwable)
            }
        }

    override fun onCreate() {
        super.onCreate()
        exerciseClient = HealthServices.getClient(this).exerciseClient
        dataLayerClient = WearDataLayerClient(this)
        val saved = getSharedPreferences("run-session", MODE_PRIVATE)
        sessionId = saved.getString("id", null) ?: sessionId
        metricSequence = saved.getLong("sequence", 0L)
        hasActive = saved.getBoolean("active", false)
        limitSeconds = saved.getLong("limitSeconds", 0L)
        if (saved.contains("locationSupported")) locationSupported = saved.getBoolean("locationSupported", false)
        if (saved.contains("locationRequested")) locationRequested = saved.getBoolean("locationRequested", false)
        exerciseClient.setUpdateCallback(updateCallback)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PREPARE -> {
                val requestedId = intent.getStringExtra(WearRunContract.EXTRA_SESSION_ID) ?: sessionId
                if (getSharedPreferences("run-session", MODE_PRIVATE).getStringSet("cancelledStarts", emptySet())!!.contains(requestedId)) {
                    dataLayerClient.sendState(requestedId, "cancelled")
                    return START_NOT_STICKY
                }
                if (startGate.preparedSessionId == requestedId) {
                    dataLayerClient.sendState(requestedId, if (startGate.ready) "prepared" else "preparing")
                    return START_STICKY
                }
                if (hasActive || ExerciseSessionStore.session.value.status in listOf(
                    ExerciseSessionStatus.Running, ExerciseSessionStatus.Paused, ExerciseSessionStatus.Starting,
                    ExerciseSessionStatus.Countdown, ExerciseSessionStatus.Pausing, ExerciseSessionStatus.Resuming,
                )) {
                    if (requestedId != sessionId) dataLayerClient.sendState(requestedId, "error:" + getString(R.string.wear_error_existing_run))
                    else dataLayerClient.sendState(sessionId, ExerciseSessionStore.session.value.status.name.lowercase())
                    return START_STICKY
                }
                limitJob?.cancel()
                limitSeconds = 0L
                endInFlight = false
                sessionId = requestedId
                startGate.clear()
                startGate.prepare(sessionId)
                preparedConfig = null
                ExerciseSessionStore.set(ExerciseSessionState(status = ExerciseSessionStatus.Starting))
                movementDetector.reset()
                runningSpeedGuard.reset()
                metricSequence = 0L
                heartRateTotal = 0.0
                heartRateSampleCount = 0L
                hasActive = false
                rawObservationBuilder.resetRoute()
                locationSupported = null
                locationRequested = null
                bootEpochMs = System.currentTimeMillis() - SystemClock.elapsedRealtime()
                getSharedPreferences("run-session", MODE_PRIVATE).edit().putString("id", sessionId)
                    .putLong("sequence", 0L).putBoolean("active", false).putLong("limitSeconds", 0L)
                    .remove("locationSupported").remove("locationRequested").apply()
                promoteToForeground()
                startJob = serviceScope.launch { prepareRunningExercise(startId) }
            }

            ACTION_START -> schedulePreparedExercise(intent, startId)
            ACTION_CANCEL_START -> serviceScope.launch {
                cancelPreparedExercise(intent.getStringExtra(WearRunContract.EXTRA_SESSION_ID) ?: return@launch, startId)
            }

            ACTION_PAUSE -> serviceScope.launch { pauseRunningExercise() }
            ACTION_RESUME -> serviceScope.launch { resumeRunningExercise() }
            ACTION_END -> serviceScope.launch { endRunningExercise(startId) }
            else -> serviceScope.launch { restoreExistingExercise(startId) }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        exerciseClient.clearUpdateCallbackAsync(updateCallback)
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun restoreExistingExercise(startId: Int) {
        runCatching { exerciseClient.getCurrentExerciseInfo() }
            .onSuccess { info ->
                when (info.exerciseTrackedStatus) {
                    ExerciseTrackedStatus.OWNED_EXERCISE_IN_PROGRESS -> promoteToForeground()
                    ExerciseTrackedStatus.OTHER_APP_IN_PROGRESS -> {
                        recoverMissingExerciseIfNeeded()
                        if (stopIfIdle(startId)) {
                            ExerciseSessionStore.set(
                                ExerciseSessionState(status = ExerciseSessionStatus.BlockedByOtherApp),
                            )
                        }
                    }

                    ExerciseTrackedStatus.NO_EXERCISE_IN_PROGRESS -> {
                        val recovered = recoverMissingExerciseIfNeeded()
                        if (stopIfIdle(startId)) {
                            if (!recovered) ExerciseSessionStore.set(ExerciseSessionState())
                        }
                    }
                }
            }.onFailure {
                if (stopIfIdle(startId)) {
                    publishError(getString(R.string.wear_error_restore_exercise), it)
                }
            }
    }

    private suspend fun prepareRunningExercise(startId: Int) {
        if (!hasActivityRecognitionPermission()) {
            publishError(getString(R.string.wear_error_activity_permission))
            stopIfIdle(startId)
            return
        }

        try {
            dataLayerClient.sendState(sessionId, "preparing")
            val current = withTimeout(15_000L) { exerciseClient.getCurrentExerciseInfo() }
            when (current.exerciseTrackedStatus) {
                ExerciseTrackedStatus.OTHER_APP_IN_PROGRESS -> {
                    ExerciseSessionStore.set(
                        ExerciseSessionState(status = ExerciseSessionStatus.BlockedByOtherApp),
                    )
                    dataLayerClient.sendState(sessionId, "error:" + getString(R.string.wear_error_other_exercise))
                    startGate.clear()
                    stopIfIdle(startId)
                    return
                }

                ExerciseTrackedStatus.OWNED_EXERCISE_IN_PROGRESS -> {
                    publishError(getString(R.string.wear_error_previous_run))
                    startGate.clear()
                    return
                }
                ExerciseTrackedStatus.NO_EXERCISE_IN_PROGRESS -> Unit
            }

            val capabilities = withTimeout(15_000L) { exerciseClient.getCapabilities() }
            if (ExerciseType.RUNNING !in capabilities.supportedExerciseTypes) {
                ExerciseSessionStore.set(
                    ExerciseSessionState(status = ExerciseSessionStatus.Unsupported),
                )
                dataLayerClient.sendState(sessionId, "error:" + getString(R.string.wear_error_unsupported))
                startGate.clear()
                stopIfIdle(startId)
                return
            }

            val runningCapabilities = capabilities.getExerciseTypeCapabilities(ExerciseType.RUNNING)
            val desiredDataTypes =
                buildSet {
                    add(DataType.DISTANCE_TOTAL)
                    add(DataType.PACE)
                    add(DataType.PACE_STATS)
                    add(DataType.SPEED)
                    add(DataType.SPEED_STATS)
                    add(DataType.STEPS_PER_MINUTE)
                    if (hasLocationPermission()) add(DataType.LOCATION)
                    if (hasHeartRatePermission()) {
                        add(DataType.HEART_RATE_BPM)
                        add(DataType.HEART_RATE_BPM_STATS)
                    }
                }
            val supportedDataTypes = desiredDataTypes.intersect(runningCapabilities.supportedDataTypes)
            locationSupported = DataType.LOCATION in runningCapabilities.supportedDataTypes
            locationRequested = DataType.LOCATION in supportedDataTypes
            getSharedPreferences("run-session", MODE_PRIVATE).edit()
                .putBoolean("locationSupported", locationSupported == true)
                .putBoolean("locationRequested", locationRequested == true).apply()

            preparedConfig = ExerciseConfig(
                    exerciseType = ExerciseType.RUNNING,
                    dataTypes = supportedDataTypes,
                    isAutoPauseAndResumeEnabled = false,
                    isGpsEnabled = hasLocationPermission(),
                )
            val warmUpTypes = buildSet<DeltaDataType<*, *>> {
                if (DataType.LOCATION in supportedDataTypes) add(DataType.LOCATION)
                if (DataType.HEART_RATE_BPM in supportedDataTypes) add(DataType.HEART_RATE_BPM)
            }
            if (warmUpTypes.isNotEmpty()) {
                withTimeout(15_000L) { exerciseClient.prepareExercise(WarmUpConfig(ExerciseType.RUNNING, warmUpTypes)) }
            }
            startGate.ready(sessionId)
            dataLayerClient.sendState(sessionId, "prepared")
            startJob = serviceScope.launch {
                delay(30_000L)
                if (startGate.scheduledAt == null && startGate.preparedSessionId == sessionId) {
                    cancelPreparedExercise(sessionId, startId)
                }
            }
        } catch (timeout: TimeoutCancellationException) {
            publishError(getString(R.string.wear_error_prepare_timeout), timeout)
            startGate.clear()
            if (preparedConfig != null) runCatching { exerciseClient.endExercise() }
            preparedConfig = null
            stopIfIdle(startId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            publishError(getString(R.string.wear_error_prepare_failed), throwable)
            startGate.clear()
            preparedConfig = null
            stopIfIdle(startId)
        }
    }

    private fun schedulePreparedExercise(intent: Intent, startId: Int) {
        val id = intent.getStringExtra(WearRunContract.EXTRA_SESSION_ID) ?: return
        val at = intent.getLongExtra(WearRunContract.EXTRA_START_AT_EPOCH_MS, 0L)
        if (hasActive || startGate.startIssued) {
            dataLayerClient.sendState(id, if (id == sessionId) ExerciseSessionStore.session.value.status.name.lowercase() else "error:" + getString(R.string.wear_error_existing_run))
            return
        }
        if (!startGate.schedule(id, at, System.currentTimeMillis()) || preparedConfig == null) {
            dataLayerClient.sendState(id, "error:" + getString(R.string.wear_error_start_sync))
            return
        }
        dataLayerClient.sendState(id, "scheduled:$at")
        if (ExerciseSessionStore.session.value.status == ExerciseSessionStatus.Countdown) return
        limitSeconds = intent.getLongExtra("limitSeconds", 0L).coerceAtLeast(0L)
        getSharedPreferences("run-session", MODE_PRIVATE).edit().putLong("limitSeconds", limitSeconds).apply()
        startJob?.cancel()
        startJob = serviceScope.launch {
            try {
                runCountdown(at)
                if (!startGate.issueStart(id, System.currentTimeMillis())) return@launch
                // Keep the countdown/GO display until ACTIVE; never return to a
                // preflight spinner after the countdown has completed.
                ExerciseSessionStore.update { it.copy(countdownSeconds = 0) }
                exerciseClient.startExercise(preparedConfig!!)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                publishError(getString(R.string.wear_error_start_failed), error)
                stopIfIdle(startId)
            }
        }
    }

    private suspend fun cancelPreparedExercise(id: String, startId: Int) {
        if (id != sessionId) {
            dataLayerClient.sendState(id, "cancelled")
            if (!hasActive && startGate.preparedSessionId == null) stopIfIdle(startId)
            return
        }
        if (hasActive || startGate.startIssued) {
            dataLayerClient.sendState(id, ExerciseSessionStore.session.value.status.name.lowercase())
            return
        }
        // Clear the gate before cancelling jobs/awaiting Health Services so late
        // messages cannot schedule an abandoned preparation.
        startGate.cancel(id)
        if (startJob != currentCoroutineContext()[Job]) startJob?.cancel()
        startJob = null
        if (preparedConfig != null) runCatching { exerciseClient.endExercise() }
        preparedConfig = null
        ExerciseSessionStore.set(ExerciseSessionState())
        dataLayerClient.sendState(id, "cancelled")
        stopIfIdle(startId)
    }

    private suspend fun pauseRunningExercise() {
        ExerciseSessionStore.update { it.copy(status = ExerciseSessionStatus.Pausing) }
        runCatching { exerciseClient.pauseExercise() }
            .onFailure { publishError(getString(R.string.wear_error_pause), it) }
    }

    private suspend fun resumeRunningExercise() {
        ExerciseSessionStore.update { it.copy(status = ExerciseSessionStatus.Resuming) }
        runCatching { exerciseClient.resumeExercise() }
            .onFailure { publishError(getString(R.string.wear_error_resume), it) }
    }

    private suspend fun endRunningExercise(startId: Int) {
        if (endInFlight) return
        if (!hasActive && !startGate.startIssued) {
            cancelPreparedExercise(sessionId, startId)
            return
        }
        endInFlight = true
        limitJob?.cancel()
        limitJob = null
        ExerciseSessionStore.update { it.copy(status = ExerciseSessionStatus.Ending) }
        runCatching { exerciseClient.endExercise() }
            .onFailure {
                val noExercise =
                    runCatching { exerciseClient.getCurrentExerciseInfo() }
                        .getOrNull()
                        ?.exerciseTrackedStatus == ExerciseTrackedStatus.NO_EXERCISE_IN_PROGRESS
                endInFlight = false
                if (!noExercise || !recoverMissingExerciseIfNeeded()) {
                    publishError(getString(R.string.wear_error_end), it)
                }
                stopIfIdle(startId)
            }
    }

    /**
     * Reconciles a process-persisted active flag with Health Services truth.
     * The phone turns this durable signal into a final copy of its last stored
     * sample, so an app update, reboot, or process loss cannot strand the UI in
     * the ending phase.
     */
    private fun recoverMissingExerciseIfNeeded(): Boolean {
        if (!hasActive) return false
        hasActive = false
        endInFlight = false
        limitJob?.cancel()
        limitJob = null
        getSharedPreferences("run-session", MODE_PRIVATE)
            .edit()
            .putBoolean("active", false)
            .remove("pendingRemoteId")
            .commit()
        // The process no longer owns final in-memory metrics, so showing a
        // zero-filled result would be misleading. The phone seals its durable
        // last sample; the watch returns to its phone-start-only ready screen.
        ExerciseSessionStore.set(ExerciseSessionState())
        dataLayerClient.sendState(sessionId, WearRunContract.STATE_RECOVERED_ENDED)
        return true
    }

    private fun processExerciseUpdate(update: ExerciseUpdate) {
        val healthState = update.exerciseStateInfo.state
        // Warm-up observations are not running samples or workout duration.
        if (!hasActive && healthState != ExerciseState.ACTIVE) return
        if (healthState == ExerciseState.ACTIVE) hasActive = true
        if (!hasActive && (healthState.isEnded || healthState.isEnding)) return
        val latestMetrics = update.latestMetrics
        val sessionStatus = healthState.toSessionStatus()
        val latestPace = latestMetrics.getData(DataType.PACE).lastOrNull()?.value
        val latestSpeed = latestMetrics.getData(DataType.SPEED).lastOrNull()?.value
        val latestCadence = latestMetrics.getData(DataType.STEPS_PER_MINUTE).lastOrNull()?.value
        val averagePace = latestMetrics.getData(DataType.PACE_STATS)?.average
        val averageSpeed = latestMetrics.getData(DataType.SPEED_STATS)?.average
        val averageHeartRate = latestMetrics.getData(DataType.HEART_RATE_BPM_STATS)?.average
        val heartRateSamples =
            latestMetrics
                .getData(DataType.HEART_RATE_BPM)
                .map { it.value }
                .filter { it.isFinite() && it > 0.0 }
        heartRateTotal += heartRateSamples.sum()
        heartRateSampleCount += heartRateSamples.size
        val sampledAverageHeartRate =
            if (heartRateSampleCount > 0L) heartRateTotal / heartRateSampleCount else null
        val activeDurationSeconds = update.activeDurationSecondsAt(Instant.now())
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val speedGuardResult =
            if (sessionStatus == ExerciseSessionStatus.Running) {
                runningSpeedGuard.update(
                    speedMetersPerSecond = latestSpeed,
                    nowMs = nowElapsedMs,
                )
            } else {
                runningSpeedGuard.reset()
                RunningSpeedGuardResult.withinLimit
            }
        val isMoving =
            if (sessionStatus == ExerciseSessionStatus.Running) {
                !speedGuardResult.overLimit &&
                    movementDetector.update(
                        speedMetersPerSecond = latestSpeed,
                        stepsPerMinute = latestCadence,
                        nowMs = nowElapsedMs,
                    )
            } else {
                movementDetector.reset()
                false
            }
        var currentMetrics = HealthMetrics()
        var stateChanged = false

        ExerciseSessionStore.update { previous ->
            val heartRate =
                latestMetrics.getData(DataType.HEART_RATE_BPM).lastOrNull()?.value
                    ?: previous.metrics.heartRateBpm
            val distance =
                latestMetrics.getData(DataType.DISTANCE_TOTAL)?.total
                    ?: previous.metrics.distanceMeters
            val speed = latestSpeed ?: previous.metrics.speedMetersPerSecond
            val pace = latestPace ?: previous.metrics.paceMillisPerKilometer
            val cadence = latestCadence ?: previous.metrics.stepsPerMinute

            currentMetrics =
                HealthMetrics(
                    heartRateBpm = heartRate?.roundToInt()?.toDouble(),
                    distanceMeters = distance,
                    speedMetersPerSecond = speed,
                    paceMillisPerKilometer = pace,
                    averageHeartRateBpm =
                        averageHeartRate
                            ?: sampledAverageHeartRate
                            ?: previous.metrics.averageHeartRateBpm,
                    averageSpeedMetersPerSecond =
                        averageSpeed ?: previous.metrics.averageSpeedMetersPerSecond,
                    averagePaceMillisPerKilometer =
                        averagePace ?: previous.metrics.averagePaceMillisPerKilometer,
                    stepsPerMinute = cadence,
                    activeDurationSeconds = activeDurationSeconds,
                    isMoving = isMoving,
                ).withDerivedAverages()
            stateChanged = previous.status != sessionStatus
            previous.copy(
                status = sessionStatus,
                countdownSeconds = null,
                metrics = currentMetrics,
                errorMessage = null,
            )
        }

        if (stateChanged) {
            dataLayerClient.sendState(sessionId, sessionStatus.name.lowercase())
        }

        publishMetrics(
            currentMetrics,
            isFinal = healthState.isEnded,
            raw = rawObservationBuilder.build(
                update = update,
                metrics = currentMetrics,
                bootEpochMs = bootEpochMs,
                locationCapture = LocationCaptureState(
                    permissionGranted = hasLocationPermission(),
                    locationEnabled = getSystemService(LocationManager::class.java).isLocationEnabled,
                    supported = locationSupported,
                    requested = locationRequested,
                ),
            ),
        )
        scheduleTimeLimit(sessionStatus, activeDurationSeconds)

        if (speedGuardResult.shouldPause) {
            serviceScope.launch {
                if (ExerciseSessionStore.session.value.status == ExerciseSessionStatus.Running) {
                    pauseRunningExercise()
                }
            }
        }

        if (healthState.isEnded) {
            hasActive = false
            getSharedPreferences("run-session", MODE_PRIVATE).edit().putBoolean("active", false).apply()
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
            stopSelf()
        }
    }

    private fun scheduleTimeLimit(status: ExerciseSessionStatus, activeSeconds: Long) {
        limitJob?.cancel()
        limitJob = null
        val remaining = remainingRunMillis(limitSeconds, activeSeconds, status == ExerciseSessionStatus.Running)
            ?: return
        if (endInFlight) return
        val expectedId = sessionId
        limitJob = serviceScope.launch {
            // Suspend before publishing this Job, even at the boundary.
            delay(maxOf(remaining, 1L))
            limitJob = null
            if (sessionId == expectedId && hasActive &&
                ExerciseSessionStore.session.value.status == ExerciseSessionStatus.Running) {
                endRunningExercise(0)
            }
        }
    }

    private suspend fun runCountdown(startAtEpochMs: Long) {
        var lastSecond: Int? = null
        while (true) {
            val remainingMs = startAtEpochMs - System.currentTimeMillis()
            if (remainingMs <= 0L) return

            val seconds = ((remainingMs + 999L) / 1_000L).toInt().coerceIn(1, 3)
            if (seconds != lastSecond) {
                ExerciseSessionStore.set(
                    ExerciseSessionState(
                        status = ExerciseSessionStatus.Countdown,
                        countdownSeconds = seconds,
                    ),
                )
                dataLayerClient.sendState(sessionId, "countdown:$seconds")
                lastSecond = seconds
            }
            delay(minOf(remainingMs, COUNTDOWN_POLL_MS))
        }
    }

    private fun publishMetrics(
        metrics: HealthMetrics,
        isFinal: Boolean,
        raw: JSONObject,
    ) {
        val measuredAtEpochMs = System.currentTimeMillis()
        val sequence = ++metricSequence
        getSharedPreferences("run-session", MODE_PRIVATE).edit().putLong("sequence", sequence)
            .putBoolean("active", hasActive).apply()

        dataLayerClient.sendMetrics(
            sessionId = sessionId,
            sequence = sequence,
            measuredAtEpochMs = measuredAtEpochMs,
            displayAtEpochMs = measuredAtEpochMs,
            metrics = metrics,
            isFinal = isFinal,
            raw = raw,
        )
    }

    private fun ExerciseState.toSessionStatus(): ExerciseSessionStatus =
        when {
            this == ExerciseState.PREPARING || this == ExerciseState.USER_STARTING ->
                ExerciseSessionStatus.Starting

            this == ExerciseState.USER_PAUSING || this == ExerciseState.AUTO_PAUSING ->
                ExerciseSessionStatus.Pausing

            isResuming -> ExerciseSessionStatus.Resuming
            isPaused -> ExerciseSessionStatus.Paused
            isEnding -> ExerciseSessionStatus.Ending
            isEnded -> ExerciseSessionStatus.Ended
            else -> ExerciseSessionStatus.Running
        }

    private fun ExerciseUpdate.activeDurationSecondsAt(now: Instant): Long {
        val previous = ExerciseSessionStore.session.value.metrics.activeDurationSeconds
        val checkpoint = activeDurationCheckpoint ?: return previous
        val state = exerciseStateInfo.state
        return activeRunDurationSeconds(
            checkpointTime = checkpoint.time,
            checkpointDuration = checkpoint.activeDuration,
            now = now,
            inactive = state.isPaused || state.isEnded,
            ending = state.isEnding,
            previousSeconds = previous,
        )
    }

    private fun promoteToForeground() {
        if (isForeground) return

        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                getString(R.string.exercise_notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        val contentIntent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val notificationBuilder =
            NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(getString(R.string.exercise_notification_title))
                .setContentText(getString(R.string.exercise_notification_text))
                .setContentIntent(contentIntent)
                .setCategory(NotificationCompat.CATEGORY_WORKOUT)
                .setOngoing(true)
        OngoingActivity.Builder(this, NOTIFICATION_ID, notificationBuilder)
            .setTouchIntent(contentIntent)
            .build()
            .apply(this)
        val notification = notificationBuilder.build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH or
                    (if (hasLocationPermission()) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0),
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        isForeground = true
    }

    private fun stopIfIdle(startId: Int): Boolean {
        if (!stopSelfResult(startId)) return false

        if (isForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        return true
    }

    private fun hasActivityRecognitionPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasHeartRatePermission(): Boolean {
        val permission =
            if (Build.VERSION.SDK_INT >= 36) {
                READ_HEART_RATE
            } else {
                Manifest.permission.BODY_SENSORS
            }
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun publishError(message: String, throwable: Throwable? = null) {
        dataLayerClient.sendState(sessionId, "error:$message")
        Log.e(TAG, message, throwable)
        ExerciseSessionStore.update {
            it.copy(status = ExerciseSessionStatus.Error, errorMessage = message)
        }
    }

    companion object {
        private const val TAG = "ExerciseSessionService"
        private const val NOTIFICATION_CHANNEL_ID = "paceon_exercise"
        private const val NOTIFICATION_ID = 1001
        private const val READ_HEART_RATE = "android.permission.health.READ_HEART_RATE"
        private const val ACTION_PREFIX = "com.isixs.paceon.watch.exercise."
        private const val ACTION_RESTORE = "${ACTION_PREFIX}RESTORE"
        private const val ACTION_START = "${ACTION_PREFIX}START"
        private const val ACTION_PREPARE = "${ACTION_PREFIX}PREPARE"
        private const val ACTION_CANCEL_START = "${ACTION_PREFIX}CANCEL_START"
        private const val ACTION_PAUSE = "${ACTION_PREFIX}PAUSE"
        private const val ACTION_RESUME = "${ACTION_PREFIX}RESUME"
        private const val ACTION_END = "${ACTION_PREFIX}END"
        private const val COUNTDOWN_POLL_MS = 100L

        fun restore(context: Context) = send(context, ACTION_RESTORE)

        fun prepareRunning(
            context: Context,
            sessionId: String = "watch-${System.currentTimeMillis()}",
        ) {
            val intent =
                Intent(context, ExerciseSessionService::class.java)
                    .setAction(ACTION_PREPARE)
                    .putExtra(WearRunContract.EXTRA_SESSION_ID, sessionId)
            ContextCompat.startForegroundService(context, intent)
        }

        fun scheduleRunning(context: Context, sessionId: String, startAtEpochMs: Long, limitSeconds: Long = 0L) {
            context.startService(Intent(context, ExerciseSessionService::class.java).setAction(ACTION_START)
                .putExtra(WearRunContract.EXTRA_SESSION_ID, sessionId)
                .putExtra(WearRunContract.EXTRA_START_AT_EPOCH_MS, startAtEpochMs)
                .putExtra("limitSeconds", limitSeconds))
        }

        fun cancelStart(context: Context, sessionId: String) {
            context.startService(Intent(context, ExerciseSessionService::class.java).setAction(ACTION_CANCEL_START)
                .putExtra(WearRunContract.EXTRA_SESSION_ID, sessionId))
        }

        fun pause(context: Context) = send(context, ACTION_PAUSE)

        fun resume(context: Context) = send(context, ACTION_RESUME)

        fun endRunning(context: Context) = send(context, ACTION_END)

        private fun send(context: Context, action: String) {
            context.startService(Intent(context, ExerciseSessionService::class.java).setAction(action))
        }
    }
}
