package com.example.domain

import kotlin.math.roundToInt

object RaceTiming {
    const val MAX_SECONDS = 12 * 3600
    private val duration = Regex("([0-9]{1,2}):([0-5][0-9]):([0-5][0-9])")

    fun initialSeconds(defaultSeconds: Int, km: Double, paceSeconds: Int): Int =
        (if (defaultSeconds > 0) defaultSeconds else (km * paceSeconds).roundToInt())
            .coerceIn(1, MAX_SECONDS)

    fun parseSeconds(text: String): Int? {
        val (h, m, s) = duration.matchEntire(text)?.destructured ?: return null
        return (h.toInt() * 3600 + m.toInt() * 60 + s.toInt()).takeIf { it in 1..MAX_SECONDS }
    }

    fun manualObservationMillis(startMillis: Long?, elapsedSeconds: Int, nowMillis: Long): Long =
        startMillis?.takeIf { it > 0L }
            ?.let { (it + elapsedSeconds * 1000L).coerceAtMost(nowMillis) }
            ?: nowMillis

    // Never promote a target or a partial split to a result. Conflicting
    // reports at the line require the crew to check the split log.
    fun finishedSeconds(distanceKm: Double, confirmed: List<Pair<Double, Int>>): Int? =
        confirmed.filter { (distance, seconds) -> distance == distanceKm && seconds in 1..MAX_SECONDS }
            .map { it.second }.distinct().singleOrNull()
}
