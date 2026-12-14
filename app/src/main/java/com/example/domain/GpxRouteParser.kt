package com.example.domain

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import kotlin.math.roundToInt

data class ParsedGpxCourse(
    val name: String,
    val totalDistanceKm: Double,
    val routePoints: List<RoutePoint>,
    val candidateSpots: List<CandidateSpot>
)

object GpxRouteParser {

    fun parse(
        inputStream: InputStream,
        fallbackName: String = "Custom GPX Route",
        maxPoints: Int = 96
    ): Result<ParsedGpxCourse> {
        return try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(inputStream, null)

            var trackName: String? = null
            var inNameTag = false
            val rawCoords = mutableListOf<Pair<Double, Double>>()
            val namedWaypoints = mutableListOf<Triple<Double, Double, String>>()
            var currentWptLat: Double? = null
            var currentWptLng: Double? = null
            var currentWptName: String? = null

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name?.lowercase()
                        when (tag) {
                            "trkpt", "rtept" -> {
                                val lat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull()
                                val lon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull()
                                if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                                    rawCoords.add(lat to lon)
                                }
                            }
                            "wpt" -> {
                                currentWptLat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull()
                                currentWptLng = parser.getAttributeValue(null, "lon")?.toDoubleOrNull()
                                currentWptName = null
                            }
                            "name" -> inNameTag = true
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inNameTag) {
                            val text = parser.text?.trim().orEmpty()
                            if (text.isNotEmpty()) {
                                if (currentWptLat != null) {
                                    currentWptName = text
                                } else if (trackName == null) {
                                    trackName = text
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name?.lowercase()
                        if (tag == "name") inNameTag = false
                        if (tag == "wpt") {
                            val lat = currentWptLat
                            val lng = currentWptLng
                            val wptName = currentWptName
                            if (lat != null && lng != null && !wptName.isNullOrBlank()) {
                                namedWaypoints.add(Triple(lat, lng, wptName))
                            }
                            currentWptLat = null
                            currentWptLng = null
                            currentWptName = null
                        }
                    }
                }
                eventType = parser.next()
            }

            if (rawCoords.size < 2) {
                return Result.failure(IllegalArgumentException("GPX file must contain at least 2 track or route points."))
            }

            // Build cumulative distance along raw points
            val fullPoints = mutableListOf<RoutePoint>()
            var totalKm = 0.0
            fullPoints.add(RoutePoint(rawCoords.first().first, rawCoords.first().second, 0.0))
            for (i in 1 until rawCoords.size) {
                val seg = ViewingSpotOptimizer.haversineKm(
                    rawCoords[i - 1].first, rawCoords[i - 1].second,
                    rawCoords[i].first, rawCoords[i].second
                )
                // Ignore GPS jumps > 10km in a single step unless route only has sparse points
                if (seg < 15.0 || rawCoords.size < 25) {
                    totalKm += seg
                    fullPoints.add(RoutePoint(rawCoords[i].first, rawCoords[i].second, totalKm))
                }
            }

            if (totalKm < 0.5) {
                return Result.failure(IllegalArgumentException("GPX route distance is too short (under 0.5 km)."))
            }

            val downsampled = simplifyRoutePoints(fullPoints, maxPoints = maxPoints.coerceIn(20, 280))
            val candidates = extractCandidates(downsampled, namedWaypoints, totalKm)
            val cleanName = (trackName ?: fallbackName).take(80).ifBlank { "Custom GPX Route" }

