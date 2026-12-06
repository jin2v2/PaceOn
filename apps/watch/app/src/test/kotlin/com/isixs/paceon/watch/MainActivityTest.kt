package com.isixs.paceon.watch

import android.Manifest
import android.view.KeyEvent
import com.isixs.paceon.watch.health.ExerciseSessionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MainActivityTest {
    @Test
    fun `precise upgrade requests coarse again even when already granted`() {
        val permissions = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val missing = missingRunPermissions(permissions) { it == Manifest.permission.ACCESS_COARSE_LOCATION }
        assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in missing)
        assertTrue(Manifest.permission.ACCESS_COARSE_LOCATION in missing)
    }

    @Test
    fun `granted location is not requested again`() {
        val permissions = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        assertTrue(missingRunPermissions(permissions) { true }.isEmpty())
    }

    @Test
    fun `screen remains visible for the complete active session`() {
        assertTrue(ExerciseSessionStatus.Countdown.keepsRunVisible())
        assertTrue(ExerciseSessionStatus.Starting.keepsRunVisible())
        assertTrue(ExerciseSessionStatus.Running.keepsRunVisible())
        assertTrue(ExerciseSessionStatus.Pausing.keepsRunVisible())
        assertTrue(ExerciseSessionStatus.Paused.keepsRunVisible())
        assertTrue(ExerciseSessionStatus.Resuming.keepsRunVisible())
        assertTrue(ExerciseSessionStatus.Ending.keepsRunVisible())
    }

    @Test
    fun `screen can sleep when there is no active session`() {
        assertFalse(ExerciseSessionStatus.Idle.keepsRunVisible())
        assertFalse(ExerciseSessionStatus.Ended.keepsRunVisible())
        assertFalse(ExerciseSessionStatus.Error.keepsRunVisible())
    }

    @Test
    fun `ordinary reopen cannot interrupt preparation or an active run`() {
        assertTrue(ExerciseSessionStatus.Idle.shouldRequestRestore())
        assertFalse(ExerciseSessionStatus.Starting.shouldRequestRestore())
        assertFalse(ExerciseSessionStatus.Countdown.shouldRequestRestore())
        assertFalse(ExerciseSessionStatus.Running.shouldRequestRestore())
        assertFalse(ExerciseSessionStatus.Paused.shouldRequestRestore())
        assertFalse(ExerciseSessionStatus.Ended.shouldRequestRestore())
        assertFalse(ExerciseSessionStatus.Error.shouldRequestRestore())
    }

    @Test
    fun `bottom back and stem buttons are recognized as run controls`() {
        assertTrue(KeyEvent.KEYCODE_BACK.isRunControlButton())
        assertTrue(KeyEvent.KEYCODE_APP_SWITCH.isRunControlButton())
        assertTrue(KeyEvent.KEYCODE_STEM_PRIMARY.isRunControlButton())
        assertTrue(KeyEvent.KEYCODE_STEM_1.isRunControlButton())
        assertFalse(KeyEvent.KEYCODE_HOME.isRunControlButton())
        assertTrue(RUN_END_HOLD_MS >= 1_000L)
    }

    @Test
    fun `short hardware press toggles only a confirmed running state`() {
        assertTrue(ExerciseSessionStatus.Running.capturesHardwareControl())
        assertTrue(ExerciseSessionStatus.Running.canEndFromHardware())
        assertEquals(
            HardwareRunAction.Pause,
            ExerciseSessionStatus.Running.hardwareButtonTapAction(),
        )
        assertTrue(ExerciseSessionStatus.Paused.capturesHardwareControl())
        assertTrue(ExerciseSessionStatus.Paused.canEndFromHardware())
        assertEquals(
            HardwareRunAction.Resume,
            ExerciseSessionStatus.Paused.hardwareButtonTapAction(),
        )
        assertTrue(ExerciseSessionStatus.Pausing.capturesHardwareControl())
        assertTrue(ExerciseSessionStatus.Pausing.canEndFromHardware())
        assertNull(ExerciseSessionStatus.Pausing.hardwareButtonTapAction())
        assertTrue(ExerciseSessionStatus.Resuming.capturesHardwareControl())
        assertTrue(ExerciseSessionStatus.Resuming.canEndFromHardware())
        assertNull(ExerciseSessionStatus.Resuming.hardwareButtonTapAction())
        assertTrue(ExerciseSessionStatus.Ending.capturesHardwareControl())
        assertFalse(ExerciseSessionStatus.Ending.canEndFromHardware())
        assertNull(ExerciseSessionStatus.Ending.hardwareButtonTapAction())
        assertFalse(ExerciseSessionStatus.Idle.capturesHardwareControl())
        assertFalse(ExerciseSessionStatus.Idle.canEndFromHardware())
        assertNull(ExerciseSessionStatus.Idle.hardwareButtonTapAction())
    }
}
