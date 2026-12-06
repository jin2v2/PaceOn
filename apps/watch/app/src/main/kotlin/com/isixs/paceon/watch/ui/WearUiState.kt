package com.isixs.paceon.watch.ui

enum class WearMetricPage {
    Character,
    HeartRate,
    Distance,
    Pace,
    ;

    fun next(): WearMetricPage = entries[(ordinal + 1) % entries.size]
}

enum class WearRunMode {
    Running,
    Paused,
}

data class WearMetrics(
    val heartRateBpm: Int? = null,
    val distanceKm: Double = 0.0,
    val pace: String = "—",
    val stepsPerMinute: Long? = null,
    val activeDurationSeconds: Long = 0L,
    val isMoving: Boolean = false,
)

data class WearRunResult(
    val averagePace: String = "—",
    val distanceKm: Double = 0.0,
    val averageSpeedKilometersPerHour: Double? = null,
    val averageHeartRateBpm: Int? = null,
)

sealed interface WearUiState {
    data object Ready : WearUiState

    data object ExerciseBlocked : WearUiState

    data object Syncing : WearUiState

    data class Countdown(val seconds: Int) : WearUiState {
        init {
            require(seconds in 0..3) { "Countdown must be between 0 and 3." }
        }
    }

    data object Disconnected : WearUiState

    data class Completed(
        val result: WearRunResult,
    ) : WearUiState

    data object PausePending : WearUiState

    data object ResumePending : WearUiState

    data object EndPending : WearUiState

    data class Live(
        val mode: WearRunMode = WearRunMode.Running,
        val page: WearMetricPage = WearMetricPage.Character,
        val metrics: WearMetrics = WearMetrics(),
    ) : WearUiState
}
