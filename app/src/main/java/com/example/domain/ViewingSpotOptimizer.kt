package com.example.domain

import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class TransferEstimate(
    val groundDistanceKm: Double,
    val baseTransitMinutes: Int,
    val congestionDelayMinutes: Int
) {
    val totalMinutes: Int get() = baseTransitMinutes + congestionDelayMinutes
}

object ViewingSpotOptimizer {

    private const val EARTH_RADIUS_KM = 6371.0
    private const val URBAN_DETOUR_FACTOR = 1.28

    fun haversineKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        val c = 2 * atan2(sqrt(a), sqrt(max(0.0, 1.0 - a)))
        return EARTH_RADIUS_KM * c
    }

    fun estimateTransfer(
        fromLat: Double,
        fromLng: Double,
        toLat: Double,
        toLng: Double,
        travelMode: TravelMode,
        trafficLevel: TrafficLevel
    ): TransferEstimate {
        val straightKm = haversineKm(fromLat, fromLng, toLat, toLng)
        val urbanKm = straightKm * URBAN_DETOUR_FACTOR
        // For short hops (< 1.4 km), walking is faster than waiting for a train
        val effectiveMode = if (travelMode == TravelMode.TRANSIT_WALK && urbanKm < 1.35) {
            TravelMode.WALK
        } else {
            travelMode
        }
        val rawTravelMins = (urbanKm / effectiveMode.speedKmPerHour) * 60.0 + effectiveMode.baseOverheadMinutes
        val baseMins = ceil(rawTravelMins).toInt().coerceIn(3, 180)
        val congestionExtra = ceil(
            rawTravelMins * (trafficLevel.travelMultiplier - 1.0) + trafficLevel.crossingPenaltyMinutes
        ).toInt().coerceIn(0, 120)

        return TransferEstimate(
            groundDistanceKm = urbanKm,
            baseTransitMinutes = baseMins,
            congestionDelayMinutes = congestionExtra
        )
    }

    /**
     * Selects an optimal, time-feasible chain of viewing spots along the course given
     * runner pace, spectator travel mode, crowd congestion, and arrival buffer.
     * Uses dynamic programming over candidate spots ordered by course distance.
     */
    fun optimizeSpots(
        candidates: List<CandidateSpot>,
        targetPaceSecPerKm: Int,
        travelMode: TravelMode,
        trafficLevel: TrafficLevel,
        arrivalBufferMinutes: Int,
        maxSpots: Int = 5
    ): List<ViewingSpot> {
        val sorted = candidates.sortedBy { it.distanceKm }
        if (sorted.isEmpty()) return emptyList()
        if (sorted.size == 1) {
            val c = sorted.first()
            return listOf(
                ViewingSpot(
                    orderIndex = 0,
                    name = c.name,
                    distanceKm = c.distanceKm,
                    latitude = c.latitude,
                    longitude = c.longitude,
                    crowdNote = c.crowdNote,
                    transitTip = c.transitTip,
                    locked = false,
                    transitMinutes = 0,
                    congestionMinutes = 0
                )
            )
        }

        // DP state: best score and parent chain ending at candidate i with count k
        val n = sorted.size
        val bestScore = DoubleArray(n) { Double.NEGATIVE_INFINITY }
        val prevIndex = IntArray(n) { -1 }
        val chainLength = IntArray(n) { 1 }

        for (i in 0 until n) {
            bestScore[i] = sorted[i].priorityScore
            for (j in 0 until i) {
                if (chainLength[j] >= maxSpots) continue
                val runnerGapMin = ((sorted[i].distanceKm - sorted[j].distanceKm) * targetPaceSecPerKm) / 60.0
                if (runnerGapMin < 14.0) continue

                val transfer = estimateTransfer(
                    sorted[j].latitude, sorted[j].longitude,
                    sorted[i].latitude, sorted[i].longitude,
                    travelMode, trafficLevel
                )
                val margin = runnerGapMin - transfer.totalMinutes
                if (margin >= arrivalBufferMinutes) {
                    // Reward comfortable margins & spread along the marathon
                    val comfortBonus = min(margin - arrivalBufferMinutes, 18.0) * 0.02
                    val score = bestScore[j] + sorted[i].priorityScore + comfortBonus
                    if (score > bestScore[i]) {
                        bestScore[i] = score
                        prevIndex[i] = j
                        chainLength[i] = chainLength[j] + 1
                    }
                }
            }
        }

        // Pick best terminal candidate
        var bestEnd = 0
        for (i in 1 until n) {
            if (bestScore[i] > bestScore[bestEnd]) {
                bestEnd = i
            }
        }

        val chosen = mutableListOf<CandidateSpot>()
        var cursor = bestEnd
        while (cursor != -1) {
            chosen.add(sorted[cursor])
            cursor = prevIndex[cursor]
        }
        chosen.reverse()

        // Ensure at least 2 spots if course has multiple candidates and strict buffer squeezed to 1
        if (chosen.size == 1 && sorted.size >= 2) {
            val first = sorted.first()
            val last = sorted.last()
            chosen.clear()
            chosen.add(first)
            if (last.distanceKm - first.distanceKm > 3.0) {
                chosen.add(last)
            }
        }

        return chosen.mapIndexed { idx, candidate ->
            val transfer = if (idx == 0) {
                null
            } else {
                val prev = chosen[idx - 1]
                estimateTransfer(
                    prev.latitude, prev.longitude,
                    candidate.latitude, candidate.longitude,
                    travelMode, trafficLevel
                )
            }
            ViewingSpot(
                orderIndex = idx,
                name = candidate.name,
                distanceKm = candidate.distanceKm,
                latitude = candidate.latitude,
                longitude = candidate.longitude,
                crowdNote = candidate.crowdNote,
                transitTip = candidate.transitTip,
                locked = false,
                transitMinutes = transfer?.baseTransitMinutes ?: 0,
                congestionMinutes = transfer?.congestionDelayMinutes ?: 0
            )
        }
    }

    fun interpolatePointAtKm(routePoints: List<RoutePoint>, targetKm: Double): RoutePoint {
        if (routePoints.isEmpty()) return RoutePoint()
        if (targetKm <= routePoints.first().km) return routePoints.first()
        if (targetKm >= routePoints.last().km) return routePoints.last()

        for (i in 1 until routePoints.size) {
            val p1 = routePoints[i - 1]
            val p2 = routePoints[i]
            if (targetKm in p1.km..p2.km) {
                val span = p2.km - p1.km
                val frac = if (span > 0.0001) (targetKm - p1.km) / span else 0.0
                return RoutePoint(
                    lat = p1.lat + (p2.lat - p1.lat) * frac,
                    lng = p1.lng + (p2.lng - p1.lng) * frac,
                    km = targetKm
                )
            }
        }
        return routePoints.last()
    }
}

