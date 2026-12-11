package com.example.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaceGoalCalculatorTest {

    @Test
    fun calculatesMarathonPaceFromStartAndFinishTimes() {
        val startEpoch = 1_776_693_600_000L
        // 8:00 AM to 11:30 AM = 3:30:00 (12,600s) over 42.195 km -> 299 sec/km
        val result = PaceGoalCalculator.computePaceFromStartAndFinish(
            startEpochMillis = startEpoch,
            startHour = 8,
            startMinute = 0,
            finishHour = 11,
            finishMinute = 30,
            totalDistanceKm = 42.195
        )
        assertTrue(result is FinishTimePaceResult.Valid)
        val valid = result as FinishTimePaceResult.Valid
        assertEquals(299, valid.paceSecPerKm)
        assertEquals(12_600, valid.durationSeconds)
        assertEquals(startEpoch + 12_600_000L, valid.finishEpochMillis)
        assertFalse(valid.crossesMidnight)
    }

    @Test
    fun rejectsFinishEarlierThanDaytimeStart() {
        val result = PaceGoalCalculator.computePaceFromStartAndFinish(
            startEpochMillis = 1_776_693_600_000L,
            startHour = 8,
            startMinute = 0,
            finishHour = 7,
            finishMinute = 30,
            totalDistanceKm = 42.195
        )
        assertTrue(result is FinishTimePaceResult.Invalid)
    }

    @Test
    fun supportsOvernightRolloverWhenDurationProducesValidPace() {
        // 11:00 PM to 3:00 AM = 4:00:00 (14,400s) over 42.195 km -> 341 sec/km
        val result = PaceGoalCalculator.computePaceFromStartAndFinish(
            startEpochMillis = 1_776_693_600_000L,
            startHour = 23,
            startMinute = 0,
            finishHour = 3,
            finishMinute = 0,
            totalDistanceKm = 42.195
        )
        assertTrue(result is FinishTimePaceResult.Valid)
        val valid = result as FinishTimePaceResult.Valid
        assertEquals(341, valid.paceSecPerKm)
        assertEquals(14_400, valid.durationSeconds)
        assertTrue(valid.crossesMidnight)
    }

    @Test
    fun projectsFinishClockTimeAccurately() {
        val (hour, minute) = PaceGoalCalculator.projectedFinishClockTime(
            startHour = 8,
            startMinute = 15,
            projectedDurationSeconds = 3 * 3600 + 45 * 60
        )
        assertEquals(12, hour)
        assertEquals(0, minute)
    }
}
