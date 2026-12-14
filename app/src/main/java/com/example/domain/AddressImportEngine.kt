package com.example.domain

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

data class RouteSnapResult(
    val snappedDistanceKm: Double,
    val snappedLat: Double,
    val snappedLng: Double,
    val offCourseMeters: Double
) {
    val isOffCourse: Boolean get() = offCourseMeters >= 120.0
    val isFarFromCourse: Boolean get() = offCourseMeters > 15_000.0
}

data class CourseBounds(
    val minLat: Double,
    val maxLat: Double,
    val minLng: Double,
    val maxLng: Double,
    val centerLat: Double,
    val centerLng: Double
)

data class ParsedAddressLine(
    val rawLine: String,
    val queryAddress: String,
    val suggestedName: String,
    val extractedNote: String,
    val suggestedType: SpotType
)

/**
 * Pure-Kotlin utilities for:
 * 1. Projecting any off-course lat/lng onto the closest segment of a marathon polyline
 *    (keeping exact street coordinates while snapping ETA to the nearest course distance).
 * 2. Computing course bounding boxes for Nominatim geocoding bias.
 * 3. Parsing multi-line pasted stop lists (stripping bullets/numbers, extracting parenthetical
 *    comments into notes, and auto-detecting parking stops).
 */
object AddressImportEngine {

    private val LEADING_BULLET_REGEX = Regex("""^\s*[-•*–—]+\s*""")
    private val LEADING_INDEX_REGEX = Regex("""^\s*(?:stop\s*#?\s*)?\d+\s*[.):\-]\s+""", RegexOption.IGNORE_CASE)
    private val PAREN_NOTE_REGEX = Regex("""\(([^)]+)\)""")
    private val NOTE_PARKING_KEYWORD_REGEX = Regex(
        """\b(park|parking|parked|garage|lot|deck|ramp|valet)\b""",
        RegexOption.IGNORE_CASE
    )
    private val ADDRESS_PARKING_KEYWORD_REGEX = Regex(
        """\b(parking|garage|parking\s+lot|parking\s+deck|parking\s+ramp)\b""",
        RegexOption.IGNORE_CASE
    )
    private val WHITESPACE_REGEX = Regex("""\s+""")