private val splitOrder = compareBy<SplitCheckIn> { it.distanceKm }.thenBy { it.observationEpochMillis() }

internal fun mergeRaceSplits(shared: List<SplitCheckIn>, queued: List<SplitCheckIn>): List<SplitCheckIn> =
    (shared + queued).distinctBy { it.id }.sortedWith(splitOrder)

private fun SplitCheckIn.projectionEpochMillis(plan: CheerPlan): Long =
    observedAtEpochMillis.takeIf { it > 0 } ?: (plan.waveStartEpochMillis + elapsedSeconds * 1000L)

private fun elapsedAt(plan: CheerPlan, epochMillis: Long): Int =
    ((epochMillis - plan.waveStartEpochMillis) / 1000L).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

object PaceProjectionEngine {

    /**
     * Projects future runner pace by blending observed split pace with target pace
     * so live check-ins smoothly update all downstream viewing ETAs.
     */
    fun computeProjectedPaceSecPerKm(
        targetPaceSecPerKm: Int,
        splits: List<SplitCheckIn>
    ): Int {
        val validSplits = splits
            .filter { it.distanceKm >= 1.0 && it.elapsedSeconds > 0 }
            .sortedWith(splitOrder)

        if (validSplits.isEmpty()) return targetPaceSecPerKm

        val latest = validSplits.last()
        val observedOverallPace = latest.elapsedSeconds.toDouble() / latest.distanceKm

        // If we have 2+ splits at least 2km apart, incorporate recent segment trend
        val recentSegmentPace = if (validSplits.size >= 2) {
            val prev = validSplits[validSplits.size - 2]
            val deltaKm = latest.distanceKm - prev.distanceKm
            val deltaSec = latest.elapsedSeconds - prev.elapsedSeconds
            if (deltaKm >= 1.5 && deltaSec > 0) {
                deltaSec.toDouble() / deltaKm
            } else {
                observedOverallPace
            }
        } else {
            observedOverallPace
        }

        // Weight increases with distance covered so early miles don't wildly over-swing
        val progressWeight = (latest.distanceKm / 12.0).coerceIn(0.35, 0.85)
        val observedBlend = observedOverallPace * 0.55 + recentSegmentPace * 0.45
        val projected = observedBlend * progressWeight + targetPaceSecPerKm * (1.0 - progressWeight)
        return projected.roundToInt().coerceIn(150, 900)
    }

