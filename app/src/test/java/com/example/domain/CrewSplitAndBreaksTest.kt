package com.example.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrewSplitAndBreaksTest {

    private val baseWaveEpoch = 1_750_000_000_000L // arbitrary fixed UTC epoch

    private fun samplePlan(): CheerPlan = CheerPlan(
        id = "plan_1",
        ownerId = "user_a",
        memberUids = listOf("user_a", "user_b"),
        raceName = "Boston Marathon",
        presetCourseId = PresetMarathonCourses.boston.id,
        totalDistanceKm = 42.195,
        runnerName = "Alex",
        waveStartEpochMillis = baseWaveEpoch,
        targetPaceSecPerKm = 300, // 5:00 /km -> 5 min per km
        travelMode = TravelMode.TRANSIT_WALK.name,
        trafficLevel = TrafficLevel.MODERATE.name,
        arrivalBufferMinutes = 15,
        useMiles = true
    )

    @Test
    fun nextViewingStopHonorsSightingsSkipsAndRehearsal() {
        val plan = samplePlan()
        val splits = listOf(SplitCheckIn(id = "seen", distanceKm = 10.0, elapsedSeconds = 3000))
        val spots = listOf(
            ViewingSpot(id = "seen", orderIndex = 0, distanceKm = 10.0),
            ViewingSpot(id = "rest", orderIndex = 1, distanceKm = 12.0, spotType = "BREAK"),
            ViewingSpot(id = "skip", orderIndex = 2, distanceKm = 15.0),
            ViewingSpot(id = "next", orderIndex = 3, distanceKm = 20.0)
        )
        fun next(seconds: Int, preview: Boolean, skips: Set<String>): String? {
            val schedule = PaceProjectionEngine.computeSchedule(plan, spots, splits, seconds, skips)
            return PaceProjectionEngine.computeTelemetry(
                plan, schedule, splits, PresetMarathonCourses.boston.routePoints, seconds, preview
            ).nextSpot?.spot?.id
        }
        assertEquals("next", next(3000, false, setOf("skip")))
        assertEquals("seen", next(2500, true, setOf("skip")))
        assertNull(next(3000, false, setOf("skip", "next")))
    }

    @Test
    fun lateParkingAndBreakStayWithTheirReplacementCheerStop() {
        fun spot(name: String, km: Double, type: SpotType = SpotType.CHEER) =
            ViewingSpot(id = name, name = name, distanceKm = km, spotType = type.name)

        val parking = spot("Parking", 29.0, SpotType.PARKING)
        val rest = spot("Break", 25.0, SpotType.BREAK)
        val trailing = spot("Post-race break", 42.0, SpotType.BREAK)
        val current = listOf(spot("Old early stop", 10.0), rest, parking, spot("Old late stop", 30.0), trailing)
        val replacement = listOf(spot("New early stop", 11.0), spot("New late stop", 31.0))

        assertEquals(
            listOf(replacement[0], rest, parking, replacement[1], trailing),
            ViewingSpotOptimizer.mergeOptimizedCheerStops(current, replacement)
        )
    }

    @Test
    fun skippingSpotChainsPreviousAttendedSpotAndComputesCrewCoverage() {
        val plan = samplePlan()
        val spot1 = ViewingSpot(
            id = "s1",
            orderIndex = 0,
            name = "Natick Center",
            distanceKm = 16.0,
            latitude = 42.2834,
            longitude = -71.3469
        )
        val spot2 = ViewingSpot(
            id = "s2",
            orderIndex = 1,
            name = "Wellesley Square",
            distanceKm = 21.0,
            latitude = 42.2968,
            longitude = -71.2924
        )
        val spot3 = ViewingSpot(
            id = "s3",
            orderIndex = 2,
            name = "Kenmore Square",
            distanceKm = 40.5,
            latitude = 42.3489,
            longitude = -71.0952
        )

        val crew = listOf(
            CrewMember(
                id = "user_a",
                displayName = "Alice Organizer",
                role = CrewRole.ORGANIZER.name,
                skippedSpotIds = listOf("s2")
            ),
            CrewMember(
                id = "user_b",
                displayName = "Bob Supporter",
                role = CrewRole.SUPPORTER.name,
                skippedSpotIds = listOf("s1")
            )
        )

        // Compute schedule from Alice's perspective (skipping s2)
        val schedule = PaceProjectionEngine.computeSchedule(
            plan = plan,
            spots = listOf(spot1, spot2, spot3),
            splits = emptyList(),
            effectiveElapsedSeconds = 5_000, // ~16.6 km -> passed s1, approaching s2
            skippedSpotIds = setOf("s2"),
            crew = crew
        )

        assertEquals(3, schedule.size)
        assertFalse(schedule[0].isSkippedByMe)
        assertTrue(schedule[1].isSkippedByMe)
        assertFalse(schedule[2].isSkippedByMe)

        // Spot 3 should chain directly from Spot 1 (skipping Spot 2)
        assertEquals("Natick Center", schedule[2].previousAttendedSpotName)

        // Crew coverage: s1 covered by Alice (Bob skipping), s2 covered by Bob (Alice skipping)
        assertEquals(1, schedule[0].crewCoverage.attendingMembers.size)
        assertEquals("user_a", schedule[0].crewCoverage.attendingMembers.first().id)
        assertEquals(1, schedule[0].crewCoverage.skippingMembers.size)
        assertFalse(schedule[0].crewCoverage.isUncovered)

        assertEquals(1, schedule[1].crewCoverage.attendingMembers.size)
        assertEquals("user_b", schedule[1].crewCoverage.attendingMembers.first().id)
        assertFalse(schedule[1].crewCoverage.isUncovered)

        // Telemetry nextSpot for Alice should skip s2 and jump to s3
        val telemetry = PaceProjectionEngine.computeTelemetry(
            plan = plan,
            schedule = schedule,
            splits = emptyList(),
            routePoints = PresetMarathonCourses.boston.routePoints,
            effectiveElapsedSeconds = 5_000,
            previewModeActive = false
        )
        assertEquals("s3", telemetry.nextSpot?.spot?.id)
    }

    @Test
    fun uncoveredFlagTriggersWhenEveryoneSkipsCheerSpot() {
        val plan = samplePlan()
        val spot = ViewingSpot(
            id = "s1",
            orderIndex = 0,
            name = "Heartbreak Hill",
            distanceKm = 32.8,
            latitude = 42.3379,
            longitude = -71.1869
        )
        val crew = listOf(
            CrewMember(id = "user_a", displayName = "Alice", skippedSpotIds = listOf("s1")),
            CrewMember(id = "user_b", displayName = "Bob", skippedSpotIds = listOf("s1"))
        )

        val schedule = PaceProjectionEngine.computeSchedule(
            plan = plan,
            spots = listOf(spot),
            splits = emptyList(),
            effectiveElapsedSeconds = 0,
            skippedSpotIds = setOf("s1"),
            crew = crew
        )

        assertTrue(schedule.first().crewCoverage.isUncovered)
        assertEquals(0, schedule.first().crewCoverage.attendingMembers.size)
        assertEquals(2, schedule.first().crewCoverage.skippingMembers.size)
    }

    @Test
    fun suggestedSpotRankerClassifiesReachabilityAndImprovesWhenAdjacentSpotSkipped() {
        val plan = samplePlan()
        val existingSpot1 = ViewingSpot(
            id = "s1",
            orderIndex = 0,
            name = "West Loop Park",
            distanceKm = 8.0,
            latitude = 42.3000,
            longitude = -71.2900
        )
        val closeSpot = ViewingSpot(
            id = "s2",
            orderIndex = 1,
            name = "Wellesley",
            distanceKm = 20.5,
            latitude = 42.2968,
            longitude = -71.2924
        )
        // Candidate very close in runner-time to Wellesley (only 1.5 km / 7.5 min after s2)
        // but easy to walk to from s1 (12 km / 60 min runner loop, ~1.7 km spectator walk)
        val candidate = CandidateSpot(
            name = "Wellesley Hills Alternate",
            distanceKm = 22.0,
            latitude = 42.3100,
            longitude = -71.2750,
            crowdNote = "Quieter side street",
            transitTip = "Walk east"
        )

        val rankedWithBoth = SuggestedSpotRanker.rankSuggestions(
            candidates = listOf(candidate),
            existingSpots = listOf(existingSpot1, closeSpot),
            skippedSpotIds = emptySet(),
            waveStartEpochMillis = baseWaveEpoch,
            projectedPaceSecPerKm = 300,
            travelMode = TravelMode.WALK,
            trafficLevel = TrafficLevel.MODERATE,
            arrivalBufferMinutes = 15
        )
        assertEquals(SpotDifficulty.STRETCH, rankedWithBoth.first().difficulty)

        // When user skips closeSpot (s2), candidate now measures from s1 (12 km = 60 min runner loop)
        val rankedAfterSkip = SuggestedSpotRanker.rankSuggestions(
            candidates = listOf(candidate),
            existingSpots = listOf(existingSpot1, closeSpot),
            skippedSpotIds = setOf("s2"),
            waveStartEpochMillis = baseWaveEpoch,
            projectedPaceSecPerKm = 300,
            travelMode = TravelMode.WALK,
            trafficLevel = TrafficLevel.MODERATE,
            arrivalBufferMinutes = 15
        )
        assertTrue(rankedAfterSkip.first().limitingMarginMinutes > rankedWithBoth.first().limitingMarginMinutes)
        assertEquals(SpotDifficulty.EASY, rankedAfterSkip.first().difficulty)
    }

    @Test
    fun generateRouteCandidatesProducesSpacedCheckpointsForCustomGpx() {
        val route = listOf(
            RoutePoint(lat = 34.730, lng = -86.586, km = 0.0),
            RoutePoint(lat = 34.760, lng = -86.586, km = 10.0),
            RoutePoint(lat = 34.790, lng = -86.586, km = 21.1)
        )
        val candidates = SuggestedSpotRanker.generateRouteCandidates(
            routePoints = route,
            totalDistanceKm = 21.1,
            useMiles = true
        )
        assertTrue("Expected at least 5 candidates for a half marathon", candidates.size >= 5)
        assertTrue(candidates.last().name.contains("Finish"))
    }

    @Test
    fun breakStopCalculatesLeaveByTimeFlagsTightWindowAndSupportsPostRaceHangout() {
        val plan = samplePlan()
        val cheer1 = ViewingSpot(
            id = "c1",
            orderIndex = 0,
            name = "Mile 6",
            distanceKm = 10.0,
            latitude = 42.300,
            longitude = -71.300
        )
        val shortGapBreak = ViewingSpot(
            id = "b1",
            orderIndex = 1,
            name = "Quick Espresso",
            distanceKm = 11.0,
            latitude = 42.301,
            longitude = -71.298,
            spotType = SpotType.BREAK.name,
            breakCategory = BreakCategory.COFFEE.name,
            plannedStayMinutes = 45 // way longer than available gap before c2
        )
        val cheer2 = ViewingSpot(
            id = "c2",
            orderIndex = 2,
            name = "Mile 10",
            distanceKm = 16.0,
            latitude = 42.305,
            longitude = -71.290
        )
        val postRaceBreak = ViewingSpot(
            id = "b2",
            orderIndex = 3,
            name = "Celebration Lunch",
            distanceKm = 16.2,
            latitude = 42.306,
            longitude = -71.289,
            spotType = SpotType.BREAK.name,
            breakCategory = BreakCategory.FOOD.name,
            plannedStayMinutes = 90
        )

        val schedule = PaceProjectionEngine.computeSchedule(
            plan = plan,
            spots = listOf(cheer1, shortGapBreak, cheer2, postRaceBreak),
            splits = emptyList(),
            effectiveElapsedSeconds = 0
        )

        val midBreak = schedule.first { it.spot.id == "b1" }
        assertTrue(midBreak.isBreakStop)
        assertNotNull(midBreak.breakArriveEpochMillis)
        assertNotNull(midBreak.recommendedLeavePrevEpochMillis)
        assertEquals("Mile 10", midBreak.nextAttendedCheerSpotName)
        assertTrue(
            "45m stay in a ~30m runner gap must trigger breakExceedsWindow warning",
            midBreak.breakExceedsWindow
        )

        val afterBreak = schedule.first { it.spot.id == "b2" }
        assertTrue(afterBreak.isBreakStop)
        assertNotNull(afterBreak.breakArriveEpochMillis)
        assertNull("Post-race break has no next cheer deadline", afterBreak.recommendedLeavePrevEpochMillis)
        assertNull(afterBreak.nextAttendedCheerSpotName)
        assertFalse(afterBreak.breakExceedsWindow)
    }

    @Test
    fun explicitBreakStartTimeOverridesSurroundingPinsIncludingPreRaceMeetup() {
        val plan = samplePlan()
        // Pre-race coffee meetup explicitly set 60 minutes BEFORE wave start
        val preRaceMeetupEpoch = baseWaveEpoch - 60 * 60_000L
        val preRaceCoffee = ViewingSpot(
            id = "b_pre",
            orderIndex = 0,
            name = "Pre-Race Coffee Meetup",
            distanceKm = 0.5,
            latitude = 42.300,
            longitude = -71.300,
            spotType = SpotType.BREAK.name,
            breakCategory = BreakCategory.COFFEE.name,
            plannedStayMinutes = 30,
            plannedStartEpochMillis = preRaceMeetupEpoch
        )
        val firstCheer = ViewingSpot(
            id = "c1",
            orderIndex = 1,
            name = "Mile 3 Corner",
            distanceKm = 5.0, // runner ETA = wave + 25m
            latitude = 42.301,
            longitude = -71.298
        )

        val schedule = PaceProjectionEngine.computeSchedule(
            plan = plan,
            spots = listOf(preRaceCoffee, firstCheer),
            splits = emptyList(),
            effectiveElapsedSeconds = 0
        )

        val meetup = schedule.first { it.spot.id == "b_pre" }
        assertTrue(meetup.isBreakStop)
        assertEquals(preRaceMeetupEpoch, meetup.breakArriveEpochMillis)
        assertEquals(preRaceMeetupEpoch, meetup.runnerEtaEpochMillis)
        assertEquals("Mile 3 Corner", meetup.nextAttendedCheerSpotName)
        assertNotNull(meetup.recommendedLeavePrevEpochMillis)
        assertFalse(
            "Starting 60m before wave gives plenty of time for a 30m coffee before Mile 3",
            meetup.breakExceedsWindow
        )
        assertTrue((meetup.breakAvailableMinutes ?: 0) >= 30)
    }
}
