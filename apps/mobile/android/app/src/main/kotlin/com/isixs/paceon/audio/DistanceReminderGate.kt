package com.isixs.paceon.audio

import kotlin.math.floor
import kotlin.math.roundToInt

data class DistanceReminder(val index: Int, val distanceMeters: Int, val paceSeconds: Int?, val heartRateBpm: Int? = null)

/** Display/audio estimates only: does not alter sensor packets or model splits. */
class DistanceReminderGate(private val intervalMeters: Int) {
    private var sequence = -1L
    private var previousMeters = 0.0
    private var previousSeconds = 0.0
    private var boundarySeconds = 0.0
    private var boundaryIndex = 0
    private var initialized = false
    private var heartRateSum = 0.0
    private var heartRateCount = 0

    fun observe(sequence: Long, meters: Double, seconds: Long, active: Boolean, fresh: Boolean,
        heartRateBpm: Double? = null): DistanceReminder? {
        if (intervalMeters <= 0 || sequence <= this.sequence || !meters.isFinite() || meters < 0 || seconds < 0) return null
        this.sequence = sequence
        if (meters < previousMeters || seconds < previousSeconds) return null
        val index = floor(meters / intervalMeters).toInt()
        // An initial observation far into an existing run never replays history.
        if (!initialized && index > 0 || !active || !fresh) {
            if (!initialized || index != boundaryIndex || !fresh) {
                boundarySeconds = Double.NaN
                heartRateSum = 0.0
                heartRateCount = 0
            }
            initialized = true
            previousMeters = meters
            previousSeconds = seconds.toDouble()
            boundaryIndex = index
            return null
        }
        initialized = true
        if (heartRateBpm != null && heartRateBpm.isFinite() && heartRateBpm in 40.0..220.0) {
            heartRateSum += heartRateBpm
            heartRateCount++
        }
        var reminder: DistanceReminder? = null
        if (index > boundaryIndex && meters > previousMeters) {
            val crossedAt = previousSeconds + (seconds - previousSeconds) *
                (index * intervalMeters - previousMeters) / (meters - previousMeters)
            val contiguous = index == boundaryIndex + 1 && seconds - previousSeconds <= 15 && boundarySeconds.isFinite()
            val pace = if (contiguous) ((crossedAt - boundarySeconds) * 1000 / intervalMeters).roundToInt() else null
            val averageHeartRate = if (index == boundaryIndex + 1 && heartRateCount > 0)
                (heartRateSum / heartRateCount).roundToInt() else null
            reminder = DistanceReminder(index, index * intervalMeters, pace, averageHeartRate)
            boundaryIndex = index
            boundarySeconds = crossedAt
            heartRateSum = 0.0
            heartRateCount = 0
        }
        previousMeters = meters
        previousSeconds = seconds.toDouble()
        return reminder
    }
}
