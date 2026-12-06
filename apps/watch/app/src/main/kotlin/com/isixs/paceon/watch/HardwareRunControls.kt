package com.isixs.paceon.watch

import android.view.KeyEvent
import com.isixs.paceon.watch.health.ExerciseSessionStatus

internal enum class HardwareRunAction {
    Pause,
    Resume,
}

internal fun ExerciseSessionStatus.capturesHardwareControl(): Boolean =
    this == ExerciseSessionStatus.Running ||
        this == ExerciseSessionStatus.Pausing ||
        this == ExerciseSessionStatus.Paused ||
        this == ExerciseSessionStatus.Resuming ||
        this == ExerciseSessionStatus.Ending

internal fun ExerciseSessionStatus.canEndFromHardware(): Boolean =
    this == ExerciseSessionStatus.Running ||
        this == ExerciseSessionStatus.Pausing ||
        this == ExerciseSessionStatus.Paused ||
        this == ExerciseSessionStatus.Resuming

internal fun ExerciseSessionStatus.hardwareButtonTapAction(): HardwareRunAction? =
    when (this) {
        ExerciseSessionStatus.Running -> HardwareRunAction.Pause
        ExerciseSessionStatus.Paused -> HardwareRunAction.Resume
        else -> null
    }

internal fun Int.isRunControlButton(): Boolean =
    this == KeyEvent.KEYCODE_BACK ||
        this == KeyEvent.KEYCODE_APP_SWITCH ||
        this == KeyEvent.KEYCODE_STEM_PRIMARY ||
        this == KeyEvent.KEYCODE_STEM_1

internal const val RUN_END_HOLD_MS = 1_200L
