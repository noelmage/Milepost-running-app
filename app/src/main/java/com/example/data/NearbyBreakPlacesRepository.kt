package com.example.data

import android.content.Context
import android.util.Log
import com.example.domain.BreakCategory
import com.example.domain.ViewingSpotOptimizer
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
import kotlin.math.ceil
import kotlin.math.roundToInt

data class NearbyBreakPlace(
    val id: Long,
    val name: String,
    val category: BreakCategory,
    val subtitle: String,
    val latitude: Double,
    val longitude: Double,
    val addressHint: String = "",
    val distanceMeters: Int = 0,
    val estimatedWalkMinutes: Int = 1
)

sealed interface NearbyPlacesState {
    data object Idle : NearbyPlacesState
    data object Loading : NearbyPlacesState
    data class Loaded(val places: List<NearbyBreakPlace>) : NearbyPlacesState
    data object Unavailable : NearbyPlacesState
}

/**
 * Fetches and caches real nearby cafes, restaurants, pubs/regroup venues, and parks/rest areas
 * around a cheer stop using OpenStreetMap's free Overpass API with a two-tier memory + disk cache.
 * Zero Firestore listeners, zero API keys, and offline-friendly once cached.
 */
object NearbyBreakPlacesRepository {
    private const val TAG = "NearbyBreakPlacesRepo"
    private const val CACHE_DIR_NAME = "nearby_break_places"
    private const val CACHE_TTL_MS = 7L * 24L * 60L * 60L * 1000L // 7 days
    private const val SEARCH_RADIUS_METERS = 700
    private const val MAX_PER_CATEGORY = 8
    private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024 // 2 MB cap

    private val overpassEndpoints = listOf(
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
        "https://overpass-api.de/api/interpreter"
    )

    private val memoryCache = ConcurrentHashMap<String, List<NearbyBreakPlace>>()
    private val keyLocks = ConcurrentHashMap<String, Mutex>()

    fun cacheKeyFor(lat: Double, lng: Double): String {
        // Quantize to 0.002 deg (~220m) so neighboring spots share the cached neighborhood results
        val qLat = (lat * 500.0).roundToInt() / 500.0
        val qLng = (lng * 500.0).roundToInt() / 500.0
        return String.format(Locale.US, "v1_%.3f_%.3f", qLat, qLng)
    }

    fun getCachedInMemory(lat: Double, lng: Double): List<NearbyBreakPlace>? =
        memoryCache[cacheKeyFor(lat, lng)]?.let { rankAgainstAnchor(it, lat, lng) }

    suspend fun loadNearbyPlaces(
        context: Context,
        anchorLat: Double,
        anchorLng: Double,
        forceRefresh: Boolean = false
    ): List<NearbyBreakPlace>? {
        val key = cacheKeyFor(anchorLat, anchorLng)
        if (!forceRefresh) {
            memoryCache[key]?.let { return rankAgainstAnchor(it, anchorLat, anchorLng) }
        }

        val lock = keyLocks.computeIfAbsent(key) { Mutex() }
        return lock.withLock {
            if (!forceRefresh) {
                memoryCache[key]?.let { return@withLock rankAgainstAnchor(it, anchorLat, anchorLng) }
            }

            withContext(Dispatchers.IO) {
                val cacheFile = File(File(context.cacheDir, CACHE_DIR_NAME), "$key.json")

                if (!forceRefresh) {
                    readDiskCache(cacheFile)?.let { cached ->
                        memoryCache[key] = cached
                        return@withContext rankAgainstAnchor(cached, anchorLat, anchorLng)
                    }
                }

                val fetched = fetchFromOverpassParallel(anchorLat, anchorLng)
                if (fetched != null) {
                    memoryCache[key] = fetched
                    writeDiskCache(cacheFile, fetched)
                    return@withContext rankAgainstAnchor(fetched, anchorLat, anchorLng)
                }

                // Fallback to stale disk cache if offline
                readDiskCache(cacheFile, ignoreTtl = true)?.let { stale ->
                    memoryCache[key] = stale
                    return@withContext rankAgainstAnchor(stale, anchorLat, anchorLng)
                }

                null
            }
        }
    }

