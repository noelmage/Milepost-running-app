package com.example.data

import android.content.Context
import android.util.Log
import com.example.domain.RoutePoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max

enum class RoadClass(val drawOrder: Int) {
    TERTIARY(0),
    SECONDARY(1),
    PRIMARY(2),
    TRUNK(3),
    MOTORWAY(4);

    companion object {
        fun fromOsmHighway(highway: String): RoadClass? = when (highway) {
            "motorway", "motorway_link" -> MOTORWAY
            "trunk", "trunk_link" -> TRUNK
            "primary", "primary_link" -> PRIMARY
            "secondary", "secondary_link" -> SECONDARY
            "tertiary", "tertiary_link" -> TERTIARY
            else -> null
        }

        fun fromCode(code: Int): RoadClass = entries.firstOrNull { it.drawOrder == code } ?: TERTIARY
    }
}

data class MajorRoadSegment(
    val id: Long,
    val roadClass: RoadClass,
    val name: String,
    val ref: String,
    val points: List<RoutePoint>
)

data class RoadBoundingBox(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
    val includeSecondary: Boolean,
    val includeTertiary: Boolean = false
) {
    val cacheKey: String
        get() = String.format(
            Locale.US,
            "v2_%.2f_%.2f_%.2f_%.2f_%s",
            south,
            west,
            north,
            east,
            when {
                includeTertiary -> "ter"
                includeSecondary -> "sec"
                else -> "pri"
            }
        )
}

sealed interface MajorRoadsState {
    data object Idle : MajorRoadsState
    data object Loading : MajorRoadsState
    data class Loaded(val roads: List<MajorRoadSegment>) : MajorRoadsState
    data object Unavailable : MajorRoadsState
}

/**
 * Fetches and caches real OpenStreetMap major road polylines (motorways, trunks,
 * primary and secondary arterials) for any race route's bounding box via Overpass API.
 * Races Overpass mirrors in parallel for fast first-load and uses a two-tier memory + disk cache
 * so race maps work instantly and offline on race day.
 */
object MajorRoadsRepository {
    private const val TAG = "MajorRoadsRepository"
    private const val CACHE_DIR_NAME = "major_roads"
    private const val CACHE_TTL_MS = 14L * 24L * 60L * 60L * 1000L // 14 days
    private const val MAX_SPAN_DEG = 0.65
    private const val SECONDARY_MAX_SPAN_DEG = 0.32
    private const val TERTIARY_MAX_SPAN_DEG = 0.24
    private const val SIMPLIFY_EPSILON_DEG = 0.00010
    private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024 // 4 MB cap

    private val overpassEndpoints = listOf(
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
        "https://overpass-api.de/api/interpreter"
    )

    private val memoryCache = ConcurrentHashMap<String, List<MajorRoadSegment>>()
    private val keyLocks = ConcurrentHashMap<String, Mutex>()

    fun computeBoundingBox(
        routePoints: List<RoutePoint>,
        extraPoints: List<RoutePoint> = emptyList()
    ): RoadBoundingBox? {
        if (routePoints.size < 2) return null

        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLng = Double.POSITIVE_INFINITY
        var maxLng = Double.NEGATIVE_INFINITY

        fun absorb(pt: RoutePoint) {
            if (!pt.lat.isFinite() || !pt.lng.isFinite()) return
            if (pt.lat < minLat) minLat = pt.lat
            if (pt.lat > maxLat) maxLat = pt.lat
            if (pt.lng < minLng) minLng = pt.lng
            if (pt.lng > maxLng) maxLng = pt.lng
        }

        routePoints.forEach(::absorb)
        extraPoints.forEach(::absorb)
        if (!minLat.isFinite() || !minLng.isFinite()) return null

        val latSpan = max(0.01, maxLat - minLat)
        val lngSpan = max(0.01, maxLng - minLng)
        val padLat = max(0.008, latSpan * 0.24)
        val padLng = max(0.008, lngSpan * 0.24)

        val midLat = (minLat + maxLat) / 2.0
        val midLng = (minLng + maxLng) / 2.0
        val halfLat = minOf((latSpan / 2.0) + padLat, MAX_SPAN_DEG / 2.0)
        val halfLng = minOf((lngSpan / 2.0) + padLng, MAX_SPAN_DEG / 2.0)

        // Quantize to 0.01 deg (~1.1 km) so slight spot adjustments hit the same cache entry
        val south = (floor((midLat - halfLat) * 100.0) / 100.0).coerceIn(-85.0, 85.0)
        val north = (ceil((midLat + halfLat) * 100.0) / 100.0).coerceIn(-85.0, 85.0)
        val west = (floor((midLng - halfLng) * 100.0) / 100.0).coerceIn(-180.0, 180.0)
        val east = (ceil((midLng + halfLng) * 100.0) / 100.0).coerceIn(-180.0, 180.0)

        if (north <= south || east <= west) return null
        val maxSpan = max(north - south, east - west)
        val includeSecondary = maxSpan <= SECONDARY_MAX_SPAN_DEG
        val includeTertiary = maxSpan <= TERTIARY_MAX_SPAN_DEG

        return RoadBoundingBox(
            south = south,
            west = west,
            north = north,
            east = east,
            includeSecondary = includeSecondary,
            includeTertiary = includeTertiary
        )
    }

