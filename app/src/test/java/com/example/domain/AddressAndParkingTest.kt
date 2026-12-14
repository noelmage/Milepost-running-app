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

    @Test
    fun computeSchedule_respectsExplicitOrderIndexEvenWhenDistanceIsOutOfOrder() {
        val waveStart = 1_700_000_000_000L
        val plan = CheerPlan(
            id = "p2",
            raceName = "Rocket City Marathon",
            totalDistanceKm = 42.195,
            waveStartEpochMillis = waveStart,
            targetPaceSecPerKm = 300,
            travelMode = TravelMode.TRANSIT_WALK.name,
            trafficLevel = TrafficLevel.MODERATE.name,
            arrivalBufferMinutes = 10
        )

        // Parking pin snapped at km 10.5 (past the finish cheer at km 10.0),
        // but explicitly placed at orderIndex = 1 BEFORE Finish Line (orderIndex = 2)
        val cheer1 = ViewingSpot(
            id = "c1",
            orderIndex = 0,
            name = "Mile 2 Cheer",
            distanceKm = 2.0,
            latitude = 34.7250,
            longitude = -86.5640,
            spotType = SpotType.CHEER.name
        )
        val parkingBeforeFinish = ViewingSpot(
            id = "p_finish",
            orderIndex = 1,
            name = "682 St Clair Parking",
            distanceKm = 10.5,
            latitude = 34.7300,
            longitude = -86.4760,
            spotType = SpotType.PARKING.name
        )
        val finishCheer = ViewingSpot(
            id = "c_finish",
            orderIndex = 2,
            name = "Finish Line",
            distanceKm = 10.0,
            latitude = 34.7250,
            longitude = -86.4760,
            spotType = SpotType.CHEER.name
        )

        // Pass in shuffled input order to prove sorting uses orderIndex first
        val schedule = PaceProjectionEngine.computeSchedule(
            plan = plan,
            spots = listOf(finishCheer, parkingBeforeFinish, cheer1),
            splits = emptyList(),
            effectiveElapsedSeconds = 0
        )

        assertEquals(listOf("c1", "p_finish", "c_finish"), schedule.map { it.spot.id })
        assertEquals("Finish Line", schedule[1].nextAttendedCheerSpotName)
        assertTrue(schedule[2].inboundFromParking)
        assertEquals("682 St Clair Parking", schedule[2].previousAttendedSpotName)
    }

    @Test
    fun rocketCityPresetCourse_alignsWithHuntsvilleCheerStreetsInOrder() {
        val route = PresetMarathonCourses.rocketCity.routePoints
        assertTrue("Rocket City route should have detailed street waypoints", route.size >= 70)

        // Verify raw unscaled polyline length is close to 42.195 km (no 1.6x stretching)
        var rawKm = 0.0
        for (i in 1 until route.size) {
            rawKm += ViewingSpotOptimizer.haversineKm(
                route[i - 1].lat, route[i - 1].lng,
                route[i].lat, route[i].lng
            )
        }
        assertTrue("Rocket City raw length should be ~42.2 km (was $rawKm km)", rawKm in 41.0..43.5)

        // Regression check: Mile 14.1 must pin to PCM5+8V8 (34.73328, -86.59032), Monroe & Holmes
        val mile141 = ViewingSpotOptimizer.interpolatePointAtKm(route, 14.1 * 1.60934)
        val distFromPcm5Meters = ViewingSpotOptimizer.haversineKm(
            mile141.lat, mile141.lng,
            34.73328, -86.59032
        ) * 1000.0
        assertTrue(
            "Mile 14.1 should pin within 50m of PCM5+8V8 (was ${distFromPcm5Meters}m)",
            distFromPcm5Meters < 50.0
        )

        // Confirmed Rocket City Marathon race-route corridors in order
        val stops = listOf(
            Triple("Start Line — Monroe St (VBC)", 34.7267, -86.5906),
            Triple("1413 McClung Ave SE", 34.72986, -86.56344),
            Triple("2250 Oakwood Ave NE", 34.7482, -86.5517),
            Triple("401 Pratt Ave NE", 34.73907, -86.58042),
            Triple("3414 Governors Drive SW", 34.7213, -86.6123),
            Triple("5000 Technology Drive NW", 34.7189, -86.6467), // off-course parking walk
            Triple("Bob Wallace Ave & Patton Rd", 34.7082, -86.6115),
            Triple("682 St Clair Ave SW", 34.7221, -86.5895) // finish parking corridor
        )

        val snappedKms = mutableListOf<Double>()
        stops.forEachIndexed { idx, (label, lat, lng) ->
            val snap = AddressImportEngine.snapPointToRoute(lat, lng, route)
            snappedKms.add(snap.snappedDistanceKm)
            when (idx) {
                5 -> assertTrue("$label should be walkable (< 1200m)", snap.offCourseMeters < 1200.0)
                7 -> assertTrue("$label parking should be within a block of the finish approach (< 100m)", snap.offCourseMeters < 100.0)
                else -> assertTrue(
                    "$label should sit right by the route street (was ${snap.offCourseMeters}m)",
                    snap.offCourseMeters < 50.0
                )
            }
        }

        // All 8 stops must progress monotonically along the marathon course
        for (i in 1 until snappedKms.size) {
            assertTrue(
                "Stop $i (${stops[i].first}, ${snappedKms[i]} km) should follow stop ${i - 1} (${snappedKms[i - 1]} km)",
                snappedKms[i] > snappedKms[i - 1]
            )
        }
    }

    @Test
    fun addressGeocoderHelpers_extractHouseNumberAndStripUsDirectionalSuffix() {
        assertEquals("2250", com.example.data.AddressGeocoder.extractRequestedHouseNumber("2250 Oakwood Ave SE"))
        assertEquals("508", com.example.data.AddressGeocoder.extractRequestedHouseNumber("508 Madison Street SE"))
        assertEquals(null, com.example.data.AddressGeocoder.extractRequestedHouseNumber("Big Spring Park"))

        assertEquals(
            "2250 Oakwood Ave",
            com.example.data.AddressGeocoder.stripUsDirectionalSuffix("2250 Oakwood Ave SE")
        )
        assertEquals(
            "3414 Governors Drive",
            com.example.data.AddressGeocoder.stripUsDirectionalSuffix("3414 Governors Drive SW")
        )
        assertEquals(
            null,
            com.example.data.AddressGeocoder.stripUsDirectionalSuffix("Big Spring Park, Huntsville, AL")
        )
    }

    @Test
    fun gpxSimplifyRoutePoints_preservesSharpCornersWithinPointCap() {
        // 200-point L-shaped city route: east along lat=34.7250, sharp 90° turn north at lng=-86.5500
        val dense = mutableListOf<RoutePoint>()
        var km = 0.0
        for (i in 0..100) {
            val lng = -86.6000 + i * 0.0005
            val pt = RoutePoint(lat = 34.7250, lng = lng, km = km)
            if (dense.isNotEmpty()) {
                km += ViewingSpotOptimizer.haversineKm(dense.last().lat, dense.last().lng, pt.lat, pt.lng)
            }
            dense.add(pt.copy(km = km))
        }
        for (i in 1..100) {
            val lat = 34.7250 + i * 0.0005
            val prev = dense.last()
            km += ViewingSpotOptimizer.haversineKm(prev.lat, prev.lng, lat, -86.5500)
            dense.add(RoutePoint(lat = lat, lng = -86.5500, km = km))
        }

        val simplified = GpxRouteParser.simplifyRoutePoints(dense, maxPoints = 96)
        assertTrue(simplified.size <= 96)
        assertEquals(dense.first(), simplified.first())
        assertEquals(dense.last(), simplified.last())

        // The 90° corner (34.7250, -86.5500) must remain accurately on the simplified polyline
        val cornerSnap = AddressImportEngine.snapPointToRoute(34.7250, -86.5500, simplified)
        assertTrue(
            "Sharp 90° street corner should be preserved within 25m (was ${cornerSnap.offCourseMeters}m)",
            cornerSnap.offCourseMeters < 25.0
        )
    }

    @Test
    fun cheerPlanResolvedRoutePoints_prefersLivePresetAndDetectsStaleMile28Pin() {
        val staleCachedDocPoints = listOf(
            RoutePoint(34.7260, -86.5910, 0.0).toFirestoreMap(),
            RoutePoint(34.7306, -86.5861, 4.5).toFirestoreMap(), // Old PCJ7+6H2 Courthouse Square at Mile 2.8
            RoutePoint(34.7262, -86.5912, 42.195).toFirestoreMap()
        )
        val presetPlan = CheerPlan(
            id = "rcm-stored",
            raceName = "Rocket City Marathon",
            courseSource = CourseSource.PRESET.name,
            presetCourseId = "rocket_city",
            totalDistanceKm = 42.195,
            routePoints = staleCachedDocPoints
        )

        // Stored PRESET plan must resolve to the updated 80-point preset, ignoring stale cached Firestore points
        val resolvedPreset = presetPlan.resolvedRoutePoints()
        assertEquals(PresetMarathonCourses.rocketCity.routePoints.size, resolvedPreset.size)

        // Imported GPX plan must preserve its stored routePoints
        val gpxPlan = presetPlan.copy(courseSource = CourseSource.GPX.name, presetCourseId = "")
        assertEquals(3, gpxPlan.resolvedRoutePoints().size)

        // Old Spot 1 at Mile 2.8 (4.5 km) pinned to PCJ7+6H2 (34.7306, -86.5861) must be flagged as stale
        val staleSpot1 = ViewingSpot(
            id = "spot1",
            orderIndex = 0,
            name = "Downtown Courthouse Square",
            distanceKm = 4.5,
            latitude = 34.7306,
            longitude = -86.5861,
            spotType = SpotType.CHEER.name
        )
        assertEquals(1, AddressImportEngine.countStalePins(listOf(staleSpot1), resolvedPreset))

        // After re-syncing to interpolated Mile 2.8 on the updated course, stale count drops to 0
        val resyncedPt = ViewingSpotOptimizer.interpolatePointAtKm(resolvedPreset, 4.5)
        val fixedSpot1 = staleSpot1.copy(latitude = resyncedPt.lat, longitude = resyncedPt.lng)
        assertEquals(0, AddressImportEngine.countStalePins(listOf(fixedSpot1), resolvedPreset))
    }

    @Test
    fun cheerPlanResolveSpotAddress_resolvesRocketCityStreetAddressesForDirections() {
        val plan = CheerPlan(
            id = "rcm-new",
            raceName = "Rocket City Marathon",
            courseSource = CourseSource.PRESET.name,
            presetCourseId = "rocket_city",
            totalDistanceKm = 42.195
        )
        // Even if Cloud Function strips address on initial preset spots, resolveSpotAddress finds Monroe St Start Line
        val spot1NoAddr = ViewingSpot(
            id = "s1",
            name = "Start Line — Monroe St (VBC)",
            distanceKm = 0.1,
            latitude = 34.7267,
            longitude = -86.5906,
            address = ""
        )
        assertEquals("700 Monroe St SW, Huntsville, AL 35801", plan.resolveSpotAddress(spot1NoAddr))

        // Partial user-entered street address gets the preset city appended
        val partialAddrSpot = ViewingSpot(
            id = "s2",
            name = "2305 Jordan Lane SW",
            distanceKm = 36.8,
            latitude = 34.7134,
            longitude = -86.6255,
            address = "2305 Jordan Lane SW"
        )
        assertEquals("2305 Jordan Lane SW, Huntsville, AL", plan.resolveSpotAddress(partialAddrSpot))
    }

    @Test
    fun optimizeSpots_neverGeneratesOffRoutePinsAndRejectsOffCourseCandidates() {
        val rocket = PresetMarathonCourses.rocketCity
        val offRouteCandidate = CandidateSpot(
            name = "Off-Course Lot (508 Madison St SE)",
            distanceKm = 1.3,
            latitude = 34.72713,
            longitude = -86.58384,
            crowdNote = "Off route",
            transitTip = "",
            priorityScore = 9.9
        )
        val withOffRoute = listOf(offRouteCandidate) + rocket.candidateSpots
        val generated = ViewingSpotOptimizer.optimizeSpots(
            candidates = withOffRoute,
            targetPaceSecPerKm = 310,
            travelMode = TravelMode.WALK,
            trafficLevel = TrafficLevel.MODERATE,
            arrivalBufferMinutes = 15,
            maxSpots = 5,
            routePoints = rocket.routePoints
        )
        assertTrue(generated.isNotEmpty())
        assertTrue(
            "Off-route candidate must never be generated as a cheer pin",
            generated.none { it.name.contains("508 Madison", ignoreCase = true) }
        )
        assertEquals("Start Line — Monroe St (VBC)", generated.first().name)

        // Every single preset course across all travel modes must generate strictly on-route pins (< 1m)
        for (course in PresetMarathonCourses.all) {
            for (mode in TravelMode.entries) {
                val spots = ViewingSpotOptimizer.optimizeSpots(
                    candidates = course.candidateSpots,
                    targetPaceSecPerKm = 310,
                    travelMode = mode,
                    trafficLevel = TrafficLevel.MODERATE,
                    arrivalBufferMinutes = 15,
                    maxSpots = 5,
                    routePoints = course.routePoints
                )
                assertTrue("${course.id} should generate at least 2 spots for $mode", spots.size >= 2)
                for (spot in spots) {
                    val snap = AddressImportEngine.snapPointToRoute(spot.latitude, spot.longitude, course.routePoints)
                    assertTrue(
                        "${course.id} ($mode) spot '${spot.name}' was ${snap.offCourseMeters}m off-route",
                        snap.offCourseMeters < 1.0
                    )
                }
            }
        }
    }
}
