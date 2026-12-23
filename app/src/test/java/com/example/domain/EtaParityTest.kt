package com.example.domain

import com.google.firebase.Timestamp
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EtaParityTest {

    @Test
    fun riverfrontRouteAndSuggestionOrderMatchWeb() {
        val file = listOf(File("../shared/riverfront.gpx"), File("shared/riverfront.gpx")).first { it.exists() }
        val route = file.inputStream().use { GpxRouteParser.parse(it).getOrThrow() }
        assertEquals("Riverfront 10K", route.name)
        assertTrue(route.totalDistanceKm in 9.5..10.5)
        assertEquals(5, route.routePoints.size)
        val candidates = SuggestedSpotRanker.generateRouteCandidates(route.routePoints, route.totalDistanceKm, false)
        val existing = candidates.first().let { ViewingSpot(id = "s", name = it.name, distanceKm = it.distanceKm) }
        val ranking = SuggestedSpotRanker.rankSuggestions(
            candidates, listOf(existing), setOf("s"), 1_800_000_000_000L, 300, TravelMode.WALK, TrafficLevel.LIGHT, 10
        )
        assertEquals(listOf(1, 2, 3, 4, 0), ranking.map { candidates.indexOf(it.candidate) })
    }

    private fun loadFixtureRoot(): JSONObject {
        val candidates = listOf(
            File("../shared/eta-parity-fixtures.json"),
            File("shared/eta-parity-fixtures.json")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate shared/eta-parity-fixtures.json from ${File(".").absolutePath}")
        return JSONObject(file.readText())
    }

    @Test
    fun androidPaceProjectionMatchesSharedParityFixturesExactly() {
        val root = loadFixtureRoot()
        val cases = root.getJSONArray("cases")
        assertTrue("Expected at least 1 parity case", cases.length() > 0)

        for (cIdx in 0 until cases.length()) {
            val tc = cases.getJSONObject(cIdx)
            val name = tc.getString("name")
            val planJson = tc.getJSONObject("plan")

            val plan = CheerPlan(
                id = "parity-plan",
                waveStartEpochMillis = planJson.getLong("waveStartEpochMillis"),
                targetPaceSecPerKm = planJson.getInt("targetPaceSecPerKm"),
                totalDistanceKm = planJson.getDouble("totalDistanceKm"),
                travelMode = planJson.getString("travelMode"),
                trafficLevel = planJson.getString("trafficLevel"),
                arrivalBufferMinutes = planJson.getInt("arrivalBufferMinutes"),
                raceStatus = RaceStatus.LIVE.name
            )

            val spotsJson = tc.getJSONArray("spots")
            val spots = (0 until spotsJson.length()).map { i ->
                val s = spotsJson.getJSONObject(i)
                ViewingSpot(
                    id = s.getString("id"),
                    orderIndex = s.getInt("orderIndex"),
                    name = s.getString("name"),
                    distanceKm = s.getDouble("distanceKm"),
                    latitude = s.getDouble("latitude"),
                    longitude = s.getDouble("longitude")
                )
            }

            val splitsJson = tc.getJSONArray("splits")
            val splits = (0 until splitsJson.length()).map { i ->
                val sp = splitsJson.getJSONObject(i)
                val createdAtMillis = sp.getLong("createdAtMillis")
                SplitCheckIn(
                    id = sp.getString("id"),
                    distanceKm = sp.getDouble("distanceKm"),
                    elapsedSeconds = sp.getInt("elapsedSeconds"),
                    observedAtEpochMillis = sp.getLong("observedAtEpochMillis"),
                    createdAt = Timestamp(Date(createdAtMillis))
                )
            }

            val expected = tc.getJSONObject("expected")
            val effectiveElapsedSeconds = tc.getInt("effectiveElapsedSeconds")

            val projectedPace = PaceProjectionEngine.computeProjectedPaceSecPerKm(
                plan.targetPaceSecPerKm,
                splits
            )
            assertEquals("[$name] projectedPaceSecPerKm", expected.getInt("projectedPaceSecPerKm"), projectedPace)

            val schedule = PaceProjectionEngine.computeSchedule(
                plan = plan,
                spots = spots,
                splits = splits,
                effectiveElapsedSeconds = effectiveElapsedSeconds
            )
            val expectedSpots = expected.getJSONArray("spots")
            assertEquals("[$name] spot count", expectedSpots.length(), schedule.size)

            schedule.forEachIndexed { idx, actual ->
                val exp = expectedSpots.getJSONObject(idx)
                assertEquals("[$name#$idx] id", exp.getString("id"), actual.spot.id)
                assertEquals("[$name#$idx] runnerEtaEpochMillis", exp.getLong("runnerEtaEpochMillis"), actual.runnerEtaEpochMillis)
                assertEquals("[$name#$idx] runnerElapsedSeconds", exp.getInt("runnerElapsedSeconds"), actual.runnerElapsedSeconds)
                assertEquals("[$name#$idx] estimatedTransferMinutes", exp.getInt("estimatedTransferMinutes"), actual.estimatedTransferMinutes)
                assertEquals("[$name#$idx] baseTransitMinutes", exp.getInt("baseTransitMinutes"), actual.baseTransitMinutes)
                assertEquals("[$name#$idx] congestionDelayMinutes", exp.getInt("congestionDelayMinutes"), actual.congestionDelayMinutes)
                assertEquals("[$name#$idx] marginMinutes", exp.getInt("marginMinutes"), actual.marginMinutes)
                assertEquals("[$name#$idx] feasibility", exp.getString("feasibility"), actual.feasibility.name)
                assertEquals("[$name#$idx] passedByRunner", exp.getBoolean("passedByRunner"), actual.passedByRunner)
            }

            val telemetry = PaceProjectionEngine.computeTelemetry(
                plan = plan,
                schedule = schedule,
                splits = splits,
                routePoints = PresetMarathonCourses.boston.routePoints,
                effectiveElapsedSeconds = effectiveElapsedSeconds,
                previewModeActive = false
            )
            assertEquals("[$name] telemetry.projectedPaceSecPerKm", expected.getInt("projectedPaceSecPerKm"), telemetry.projectedPaceSecPerKm)
            assertEquals("[$name] telemetry.projectedFinishSeconds", expected.getInt("projectedFinishSeconds"), telemetry.projectedFinishSeconds)
        }
    }
}