    fun getCachedInMemory(bbox: RoadBoundingBox): List<MajorRoadSegment>? =
        memoryCache[bbox.cacheKey]

    fun isCachedOnDisk(context: Context, bbox: RoadBoundingBox): Boolean {
        val cacheFile = File(File(context.cacheDir, CACHE_DIR_NAME), "${bbox.cacheKey}.json")
        return cacheFile.exists() && cacheFile.length() > 2L
    }

    suspend fun loadMajorRoads(
        context: Context,
        bbox: RoadBoundingBox,
        forceRefresh: Boolean = false
    ): List<MajorRoadSegment>? {
        val key = bbox.cacheKey
        if (!forceRefresh) {
            memoryCache[key]?.let { return it }
        }

        val lock = keyLocks.computeIfAbsent(key) { Mutex() }
        return lock.withLock {
            if (!forceRefresh) {
                memoryCache[key]?.let { return@withLock it }
            }

            withContext(Dispatchers.IO) {
                val cacheFile = File(File(context.cacheDir, CACHE_DIR_NAME), "$key.json")

                if (!forceRefresh) {
                    readDiskCache(cacheFile)?.let { cached ->
                        memoryCache[key] = cached
                        return@withContext cached
                    }
                }

                val fetched = fetchFromOverpassParallel(bbox)
                if (fetched != null) {
                    memoryCache[key] = fetched
                    writeDiskCache(cacheFile, fetched)
                    return@withContext fetched
                }

                // Fallback to stale disk cache if network failed
                readDiskCache(cacheFile, ignoreTtl = true)?.let { stale ->
                    memoryCache[key] = stale
                    return@withContext stale
                }

                null
            }
        }
    }

    /**
     * Races all configured Overpass mirrors concurrently and returns the first valid result,
     * immediately cancelling slower mirrors to minimize first-load latency.
     */
    private suspend fun fetchFromOverpassParallel(bbox: RoadBoundingBox): List<MajorRoadSegment>? {
        val highwayRegex = when {
            bbox.includeTertiary -> "^(motorway|trunk|primary|secondary|tertiary)$"
            bbox.includeSecondary -> "^(motorway|trunk|primary|secondary)$"
            else -> "^(motorway|trunk|primary)$"
        }
        val query = String.format(
            Locale.US,
            "[out:json][timeout:16];way[\"highway\"~\"%s\"](%.4f,%.4f,%.4f,%.4f);out tags geom;",
            highwayRegex,
            bbox.south,
            bbox.west,
            bbox.north,
            bbox.east
        )
        val postBody = "data=${URLEncoder.encode(query, "UTF-8")}".toByteArray(Charsets.UTF_8)

        return coroutineScope {
            val results = Channel<List<MajorRoadSegment>?>(capacity = overpassEndpoints.size)
            val jobs = overpassEndpoints.map { endpoint ->
                launch(Dispatchers.IO) {
                    val fetched = fetchSingleEndpoint(endpoint, postBody)
                    results.trySend(fetched)
                }
            }

            var winner: List<MajorRoadSegment>? = null
            var completed = 0
            while (completed < jobs.size) {
                val candidate = results.receive()
                completed += 1
                if (candidate != null) {
                    winner = candidate
                    break
                }
            }

            jobs.forEach { it.cancel() }
            results.close()
            winner
        }
    }

