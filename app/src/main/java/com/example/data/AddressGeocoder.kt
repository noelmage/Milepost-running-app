package com.example.data

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.util.Log
import com.example.domain.AddressImportEngine
import com.example.domain.CourseBounds
import com.example.domain.LocationInputResolver
import com.example.domain.ParsedAddressLine
import com.example.domain.PresetMarathonCourses
import com.example.domain.RoutePoint
import com.example.domain.RouteSnapResult
import com.example.domain.SpotType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
import kotlin.coroutines.resume
import kotlin.math.max

data class GeocodedAddressMatch(
    val query: String,
    val displayAddress: String,
    val suggestedName: String,
    val latitude: Double,
    val longitude: Double,
    val snappedDistanceKm: Double,
    val offCourseMeters: Double,
    val sourceLabel: String,
    val fromCache: Boolean = false,
    val isApproximate: Boolean = false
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
 * biased toward the active marathon course using a high-precision multi-tier lookup:
 * 1. Direct coordinates / Google Maps links / Plus Codes
 * 2. Android platform Geocoder (rooftop/parcel precision when available)
 * 3. Public-domain U.S. Census TIGER Geocoder (street-range house number interpolation)
 * 4. OpenStreetMap Nominatim (bounded course search with house-number scoring & directional fallback)
 */
object AddressGeocoder {

    private const val TAG = "AddressGeocoder"
    private const val USER_AGENT = "MilepostMarathonApp/1.0 (Android)"
    private const val CACHE_FILE_NAME = "milepost_geocode_cache_v2.json"
    private const val CACHE_TTL_MS = 14L * 24L * 60L * 60L * 1000L // 14 days
    private const val MAX_CACHE_ENTRIES = 300
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val MAX_RESPONSE_BYTES = 131_072 // 128 KB cap
    private const val NOMINATIM_MIN_GAP_MS = 1_100L
    private const val IN_REGION_MAX_METERS = 35_000.0

    private const val PRECISION_STREET_APPROX = 1
    private const val PRECISION_PLACE = 2
    private const val PRECISION_EXACT_HOUSE = 3

    private val LEADING_HOUSE_NUM_REGEX = Regex("^(\\d+[a-zA-Z]?)\\s+")
    private val TRAILING_US_DIRECTIONAL_REGEX = Regex(
        "\\b(St|Street|Ave|Avenue|Dr|Drive|Ln|Lane|Rd|Road|Blvd|Boulevard|Pkwy|Parkway|Way|Ct|Court|Pl|Place|Cir|Circle|Ter|Terrace|Trl|Trail)\\.?\\s+(NE|NW|SE|SW|N|S|E|W)\\b",
        RegexOption.IGNORE_CASE
    )

    private data class CachedEntry(
        val displayAddress: String,
        val latitude: Double,
        val longitude: Double,
        val savedAtMillis: Long,
        val isApproximate: Boolean = false
    )

    private data class GeocodeCandidate(
        val lat: Double,
        val lng: Double,
        val displayName: String,
        val precisionRank: Int,
        val sourceLabel: String
    )

    private val memoryCache = ConcurrentHashMap<String, CachedEntry>()
    private val regionHintCache = ConcurrentHashMap<String, String>()
    @Volatile
    private var diskLoaded = false
    @Volatile
    private var lastNetworkCallMillis = 0L

    internal fun extractRequestedHouseNumber(query: String): String? =
        LEADING_HOUSE_NUM_REGEX.find(query.trim())?.groupValues?.getOrNull(1)?.lowercase(Locale.US)

    internal fun stripUsDirectionalSuffix(query: String): String? {
        val trimmed = query.trim()
        val replaced = TRAILING_US_DIRECTIONAL_REGEX.replace(trimmed, "$1")
        return replaced.takeIf { it != trimmed && it.isNotBlank() }
    }

    private fun isLikelyUsBounds(bounds: CourseBounds?): Boolean {
        if (bounds == null) return false
        return bounds.centerLat in 18.0..72.0 && bounds.centerLng in -179.0..-65.0
    }

    private fun expandSearchBounds(bounds: CourseBounds): CourseBounds {
        val latSpan = max(0.02, bounds.maxLat - bounds.minLat)
        val lngSpan = max(0.02, bounds.maxLng - bounds.minLng)
        val padLat = max(0.18, latSpan * 0.45)
        val padLng = max(0.18, lngSpan * 0.45)
        return CourseBounds(
            minLat = (bounds.minLat - padLat).coerceIn(-85.0, 85.0),
            maxLat = (bounds.maxLat + padLat).coerceIn(-85.0, 85.0),
            minLng = (bounds.minLng - padLng).coerceIn(-180.0, 180.0),
            maxLng = (bounds.maxLng + padLng).coerceIn(-180.0, 180.0),
            centerLat = bounds.centerLat,
            centerLng = bounds.centerLng
        )
    }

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
        regionHint: String,
        bypassCache: Boolean = false
    ): Result<GeocodedAddressMatch> = withContext(Dispatchers.IO) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Enter a street address, Plus Code, or Maps link."))
        }

        val bounds = AddressImportEngine.computeCourseBounds(routePoints)
        val searchBounds = bounds?.let { expandSearchBounds(it) }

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
        if (!bypassCache) {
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
                            fromCache = true,
                            isApproximate = cached.isApproximate
                        )
                    )
                }
            }
        }

        try {
            currentCoroutineContext().ensureActive()
            val hasCityComma = trimmed.contains(",")
            val requestedHouseNum = extractRequestedHouseNumber(trimmed)
            val primaryQuery = if (!hasCityComma && regionHint.isNotBlank()) "$trimmed, $regionHint" else trimmed
            val strippedBase = stripUsDirectionalSuffix(trimmed)
            val strippedQuery = strippedBase?.let {
                if (!it.contains(",") && regionHint.isNotBlank()) "$it, $regionHint" else it
            }

            val candidates = mutableListOf<GeocodeCandidate>()

            fun hasExactInRegion(): Boolean = candidates.any { cand ->
                val dist = AddressImportEngine.snapPointToRoute(cand.lat, cand.lng, routePoints).offCourseMeters
                dist <= IN_REGION_MAX_METERS &&
                    (requestedHouseNum == null || cand.precisionRank >= PRECISION_EXACT_HOUSE)
            }

            // 2. Android platform Geocoder (Google rooftop/parcel precision, zero API key)
            candidates.addAll(queryPlatformGeocoder(context, primaryQuery, searchBounds, requestedHouseNum))
            if (!hasExactInRegion() && strippedQuery != null) {
                candidates.addAll(queryPlatformGeocoder(context, strippedQuery, searchBounds, requestedHouseNum))
            }

            // 3. Public-domain U.S. Census Geocoder (exact TIGER street-number interpolation for US addresses)
            if (!hasExactInRegion() && requestedHouseNum != null && isLikelyUsBounds(bounds)) {
                candidates.addAll(queryUsCensusGeocoder(primaryQuery, requestedHouseNum))
                if (!hasExactInRegion() && strippedQuery != null) {
                    candidates.addAll(queryUsCensusGeocoder(strippedQuery, requestedHouseNum))
                }
            }

            // 4. OpenStreetMap Nominatim (bounded to expanded course box first, then directional fallback, then unbounded)
            if (!hasExactInRegion()) {
                candidates.addAll(queryNominatim(primaryQuery, searchBounds, bounded = searchBounds != null, requestedHouseNum))
                if (!hasExactInRegion() && strippedQuery != null) {
                    candidates.addAll(queryNominatim(strippedQuery, searchBounds, bounded = searchBounds != null, requestedHouseNum))
                }
                if (candidates.isEmpty() && primaryQuery != trimmed) {
                    candidates.addAll(queryNominatim(trimmed, searchBounds, bounded = searchBounds != null, requestedHouseNum))
                }
                if (candidates.isEmpty()) {
                    candidates.addAll(queryNominatim(primaryQuery, searchBounds, bounded = false, requestedHouseNum))
                }
            }

            if (candidates.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "Address not found. Try adding the city and state (e.g. \"$trimmed, ${regionHint.ifBlank { "City, ST" }}\")."
                    )
                )
            }

            // Rank by: (1) inside course region, (2) house-number precision, (3) closest to course polyline
            val scored = candidates.map { cand ->
                val snap = AddressImportEngine.snapPointToRoute(cand.lat, cand.lng, routePoints)
                Triple(cand, snap, snap.offCourseMeters <= IN_REGION_MAX_METERS)
            }
            val bestEntry = scored.sortedWith(
                compareByDescending<Triple<GeocodeCandidate, RouteSnapResult, Boolean>> { it.third }
                    .thenByDescending { it.first.precisionRank }
                    .thenBy { it.second.offCourseMeters }
            ).first()

            val best = bestEntry.first
            val snap = bestEntry.second
            val isApprox = requestedHouseNum != null && best.precisionRank < PRECISION_EXACT_HOUSE
            val cleanDisplay = formatCleanDisplayAddress(best.displayName, trimmed)

            putCacheEntry(
                context,
                cacheKey,
                CachedEntry(
                    displayAddress = cleanDisplay,
                    latitude = best.lat,
                    longitude = best.lng,
                    savedAtMillis = System.currentTimeMillis(),
                    isApproximate = isApprox
                )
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
                    sourceLabel = best.sourceLabel,
                    fromCache = false,
                    isApproximate = isApprox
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
                            errorMessage = when {
                                match.isFarFromCourse -> "Far from race course — verify city/state or edit address"
                                match.isApproximate -> "Approximate street match (house number not found) — verify pin on map"
                                else -> null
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

    private suspend fun queryPlatformGeocoder(
        context: Context,
        query: String,
        bounds: CourseBounds?,
        requestedHouseNum: String?
    ): List<GeocodeCandidate> {
        if (!Geocoder.isPresent()) return emptyList()
        return try {
            val geocoder = Geocoder(context.applicationContext, Locale.US)
            val addresses: List<Address> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                withTimeoutOrNull(4_500L) {
                    suspendCancellableCoroutine { cont ->
                        val listener = object : Geocoder.GeocodeListener {
                            override fun onGeocode(results: MutableList<Address>) {
                                if (cont.isActive) cont.resume(results)
                            }
                            override fun onError(errorMessage: String?) {
                                if (cont.isActive) cont.resume(emptyList())
                            }
                        }
                        if (bounds != null) {
                            geocoder.getFromLocationName(
                                query, 5,
                                bounds.minLat, bounds.minLng, bounds.maxLat, bounds.maxLng,
                                listener
                            )
                        } else {
                            geocoder.getFromLocationName(query, 5, listener)
                        }
                    }
                }.orEmpty()
            } else {
                @Suppress("DEPRECATION")
                if (bounds != null) {
                    geocoder.getFromLocationName(
                        query, 5,
                        bounds.minLat, bounds.minLng, bounds.maxLat, bounds.maxLng
                    ).orEmpty()
                } else {
                    geocoder.getFromLocationName(query, 5).orEmpty()
                }
            }

            addresses.mapNotNull { addr ->
                if (!addr.hasLatitude() || !addr.hasLongitude()) return@mapNotNull null
                val lat = addr.latitude
                val lng = addr.longitude
                if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return@mapNotNull null
                val line = addr.getAddressLine(0)?.trim().orEmpty()
                val sub = addr.subThoroughfare?.trim()?.lowercase(Locale.US).orEmpty()
                val feat = addr.featureName?.trim()?.lowercase(Locale.US).orEmpty()
                val precision = when {
                    requestedHouseNum != null && (sub == requestedHouseNum || feat == requestedHouseNum) -> PRECISION_EXACT_HOUSE
                    requestedHouseNum == null && addr.thoroughfare != null -> PRECISION_PLACE
                    sub.isNotEmpty() -> PRECISION_PLACE
                    else -> PRECISION_STREET_APPROX
                }
                GeocodeCandidate(
                    lat = lat,
                    lng = lng,
                    displayName = line.ifBlank { query },
                    precisionRank = precision,
                    sourceLabel = "Device Geocoder"
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Platform Geocoder skipped for '$query': ${e.message}")
            emptyList()
        }
    }

    private fun queryUsCensusGeocoder(
        query: String,
        requestedHouseNum: String?
    ): List<GeocodeCandidate> {
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = URL(
                "https://geocoding.geo.census.gov/geocoder/locations/onelineaddress" +
                    "?address=$encoded&benchmark=Public_AR_Current&format=json"
            )
            val body = fetchHttpsText(url) ?: return emptyList()
            val root = JSONObject(body)
            val matches = root.optJSONObject("result")?.optJSONArray("addressMatches") ?: return emptyList()
            val out = mutableListOf<GeocodeCandidate>()
            for (i in 0 until matches.length()) {
                val obj = matches.optJSONObject(i) ?: continue
                val coords = obj.optJSONObject("coordinates") ?: continue
                val lng = coords.optDouble("x", Double.NaN)
                val lat = coords.optDouble("y", Double.NaN)
                if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) continue
                val matched = obj.optString("matchedAddress", "").trim()
                val matchedNum = extractRequestedHouseNumber(matched)
                val precision = if (requestedHouseNum == null || matchedNum == requestedHouseNum) {
                    PRECISION_EXACT_HOUSE
                } else {
                    PRECISION_PLACE
                }
                out.add(
                    GeocodeCandidate(
                        lat = lat,
                        lng = lng,
                        displayName = matched.ifBlank { query },
                        precisionRank = precision,
                        sourceLabel = "US Census TIGER"
                    )
                )
            }
            out
        } catch (e: Exception) {
            Log.w(TAG, "US Census Geocoder failed for '$query': ${e.message}")
            emptyList()
        }
    }

    private suspend fun throttleNominatim() {
        val elapsed = System.currentTimeMillis() - lastNetworkCallMillis
        if (elapsed in 0 until NOMINATIM_MIN_GAP_MS) {
            delay(NOMINATIM_MIN_GAP_MS - elapsed)
        }
        lastNetworkCallMillis = System.currentTimeMillis()
    }

    private suspend fun queryNominatim(
        query: String,
        bounds: CourseBounds?,
        bounded: Boolean,
        requestedHouseNum: String?
    ): List<GeocodeCandidate> {
        throttleNominatim()
        val encoded = URLEncoder.encode(query, "UTF-8")
        val viewboxPart = if (bounds != null) {
            String.format(
                Locale.US,
                "&viewbox=%.5f,%.5f,%.5f,%.5f&bounded=%d",
                bounds.minLng, bounds.maxLat, bounds.maxLng, bounds.minLat,
                if (bounded) 1 else 0
            )
        } else {
            ""
        }
        val url = URL("https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&limit=6$viewboxPart&q=$encoded")
        val body = fetchHttpsText(url) ?: return emptyList()
        val arr = JSONArray(body)
        val results = mutableListOf<GeocodeCandidate>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val lat = obj.optString("lat").toDoubleOrNull() ?: continue
            val lng = obj.optString("lon").toDoubleOrNull() ?: continue
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) continue
            val display = obj.optString("display_name", "").trim()
            val addrObj = obj.optJSONObject("address")
            val houseNum = addrObj?.optString("house_number", "")?.trim()?.lowercase(Locale.US).orEmpty()
            val category = obj.optString("category", "").lowercase(Locale.US)
            val addrType = obj.optString("addresstype", "").lowercase(Locale.US)

            val precision = when {
                requestedHouseNum != null && houseNum == requestedHouseNum -> PRECISION_EXACT_HOUSE
                requestedHouseNum == null && category != "highway" -> PRECISION_PLACE
                houseNum.isNotEmpty() || addrType in setOf("building", "house", "amenity", "shop", "place") -> PRECISION_PLACE
                else -> PRECISION_STREET_APPROX
            }
            results.add(
                GeocodeCandidate(
                    lat = lat,
                    lng = lng,
                    displayName = display,
                    precisionRank = precision,
                    sourceLabel = "OpenStreetMap"
                )
            )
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
                                savedAtMillis = savedAt,
                                isApproximate = entry.optBoolean("approx", false)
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
                            put("approx", v.isApproximate)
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
