package com.example.domain

import android.net.Uri
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Imports marathon routes from:
 * 1. Public Google My Maps URLs (extracts validated `mid` and fetches KML over HTTPS)
 * 2. Local `.gpx`, `.kml`, or `.kmz` files opened via Android's Storage Access Framework
 */
object RouteImportEngine {

    private const val MAX_IMPORT_BYTES = 5 * 1024 * 1024 // 5 MB safety limit
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 12_000
    private val MAP_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]{10,80}$")

    fun extractGoogleMyMapsId(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        if (MAP_ID_REGEX.matches(trimmed)) return trimmed

        val parsed = try {
            Uri.parse(trimmed)
        } catch (_: Exception) {
            return null
        }

        val scheme = parsed.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") return null

        val host = parsed.host?.lowercase() ?: return null
        val allowedHosts = setOf("www.google.com", "google.com", "maps.google.com")
        if (host !in allowedHosts) return null

        val path = parsed.path?.lowercase().orEmpty()
        if (!path.startsWith("/maps/d/")) return null

        val mid = parsed.getQueryParameter("mid")?.trim() ?: return null
        return mid.takeIf { MAP_ID_REGEX.matches(it) }
    }

    fun fetchGoogleMyMaps(rawUrl: String): Result<ParsedGpxCourse> {
        val mapId = extractGoogleMyMapsId(rawUrl)
            ?: return Result.failure(
                IllegalArgumentException(
                    "Paste a valid Google My Maps link containing ?mid=... (e.g. google.com/maps/d/...)."
                )
            )

        // Construct strictly allowlisted HTTPS KML export URL
        var currentUrl = "https://www.google.com/maps/d/kml?mid=$mapId&forcekml=1"
        var redirects = 0

        return try {
            while (redirects < 4) {
                val url = URL(currentUrl)
                if (!isAllowedFetchHost(url.host)) {
                    return Result.failure(IllegalArgumentException("Blocked redirect to unsupported host."))
                }
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/vnd.google-earth.kml+xml, application/xml, */*")
                    setRequestProperty("User-Agent", "MilepostAndroid/1.0")
                }

                try {
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val loc = conn.getHeaderField("Location")
                            ?: return Result.failure(IllegalStateException("Map link redirect missing destination."))
                        val resolved = URL(url, loc)
                        if (resolved.protocol.lowercase() != "https" || !isAllowedFetchHost(resolved.host)) {
                            return Result.failure(IllegalArgumentException("Unsupported map redirect target."))
                        }
                        currentUrl = resolved.toString()
                        redirects++
                        continue
                    }

                    if (code == 401 || code == 403) {
                        return Result.failure(
                            IllegalStateException("This Google My Map is private. Make sure link sharing is set to 'Anyone with the link can view'.")
                        )
                    }
                    if (code !in 200..299) {
                        return Result.failure(
                            IllegalStateException("Could not download map data from Google My Maps (HTTP $code).")
                        )
                    }

                    val bytes = readBoundedBytes(conn.inputStream, MAX_IMPORT_BYTES)
                        ?: return Result.failure(IllegalArgumentException("Map file exceeds the 5 MB safety limit."))

                    return parseBytes(bytes, fallbackName = "Google My Maps Course")
                } finally {
                    conn.disconnect()
                }
            }
            Result.failure(IllegalStateException("Too many redirects while loading Google My Maps."))
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException("Could not fetch Google My Maps link: ${e.localizedMessage ?: "Network error"}")
            )
        }
    }

    fun parseStream(inputStream: InputStream, fallbackName: String = "Imported Route"): Result<ParsedGpxCourse> {
        val bytes = readBoundedBytes(inputStream, MAX_IMPORT_BYTES)
            ?: return Result.failure(IllegalArgumentException("Route file exceeds the 5 MB size limit."))
        return parseBytes(bytes, fallbackName)
    }

    private fun parseBytes(rawBytes: ByteArray, fallbackName: String): Result<ParsedGpxCourse> {
        if (rawBytes.size < 16) {
            return Result.failure(IllegalArgumentException("Selected route file appears to be empty."))
        }

        // Detect ZIP / KMZ header ("PK\x03\x04")
        val xmlBytes = if (rawBytes[0] == 0x50.toByte() && rawBytes[1] == 0x4B.toByte()) {
            extractKmlFromKmz(rawBytes)
                ?: return Result.failure(IllegalArgumentException("KMZ archive did not contain a readable KML map."))
        } else {
            rawBytes
        }

        val headerSnippet = String(xmlBytes, 0, minOf(xmlBytes.size, 600), Charsets.UTF_8).lowercase()
        return when {
            headerSnippet.contains("<kml") || headerSnippet.contains("<placemark") || headerSnippet.contains("<linestring") -> {
                parseKml(ByteArrayInputStream(xmlBytes), fallbackName)
            }
            headerSnippet.contains("<gpx") || headerSnippet.contains("<trkpt") || headerSnippet.contains("<rtept") -> {
                GpxRouteParser.parse(ByteArrayInputStream(xmlBytes), fallbackName)
            }
            headerSnippet.contains("<html") || headerSnippet.contains("<!doctype html") -> {
                Result.failure(
                    IllegalArgumentException("Received a web page instead of map XML. Ensure the Google My Map is public.")
                )
            }
            else -> {
                // Attempt KML first, fall back to GPX
                parseKml(ByteArrayInputStream(xmlBytes), fallbackName).recoverCatching {
                    GpxRouteParser.parse(ByteArrayInputStream(xmlBytes), fallbackName).getOrThrow()
                }
            }
        }
    }

    private fun extractKmlFromKmz(zipBytes: ByteArray): ByteArray? {
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            var entriesChecked = 0
            while (entry != null && entriesChecked < 50) {
                entriesChecked++
                val name = entry.name.lowercase()
                if (!entry.isDirectory && name.endsWith(".kml")) {
                    return readBoundedBytes(zis, MAX_IMPORT_BYTES)
                }
                entry = zis.nextEntry
            }
        }
        return null
    }

    private data class KmlTrack(
        val name: String,
        val coords: List<Pair<Double, Double>>,
        val lengthKm: Double
    )

    private data class KmlPoint(
        val name: String,
        val description: String,
        val lat: Double,
        val lng: Double
    )

    private fun parseKml(inputStream: InputStream, fallbackName: String): Result<ParsedGpxCourse> {
        return try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(inputStream, null)

            var docName: String? = null
            var inPlacemark = false
            var inLineString = false
            var inPoint = false
            var currentTag: String? = null

            var pmName = ""
            var pmDesc = ""
            val coordBuffer = StringBuilder()

            val tracks = mutableListOf<KmlTrack>()
            val pointMarkers = mutableListOf<KmlPoint>()

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name?.substringAfter(":")?.lowercase().orEmpty()
                        currentTag = tag
                        when (tag) {
                            "placemark" -> {
                                inPlacemark = true
                                pmName = ""
                                pmDesc = ""
                            }
                            "linestring" -> {
                                inLineString = true
                                coordBuffer.setLength(0)
                            }
                            "point" -> {
                                inPoint = true
                                coordBuffer.setLength(0)
                            }
                            "coordinates" -> {
                                coordBuffer.setLength(0)
                            }
                        }
                    }
                    XmlPullParser.TEXT -> {
                        val text = parser.text.orEmpty()
                        when (currentTag) {
                            "name" -> {
                                val trimmed = text.trim()
                                if (trimmed.isNotEmpty()) {
                                    if (inPlacemark) {
                                        if (pmName.isEmpty()) pmName = trimmed
                                    } else if (docName == null) {
                                        docName = trimmed
                                    }
                                }
                            }
                            "description" -> {
                                if (inPlacemark && pmDesc.length < 220) {
                                    pmDesc += text.trim()
                                }
                            }
                            "coordinates" -> {
                                if (inLineString || inPoint) {
                                    coordBuffer.append(text)
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name?.substringAfter(":")?.lowercase().orEmpty()
                        when (tag) {
                            "coordinates" -> {
                                val parsedCoords = parseKmlCoordinates(coordBuffer.toString())
                                if (inLineString && parsedCoords.size >= 2) {
                                    val len = computeRawLengthKm(parsedCoords)
                                    if (len >= 0.2) {
                                        tracks.add(KmlTrack(pmName, parsedCoords, len))
                                    }
                                } else if (inPoint && parsedCoords.isNotEmpty()) {
                                    val first = parsedCoords.first()
                                    if (pmName.isNotBlank()) {
                                        pointMarkers.add(
                                            KmlPoint(
                                                name = pmName.take(64),
                                                description = stripSimpleTags(pmDesc).take(160),
                                                lat = first.first,
                                                lng = first.second
                                            )
                                        )
                                    }
                                }
                                coordBuffer.setLength(0)
                            }
                            "linestring" -> inLineString = false
                            "point" -> inPoint = false
                            "placemark" -> inPlacemark = false
                        }
                        currentTag = null
                    }
                }
                eventType = parser.next()
            }

            if (tracks.isEmpty()) {
                return Result.failure(
                    IllegalArgumentException("No route line found in this KML map. Make sure the map includes a drawn course path.")
                )
            }

            // Prefer a full marathon track if multiple race distances (5K, Half, Full) exist on the map
            val chosenCoords = selectPrimaryMarathonTrack(tracks)
            val fullPoints = mutableListOf<RoutePoint>()
            var totalKm = 0.0
            fullPoints.add(RoutePoint(chosenCoords.first().first, chosenCoords.first().second, 0.0))
            for (i in 1 until chosenCoords.size) {
                val seg = ViewingSpotOptimizer.haversineKm(
                    chosenCoords[i - 1].first, chosenCoords[i - 1].second,
                    chosenCoords[i].first, chosenCoords[i].second
                )
                if (seg < 15.0 || chosenCoords.size < 25) {
                    totalKm += seg
                    fullPoints.add(RoutePoint(chosenCoords[i].first, chosenCoords[i].second, totalKm))
                }
            }

            if (totalKm < 0.5) {
                return Result.failure(IllegalArgumentException("Imported route distance is too short (under 0.5 km)."))
            }

            val downsampled = downsample(fullPoints, maxPoints = 96)
            val candidates = buildKmlCandidates(downsampled, pointMarkers, totalKm)
            val cleanName = (docName ?: tracks.maxByOrNull { it.lengthKm }?.name ?: fallbackName)
                .trim()
                .take(80)
                .ifBlank { "Imported Marathon Course" }

            Result.success(
                ParsedGpxCourse(
                    name = cleanName,
                    totalDistanceKm = totalKm.coerceAtMost(99.5),
                    routePoints = downsampled,
                    candidateSpots = candidates
                )
            )
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Could not parse KML route: ${e.localizedMessage ?: "Invalid KML"}"))
        }
    }

    private fun selectPrimaryMarathonTrack(tracks: List<KmlTrack>): List<Pair<Double, Double>> {
        // 1. Check if a single track is marathon-length (~35–48 km) or explicitly named Marathon (and not Half)
        val explicitMarathon = tracks
            .filter {
                val n = it.name.lowercase()
                n.contains("marathon") && !n.contains("half") && it.lengthKm >= 15.0
            }
            .maxByOrNull { it.lengthKm }
        if (explicitMarathon != null && explicitMarathon.lengthKm >= 28.0) {
            return explicitMarathon.coords
        }

        // 2. If the longest single track is already >= 25 km, use it directly
        val longest = tracks.maxByOrNull { it.lengthKm }!!
        if (longest.lengthKm >= 25.0 || tracks.size == 1) {
            return longest.coords
        }

        // 3. Many Google My Maps race maps split the full marathon into sequential LineString segments
        //    (e.g., Miles 1-5, Miles 5-10, etc.). Stitch tracks whose endpoints connect cleanly (< 1.2 km).
        val stitched = mutableListOf<Pair<Double, Double>>()
        val remaining = tracks.toMutableList()
        stitched.addAll(remaining.removeAt(0).coords)
        var progressed = true
        while (remaining.isNotEmpty() && progressed) {
            progressed = false
            val tail = stitched.last()
            var bestIdx = -1
            var bestDist = Double.MAX_VALUE
            var reverseBest = false
            for (i in remaining.indices) {
                val dStart = ViewingSpotOptimizer.haversineKm(tail.first, tail.second, remaining[i].coords.first().first, remaining[i].coords.first().second)
                val dEnd = ViewingSpotOptimizer.haversineKm(tail.first, tail.second, remaining[i].coords.last().first, remaining[i].coords.last().second)
                if (dStart < bestDist) {
                    bestDist = dStart
                    bestIdx = i
                    reverseBest = false
                }
                if (dEnd < bestDist) {
                    bestDist = dEnd
                    bestIdx = i
                    reverseBest = true
                }
            }
            if (bestIdx != -1 && bestDist < 1.5) {
                val seg = remaining.removeAt(bestIdx).coords
                stitched.addAll(if (reverseBest) seg.asReversed() else seg)
                progressed = true
            }
        }
        return if (computeRawLengthKm(stitched) > longest.lengthKm) stitched else longest.coords
    }

    private fun parseKmlCoordinates(raw: String): List<Pair<Double, Double>> {
        val result = mutableListOf<Pair<Double, Double>>()
        val tokens = raw.trim().split(Regex("\\s+"))
        for (token in tokens) {
            if (token.isBlank()) continue
            val parts = token.split(",")
            if (parts.size >= 2) {
                // KML coordinate order is strictly: longitude,latitude[,altitude]
                val lng = parts[0].toDoubleOrNull()
                val lat = parts[1].toDoubleOrNull()
                if (lat != null && lng != null && lat in -90.0..90.0 && lng in -180.0..180.0) {
                    result.add(lat to lng)
                }
            }
        }
        return result
    }

    private fun computeRawLengthKm(coords: List<Pair<Double, Double>>): Double {
        var total = 0.0
        for (i in 1 until coords.size) {
            total += ViewingSpotOptimizer.haversineKm(
                coords[i - 1].first, coords[i - 1].second,
                coords[i].first, coords[i].second
            )
        }
        return total
    }

    private fun downsample(points: List<RoutePoint>, maxPoints: Int): List<RoutePoint> {
        if (points.size <= maxPoints) return points
        val out = mutableListOf<RoutePoint>()
        val step = (points.size - 1).toDouble() / (maxPoints - 1)
        for (i in 0 until maxPoints) {
            out.add(points[(i * step).roundToInt().coerceIn(0, points.lastIndex)])
        }
        return out
    }

    private fun buildKmlCandidates(
        points: List<RoutePoint>,
        markers: List<KmlPoint>,
        totalKm: Double
    ): List<CandidateSpot> {
        val spots = mutableListOf<CandidateSpot>()

        // Project map placemarks that lie close to the marathon course (< 0.6 km)
        markers.forEach { mk ->
            val nearest = points.minByOrNull {
                ViewingSpotOptimizer.haversineKm(mk.lat, mk.lng, it.lat, it.lng)
            } ?: return@forEach
            val distToRoute = ViewingSpotOptimizer.haversineKm(mk.lat, mk.lng, nearest.lat, nearest.lng)
            val alreadyNear = spots.any { abs(it.distanceKm - nearest.km) < totalKm * 0.06 }
            if (distToRoute <= 0.65 && !alreadyNear && spots.size < 6) {
                spots.add(
                    CandidateSpot(
                        name = mk.name,
                        distanceKm = nearest.km,
                        latitude = nearest.lat,
                        longitude = nearest.lng,
                        crowdNote = mk.description.ifBlank { "Official course landmark imported from Google My Maps." },
                        transitTip = "Tap Maps for live race-day directions and nearby parking.",
                        priorityScore = 1.35
                    )
                )
            }
        }

        // Fill remaining strategic course intervals so optimizer always has rich options
        val fractions = listOf(0.14, 0.27, 0.40, 0.52, 0.65, 0.78, 0.89, 0.96)
        fractions.forEachIndexed { idx, frac ->
            val targetKm = totalKm * frac
            val alreadyNear = spots.any { abs(it.distanceKm - targetKm) < totalKm * 0.07 }
            if (!alreadyNear) {
                val pt = ViewingSpotOptimizer.interpolatePointAtKm(points, targetKm)
                val miles = targetKm / KM_PER_MILE
                val label = when {
                    frac >= 0.94 -> "Final Stretch (${String.format("%.1f", miles)} mi)"
                    frac in 0.48..0.55 -> "Halfway Point (${String.format("%.1f", miles)} mi)"
                    else -> "Milepost ${idx + 1} (${String.format("%.1f", miles)} mi)"
                }
                val loopLater = points.firstOrNull {
                    it.km > targetKm + 4.0 &&
                        ViewingSpotOptimizer.haversineKm(pt.lat, pt.lng, it.lat, it.lng) < 0.45
                }
                spots.add(
                    CandidateSpot(
                        name = label,
                        distanceKm = targetKm,
                        latitude = pt.lat,
                        longitude = pt.lng,
                        crowdNote = if (loopLater != null) {
                            "Loop crossover spot — catch your runner twice from the same neighborhood!"
                        } else {
                            "Optimal viewing candidate extracted from imported course map."
                        },
                        transitTip = "Tap Maps for live turn-by-turn directions.",
                        priorityScore = if (loopLater != null) 1.45 else 1.1
                    )
                )
            }
        }

        return spots.sortedBy { it.distanceKm }
    }

    private fun isAllowedFetchHost(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return h == "www.google.com" ||
            h == "google.com" ||
            h == "maps.google.com" ||
            h.endsWith(".googleusercontent.com") ||
            h.endsWith(".gstatic.com")
    }

    private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray? {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        var total = 0
        while (true) {
            val read = stream.read(chunk)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            buffer.write(chunk, 0, read)
        }
        return buffer.toByteArray()
    }

    private fun stripSimpleTags(input: String): String =
        input.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()
}
