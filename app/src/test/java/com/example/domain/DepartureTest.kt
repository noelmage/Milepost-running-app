package com.example.domain

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class DepartureTest {
    @Test fun matchesWebAtEveryDepartureBoundary() {
        val file = listOf(File("../shared/next-stop.csv"), File("shared/next-stop.csv")).first { it.exists() }
        val now = 1_800_000_000_000L
        file.readLines().drop(1).forEach { row ->
            val fields = row.split(',')
            val result = departure(
                now + fields[0].toLong() * 1000, fields[1].toIntOrNull(), fields[2].toInt(),
                now.takeIf { fields[3].toBoolean() }
            )
            assertEquals(row, fields[4], result.action.name)
            assertEquals(row, fields[5].toIntOrNull(), result.spare)
            assertEquals(row, fields[6].toLongOrNull()?.let { now + it * 1000 }, result.leave)
        }
    }
}
