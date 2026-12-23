package com.example.domain

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class RaceFormattersTest {
    @Test
    fun raceTimesFollowLocaleAndZoneChanges() {
        val locale = Locale.getDefault()
        val zone = TimeZone.getDefault()
        try {
            Locale.setDefault(Locale.US)
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            assertEquals("12:00 AM", RaceFormatters.formatClockTime(0L))
            RaceFormatters.formatDateTime(0L)

            TimeZone.setDefault(TimeZone.getTimeZone("GMT+02:00"))
            assertEquals("2:00 AM", RaceFormatters.formatClockTime(0L))
            Locale.setDefault(Locale.FRANCE)
            val expected = SimpleDateFormat("EEE, MMM d · h:mm a", Locale.FRANCE).format(Date(0L))
            assertEquals(expected, RaceFormatters.formatDateTime(0L))
            assertEquals("1.0 mi", RaceFormatters.formatDistanceValue(KM_PER_MILE, true))
        } finally {
            TimeZone.setDefault(zone)
            Locale.setDefault(locale)
        }
    }
}