            Result.success(
                ParsedGpxCourse(
                    name = cleanName,
                    totalDistanceKm = totalKm.coerceAtMost(99.5),
                    routePoints = downsampled,
                    candidateSpots = candidates
                )
            )
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Could not parse GPX file: ${e.localizedMessage ?: "Invalid XML"}"))
        }
    }

    /**
     * Turn-preserving Douglas-Peucker simplification bounded to [maxPoints] vertices.
     * Preserves sharp street corners and exact cumulative km along the route rather than
     * cutting diagonally across city blocks like uniform index sampling.
     */
    internal fun simplifyRoutePoints(points: List<RoutePoint>, maxPoints: Int): List<RoutePoint> {
        if (points.size <= maxPoints || maxPoints < 2) return points

        val meanLatRad = Math.toRadians(points.sumOf { it.lat } / points.size)
        val lngScale = kotlin.math.cos(meanLatRad).coerceAtLeast(0.2)

        fun perpDist(p: RoutePoint, a: RoutePoint, b: RoutePoint): Double {
            val ax = a.lng * lngScale
            val ay = a.lat
            val bx = b.lng * lngScale
            val by = b.lat
            val px = p.lng * lngScale
            val py = p.lat
            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            if (lenSq <= 1e-18) return kotlin.math.hypot(px - ax, py - ay)
            val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
            return kotlin.math.hypot(px - (ax + t * dx), py - (ay + t * dy))
        }

        fun runDp(epsilon: Double): List<RoutePoint> {
            val keep = BooleanArray(points.size)
            keep[0] = true
            keep[points.lastIndex] = true
            val stack = ArrayDeque<Pair<Int, Int>>()
            stack.addLast(0 to points.lastIndex)
            while (stack.isNotEmpty()) {
                val (start, end) = stack.removeLast()
                var maxDist = -1.0
                var splitIdx = -1
                val a = points[start]
                val b = points[end]
                for (i in (start + 1) until end) {
                    val d = perpDist(points[i], a, b)
                    if (d > maxDist) {
                        maxDist = d
                        splitIdx = i
                    }
                }
                if (maxDist > epsilon && splitIdx != -1) {
                    keep[splitIdx] = true
                    stack.addLast(start to splitIdx)
                    stack.addLast(splitIdx to end)
                }
            }
            val out = ArrayList<RoutePoint>(points.size)
            for (i in points.indices) {
                if (keep[i]) out.add(points[i])
            }
            return out
        }

        // Binary search for the tightest tolerance that fits within maxPoints
        var lo = 0.00001 // ~1.1 m
        var hi = 0.05    // ~5.5 km
        var best = runDp(hi)
        if (best.size > maxPoints) {
            // Fallback uniform cap if route has extreme zigzags
            val capped = mutableListOf<RoutePoint>()
            val step = (best.size - 1).toDouble() / (maxPoints - 1)
            for (i in 0 until maxPoints) {
                capped.add(best[(i * step).roundToInt().coerceIn(0, best.lastIndex)])
            }
            return capped
        }
        repeat(16) {
            val mid = (lo + hi) * 0.5
            val candidate = runDp(mid)
            if (candidate.size <= maxPoints) {
                best = candidate
                hi = mid
            } else {
                lo = mid
            }
        }
        return best
    }

    private fun extractCandidates(
        points: List<RoutePoint>,
        namedWaypoints: List<Triple<Double, Double, String>>,
        totalKm: Double
    ): List<CandidateSpot> {
        val spots = mutableListOf<CandidateSpot>()

        // 1. Include up to 4 named waypoints projected onto nearest route point
        namedWaypoints.take(4).forEach { (lat, lng, label) ->
            val nearest = points.minByOrNull {
                ViewingSpotOptimizer.haversineKm(lat, lng, it.lat, it.lng)
            } ?: return@forEach
            spots.add(
                CandidateSpot(
                    name = label.take(64),
                    distanceKm = nearest.km,
                    latitude = nearest.lat,
                    longitude = nearest.lng,
                    crowdNote = "Custom GPX waypoint along the course.",
                    transitTip = "Tap Navigate in Maps for live street or transit routing.",
                    priorityScore = 1.35
                )
            )
        }

        // 2. Sample strategic spectator milestones (12%, 25%, 38%, 50%, 63%, 76%, 88%, 96%)
        val fractions = listOf(0.14, 0.27, 0.40, 0.52, 0.65, 0.78, 0.89, 0.96)
        fractions.forEachIndexed { idx, frac ->
            val targetKm = totalKm * frac
            val pt = ViewingSpotOptimizer.interpolatePointAtKm(points, targetKm)
            val alreadyClose = spots.any { kotlin.math.abs(it.distanceKm - targetKm) < totalKm * 0.06 }
            if (!alreadyClose) {
                val miles = targetKm / KM_PER_MILE
                val label = when {
                    frac >= 0.94 -> "Final Stretch (${String.format("%.1f", miles)} mi)"
                    frac in 0.48..0.55 -> "Halfway Hub (${String.format("%.1f", miles)} mi)"
                    else -> "Course Milepost ${idx + 1} (${String.format("%.1f", miles)} mi)"
                }
                // Check if route loops back near this point later (double-sight bonus!)
                val laterLoopPoint = points.firstOrNull {
                    it.km > targetKm + 4.0 &&
                        ViewingSpotOptimizer.haversineKm(pt.lat, pt.lng, it.lat, it.lng) < 0.45
                }
                val bonusNote = if (laterLoopPoint != null) {
                    "Loop crossover! You can cheer here twice as the route passes back nearby."
                } else {
                    "Clear course-side sighting zone computed from imported GPX track."
                }
                spots.add(
                    CandidateSpot(
                        name = label,
                        distanceKm = targetKm,
                        latitude = pt.lat,
                        longitude = pt.lng,
                        crowdNote = bonusNote,
                        transitTip = "Use Maps handoff for nearest transit stop or walking path.",
                        priorityScore = if (laterLoopPoint != null) 1.45 else 1.1
                    )
                )
            }
        }

        return spots.sortedBy { it.distanceKm }
    }
}
