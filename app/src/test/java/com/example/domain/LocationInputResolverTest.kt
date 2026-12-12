package com.example.domain

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationInputResolverTest {

    @Test
    fun decodesFullGooglePlusCodeAccurately() {
        // Googleplex reference code: 849VCWC8+R9 -> ~37.42206, -122.08406
        val resolved = LocationInputResolver.parsePlusCode("849VCWC8+R9")
        assertNotNull(resolved)
        assertEquals(37.4220625, resolved!!.latitude, 0.0005)
        assertEquals(-122.0840625, resolved.longitude, 0.0005)
        assertTrue(resolved.sourceLabel.contains("849VCWC8+R9"))
    }

    @Test
    fun recoversShortLocalPlusCodeUsingCourseReferenceCoordinates() {
        // Short Plus Code pasted from Google Maps with city name attached
        val resolved = LocationInputResolver.parsePlusCode(
            rawInput = "CWC8+R9 Mountain View, California",
            referenceLat = 37.40,
            referenceLng = -122.10
        )
        assertNotNull(resolved)
        assertEquals(37.4220625, resolved!!.latitude, 0.0005)
        assertEquals(-122.0840625, resolved.longitude, 0.0005)
    }

    @Test
    fun extractsExactPinAndPlaceNameFromGoogleMapsUrl() {
        val url = "https://www.google.com/maps/place/Tatte+Bakery+%26+Cafe/@42.3501000,-71.0802000,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d42.3489123!4d-71.0765432!16s%2Fg%2F11c"
        val resolved = LocationInputResolver.extractCoordinatesFromGoogleMapsUrl(url)
        assertNotNull(resolved)
        // Must prioritize exact !3d/!4d pin over @viewport center
        assertEquals(42.3489123, resolved!!.latitude, 0.00001)
        assertEquals(-71.0765432, resolved.longitude, 0.00001)
        assertEquals("Tatte Bakery & Cafe", resolved.suggestedName)
    }

    @Test
    fun extractsCoordinatesFromQueryParamMapsUrl() {
        val url = "https://maps.google.com/?q=42.3490,-71.0812"
        val resolved = LocationInputResolver.extractCoordinatesFromGoogleMapsUrl(url)
        assertNotNull(resolved)
        assertEquals(42.3490, resolved!!.latitude, 0.00001)
        assertEquals(-71.0812, resolved.longitude, 0.00001)
    }

    @Test
    fun blocksNonGoogleHostsAndAcceptsAllowlistedMapsHosts() {
        assertTrue(LocationInputResolver.isAllowedGoogleMapsUrl("https://maps.app.goo.gl/abc123XYZ"))
        assertTrue(LocationInputResolver.isAllowedGoogleMapsUrl("https://goo.gl/maps/abc123"))
        assertTrue(LocationInputResolver.isAllowedGoogleMapsUrl("https://www.google.com/maps/place/Fenway"))
        assertFalse(LocationInputResolver.isAllowedGoogleMapsUrl("https://evil.example.com/maps/@42.3,-71.1"))
        assertNull(LocationInputResolver.extractCoordinatesFromGoogleMapsUrl("https://evil.example.com/maps/@42.3,-71.1"))
    }

    @Test
    fun resolvesDirectLatLngPairViaResolve() = runBlocking {
        val result = LocationInputResolver.resolve("42.3489, -71.0765")
        assertTrue(result.isSuccess)
        val loc = result.getOrThrow()
        assertEquals(42.3489, loc.latitude, 0.0001)
        assertEquals(-71.0765, loc.longitude, 0.0001)
    }
}
