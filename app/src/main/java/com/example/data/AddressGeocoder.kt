package com.example.data

import android.content.Context
import android.util.Log
import com.example.domain.AddressImportEngine
import com.example.domain.CourseBounds
import com.example.domain.LocationInputResolver
import com.example.domain.ParsedAddressLine
import com.example.domain.PresetMarathonCourses
import com.example.domain.RoutePoint
import com.example.domain.SpotType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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

data class GeocodedAddressMatch(
    val query: String,
    val displayAddress: String,
    val suggestedName: String,
    val latitude: Double,
    val longitude: Double,
    val snappedDistanceKm: Double,
    val offCourseMeters: Double,
    val sourceLabel: String,
    val fromCache: Boolean = false
) {
    val isOffCourse: Boolean get() = offCourseMeters >= 120.0
    val isFarFromCourse: Boolean get() = offCourseMeters > 15_000.0
}

data class BulkAddressPreviewItem(
    val id: String,
    val rawLine: String,
    val queryAddress: String,
    val name: String,
    val address: String,
    val note: String,
    val spotType: SpotType,
    val selected: Boolean,
    val latitude: Double?,
    val longitude: Double?,
    val snappedDistanceKm: Double?,
    val offCourseMeters: Double?,
    val errorMessage: String? = null
) {
    val isResolved: Boolean get() = latitude != null && longitude != null && snappedDistanceKm != null
    val isOffCourse: Boolean get() = (offCourseMeters ?: 0.0) >= 120.0
    val isFarFromCourse: Boolean get() = (offCourseMeters ?: 0.0) > 15_000.0
}

/**
 * Resolves street addresses, Plus Codes, Google Maps links, and lat/lng coordinates
 * biased toward the active marathon course using free OpenStreetMap Nominatim with
 * local disk + memory caching and polite sequential rate-limiting for bulk imports.
 */
object AddressGeocoder {

    private const val TAG = "AddressGeocoder"
    private const val USER_AGENT = "MilepostMarathonApp/1.0 (Android)"
    private const val CACHE_FILE_NAME = "milepost_geocode_cache_v1.json"
    private const val CACHE_TTL_MS = 14L * 24L * 60L * 60L * 1000L // 14 days
    private const val MAX_CACHE_ENTRIES = 300
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val MAX_RESPONSE_BYTES = 131_072 // 128 KB cap
    private const val NOMINATIM_MIN_GAP_MS = 1_100L

    private data class CachedEntry(
        val displayAddress: String,
        val latitude: Double,
        val longitude: Double,
        val savedAtMillis: Long
    )

    private val memoryCache = ConcurrentHashMap<String, CachedEntry>()
    private val regionHintCache = ConcurrentHashMap<String, String>()
    @Volatile
    private var diskLoaded = false
    @Volatile
    private var lastNetworkCallMillis = 0L

    suspend fun resolveCourseRegionHint(
        context: Context,
        presetCourseId: String,
        routePoints: List<RoutePoint>
    ): String {
        val presetCity = PresetMarathonCourses.findById(presetCourseId)?.city?.trim().orEmpty()
        if (presetCity.isNotEmpty()) return presetCity

        val bounds = AddressImportEngine.computeCourseBounds(routePoints) ?: return ""
        val key = String.format(Locale.US, "region_%.2f_%.2f", bounds.centerLat, bounds.centerLng)
        regionHintCache[key]?.let { return it }

        ensureDiskLoaded(context)
        memoryCache[key]?.let { cached ->
            if (System.currentTimeMillis() - cached.savedAtMillis <= CACHE_TTL_MS) {
                regionHintCache[key] = cached.displayAddress
                return cached.displayAddress
            }
        }

        return withContext(Dispatchers.IO) {
            val fetched = reverseGeocodeRegion(bounds.centerLat, bounds.centerLng)
            if (fetched.isNotBlank()) {
                regionHintCache[key] = fetched
                putCacheEntry(
                    context,
                    key,
                    CachedEntry(fetched, bounds.centerLat, bounds.centerLng, System.currentTimeMillis())
                )
            }
            fetched
        }
    }

