package com.example.domain

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Generates course candidate viewing spots and ranks them by reachability difficulty
 * relative to a user's current non-skipped itinerary, pace, travel mode, and traffic.
 */
object SuggestedSpotRanker {

    fun courseCandidatesForPlan(
        presetCourseId: String,
        routePoints: List<RoutePoint>,
        totalDistanceKm: Double,
        useMiles: Boolean
    ): List<CandidateSpot> {
        val preset = PresetMarathonCourses.findById(presetCourseId)
        if (preset != null) {
            val onRoute = ViewingSpotOptimizer.filterAndSnapCandidatesToRoute(
                preset.candidateSpots,
                routePoints
            )
            if (onRoute.isNotEmpty()) return onRoute
        }
        return generateRouteCandidates(routePoints, totalDistanceKm, useMiles)
    }

    fun generateRouteCandidates(
        routePoints: List<RoutePoint>,
        totalDistanceKm: Double,
        useMiles: Boolean
    ): List<CandidateSpot> {
        if (routePoints.size < 2 || totalDistanceKm <= 0.5) return emptyList()
        val count = (totalDistanceKm / 3.5).roundToInt().coerceIn(5, 12)
        val spots = mutableListOf<CandidateSpot>()
        for (i in 1..count) {
            val isFinish = i == count
            val km = if (isFinish) {
                (totalDistanceKm - 0.25).coerceAtLeast(0.2)
            } else {
                (totalDistanceKm * i / (count + 0.35)).coerceIn(0.5, totalDistanceKm - 0.5)
            }
            val pt = ViewingSpotOptimizer.interpolatePointAtKm(routePoints, km)
            val marker = RaceFormatters.formatDistance(km, useMiles)
            val title = when {
                isFinish -> "Finish Chute Approach ($marker)"
                abs(km - totalDistanceKm / 2.0) < 1.5 -> "Halfway Boost ($marker)"
                else -> "$marker Course Checkpoint"
            }
            spots.add(
                CandidateSpot(
                    name = title,
                    distanceKm = km,
                    latitude = pt.lat,
                    longitude = pt.lng,
                    crowdNote = if (isFinish) {
                        "Final stretch before the finish line — stake a rail spot early."
                    } else {
                        "Spaced course checkpoint to spread out cheer coverage."
                    },
                    transitTip = "Check nearest cross-street parking or transit stop before race morning.",
                    priorityScore = if (isFinish) 1.35 else 1.05
                )
            )
        }
        return spots
    }

    fun rankSuggestions(
        candidates: List<CandidateSpot>,
        existingSpots: List<ViewingSpot>,
        skippedSpotIds: Set<String>,
        waveStartEpochMillis: Long,
        projectedPaceSecPerKm: Int,
        travelMode: TravelMode,
        trafficLevel: TrafficLevel,
        arrivalBufferMinutes: Int,
        latestSplit: SplitCheckIn? = null
    ): List<SuggestedSpotOption> {
        val existingCheerSpots = existingSpots.filter { it.isCheerStop() }
        val attendedCheerSpots = existingCheerSpots
            .filterNot { it.id.isNotBlank() && it.id in skippedSpotIds }
            .sortedBy { it.distanceKm }

        fun etaEpochForKm(km: Double): Long =
            if (latestSplit != null && km > latestSplit.distanceKm) {
                val baseEpoch = latestSplit.observedAtEpochMillis.takeIf { it > 0L }
                    ?: (waveStartEpochMillis + latestSplit.elapsedSeconds * 1000L)
                baseEpoch + ((km - latestSplit.distanceKm) * projectedPaceSecPerKm).roundToInt() * 1000L
            } else {
                waveStartEpochMillis + (km * projectedPaceSecPerKm).roundToInt() * 1000L
            }

        return candidates.map { candidate ->
            val alreadyInPlan = existingCheerSpots.any { existing ->
                existing.name.equals(candidate.name, ignoreCase = true) ||
                    abs(existing.distanceKm - candidate.distanceKm) < 0.45
            }
            val candidateEta = etaEpochForKm(candidate.distanceKm)
            val prevSpot = attendedCheerSpots.lastOrNull { it.distanceKm < candidate.distanceKm - 0.15 }
            val nextSpot = attendedCheerSpots.firstOrNull { it.distanceKm > candidate.distanceKm + 0.15 }

            val inTransfer = prevSpot?.let {
                ViewingSpotOptimizer.estimateTransfer(
                    it.latitude, it.longitude,
                    candidate.latitude, candidate.longitude,
                    travelMode, trafficLevel
                )
            }
            val outTransfer = nextSpot?.let {
                ViewingSpotOptimizer.estimateTransfer(
                    candidate.latitude, candidate.longitude,
                    it.latitude, it.longitude,
                    travelMode, trafficLevel
                )
            }

            val inMargin = if (prevSpot != null && inTransfer != null) {
                val gapMin = ((candidateEta - etaEpochForKm(prevSpot.distanceKm)) / 60_000.0).roundToInt()
                gapMin - inTransfer.totalMinutes
            } else {
                null
            }
            val outMargin = if (nextSpot != null && outTransfer != null) {
                val gapMin = ((etaEpochForKm(nextSpot.distanceKm) - candidateEta) / 60_000.0).roundToInt()
                gapMin - outTransfer.totalMinutes
            } else {
                null
            }

            val limitingMargin = when {
                inMargin != null && outMargin != null -> min(inMargin, outMargin)
                inMargin != null -> inMargin
                outMargin != null -> outMargin
                else -> arrivalBufferMinutes + 15
            }

            val primaryTransferMins = inTransfer?.totalMinutes ?: outTransfer?.totalMinutes ?: 0
            val difficulty = when {
                limitingMargin >= arrivalBufferMinutes -> SpotDifficulty.EASY
                limitingMargin >= 4 -> SpotDifficulty.TIGHT
                else -> SpotDifficulty.STRETCH
            }

            val reasonText = when {
                prevSpot == null && nextSpot == null ->
                    "Great starting cheer station"
                difficulty == SpotDifficulty.EASY && inTransfer != null ->
                    "${inTransfer.totalMinutes}m from ${prevSpot.name} · +${limitingMargin}m margin"
                difficulty == SpotDifficulty.EASY && outTransfer != null ->
                    "${outTransfer.totalMinutes}m to ${nextSpot.name} · +${limitingMargin}m margin"
                difficulty == SpotDifficulty.TIGHT && inMargin != null && (outMargin == null || inMargin <= outMargin) ->
                    "Tight from ${prevSpot?.name} (${inTransfer?.totalMinutes}m move · +${inMargin}m margin)"
                difficulty == SpotDifficulty.TIGHT ->
                    "Tight before ${nextSpot?.name} (${outTransfer?.totalMinutes}m move · +${outMargin}m margin)"
                inMargin != null && (outMargin == null || inMargin <= outMargin) ->
                    "Overlap with ${prevSpot?.name} — skip it or split your squad"
                else ->
                    "Tight before ${nextSpot?.name} — split your squad to cover both"
            }

            SuggestedSpotOption(
                candidate = candidate,
                difficulty = difficulty,
                runnerEtaEpochMillis = candidateEta,
                estimatedTransferMinutes = primaryTransferMins,
                limitingMarginMinutes = limitingMargin,
                reasonText = reasonText,
                alreadyInPlan = alreadyInPlan
            )
        }.sortedWith(
            compareBy<SuggestedSpotOption> { it.alreadyInPlan }
                .thenBy { it.difficulty.ordinal }
                .thenByDescending { it.limitingMarginMinutes }
                .thenBy { it.candidate.distanceKm }
        )
    }
}
