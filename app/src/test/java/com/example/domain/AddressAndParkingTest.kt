package com.example.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressAndParkingTest {

    private val simpleCourse = listOf(
        RoutePoint(lat = 34.7250, lng = -86.5860, km = 0.0),
        RoutePoint(lat = 34.7250, lng = -86.5640, km = 2.0),
        RoutePoint(lat = 34.7250, lng = -86.5420, km = 4.0),
        RoutePoint(lat = 34.7250, lng = -86.4760, km = 10.0)
    )

    @Test
    fun parseAddressList_extractsNotesAndAutoTagsParkingStops() {
        val raw = """
            Stops in order:
            - 508 Madison Street SE
            - 1413 McClung Ave SE
            - 2250 Oakwood Ave SE
            - 401 Pratt Ave NE
            - 3414 Governors Drive SW
            - 5000 Technology Drive NW (will be a walk to the route but didn't know another good place to park)
            - 2305 Jordan Lane SW
            - 682 St Clair Ave SW (I think this is where I plan to park to get to the finish line)
        """.trimIndent()

        val parsed = AddressImportEngine.parseAddressList(raw)
        assertEquals(8, parsed.size)
        assertEquals("508 Madison Street SE", parsed[0].queryAddress)
        assertEquals(SpotType.CHEER, parsed[0].suggestedType)
        assertEquals("", parsed[0].extractedNote)

        // Line 6 mentions "park" -> auto-tagged PARKING with note preserved
        assertEquals("5000 Technology Drive NW", parsed[5].queryAddress)
        assertEquals(SpotType.PARKING, parsed[5].suggestedType)
        assertTrue(parsed[5].extractedNote.contains("walk to the route"))

        // Line 8 mentions "park" -> auto-tagged PARKING with note preserved
        assertEquals("682 St Clair Ave SW", parsed[7].queryAddress)
        assertEquals(SpotType.PARKING, parsed[7].suggestedType)
        assertTrue(parsed[7].extractedNote.contains("finish line"))

        // Non-parking lines remain CHEER
        assertEquals(SpotType.CHEER, parsed[6].suggestedType)
    }

    @Test
    fun snapPointToRoute_keepsOffCourseDistanceAndSnapsNearestKm() {
        // Point ~555m north of midpoint (km = 2.0)
        val offRoute = AddressImportEngine.snapPointToRoute(
            lat = 34.7300,
            lng = -86.5640,
            routePoints = simpleCourse
        )
        assertEquals(2.0, offRoute.snappedDistanceKm, 0.15)
        assertTrue(offRoute.isOffCourse)
        assertFalse(offRoute.isFarFromCourse)
        assertTrue(offRoute.offCourseMeters in 450.0..650.0)

        // Point far away (>15 km)
        val farAway = AddressImportEngine.snapPointToRoute(
            lat = 34.9500,
            lng = -86.5640,
            routePoints = simpleCourse
        )
        assertTrue(farAway.isFarFromCourse)
    }

    @Test
    fun parkingStop_foldsWalkTimeIntoParkByAndLeaveByAndExcludesFromNextCheerTelemetry() {
        val waveStart = 1_700_000_000_000L
        val plan = CheerPlan(
            id = "p1",
            raceName = "Rocket City Marathon",
            totalDistanceKm = 42.195,
            waveStartEpochMillis = waveStart,
            targetPaceSecPerKm = 300, // 5:00/km
            travelMode = TravelMode.TRANSIT_WALK.name,
            trafficLevel = TrafficLevel.LIGHT.name,
            arrivalBufferMinutes = 10
        )

        val cheer1 = ViewingSpot(
            id = "cheer1",
            orderIndex = 0,
            name = "Start Cheer",
            distanceKm = 2.0,
            latitude = 34.7250,
            longitude = -86.5640,
            spotType = SpotType.CHEER.name
        )
        // Parking pin ~800m north of cheer2 (km 10.0)
        val parking2 = ViewingSpot(
            id = "park2",
            orderIndex = 1,
            name = "St Clair Garage",
            distanceKm = 9.9,
            latitude = 34.7322,
            longitude = -86.4760,
            spotType = SpotType.PARKING.name,
            address = "682 St Clair Ave SW"
        )
        val cheer2 = ViewingSpot(
            id = "cheer2",
            orderIndex = 2,
            name = "Finish Line",
            distanceKm = 10.0,
            latitude = 34.7250,
            longitude = -86.4760,
            spotType = SpotType.CHEER.name
        )

        val schedule = PaceProjectionEngine.computeSchedule(
            plan = plan,
            spots = listOf(cheer1, parking2, cheer2),
            splits = emptyList(),
            effectiveElapsedSeconds = 0
        )

        assertEquals(3, schedule.size)
        val parkEntry = schedule[1]
        val cheer2Entry = schedule[2]

        assertTrue(parkEntry.isParkingStop)
        assertEquals("Finish Line", parkEntry.nextAttendedCheerSpotName)
        val walkMins = parkEntry.parkingWalkMinutes ?: 0
        assertTrue("Parking walk should be > 0 min", walkMins >= 10)
        assertNotNull(parkEntry.parkByEpochMillis)
        assertNotNull(parkEntry.recommendedLeavePrevEpochMillis)

        // Park-by must precede Cheer 2 ETA by at least arrivalBuffer + parkingWalkMinutes
        val parkBy = parkEntry.parkByEpochMillis!!
        val expectedMaxParkBy = cheer2Entry.runnerEtaEpochMillis -
            (plan.arrivalBufferMinutes + walkMins) * 60_000L
        assertTrue(parkBy <= expectedMaxParkBy)
        assertTrue(parkEntry.recommendedLeavePrevEpochMillis!! < parkBy)

        // Following Cheer stop marks inboundFromParking = true
        assertTrue(cheer2Entry.inboundFromParking)
        assertEquals("St Clair Garage", cheer2Entry.previousAttendedSpotName)

        // Telemetry nextSpot skips PARKING and points to the next CHEER spot
        val scheduleAt900 = PaceProjectionEngine.computeSchedule(
            plan = plan,
            spots = listOf(cheer1, parking2, cheer2),
            splits = emptyList(),
            effectiveElapsedSeconds = 900
        )
        val telemetry = PaceProjectionEngine.computeTelemetry(
            plan = plan,
            schedule = scheduleAt900,
            splits = emptyList(),
            routePoints = simpleCourse,
            effectiveElapsedSeconds = 900, // passed km 2.0 (+2m grace), before km 10.0
            previewModeActive = true
        )
        assertEquals("cheer2", telemetry.nextSpot?.spot?.id)
    }
}