    suspend fun geocodeSingle(
        context: Context,
        rawInput: String,
        routePoints: List<RoutePoint>,
        regionHint: String
    ): Result<GeocodedAddressMatch> = withContext(Dispatchers.IO) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Enter a street address, Plus Code, or Maps link."))
        }

        val bounds = AddressImportEngine.computeCourseBounds(routePoints)

        // 1. Direct offline/fast path: coordinates, Google Maps link, or Plus Code
        val direct = LocationInputResolver.resolve(trimmed, bounds?.centerLat, bounds?.centerLng)
        if (direct.isSuccess) {
            val loc = direct.getOrThrow()
            val snap = AddressImportEngine.snapPointToRoute(loc.latitude, loc.longitude, routePoints)
            val label = loc.suggestedName?.takeIf { it.isNotBlank() } ?: trimmed.take(80)
            return@withContext Result.success(
                GeocodedAddressMatch(
                    query = trimmed,
                    displayAddress = trimmed.take(160),
                    suggestedName = label,
                    latitude = loc.latitude,
                    longitude = loc.longitude,
                    snappedDistanceKm = snap.snappedDistanceKm,
                    offCourseMeters = snap.offCourseMeters,
                    sourceLabel = loc.sourceLabel,
                    fromCache = true
                )
            )
        }

        ensureDiskLoaded(context)
        val cacheKey = buildCacheKey(trimmed, regionHint)
        val now = System.currentTimeMillis()
        memoryCache[cacheKey]?.let { cached ->
            if (now - cached.savedAtMillis <= CACHE_TTL_MS) {
                val snap = AddressImportEngine.snapPointToRoute(cached.latitude, cached.longitude, routePoints)
                return@withContext Result.success(
                    GeocodedAddressMatch(
                        query = trimmed,
                        displayAddress = cached.displayAddress.take(160),
                        suggestedName = trimmed.substringBefore(",").trim().ifBlank { cached.displayAddress }.take(80),
                        latitude = cached.latitude,
                        longitude = cached.longitude,
                        snappedDistanceKm = snap.snappedDistanceKm,
                        offCourseMeters = snap.offCourseMeters,
                        sourceLabel = "Cached Address",
                        fromCache = true
                    )
                )
            }
        }

        try {
            currentCoroutineContext().ensureActive()
            val hasCityComma = trimmed.contains(",")
            val candidates = mutableListOf<NominatimResult>()

            if (!hasCityComma && regionHint.isNotBlank()) {
                candidates.addAll(queryNominatim("$trimmed, $regionHint", bounds))
            }
            if (candidates.isEmpty()) {
                candidates.addAll(queryNominatim(trimmed, bounds))
            }

            if (candidates.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "Address not found. Try adding the city and state (e.g. \"$trimmed, ${regionHint.ifBlank { "City, ST" }}\")."
                    )
                )
            }

            // Prefer candidate closest to the marathon course polyline
            val best = candidates.minBy { cand ->
                AddressImportEngine.snapPointToRoute(cand.lat, cand.lng, routePoints).offCourseMeters
            }
            val snap = AddressImportEngine.snapPointToRoute(best.lat, best.lng, routePoints)
            val cleanDisplay = formatCleanDisplayAddress(best.displayName, trimmed)

            putCacheEntry(
                context,
                cacheKey,
                CachedEntry(cleanDisplay, best.lat, best.lng, System.currentTimeMillis())
            )

            Result.success(
                GeocodedAddressMatch(
                    query = trimmed,
                    displayAddress = cleanDisplay.take(160),
                    suggestedName = trimmed.substringBefore(",").trim().ifBlank { cleanDisplay }.take(80),
                    latitude = best.lat,
                    longitude = best.lng,
                    snappedDistanceKm = snap.snappedDistanceKm,
                    offCourseMeters = snap.offCourseMeters,
                    sourceLabel = "OpenStreetMap",
                    fromCache = false
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Geocode failed for '$trimmed': ${e.message}")
            Result.failure(
                IllegalStateException("Could not reach address lookup (${e.localizedMessage ?: "offline"}). Check connection or try coordinates.")
            )
        }
    }

    suspend fun geocodeBulkList(
        context: Context,
        parsedLines: List<ParsedAddressLine>,
        presetCourseId: String,
        routePoints: List<RoutePoint>,
        onProgress: (completed: Int, total: Int, currentQuery: String) -> Unit = { _, _, _ -> }
    ): List<BulkAddressPreviewItem> {
        if (parsedLines.isEmpty()) return emptyList()
        val regionHint = resolveCourseRegionHint(context, presetCourseId, routePoints)
        val items = mutableListOf<BulkAddressPreviewItem>()

        parsedLines.forEachIndexed { idx, line ->
            currentCoroutineContext().ensureActive()
            onProgress(idx, parsedLines.size, line.queryAddress)

            val res = geocodeSingle(context, line.queryAddress, routePoints, regionHint)
            items.add(
                res.fold(
                    onSuccess = { match ->
                        BulkAddressPreviewItem(
                            id = "bulk_${idx}_${line.queryAddress.hashCode()}",
                            rawLine = line.rawLine,
                            queryAddress = line.queryAddress,
                            name = line.suggestedName.ifBlank { match.suggestedName },
                            address = match.displayAddress,
                            note = line.extractedNote,
                            spotType = line.suggestedType,
                            selected = !match.isFarFromCourse,
                            latitude = match.latitude,
                            longitude = match.longitude,
                            snappedDistanceKm = match.snappedDistanceKm,
                            offCourseMeters = match.offCourseMeters,
                            errorMessage = if (match.isFarFromCourse) {
                                "Far from race course — verify city/state or edit address"
                            } else {
                                null
                            }
                        )
                    },
                    onFailure = { err ->
                        BulkAddressPreviewItem(
                            id = "bulk_${idx}_${line.queryAddress.hashCode()}",
                            rawLine = line.rawLine,
                            queryAddress = line.queryAddress,
                            name = line.suggestedName,
                            address = line.queryAddress.take(160),
                            note = line.extractedNote,
                            spotType = line.suggestedType,
                            selected = false,
                            latitude = null,
                            longitude = null,
                            snappedDistanceKm = null,
                            offCourseMeters = null,
                            errorMessage = err.message ?: "Address not found"
                        )
                    }
                )
            )
        }

        onProgress(parsedLines.size, parsedLines.size, "")
        return items
    }

    private data class NominatimResult(
        val lat: Double,
        val lng: Double,
        val displayName: String
    )

    private suspend fun throttleNominatim() {
        val elapsed = System.currentTimeMillis() - lastNetworkCallMillis
        if (elapsed in 0 until NOMINATIM_MIN_GAP_MS) {
            delay(NOMINATIM_MIN_GAP_MS - elapsed)
        }
        lastNetworkCallMillis = System.currentTimeMillis()
    }

    private suspend fun queryNominatim(query: String, bounds: CourseBounds?): List<NominatimResult> {
        throttleNominatim()
        val encoded = URLEncoder.encode(query, "UTF-8")
        val viewboxPart = if (bounds != null) {
            String.format(
                Locale.US,
                "&viewbox=%.5f,%.5f,%.5f,%.5f&bounded=0",
                bounds.minLng, bounds.maxLat, bounds.maxLng, bounds.minLat
            )
        } else {
            ""
        }
        val url = URL("https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&limit=3$viewboxPart&q=$encoded")
        val body = fetchHttpsText(url) ?: return emptyList()
        val arr = JSONArray(body)
        val results = mutableListOf<NominatimResult>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val lat = obj.optString("lat").toDoubleOrNull() ?: continue
            val lng = obj.optString("lon").toDoubleOrNull() ?: continue
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) continue
            val display = obj.optString("display_name", "").trim()
            results.add(NominatimResult(lat, lng, display))
        }
        return results
    }

    private suspend fun reverseGeocodeRegion(lat: Double, lng: Double): String {
        return try {
            throttleNominatim()
            val url = URL(
                String.format(
                    Locale.US,
                    "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=10&lat=%.5f&lon=%.5f",
                    lat, lng
                )
            )
            val body = fetchHttpsText(url) ?: return ""
            val obj = JSONObject(body)
            val addr = obj.optJSONObject("address") ?: return ""
            val city = listOf("city", "town", "village", "municipality", "county")
                .firstNotNullOfOrNull { key -> addr.optString(key, "").trim().takeIf { it.isNotEmpty() } }
                .orEmpty()
            val state = addr.optString("state", "").trim()
            val country = addr.optString("country_code", "").uppercase(Locale.US)
            listOf(city, state, if (country != "US") country else "")
                .filter { it.isNotBlank() }
                .joinToString(", ")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Reverse region lookup failed: ${e.message}")
            ""
        }
    }

    private fun fetchHttpsText(url: URL): String? {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) return null
            readBoundedString(conn.inputStream, MAX_RESPONSE_BYTES)
        } finally {
            conn.disconnect()
        }
    }

    private fun readBoundedString(stream: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (total < maxBytes) {
            val read = stream.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (read <= 0) break
            out.write(buf, 0, read)
            total += read
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun formatCleanDisplayAddress(nominatimDisplay: String, fallbackQuery: String): String {
        if (nominatimDisplay.isBlank()) return fallbackQuery.take(160)
        // Nominatim returns verbose comma-separated chains; keep the first 3-4 informative parts
        val parts = nominatimDisplay.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val condensed = when {
            parts.size >= 4 -> parts.take(4).joinToString(", ")
            parts.isNotEmpty() -> parts.joinToString(", ")
            else -> fallbackQuery
        }
        return condensed.take(160)
    }

    private fun buildCacheKey(query: String, regionHint: String): String =
        "${query.trim().lowercase(Locale.US)}|${regionHint.trim().lowercase(Locale.US)}"

    private fun ensureDiskLoaded(context: Context) {
        if (diskLoaded) return
        synchronized(this) {
            if (diskLoaded) return
            try {
                val file = File(context.cacheDir, CACHE_FILE_NAME)
                if (file.exists() && file.length() <= 512_000L) {
                    val root = JSONObject(file.readText(Charsets.UTF_8))
                    val now = System.currentTimeMillis()
                    val keys = root.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val entry = root.optJSONObject(k) ?: continue
                        val savedAt = entry.optLong("savedAt", 0L)
                        if (now - savedAt <= CACHE_TTL_MS) {
                            memoryCache[k] = CachedEntry(
                                displayAddress = entry.optString("display", ""),
                                latitude = entry.optDouble("lat", 0.0),
                                longitude = entry.optDouble("lng", 0.0),
                                savedAtMillis = savedAt
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not load geocode cache: ${e.message}")
            } finally {
                diskLoaded = true
            }
        }
    }

    private fun putCacheEntry(context: Context, key: String, entry: CachedEntry) {
        memoryCache[key] = entry
        if (memoryCache.size > MAX_CACHE_ENTRIES) {
            val oldest = memoryCache.entries.minByOrNull { it.value.savedAtMillis }?.key
            if (oldest != null) memoryCache.remove(oldest)
        }
        synchronized(this) {
            try {
                val root = JSONObject()
                memoryCache.forEach { (k, v) ->
                    root.put(
                        k,
                        JSONObject().apply {
                            put("display", v.displayAddress)
                            put("lat", v.latitude)
                            put("lng", v.longitude)
                            put("savedAt", v.savedAtMillis)
                        }
                    )
                }
                File(context.cacheDir, CACHE_FILE_NAME).writeText(root.toString(), Charsets.UTF_8)
            } catch (e: Exception) {
                Log.w(TAG, "Could not save geocode cache: ${e.message}")
            }
        }
    }
}
