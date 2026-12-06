package com.isixs.paceon.watch

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.isixs.paceon.watch.health.ExerciseSessionService
import com.isixs.paceon.watch.health.ExerciseSessionStatus
import com.isixs.paceon.watch.health.ExerciseSessionStore
import com.isixs.paceon.watch.health.collectAsStateWithDefault
import com.isixs.paceon.watch.health.toWearUiState
import com.isixs.paceon.watch.ui.PaceOnWearApp
import com.isixs.paceon.watch.ui.WearMetricPage
import com.isixs.paceon.watch.sync.WearDataLayerListenerService
import com.isixs.paceon.watch.sync.WearRunContract

class MainActivity : ComponentActivity() {
    private var pendingRemoteRun: RemoteRunRequest? = null
    private var runButtonTracking = false
    private var runButtonLongPressed = false
    private val runButtonHandler = Handler(Looper.getMainLooper())
    private val finishRunFromHardware =
        Runnable {
            logRunButton("hold timeout status=${ExerciseSessionStore.session.value.status}")
            if (!runButtonTracking || !ExerciseSessionStore.session.value.status.canEndFromHardware()) {
                return@Runnable
            }
            runButtonLongPressed = true
            window.decorView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            ExerciseSessionService.endRunning(this)
        }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasRequiredHealthPermissions()) {
                startPendingRemoteRunOrRestore()
            } else {
                pendingRemoteRun?.let {
                    com.isixs.paceon.watch.sync.WearDataLayerClient(this)
                        .sendState(it.sessionId, "error:" + getString(R.string.wear_error_activity_permission_request))
                }
                pendingRemoteRun = null
                ExerciseSessionService.restore(this)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            val session by ExerciseSessionStore.session.collectAsStateWithDefault()
            var page by remember { mutableStateOf(WearMetricPage.Character) }

            KeepScreenOn(
                enabled = session.status.keepsRunVisible(),
            )

            PaceOnWearApp(
                uiState = session.toWearUiState(page),
                onPauseRequested = { ExerciseSessionService.pause(this) },
                onResumeRequested = { ExerciseSessionService.resume(this) },
                onMetricPageRequested = { page = it },
            )
        }

        handleIntent(intent)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!event.keyCode.isRunControlButton()) return super.dispatchKeyEvent(event)

        logRunButton(
            "key=${event.keyCode} action=${event.action} repeat=${event.repeatCount} " +
                "cancelled=${event.isCanceled} status=${ExerciseSessionStore.session.value.status}",
        )

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount > 0) return runButtonTracking
                if (!ExerciseSessionStore.session.value.status.capturesHardwareControl()) {
                    return super.dispatchKeyEvent(event)
                }
                runButtonTracking = true
                runButtonLongPressed = false
                runButtonHandler.postDelayed(
                    finishRunFromHardware,
                    RUN_END_HOLD_MS,
                )
                return true
            }

            KeyEvent.ACTION_UP -> {
                if (!runButtonTracking) return super.dispatchKeyEvent(event)
                runButtonHandler.removeCallbacks(finishRunFromHardware)
                val wasLongPress = runButtonLongPressed
                runButtonTracking = false
                runButtonLongPressed = false
                if (!wasLongPress && !event.isCanceled) {
                    val action = ExerciseSessionStore.session.value.status.hardwareButtonTapAction()
                    logRunButton("tap action=$action")
                    when (action) {
                        HardwareRunAction.Pause -> ExerciseSessionService.pause(this)
                        HardwareRunAction.Resume -> ExerciseSessionService.resume(this)
                        null -> Unit
                    }
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun logRunButton(message: String) {
        Log.d(RUN_BUTTON_LOG_TAG, message)
    }

    override fun onDestroy() {
        runButtonHandler.removeCallbacks(finishRunFromHardware)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        pendingRemoteRun = intent.toRemoteRunRequest()
        // Opening the watch app alone does not request sensor access. The phone
        // presents disclosure/consent before issuing the signed prepare message.
        if (pendingRemoteRun == null || !requestHealthPermissions()) {
            startPendingRemoteRunOrRestore()
        }
    }

    private fun startPendingRemoteRunOrRestore() {
        val request = pendingRemoteRun
        pendingRemoteRun = null
        if (request == null) {
            // A normal launcher/notification intent can arrive while the service is
            // preparing or counting down. Restoring then asks Health Services whether
            // an exercise is active; before startExercise() the answer is "none", which
            // used to stop the service and abort an otherwise valid remote start.
            if (ExerciseSessionStore.session.value.status.shouldRequestRestore()) {
                ExerciseSessionService.restore(this)
            }
        } else if (!request.sessionAlreadyStarted) {
            if (getSharedPreferences("run-session", MODE_PRIVATE).getStringSet("cancelledStarts", emptySet())!!.contains(request.sessionId)) {
                com.isixs.paceon.watch.sync.WearDataLayerClient(this).sendState(request.sessionId, "cancelled")
                return
            }
            ExerciseSessionService.prepareRunning(
                context = this,
                sessionId = request.sessionId,
            )
        }
    }

    private fun requestHealthPermissions(): Boolean {
        val requested =
            buildList {
                add(Manifest.permission.ACTIVITY_RECOGNITION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(
                    if (Build.VERSION.SDK_INT >= 36) {
                        READ_HEART_RATE
                    } else {
                        Manifest.permission.BODY_SENSORS
                    },
                )
                if (Build.VERSION.SDK_INT >= 33) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        val missing = missingRunPermissions(requested) {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing)
            return true
        }
        return false
    }

    private fun hasRequiredHealthPermissions(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) ==
            PackageManager.PERMISSION_GRANTED

    private fun Intent?.toRemoteRunRequest(): RemoteRunRequest? {
        if (this?.action != WearDataLayerListenerService.ACTION_REMOTE_START) return null
        val sessionId = getStringExtra(WearRunContract.EXTRA_SESSION_ID) ?: return null
        if (sessionId != getSharedPreferences("run-session", MODE_PRIVATE).getString("pendingRemoteId", null)) return null
        return RemoteRunRequest(
            sessionId = sessionId,
            sessionAlreadyStarted =
                getBooleanExtra(WearRunContract.EXTRA_SESSION_ALREADY_STARTED, false),
        )
    }

    @Composable
    private fun KeepScreenOn(enabled: Boolean) {
        DisposableEffect(enabled) {
            if (enabled) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }

            onDispose {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    private companion object {
        const val READ_HEART_RATE = "android.permission.health.READ_HEART_RATE"
        const val RUN_BUTTON_LOG_TAG = "PaceOnRunButton"
    }

    private data class RemoteRunRequest(
        val sessionId: String,
        val sessionAlreadyStarted: Boolean,
    )
}

/** Android 12+ requires coarse and fine together, including precise upgrades. */
internal fun missingRunPermissions(requested: List<String>, isGranted: (String) -> Boolean): Array<String> {
    val missing = requested.filterNot(isGranted).toMutableSet()
    if (Manifest.permission.ACCESS_FINE_LOCATION in missing) {
        missing.add(Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    return missing.toTypedArray()
}

internal fun ExerciseSessionStatus.keepsRunVisible(): Boolean =
    when (this) {
        ExerciseSessionStatus.Countdown,
        ExerciseSessionStatus.Starting,
        ExerciseSessionStatus.Running,
        ExerciseSessionStatus.Pausing,
        ExerciseSessionStatus.Paused,
        ExerciseSessionStatus.Resuming,
        ExerciseSessionStatus.Ending,
        -> true

        ExerciseSessionStatus.Idle,
        ExerciseSessionStatus.Ended,
        ExerciseSessionStatus.Unsupported,
        ExerciseSessionStatus.BlockedByOtherApp,
        ExerciseSessionStatus.Error,
        -> false
    }

/** Only an untouched process needs to ask Health Services for persisted ownership. */
internal fun ExerciseSessionStatus.shouldRequestRestore(): Boolean =
    this == ExerciseSessionStatus.Idle