    fun computeSchedule(
        plan: CheerPlan,
        spots: List<ViewingSpot>,
        splits: List<SplitCheckIn>,
        effectiveElapsedSeconds: Int
    ): List<ComputedSpotSchedule> {
        val sortedSpots = spots.sortedWith(compareBy<ViewingSpot> { it.distanceKm }.thenBy { it.orderIndex })
        val validSplits = splits.filter { it.distanceKm > 0.0 }.sortedWith(splitOrder)
        val latestSplit = validSplits.lastOrNull()
        val projectedPace = computeProjectedPaceSecPerKm(plan.targetPaceSecPerKm, validSplits)
        val travelMode = plan.parsedTravelMode()
        val trafficLevel = plan.parsedTrafficLevel()

        var prevRunnerElapsedSec: Int? = null
        var prevSpot: ViewingSpot? = null

        return sortedSpots.mapIndexed { idx, spot ->
            val etaEpoch = if (latestSplit != null && spot.distanceKm > latestSplit.distanceKm) {
                val remainingKm = spot.distanceKm - latestSplit.distanceKm
                latestSplit.projectionEpochMillis(plan) + (remainingKm * projectedPace).roundToInt() * 1000L
            } else if (latestSplit != null && kotlin.math.abs(spot.distanceKm - latestSplit.distanceKm) < 0.15) {
                latestSplit.projectionEpochMillis(plan)
            } else {
                plan.waveStartEpochMillis + (spot.distanceKm * projectedPace).roundToInt() * 1000L
            }
            val runnerElapsedSec = elapsedAt(plan, etaEpoch)

            val priorSpot = prevSpot
            val transfer = if (idx == 0 || priorSpot == null) {
                null
            } else {
                ViewingSpotOptimizer.estimateTransfer(
                    priorSpot.latitude, priorSpot.longitude,
                    spot.latitude, spot.longitude,
                    travelMode, trafficLevel
                )
            }

            val priorElapsedSec = prevRunnerElapsedSec
            val marginMinutes = if (transfer == null || priorElapsedSec == null) {
                plan.arrivalBufferMinutes + 10
            } else {
                val gapMinutes = ((runnerElapsedSec - priorElapsedSec) / 60.0).roundToInt()
                gapMinutes - transfer.totalMinutes
            }

            val leaveByEpoch = if (transfer != null) {
                etaEpoch - (transfer.totalMinutes + plan.arrivalBufferMinutes) * 60_000L
            } else {
                etaEpoch - plan.arrivalBufferMinutes * 60_000L
            }

            val rating = when {
                idx == 0 -> FeasibilityRating.COMFORTABLE
                marginMinutes >= plan.arrivalBufferMinutes -> FeasibilityRating.COMFORTABLE
                marginMinutes >= 4 -> FeasibilityRating.TIGHT
                else -> FeasibilityRating.AT_RISK
            }

            val passed = effectiveElapsedSeconds > runnerElapsedSec + 120

            prevRunnerElapsedSec = runnerElapsedSec
            prevSpot = spot

            ComputedSpotSchedule(
                spot = spot,
                runnerEtaEpochMillis = etaEpoch,
                runnerElapsedSeconds = runnerElapsedSec,
                recommendedLeavePrevEpochMillis = leaveByEpoch,
                estimatedTransferMinutes = transfer?.totalMinutes ?: 0,
                baseTransitMinutes = transfer?.baseTransitMinutes ?: 0,
                congestionDelayMinutes = transfer?.congestionDelayMinutes ?: 0,
                marginMinutes = marginMinutes,
                feasibility = rating,
                passedByRunner = passed,
                distanceFromPrevKm = transfer?.groundDistanceKm
            )
        }
    }