    private fun fetchSingleEndpoint(endpoint: String, postBody: ByteArray): List<MajorRoadSegment>? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                instanceFollowRedirects = false
                connectTimeout = 8_000
                readTimeout = 16_000
                setRequestProperty("User-Agent", "MilepostAndroid/1.0 (Marathon Supporter Map)")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                setFixedLengthStreamingMode(postBody.size)
            }
            connection.outputStream.use { it.write(postBody) }

            val code = connection.responseCode
            if (code in 200..299) {
                val rawBytes = connection.inputStream.use { readBoundedBytes(it, MAX_RESPONSE_BYTES) }
                if (rawBytes == null) {
                    Log.w(TAG, "Overpass endpoint $endpoint exceeded response size limit")
                    return null
                }
                val body = rawBytes.toString(Charsets.UTF_8)
                val trimmed = body.trimStart()
                if (trimmed.isEmpty() || !trimmed.startsWith("{")) {
                    Log.w(TAG, "Overpass endpoint $endpoint returned non-JSON response")
                    null
                } else {
                    parseOverpassResponse(trimmed)
                }
            } else {
                Log.w(TAG, "Overpass endpoint $endpoint returned HTTP $code")
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Overpass endpoint $endpoint failed: ${e.message}")
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun parseOverpassResponse(jsonText: String): List<MajorRoadSegment> {
        val root = JSONObject(jsonText)
        val elements = root.optJSONArray("elements") ?: return emptyList()
        val segments = ArrayList<MajorRoadSegment>(elements.length())

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            if (el.optString("type") != "way") continue

            val tags = el.optJSONObject("tags") ?: continue
            val highway = tags.optString("highway")
            val roadClass = RoadClass.fromOsmHighway(highway) ?: continue

            val geom = el.optJSONArray("geometry") ?: continue
            if (geom.length() < 2) continue

            val rawPoints = ArrayList<RoutePoint>(geom.length())
            for (j in 0 until geom.length()) {
                val node = geom.optJSONObject(j) ?: continue
                val lat = node.optDouble("lat", Double.NaN)
                val lon = node.optDouble("lon", Double.NaN)
                if (lat.isFinite() && lon.isFinite()) {
                    rawPoints.add(RoutePoint(lat = lat, lng = lon))
                }
            }
            if (rawPoints.size < 2) continue

            val simplified = simplifyPolyline(rawPoints, SIMPLIFY_EPSILON_DEG)
            val cleanRef = tags.optString("ref", "")
                .split(';')
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                .orEmpty()
            val cleanName = tags.optString("name", "").trim()

            segments.add(
                MajorRoadSegment(
                    id = el.optLong("id", i.toLong()),
                    roadClass = roadClass,
                    name = cleanName,
                    ref = cleanRef,
                    points = simplified
                )
            )
        }

        // Draw secondary first, then primary, trunk, and motorway on top
        segments.sortBy { it.roadClass.drawOrder }
        return segments
    }

    private fun simplifyPolyline(points: List<RoutePoint>, epsilon: Double): List<RoutePoint> {
        if (points.size <= 3) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true

        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to points.lastIndex)

        while (stack.isNotEmpty()) {
            val (start, end) = stack.removeLast()
            var maxDist = 0.0
            var splitIndex = -1
            val a = points[start]
            val b = points[end]

            for (i in (start + 1) until end) {
                val dist = perpendicularDistance(points[i], a, b)
                if (dist > maxDist) {
                    maxDist = dist
                    splitIndex = i
                }
            }

            if (maxDist > epsilon && splitIndex != -1) {
                keep[splitIndex] = true
                stack.addLast(start to splitIndex)
                stack.addLast(splitIndex to end)
            }
        }

        val result = ArrayList<RoutePoint>(points.size)
        for (i in points.indices) {
            if (keep[i]) result.add(points[i])
        }
        return result
    }

    private fun perpendicularDistance(p: RoutePoint, a: RoutePoint, b: RoutePoint): Double {
        val dx = b.lng - a.lng
        val dy = b.lat - a.lat
        if (dx == 0.0 && dy == 0.0) {
            return hypot(p.lng - a.lng, p.lat - a.lat)
        }
        val numerator = abs(dy * p.lng - dx * p.lat + b.lng * a.lat - b.lat * a.lng)
        return numerator / hypot(dx, dy)
    }

    private fun readDiskCache(file: File, ignoreTtl: Boolean = false): List<MajorRoadSegment>? {
        if (!file.exists() || file.length() > MAX_RESPONSE_BYTES) return null
        if (!ignoreTtl && (System.currentTimeMillis() - file.lastModified()) > CACHE_TTL_MS) {
            return null
        }
        return try {
            val text = file.readText(Charsets.UTF_8)
            val arr = JSONArray(text)
            val result = ArrayList<MajorRoadSegment>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val ptsArr = obj.optJSONArray("p") ?: continue
                val pts = ArrayList<RoutePoint>(ptsArr.length())
                for (j in 0 until ptsArr.length()) {
                    val pair = ptsArr.optJSONArray(j) ?: continue
                    if (pair.length() >= 2) {
                        pts.add(RoutePoint(pair.getDouble(0), pair.getDouble(1)))
                    }
                }
                if (pts.size >= 2) {
                    result.add(
                        MajorRoadSegment(
                            id = obj.optLong("i", i.toLong()),
                            roadClass = RoadClass.fromCode(obj.optInt("c", 0)),
                            name = obj.optString("n", ""),
                            ref = obj.optString("r", ""),
                            points = pts
                        )
                    )
                }
            }
            result.sortBy { it.roadClass.drawOrder }
            result
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading road disk cache: ${e.message}")
            null
        }
    }

    private fun writeDiskCache(file: File, segments: List<MajorRoadSegment>) {
        try {
            file.parentFile?.mkdirs()
            val arr = JSONArray()
            for (seg in segments) {
                val ptsArr = JSONArray()
                for (pt in seg.points) {
                    ptsArr.put(JSONArray().put(pt.lat).put(pt.lng))
                }
                arr.put(
                    JSONObject()
                        .put("i", seg.id)
                        .put("c", seg.roadClass.drawOrder)
                        .put("n", seg.name)
                        .put("r", seg.ref)
                        .put("p", ptsArr)
                )
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(arr.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed writing road disk cache: ${e.message}")
        }
    }

    private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray? {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val remaining = maxBytes - buffer.size()
            val read = stream.read(chunk, 0, minOf(chunk.size, remaining + 1))
            if (read == -1) return buffer.toByteArray()
            if (read > remaining) return null
            buffer.write(chunk, 0, read)
        }
    }
}