    private suspend fun fetchFromOverpassParallel(anchorLat: Double, anchorLng: Double): List<NearbyBreakPlace>? {
        val query = String.format(
            Locale.US,
            """[out:json][timeout:14];(nwr["amenity"~"^(cafe|restaurant|fast_food|food_court|pub|bar|biergarten|toilets)$"](around:%d,%.5f,%.5f);nwr["shop"~"^(bakery|coffee|tea)$"](around:%d,%.5f,%.5f);nwr["leisure"~"^(park|garden)$"]["name"](around:%d,%.5f,%.5f););out center tags 120;""",
            SEARCH_RADIUS_METERS, anchorLat, anchorLng,
            SEARCH_RADIUS_METERS, anchorLat, anchorLng,
            SEARCH_RADIUS_METERS, anchorLat, anchorLng
        )
        val postBody = "data=${URLEncoder.encode(query, "UTF-8")}".toByteArray(Charsets.UTF_8)

        return coroutineScope {
            val results = Channel<List<NearbyBreakPlace>?>(capacity = overpassEndpoints.size)
            val jobs = overpassEndpoints.map { endpoint ->
                launch(Dispatchers.IO) {
                    val parsed = fetchSingleEndpoint(endpoint, postBody, anchorLat, anchorLng)
                    results.trySend(parsed)
                }
            }

            var winner: List<NearbyBreakPlace>? = null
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

    private fun fetchSingleEndpoint(
        endpoint: String,
        postBody: ByteArray,
        anchorLat: Double,
        anchorLng: Double
    ): List<NearbyBreakPlace>? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                instanceFollowRedirects = false
                connectTimeout = 7_000
                readTimeout = 14_000
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "MilepostMarathonApp/1.0 (Android)")
                setFixedLengthStreamingMode(postBody.size)
            }
            connection.outputStream.use { it.write(postBody) }
            if (connection.responseCode !in 200..299) {
                return null
            }
            val rawBytes = connection.inputStream.use { readBoundedBytes(it, MAX_RESPONSE_BYTES) }
                ?: return null
            val body = rawBytes.toString(Charsets.UTF_8)
            parseOverpassJson(body, anchorLat, anchorLng)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Overpass endpoint $endpoint failed: ${e.message}")
            null
        } finally {
            connection?.disconnect()
        }
    }

    internal fun parseOverpassJson(
        rawJson: String,
        anchorLat: Double,
        anchorLng: Double
    ): List<NearbyBreakPlace> {
        val root = JSONObject(rawJson)
        val elements = root.optJSONArray("elements") ?: return emptyList()
        val rawPlaces = ArrayList<NearbyBreakPlace>(elements.length())

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            val tags = el.optJSONObject("tags") ?: continue
            val center = el.optJSONObject("center")
            val lat = center?.optDouble("lat", Double.NaN) ?: el.optDouble("lat", Double.NaN)
            val lng = center?.optDouble("lon", Double.NaN) ?: el.optDouble("lon", Double.NaN)
            if (!lat.isFinite() || !lng.isFinite()) continue

            val amenity = tags.optString("amenity").lowercase(Locale.US)
            val shop = tags.optString("shop").lowercase(Locale.US)
            val leisure = tags.optString("leisure").lowercase(Locale.US)
            val rawName = tags.optString("name").trim()

            val category = classifyCategory(amenity, shop, leisure) ?: continue
            val displayName = when {
                rawName.isNotEmpty() -> rawName.take(75)
                amenity == "toilets" -> "Public Restroom"
                else -> continue
            }

            val street = tags.optString("addr:street").trim()
            val house = tags.optString("addr:housenumber").trim()
            val addressHint = listOf(house, street).filter { it.isNotEmpty() }.joinToString(" ").take(60)
            val cuisine = tags.optString("cuisine")
                .split(';', ',')
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                ?.replace('_', ' ')
                ?.replaceFirstChar { it.uppercase(Locale.US) }

            val typeLabel = when {
                amenity == "cafe" -> "Cafe"
                shop == "coffee" -> "Coffee Shop"
                shop == "bakery" -> "Bakery"
                shop == "tea" -> "Tea Shop"
                amenity == "restaurant" -> "Restaurant"
                amenity == "fast_food" -> "Quick Bites"
                amenity == "food_court" -> "Food Court"
                amenity == "pub" -> "Pub"
                amenity == "bar" -> "Bar & Lounge"
                amenity == "biergarten" -> "Beer Garden"
                leisure == "park" -> "Park"
                leisure == "garden" -> "Garden"
                amenity == "toilets" -> "Restroom"
                else -> category.shortLabel
            }

            val subtitle = listOfNotNull(
                typeLabel,
                cuisine?.takeIf { !it.equals(typeLabel, ignoreCase = true) },
                addressHint.takeIf { it.isNotEmpty() }
            ).joinToString(" · ")

            val distKm = ViewingSpotOptimizer.haversineKm(anchorLat, anchorLng, lat, lng)
            val distMeters = (distKm * 1000.0).roundToInt()
            val walkMins = ceil((distKm * 1.25 / 4.5) * 60.0).toInt().coerceAtLeast(1)

            rawPlaces.add(
                NearbyBreakPlace(
                    id = el.optLong("id", i.toLong()),
                    name = displayName,
                    category = category,
                    subtitle = subtitle,
                    latitude = lat,
                    longitude = lng,
                    addressHint = addressHint,
                    distanceMeters = distMeters,
                    estimatedWalkMinutes = walkMins
                )
            )
        }

        return deduplicateAndLimit(rawPlaces)
    }

    private fun classifyCategory(amenity: String, shop: String, leisure: String): BreakCategory? = when {
        amenity == "cafe" || shop in setOf("bakery", "coffee", "tea") -> BreakCategory.COFFEE
        amenity in setOf("restaurant", "fast_food", "food_court") -> BreakCategory.FOOD
        amenity in setOf("pub", "bar", "biergarten") -> BreakCategory.REGROUP
        leisure in setOf("park", "garden") || amenity == "toilets" -> BreakCategory.REST
        else -> null
    }

    private fun deduplicateAndLimit(places: List<NearbyBreakPlace>): List<NearbyBreakPlace> {
        val sorted = places.sortedBy { it.distanceMeters }
        val kept = mutableListOf<NearbyBreakPlace>()
        val perCategoryCounts = mutableMapOf<BreakCategory, Int>()

        for (place in sorted) {
            val count = perCategoryCounts[place.category] ?: 0
            if (count >= MAX_PER_CATEGORY) continue
            val isDuplicate = kept.any { existing ->
                existing.category == place.category &&
                    existing.name.equals(place.name, ignoreCase = true) &&
                    ViewingSpotOptimizer.haversineKm(
                        existing.latitude, existing.longitude,
                        place.latitude, place.longitude
                    ) < 0.12
            }
            if (isDuplicate) continue
            kept.add(place)
            perCategoryCounts[place.category] = count + 1
        }
        return kept
    }

    private fun rankAgainstAnchor(
        places: List<NearbyBreakPlace>,
        anchorLat: Double,
        anchorLng: Double
    ): List<NearbyBreakPlace> = places.map { p ->
        val distKm = ViewingSpotOptimizer.haversineKm(anchorLat, anchorLng, p.latitude, p.longitude)
        val distMeters = (distKm * 1000.0).roundToInt()
        val walkMins = ceil((distKm * 1.25 / 4.5) * 60.0).toInt().coerceAtLeast(1)
        p.copy(distanceMeters = distMeters, estimatedWalkMinutes = walkMins)
    }.sortedBy { it.distanceMeters }

    private fun readDiskCache(file: File, ignoreTtl: Boolean = false): List<NearbyBreakPlace>? {
        if (!file.exists() || file.length() > MAX_RESPONSE_BYTES) return null
        if (!ignoreTtl && (System.currentTimeMillis() - file.lastModified()) > CACHE_TTL_MS) {
            return null
        }
        return try {
            val arr = JSONArray(file.readText())
            val result = ArrayList<NearbyBreakPlace>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val cat = BreakCategory.fromWire(obj.optString("category")) ?: continue
                val lat = obj.optDouble("lat", Double.NaN)
                val lng = obj.optDouble("lng", Double.NaN)
                if (!lat.isFinite() || !lng.isFinite()) continue
                result.add(
                    NearbyBreakPlace(
                        id = obj.optLong("id"),
                        name = obj.optString("name"),
                        category = cat,
                        subtitle = obj.optString("subtitle"),
                        latitude = lat,
                        longitude = lng,
                        addressHint = obj.optString("addr")
                    )
                )
            }
            result
        } catch (e: Exception) {
            Log.d(TAG, "Failed reading nearby places disk cache: ${e.message}")
            null
        }
    }

    private fun writeDiskCache(file: File, places: List<NearbyBreakPlace>) {
        try {
            file.parentFile?.mkdirs()
            val arr = JSONArray()
            places.forEach { p ->
                arr.put(
                    JSONObject().apply {
                        put("id", p.id)
                        put("name", p.name)
                        put("category", p.category.name)
                        put("subtitle", p.subtitle)
                        put("lat", p.latitude)
                        put("lng", p.longitude)
                        put("addr", p.addressHint)
                    }
                )
            }
            val serialized = arr.toString()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(serialized, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(serialized, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (e: Exception) {
            Log.d(TAG, "Failed writing nearby places disk cache: ${e.message}")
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
