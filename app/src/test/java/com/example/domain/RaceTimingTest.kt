package com.example.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class RaceTimingTest {
    @Test fun finishedClockMatchesWeb() {
        val file = listOf(File("../shared/finished-race.csv"), File("shared/finished-race.csv")).first { it.exists() }
        file.readLines().drop(1).forEach { row ->
            val (km, pace, times, expected) = row.split(',')
            val splits = times.split(' ').mapNotNull { it.toIntOrNull() }
            assertEquals(expected.toInt(), RaceTiming.finishedSeconds(splits, km.toDouble(), pace.toInt()))
        }
    }

    @Test fun preservesManualTimes() {
        for ((text, seconds) in mapOf("0:00:01" to 1, "1:23:45" to 5025, "7:30:00" to 27000, "12:00:00" to 43200)) {
            assertEquals(seconds, RaceTiming.initialSeconds(seconds, 10.0, 300))
            assertEquals(seconds, RaceTiming.parseSeconds(text))
        }
        assertEquals(1505, RaceTiming.initialSeconds(0, 5.0, 301))
        for (text in listOf("", "1:23", "0:00:00", "12:00:01", "1:60:00", "0:12:60")) {
            assertNull(RaceTiming.parseSeconds(text))
        }
    }
}