    fun computeTelemetry(
        plan: CheerPlan,
        schedule: List<ComputedSpotSchedule>,
        splits: List<SplitCheckIn>,
        routePoints: List<RoutePoint>,
        effectiveElapsedSeconds: Int,
        previewModeActive: Boolean
    ): LiveRaceTelemetry {
        val validSplits = splits.filter { it.distanceKm > 0.0 }.sortedWith(splitOrder)
        val latestSplit = validSplits.lastOrNull()
        val latestElapsed = latestSplit?.let { elapsedAt(plan, it.projectionEpochMillis(plan)) } ?: 0
        val projectedPace = computeProjectedPaceSecPerKm(plan.targetPaceSecPerKm, validSplits)
        val paceDelta = projectedPace - plan.targetPaceSecPerKm

        val estimatedKm = when {
            effectiveElapsedSeconds <= 0 -> 0.0
            latestSplit != null && effectiveElapsedSeconds >= latestElapsed -> {
                val extraSec = effectiveElapsedSeconds - latestElapsed
                (latestSplit.distanceKm + extraSec.toDouble() / projectedPace).coerceIn(0.0, plan.totalDistanceKm)
            }
            else -> {
                (effectiveElapsedSeconds.toDouble() / projectedPace).coerceIn(0.0, plan.totalDistanceKm)
            }
        }

        val projectedFinishSec = if (latestSplit != null) {
            latestElapsed +
                ((plan.totalDistanceKm - latestSplit.distanceKm).coerceAtLeast(0.0) * projectedPace).roundToInt()
        } else {
            (plan.totalDistanceKm * projectedPace).roundToInt()
        }

        val position = ViewingSpotOptimizer.interpolatePointAtKm(routePoints, estimatedKm)
        val nextSpot = schedule.firstOrNull { !it.passedByRunner }
        val minsUntilNext = nextSpot?.let {
            ((it.runnerElapsedSeconds - effectiveElapsedSeconds) / 60.0).roundToInt().coerceAtLeast(0)
        }

        return LiveRaceTelemetry(
            effectiveElapsedSeconds = effectiveElapsedSeconds.coerceAtLeast(0),
            estimatedDistanceKm = estimatedKm,
            projectedPaceSecPerKm = projectedPace,
            paceDeltaSecPerKm = paceDelta,
            projectedFinishSeconds = projectedFinishSec,
            runnerPosition = position,
            latestSplit = latestSplit,
            nextSpot = nextSpot,
            minutesUntilNextSpot = minsUntilNext,
            previewModeActive = previewModeActive
        )
    }
}
