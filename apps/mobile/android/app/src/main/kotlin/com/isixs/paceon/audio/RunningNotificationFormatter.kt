package com.isixs.paceon.audio

import java.util.Locale
import kotlin.math.roundToInt

internal data class RunningNotificationText(
    val elapsed: String,
    val summary: String,
    val criticalText: String,
)

/** Formats the three glanceable metrics used by the live workout notification. */
internal object RunningNotificationFormatter {
    fun from(event: Map<String, Any?>): RunningNotificationText {
        val seconds = (event["activeDurationSeconds"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
        val distance = (event["distanceMeters"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val heartRate = (event["heartRateBpm"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0.0 }
        val heartRateText = heartRate?.roundToInt()?.let { "$it bpm" } ?: "측정 중"
        val elapsedText = elapsed(seconds)
        val summary = "${distance(distance)}  ·  심박 $heartRateText"
        return RunningNotificationText(elapsedText, summary, elapsedText)
    }

    fun elapsed(totalSeconds: Long): String {
        val safe = totalSeconds.coerceAtLeast(0L)
        val hours = safe / 3600
        val minutes = (safe % 3600) / 60
        val seconds = safe % 60
        return if (hours > 0) {
            String.format(Locale.KOREA, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.KOREA, "%02d:%02d", minutes, seconds)
        }
    }

    fun distance(meters: Double): String {
        val safe = meters.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        return String.format(Locale.KOREA, "%.2f km", safe / 1000.0)
    }

    fun pace(millisPerKilometer: Double?): String {
        val totalSeconds = millisPerKilometer
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?.div(1000.0)
            ?.roundToInt()
            ?: return "--:-- /km"
        return String.format(
            Locale.KOREA,
            "%d:%02d /km",
            totalSeconds / 60,
            totalSeconds % 60,
        )
    }
}
