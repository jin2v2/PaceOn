package com.isixs.paceon.watch.health

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import com.isixs.paceon.watch.ui.WearMetricPage
import com.isixs.paceon.watch.ui.WearMetrics
import com.isixs.paceon.watch.ui.WearRunResult
import com.isixs.paceon.watch.ui.WearRunMode
import com.isixs.paceon.watch.ui.WearUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

enum class ExerciseSessionStatus {
    Idle,
    Countdown,
    Starting,
    Running,
    Pausing,
    Paused,
    Resuming,
    Ending,
    Ended,
    Unsupported,
    BlockedByOtherApp,
    Error,
}

data class HealthMetrics(
    val heartRateBpm: Double? = null,
    val distanceMeters: Double = 0.0,
    val speedMetersPerSecond: Double? = null,
    val paceMillisPerKilometer: Double? = null,
    val averageHeartRateBpm: Double? = null,
    val averageSpeedMetersPerSecond: Double? = null,
    val averagePaceMillisPerKilometer: Double? = null,
    val stepsPerMinute: Long? = null,
    val activeDurationSeconds: Long = 0L,
    val isMoving: Boolean = false,
) {
    fun withDerivedAverages(): HealthMetrics {
        val validDistance = distanceMeters.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val derivedSpeed =
            if (validDistance > 0.0 && activeDurationSeconds > 0L) {
                validDistance / activeDurationSeconds
            } else {
                null
            }
        val derivedPace =
            derivedSpeed
                ?.takeIf { it.isFinite() && it > 0.0 }
                ?.let { MILLIS_PER_KILOMETER / it }

        return copy(
            heartRateBpm = heartRateBpm.validPositiveOrNull(),
            distanceMeters = validDistance,
            speedMetersPerSecond = speedMetersPerSecond.validNonNegativeOrNull(),
            paceMillisPerKilometer = paceMillisPerKilometer.validNonNegativeOrNull(),
            averageHeartRateBpm = averageHeartRateBpm.validPositiveOrNull(),
            averageSpeedMetersPerSecond =
                averageSpeedMetersPerSecond.validPositiveOrNull() ?: derivedSpeed,
            averagePaceMillisPerKilometer =
                averagePaceMillisPerKilometer.validPositiveOrNull() ?: derivedPace,
            stepsPerMinute = stepsPerMinute?.takeIf { it >= 0L },
            activeDurationSeconds = activeDurationSeconds.coerceAtLeast(0L),
        )
    }
}

private fun Double?.validPositiveOrNull(): Double? =
    this?.takeIf { it.isFinite() && it > 0.0 }

private fun Double?.validNonNegativeOrNull(): Double? =
    this?.takeIf { it.isFinite() && it >= 0.0 }

data class ExerciseSessionState(
    val status: ExerciseSessionStatus = ExerciseSessionStatus.Idle,
    val countdownSeconds: Int? = null,
    val metrics: HealthMetrics = HealthMetrics(),
    val errorMessage: String? = null,
)

object ExerciseSessionStore {
    private val mutableSession = MutableStateFlow(ExerciseSessionState())
    val session: StateFlow<ExerciseSessionState> = mutableSession.asStateFlow()

    internal fun update(transform: (ExerciseSessionState) -> ExerciseSessionState) {
        mutableSession.value = transform(mutableSession.value)
    }

    internal fun set(value: ExerciseSessionState) {
        mutableSession.value = value
    }
}

@Composable
fun StateFlow<ExerciseSessionState>.collectAsStateWithDefault(): State<ExerciseSessionState> =
    collectAsState()

fun ExerciseSessionState.toWearUiState(page: WearMetricPage): WearUiState =
    when (status) {
        ExerciseSessionStatus.Countdown -> WearUiState.Countdown(countdownSeconds ?: 1)
        ExerciseSessionStatus.Starting -> WearUiState.Syncing
        ExerciseSessionStatus.BlockedByOtherApp -> WearUiState.ExerciseBlocked
        ExerciseSessionStatus.Pausing -> WearUiState.PausePending
        ExerciseSessionStatus.Resuming -> WearUiState.ResumePending
        ExerciseSessionStatus.Ending -> WearUiState.EndPending
        ExerciseSessionStatus.Ended ->
            WearUiState.Completed(
                result =
                    WearRunResult(
                        averagePace = formatPaceMillis(metrics.averagePaceMillisPerKilometer),
                        distanceKm = metrics.distanceMeters / METERS_PER_KILOMETER,
                        averageSpeedKilometersPerHour =
                            metrics.averageSpeedMetersPerSecond?.times(
                                KILOMETERS_PER_HOUR_PER_METER_PER_SECOND,
                            ),
                        averageHeartRateBpm = metrics.averageHeartRateBpm?.roundToInt(),
                    ),
            )
        ExerciseSessionStatus.Running,
        ExerciseSessionStatus.Paused,
        ->
            WearUiState.Live(
                mode =
                    if (status == ExerciseSessionStatus.Paused) {
                        WearRunMode.Paused
                    } else {
                        WearRunMode.Running
                    },
                page = page,
                metrics =
                    WearMetrics(
                        heartRateBpm = metrics.heartRateBpm?.toInt(),
                        distanceKm = metrics.distanceMeters / METERS_PER_KILOMETER,
                        pace = formatPaceMillis(metrics.paceMillisPerKilometer),
                        stepsPerMinute = metrics.stepsPerMinute,
                        activeDurationSeconds = metrics.activeDurationSeconds,
                        isMoving = metrics.isMoving,
                    ),
            )

        ExerciseSessionStatus.Idle,
        ExerciseSessionStatus.Unsupported,
        ExerciseSessionStatus.Error,
        -> WearUiState.Ready
    }

internal fun formatPaceMillis(paceMillisPerKilometer: Double?): String {
    if (
        paceMillisPerKilometer == null ||
            !paceMillisPerKilometer.isFinite() ||
            paceMillisPerKilometer <= 0.0
    ) {
        return "—"
    }

    val totalSeconds =
        (paceMillisPerKilometer / MILLIS_PER_SECOND)
            .toInt()
            .coerceAtMost(99 * 60 + 59)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d′%02d″".format(minutes, seconds)
}

private const val METERS_PER_KILOMETER = 1_000.0
private const val MILLIS_PER_SECOND = 1_000.0
private const val MILLIS_PER_KILOMETER = 1_000_000.0
private const val KILOMETERS_PER_HOUR_PER_METER_PER_SECOND = 3.6
