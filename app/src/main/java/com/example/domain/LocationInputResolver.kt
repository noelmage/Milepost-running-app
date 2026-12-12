package com.example.domain

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.Locale
import kotlin.math.floor
import kotlin.math.pow

data class ResolvedBreakLocation(
    val latitude: Double,
    val longitude: Double,
    val sourceLabel: String,
    val suggestedName: String? = null
)

/**
 * Resolves user-friendly location inputs for Food/Break stops:
 * 1. Google Maps Plus Codes (full codes like "87JC8VWX+2G" or short local codes like "8VWX+2G Boston"
 *    recovered against the marathon course's reference coordinates — works 100% offline)
 * 2. Google Maps share links ("https://maps.app.goo.gl/...", "https://goo.gl/maps/...",
 *    "https://www.google.com/maps/...") with strict HTTPS Google-host allowlisting
 * 3. Direct "lat, lng" pairs as a tertiary convenience
 */
object LocationInputResolver {

    private const val CODE_ALPHABET = "23456789CFGHJMPQRVWX"
    private const val SEPARATOR = '+'
    private const val PADDING_CHAR = '0'
    private const val ENCODING_BASE = 20
    private const val PAIR_CODE_LENGTH = 10
    private const val GRID_ROWS = 5
    private const val GRID_COLUMNS = 4
    private const val MAX_HTML_SCAN_BYTES = 262_144
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 10_000

    private val PLUS_CODE_TOKEN_REGEX = Regex(
        """(?i)(?:^|[\s,(])([23456789CFGHJMPQRVWX]{2,8}\+[23456789CFGHJMPQRVWX]{2,4})(?=$|[\s,.)])"""
    )
    private val URL_EXTRACT_REGEX = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private val GOOGLE_HOST_REGEX = Regex(
        """^(maps\.app\.goo\.gl|goo\.gl|consent\.google\.com|(www\.|maps\.|m\.)?google\.(com|co\.[a-z]{2}|[a-z]{2}))$""",
        RegexOption.IGNORE_CASE
    )
    private val LAT_LNG_PAIR_REGEX = Regex("""^\s*(-?\d{1,2}(?:\.\d+)?)\s*[,;\s]\s*(-?\d{1,3}(?:\.\d+)?)\s*$""")
    private val DATA_PIN_REGEX = Regex("""!3d(-?\d{1,2}\.\d+)!4d(-?\d{1,3}\.\d+)""")
    private val AT_VIEWPORT_REGEX = Regex("""@(-?\d{1,2}\.\d+),(-?\d{1,3}\.\d+)""")
    private val QUERY_COORD_REGEX = Regex("""(?:[?&](?:q|query|ll|destination|center)=|/search/|/place/)(-?\d{1,2}\.\d+)(?:,|%2C|\+)(-?\d{1,3}\.\d+)""", RegexOption.IGNORE_CASE)
    private val PLACE_NAME_REGEX = Regex("""/maps/place/([^/@?]+)""", RegexOption.IGNORE_CASE)