    fun snapPointToRoute(
        lat: Double,
        lng: Double,
        routePoints: List<RoutePoint>
    ): RouteSnapResult {
        if (routePoints.isEmpty()) {
            return RouteSnapResult(
                snappedDistanceKm = 0.0,
                snappedLat = lat,
                snappedLng = lng,
                offCourseMeters = 0.0
            )
        }
        if (routePoints.size == 1) {
            val only = routePoints.first()
            return RouteSnapResult(
                snappedDistanceKm = only.km,
                snappedLat = only.lat,
                snappedLng = only.lng,
                offCourseMeters = ViewingSpotOptimizer.haversineKm(lat, lng, only.lat, only.lng) * 1000.0
            )
        }

        var bestDistMeters = Double.POSITIVE_INFINITY
        var bestKm = routePoints.first().km
        var bestLat = routePoints.first().lat
        var bestLng = routePoints.first().lng

        for (i in 0 until routePoints.size - 1) {
            val p1 = routePoints[i]
            val p2 = routePoints[i + 1]
            val midLatRad = Math.toRadians((p1.lat + p2.lat) * 0.5)
            val cosLat = max(0.01, cos(midLatRad))

            val ax = p1.lng * cosLat
            val ay = p1.lat
            val bx = p2.lng * cosLat
            val by = p2.lat
            val px = lng * cosLat
            val py = lat

            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            val t = if (lenSq > 1e-12) {
                (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
            } else {
                0.0
            }

            val projLat = p1.lat + t * (p2.lat - p1.lat)
            val projLng = p1.lng + t * (p2.lng - p1.lng)
            val distMeters = ViewingSpotOptimizer.haversineKm(lat, lng, projLat, projLng) * 1000.0

            if (distMeters < bestDistMeters) {
                bestDistMeters = distMeters
                bestLat = projLat
                bestLng = projLng
                bestKm = p1.km + t * (p2.km - p1.km)
            }
        }

        return RouteSnapResult(
            snappedDistanceKm = bestKm,
            snappedLat = bestLat,
            snappedLng = bestLng,
            offCourseMeters = bestDistMeters
        )
    }

    fun computeCourseBounds(
        routePoints: List<RoutePoint>,
        paddingDegrees: Double = 0.14
    ): CourseBounds? {
        if (routePoints.isEmpty()) return null
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLng = Double.POSITIVE_INFINITY
        var maxLng = Double.NEGATIVE_INFINITY

        for (pt in routePoints) {
            minLat = min(minLat, pt.lat)
            maxLat = max(maxLat, pt.lat)
            minLng = min(minLng, pt.lng)
            maxLng = max(maxLng, pt.lng)
        }

        val centerLat = (minLat + maxLat) * 0.5
        val centerLng = (minLng + maxLng) * 0.5
        return CourseBounds(
            minLat = (minLat - paddingDegrees).coerceIn(-89.9, 89.9),
            maxLat = (maxLat + paddingDegrees).coerceIn(-89.9, 89.9),
            minLng = (minLng - paddingDegrees).coerceIn(-179.9, 179.9),
            maxLng = (maxLng + paddingDegrees).coerceIn(-179.9, 179.9),
            centerLat = centerLat,
            centerLng = centerLng
        )
    }

    fun parseAddressList(rawText: String): List<ParsedAddressLine> {
        val result = mutableListOf<ParsedAddressLine>()
        for (rawLine in rawText.lines()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            // Ignore pure header lines like "Stops in order:" or "Parking locations:"
            if (trimmed.endsWith(":") && trimmed.none { it.isDigit() }) continue

            var cleaned = trimmed.replace(LEADING_BULLET_REGEX, "")
            cleaned = cleaned.replace(LEADING_INDEX_REGEX, "").trim()
            if (cleaned.isEmpty()) continue

            // Extract parenthetical comments into stop note
            val notes = mutableListOf<String>()
            val withoutParens = PAREN_NOTE_REGEX.replace(cleaned) { match ->
                val noteChunk = match.groupValues[1].trim()
                if (noteChunk.isNotEmpty()) {
                    notes.add(noteChunk)
                }
                " "
            }

            val queryAddress = withoutParens
                .replace(WHITESPACE_REGEX, " ")
                .trim()
                .trimEnd('-', '–', '—', ';', ',')
                .trim()

            if (queryAddress.isEmpty()) continue

            val extractedNote = notes.joinToString(" · ").take(200)
            val isParking = NOTE_PARKING_KEYWORD_REGEX.containsMatchIn(extractedNote) ||
                ADDRESS_PARKING_KEYWORD_REGEX.containsMatchIn(queryAddress)

            val suggestedName = queryAddress
                .substringBefore(",")
                .trim()
                .ifBlank { queryAddress }
                .take(80)

            result.add(
                ParsedAddressLine(
                    rawLine = trimmed,
                    queryAddress = queryAddress,
                    suggestedName = suggestedName,
                    extractedNote = extractedNote,
                    suggestedType = if (isParking) SpotType.PARKING else SpotType.CHEER
                )
            )
        }
        return result
    }

    private val LEADING_HOUSE_NUMBER_REGEX = Regex("^\\d+[a-zA-Z]?\\s+")

    /**
     * Counts saved non-break stops whose stored pin coordinates or course-mile markers
     * have drifted out of sync with [routePoints] (e.g. after a course preset update
     * or an official GPX/KML import).
     */
    fun countStalePins(
        spots: List<ViewingSpot>,
        routePoints: List<RoutePoint>
    ): Int {
        if (routePoints.size < 2) return 0
        val maxKm = routePoints.last().km.coerceAtLeast(1.0)
        var staleCount = 0
        for (spot in spots) {
            if (spot.isBreakStop()) continue
            val isAddressOrParking = spot.isParkingStop() ||
                spot.address.isNotBlank() ||
                LEADING_HOUSE_NUMBER_REGEX.containsMatchIn(spot.name.trim())

            if (isAddressOrParking) {
                val snap = snapPointToRoute(spot.latitude, spot.longitude, routePoints)
                if (!snap.isFarFromCourse && kotlin.math.abs(snap.snappedDistanceKm - spot.distanceKm) > 0.35) {
                    staleCount++
                }
            } else {
                val safeKm = spot.distanceKm.coerceIn(0.0, maxKm)
                val expected = ViewingSpotOptimizer.interpolatePointAtKm(routePoints, safeKm)
                val driftMeters = ViewingSpotOptimizer.haversineKm(
                    spot.latitude, spot.longitude,
                    expected.lat, expected.lng
                ) * 1000.0
                if (driftMeters > 120.0) {
                    staleCount++
                }
            }
        }
        return staleCount
    }
}
