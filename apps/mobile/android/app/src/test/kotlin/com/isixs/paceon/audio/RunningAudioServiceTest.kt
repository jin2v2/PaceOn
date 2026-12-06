package com.isixs.paceon.audio

import android.content.Intent
import android.os.Looper
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class RunningAudioServiceTest {
    // Exercise command/event lifetime without creating notification or voice assets.
    private fun service() = Robolectric.buildService(RunningAudioService::class.java).get()
    private fun begin(service: RunningAudioService, id: String = "run") {
        service.onStartCommand(Intent().putExtra("sessionId", id), 0, 1)
    }
    private fun advance(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))
    private fun notificationPending(service: RunningAudioService): Boolean {
        val field = RunningAudioService::class.java.getDeclaredField("notificationUpdatePending")
        field.isAccessible = true
        return field.getBoolean(service)
    }
    private fun metric(id: String = "run") = mapOf<String, Any?>(
        "sessionId" to id,
        "sequence" to 1L,
        "measuredAtEpochMs" to System.currentTimeMillis(),
        "exerciseState" to "PREPARING",
        "distanceMeters" to 10.0,
        "activeDurationSeconds" to 1L,
    )

    @Test fun repeatedBeginRenewsTheStartupDeadline() {
        val service = service()
        begin(service)
        advance(119)
        begin(service)
        advance(2)
        assertFalse(shadowOf(service).isStoppedBySelf)
        advance(118)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test fun staleActivePreventsTimeoutEvenWhenNoCueWasPlayed() {
        val service = service()
        begin(service)
        service.event(mapOf("sessionId" to "run", "sequence" to 1L,
            "measuredAtEpochMs" to System.currentTimeMillis() - 60_000, "exerciseState" to "ACTIVE"))
        begin(service)
        advance(121)
        assertFalse(shadowOf(service).isStoppedBySelf)
    }

    @Test fun runningAckPreventsTimeoutBeforeMetricsArrive() {
        val service = service()
        begin(service)
        service.event(mapOf("sessionId" to "run", "type" to "state", "state" to "running"))
        advance(121)
        assertFalse(shadowOf(service).isStoppedBySelf)
    }

    @Test fun stopNotificationActionStopsTheVoiceService() {
        val service = service()

        service.onStartCommand(Intent().setAction(RunningAudioService.ACTION_STOP_VOICE), 0, 1)

        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test fun anotherSessionsActivityCannotKeepAnAbandonedPreparationAlive() {
        val service = service()
        begin(service)
        service.event(mapOf("sessionId" to "other", "type" to "state", "state" to "running"))
        advance(121)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test fun cancelledRunClearsAQueuedNotificationUpdateBeforeStopping() {
        val service = service()
        begin(service)
        service.event(metric())
        assertTrue(notificationPending(service))

        service.event(mapOf("sessionId" to "run", "type" to "state", "state" to "cancelled"))

        assertFalse(notificationPending(service))
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test fun destroyClearsAQueuedNotificationUpdate() {
        val service = service()
        begin(service)
        service.event(metric())
        assertTrue(notificationPending(service))

        service.onDestroy()

        assertFalse(notificationPending(service))
    }
}