    suspend fun resolve(
        rawInput: String,
        referenceLat: Double? = null,
        referenceLng: Double? = null
    ): Result<ResolvedBreakLocation> = withContext(Dispatchers.IO) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Paste a Google Maps share link or Plus Code.")
            )
        }

        // 1. Check for a direct lat, lng pair if user pasted coordinates
        parseLatLngPair(trimmed)?.let { return@withContext Result.success(it) }

        // 2. Check for a Google Maps share URL (may be embedded inside shared text)
        val extractedUrl = URL_EXTRACT_REGEX.find(trimmed)?.value
        if (extractedUrl != null) {
            return@withContext resolveGoogleMapsUrl(extractedUrl)
        }

        // 3. Check for a Google Plus Code (full or short local code)
        parsePlusCode(trimmed, referenceLat, referenceLng)?.let {
            return@withContext Result.success(it)
        }

        Result.failure(
            IllegalArgumentException(
                "Could not read that location. Paste a maps.app.goo.gl link or a Plus Code (like 8VWX+2G)."
            )
        )
    }

    fun parseLatLngPair(rawInput: String): ResolvedBreakLocation? {
        val match = LAT_LNG_PAIR_REGEX.matchEntire(rawInput) ?: return null
        val lat = match.groupValues[1].toDoubleOrNull() ?: return null
        val lng = match.groupValues[2].toDoubleOrNull() ?: return null
        if (!isValidCoordinate(lat, lng)) return null
        return ResolvedBreakLocation(
            latitude = lat,
            longitude = lng,
            sourceLabel = "Coordinates"
        )
    }

    /**
     * Decodes a full (e.g. "87JC8VWX+2G") or short local (e.g. "8VWX+2G Boston, MA")
     * Open Location Code (Google Plus Code). Short codes require [referenceLat]/[referenceLng]
     * from the marathon course so they recover to the right city offline.
     */
    fun parsePlusCode(
        rawInput: String,
        referenceLat: Double? = null,
        referenceLng: Double? = null
    ): ResolvedBreakLocation? {
        val token = PLUS_CODE_TOKEN_REGEX.find(rawInput)?.groupValues?.get(1)
            ?.uppercase(Locale.US)
            ?: return null

        val sepIndex = token.indexOf(SEPARATOR)
        if (sepIndex < 2 || sepIndex > 8 || sepIndex % 2 != 0) return null

        val fullCode = if (sepIndex < 8) {
            if (referenceLat == null || referenceLng == null || !isValidCoordinate(referenceLat, referenceLng)) {
                return null
            }
            recoverNearestFullCode(token, referenceLat, referenceLng) ?: return null
        } else {
            token
        }

        val (lat, lng) = decodeFullPlusCode(fullCode) ?: return null
        if (!isValidCoordinate(lat, lng)) return null

        return ResolvedBreakLocation(
            latitude = lat,
            longitude = lng,
            sourceLabel = "Plus Code ($token)"
        )
    }

    fun extractCoordinatesFromGoogleMapsUrl(rawUrl: String): ResolvedBreakLocation? {
        val normalizedUrl = rawUrl.trim()
        if (!isAllowedGoogleMapsUrl(normalizedUrl)) return null

        val placeName = extractPlaceName(normalizedUrl)

        // Priority 1: Exact place pin (!3dLAT!4dLNG) — use last match as Maps appends destination pin last
        val pinMatches = DATA_PIN_REGEX.findAll(normalizedUrl).toList()
        for (m in pinMatches.asReversed()) {
            val lat = m.groupValues[1].toDoubleOrNull()
            val lng = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lng != null && isValidCoordinate(lat, lng)) {
                return ResolvedBreakLocation(lat, lng, "Google Maps Link", placeName)
            }
        }

        // Priority 2: Explicit coordinate query/path parameters (q=, query=, ll=, destination=, /search/lat,lng)
        QUERY_COORD_REGEX.find(normalizedUrl)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lng = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lng != null && isValidCoordinate(lat, lng)) {
                return ResolvedBreakLocation(lat, lng, "Google Maps Link", placeName)
            }
        }

        // Priority 3: Viewport center (@lat,lng)
        AT_VIEWPORT_REGEX.find(normalizedUrl)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lng = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lng != null && isValidCoordinate(lat, lng)) {
                return ResolvedBreakLocation(lat, lng, "Google Maps Link", placeName)
            }
        }

        return null
    }

    internal fun isAllowedGoogleMapsUrl(rawUrl: String): Boolean {
        val parsed = try {
            URL(rawUrl)
        } catch (_: Exception) {
            return false
        }
        val scheme = parsed.protocol.lowercase(Locale.US)
        if (scheme != "https" && scheme != "http") return false
        val host = parsed.host.lowercase(Locale.US)
        return GOOGLE_HOST_REGEX.matches(host)
    }

    private fun resolveGoogleMapsUrl(initialUrl: String): Result<ResolvedBreakLocation> {
        val upgradedUrl = if (initialUrl.startsWith("http://", ignoreCase = true)) {
            "https://" + initialUrl.substring(7)
        } else {
            initialUrl
        }
        if (!isAllowedGoogleMapsUrl(upgradedUrl)) {
            return Result.failure(
                IllegalArgumentException(
                    "Only Google Maps links (maps.app.goo.gl or google.com/maps) are supported."
                )
            )
        }

        // Fast path: full Google Maps URL already contains coordinates
        extractCoordinatesFromGoogleMapsUrl(upgradedUrl)?.let { return Result.success(it) }

        // Follow up to 5 HTTPS redirects across allowlisted Google hosts
        var currentUrl = upgradedUrl
        var redirects = 0
        var latestPlaceName: String? = null

        return try {
            while (redirects < 5) {
                val url = URL(currentUrl)
                if (url.protocol.lowercase(Locale.US) != "https" || !GOOGLE_HOST_REGEX.matches(url.host.lowercase(Locale.US))) {
                    return Result.failure(IllegalArgumentException("Blocked redirect to unsupported host."))
                }

                // Handle consent.google.com/?continue=... wrapper cleanly
                if (url.host.equals("consent.google.com", ignoreCase = true)) {
                    val continued = extractQueryParam(url.query, "continue")
                    if (continued != null && isAllowedGoogleMapsUrl(continued)) {
                        extractCoordinatesFromGoogleMapsUrl(continued)?.let { return Result.success(it) }
                        currentUrl = continued
                        redirects++
                        continue
                    }
                }

                val conn = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Milepost/1.0")
                    setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*")
                }

                try {
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val loc = conn.getHeaderField("Location")
                            ?: return Result.failure(IllegalStateException("Google Maps link redirect was empty."))
                        val resolved = URL(url, loc)
                        val resolvedStr = resolved.toString()
                        if (resolved.protocol.lowercase(Locale.US) != "https" ||
                            !GOOGLE_HOST_REGEX.matches(resolved.host.lowercase(Locale.US))
                        ) {
                            return Result.failure(IllegalArgumentException("Unsupported redirect target in Maps link."))
                        }
                        latestPlaceName = extractPlaceName(resolvedStr) ?: latestPlaceName
                        extractCoordinatesFromGoogleMapsUrl(resolvedStr)?.let { found ->
                            return Result.success(
                                found.copy(suggestedName = found.suggestedName ?: latestPlaceName)
                            )
                        }
                        currentUrl = resolvedStr
                        redirects++
                        continue
                    }

                    if (code !in 200..299) {
                        return Result.failure(
                            IllegalStateException("Could not open Google Maps link (HTTP $code). Try pasting a Plus Code instead.")
                        )
                    }

                    // Fallback: inspect bounded HTML snippet for embedded pin coordinates
                    val snippet = readBoundedString(conn.inputStream, MAX_HTML_SCAN_BYTES)
                    extractCoordinatesFromHtmlSnippet(snippet, latestPlaceName ?: extractPlaceName(currentUrl))?.let {
                        return Result.success(it)
                    }

                    return Result.failure(
                        IllegalStateException(
                            "Could not find coordinates in that Google Maps link. Copy the spot's Plus Code from Google Maps instead."
                        )
                    )
                } finally {
                    conn.disconnect()
                }
            }
            Result.failure(IllegalStateException("Too many redirects resolving that Google Maps link."))
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException(
                    "Could not resolve link (${e.localizedMessage ?: "offline"}). Try pasting a Plus Code — it works offline!"
                )
            )
        }
    }

    internal fun extractCoordinatesFromHtmlSnippet(
        html: String,
        fallbackPlaceName: String?
    ): ResolvedBreakLocation? {
        DATA_PIN_REGEX.find(html)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lng = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lng != null && isValidCoordinate(lat, lng)) {
                return ResolvedBreakLocation(lat, lng, "Google Maps Link", fallbackPlaceName)
            }
        }
        QUERY_COORD_REGEX.find(html)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lng = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lng != null && isValidCoordinate(lat, lng)) {
                return ResolvedBreakLocation(lat, lng, "Google Maps Link", fallbackPlaceName)
            }
        }
        AT_VIEWPORT_REGEX.find(html)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lng = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lng != null && isValidCoordinate(lat, lng)) {
                return ResolvedBreakLocation(lat, lng, "Google Maps Link", fallbackPlaceName)
            }
        }
        return null
    }

    private fun extractPlaceName(rawUrl: String): String? {
        val rawSegment = PLACE_NAME_REGEX.find(rawUrl)?.groupValues?.get(1) ?: return null
        val decoded = try {
            URLDecoder.decode(rawSegment, "UTF-8")
        } catch (_: Exception) {
            rawSegment.replace('+', ' ')
        }.trim()
        if (decoded.isEmpty()) return null
        // Ignore raw coordinate strings or Plus Codes as place names
        if (LAT_LNG_PAIR_REGEX.matches(decoded)) return null
        if (PLUS_CODE_TOKEN_REGEX.find(decoded) != null && decoded.length <= 14) return null
        return decoded.take(70)
    }

    private fun extractQueryParam(query: String?, key: String): String? {
        if (query.isNullOrBlank()) return null
        return query.split('&').firstNotNullOfOrNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) return@firstNotNullOfOrNull null
            val k = pair.substring(0, idx)
            if (k.equals(key, ignoreCase = true)) {
                try {
                    URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
        }
    }

    private fun readBoundedString(stream: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val read = stream.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (read <= 0) break
            out.write(buf, 0, read)
            total += read
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun isValidCoordinate(lat: Double, lng: Double): Boolean =
        lat in -90.0..90.0 && lng in -180.0..180.0 && !(lat == 0.0 && lng == 0.0)

    // --- Open Location Code (Plus Code) pure-Kotlin implementation ---

    private fun encodePrefixForReference(lat: Double, lng: Double, length: Int): String {
        val clampedLat = lat.coerceIn(-90.0, 90.0)
        var adjustedLat = if (clampedLat >= 90.0) 90.0 - 0.0001 else clampedLat
        var adjustedLng = lng
        while (adjustedLng < -180.0) adjustedLng += 360.0
        while (adjustedLng >= 180.0) adjustedLng -= 360.0

        adjustedLat += 90.0
        adjustedLng += 180.0

        val sb = StringBuilder()
        var placeValue = 20.0
        val pairs = (length / 2).coerceIn(1, 4)
        repeat(pairs) {
            val latDigit = floor(adjustedLat / placeValue).toInt().coerceIn(0, ENCODING_BASE - 1)
            val lngDigit = floor(adjustedLng / placeValue).toInt().coerceIn(0, ENCODING_BASE - 1)
            adjustedLat -= latDigit * placeValue
            adjustedLng -= lngDigit * placeValue
            sb.append(CODE_ALPHABET[latDigit])
            sb.append(CODE_ALPHABET[lngDigit])
            placeValue /= ENCODING_BASE
        }
        return sb.toString()
    }

    private fun recoverNearestFullCode(
        shortCode: String,
        referenceLat: Double,
        referenceLng: Double
    ): String? {
        val sepIndex = shortCode.indexOf(SEPARATOR)
        if (sepIndex !in setOf(2, 4, 6)) return null
        val paddingLength = 8 - sepIndex
        val resolution = ENCODING_BASE.toDouble().pow(2 - paddingLength / 2)
        val halfRes = resolution / 2.0

        val prefix = encodePrefixForReference(referenceLat, referenceLng, paddingLength)
        val candidate = prefix + shortCode
        val (decodedLat, decodedLng) = decodeFullPlusCode(candidate) ?: return null

        var lat = decodedLat
        var lng = decodedLng
        if (referenceLat + halfRes < lat && lat - resolution >= -90.0) {
            lat -= resolution
        } else if (referenceLat - halfRes > lat && lat + resolution <= 90.0) {
            lat += resolution
        }
        if (referenceLng + halfRes < lng) {
            lng -= resolution
        } else if (referenceLng - halfRes > lng) {
            lng += resolution
        }
        return encodePrefixForReference(lat, lng, paddingLength) + shortCode
    }

    private fun decodeFullPlusCode(fullCode: String): Pair<Double, Double>? {
        val cleaned = fullCode.replace(SEPARATOR.toString(), "").uppercase(Locale.US)
        if (cleaned.length < 8) return null

        var latLo = 0.0
        var lngLo = 0.0
        var latPlaceValue = 400.0
        var lngPlaceValue = 400.0

        val pairLen = minOf(cleaned.length, PAIR_CODE_LENGTH)
        var i = 0
        while (i + 1 < pairLen) {
            val latChar = cleaned[i]
            val lngChar = cleaned[i + 1]
            if (latChar == PADDING_CHAR && lngChar == PADDING_CHAR) {
                break
            }
            val latDigit = CODE_ALPHABET.indexOf(latChar)
            val lngDigit = CODE_ALPHABET.indexOf(lngChar)
            if (latDigit < 0 || lngDigit < 0) return null
            latPlaceValue /= ENCODING_BASE
            lngPlaceValue /= ENCODING_BASE
            latLo += latDigit * latPlaceValue
            lngLo += lngDigit * lngPlaceValue
            i += 2
        }

        // Optional grid refinement characters beyond the first 10 digits
        if (cleaned.length > PAIR_CODE_LENGTH) {
            var j = PAIR_CODE_LENGTH
            while (j < cleaned.length && j < 15) {
                val digit = CODE_ALPHABET.indexOf(cleaned[j])
                if (digit < 0) return null
                val row = digit / GRID_COLUMNS
                val col = digit % GRID_COLUMNS
                latPlaceValue /= GRID_ROWS
                lngPlaceValue /= GRID_COLUMNS
                latLo += row * latPlaceValue
                lngLo += col * lngPlaceValue
                j++
            }
        }

        val centerLat = (latLo + latPlaceValue / 2.0) - 90.0
        val centerLng = (lngLo + lngPlaceValue / 2.0) - 180.0
        return centerLat to centerLng
    }
}
