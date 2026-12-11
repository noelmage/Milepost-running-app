package com.example.domain

import kotlin.math.roundToInt

sealed interface FinishTimePaceResult {
    data class Valid(
        val paceSecPerKm: Int,
        val durationSeconds: Int,
        val finishEpochMillis: Long,
        val crossesMidnight: Boolean
    ) : FinishTimePaceResult

    data class Invalid(val message: String) : FinishTimePaceResult
}

object PaceGoalCalculator {

    const val MIN_PACE_SEC_PER_KM = 150
    const val MAX_PACE_SEC_PER_KM = 900

    /**
     * Computes target pace (seconds/km) from wave start clock time, expected finish clock time,
     * and course total distance. Supports overnight races when finish rolls cleanly past midnight
     * within the valid pace window, and rejects invalid earlier finish times on daytime races.
     */
    fun computePaceFromStartAndFinish(
        startEpochMillis: Long,
        startHour: Int,
        startMinute: Int,
        finishHour: Int,
        finishMinute: Int,
        totalDistanceKm: Double
    ): FinishTimePaceResult {
        if (totalDistanceKm <= 0.1) {
            return FinishTimePaceResult.Invalid("Course distance must be greater than zero.")
        }

        val startTotalMins = startHour.coerceIn(0, 23) * 60 + startMinute.coerceIn(0, 59)
        val finishTotalMins = finishHour.coerceIn(0, 23) * 60 + finishMinute.coerceIn(0, 59)
        val rawDiffMins = finishTotalMins - startTotalMins

        val durationMins: Int
        val crossesMidnight: Boolean
        if (rawDiffMins > 0) {
            durationMins = rawDiffMins
            crossesMidnight = false
        } else {
            val rolloverMins = rawDiffMins + 24 * 60
            val rolloverPace = ((rolloverMins * 60.0) / totalDistanceKm).roundToInt()
            if (rolloverMins > 0 && rolloverPace in MIN_PACE_SEC_PER_KM..MAX_PACE_SEC_PER_KM) {
                durationMins = rolloverMins
                crossesMidnight = true
            } else {
                return FinishTimePaceResult.Invalid(
                    "Expected finish time must be after the wave start time."
                )
            }
        }

        val durationSeconds = durationMins * 60
        val paceSecPerKm = (durationSeconds.toDouble() / totalDistanceKm).roundToInt()
        if (paceSecPerKm < MIN_PACE_SEC_PER_KM) {
            return FinishTimePaceResult.Invalid(
                "Finish time is too fast for this course (faster than 2:30/km)."
            )
        }
        if (paceSecPerKm > MAX_PACE_SEC_PER_KM) {
            return FinishTimePaceResult.Invalid(
                "Finish time exceeds the supported pace range (slower than 15:00/km)."
            )
        }

        return FinishTimePaceResult.Valid(
            paceSecPerKm = paceSecPerKm,
            durationSeconds = durationSeconds,
            finishEpochMillis = startEpochMillis + durationSeconds * 1000L,
            crossesMidnight = crossesMidnight
        )
    }

    /**
     * Returns (hour24, minute) for the projected finish clock time given wave start clock time
     * and projected finish duration in seconds.
     */
    fun projectedFinishClockTime(
        startHour: Int,
        startMinute: Int,
        projectedDurationSeconds: Int
    ): Pair<Int, Int> {
        val addMinutes = (projectedDurationSeconds / 60.0).roundToInt().coerceAtLeast(1)
        val total = (startHour.coerceIn(0, 23) * 60 + startMinute.coerceIn(0, 59) + addMinutes) % (24 * 60)
        return (total / 60) to (total % 60)
    }
}
