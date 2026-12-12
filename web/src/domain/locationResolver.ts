export interface ResolvedBreakLocation {
  latitude: number;
  longitude: number;
  sourceLabel: string;
  suggestedName?: string | null;
}

export type LocationResolveResult =
  | { ok: true; location: ResolvedBreakLocation }
  | { ok: false; message: string };

const CODE_ALPHABET = '23456789CFGHJMPQRVWX';
const SEPARATOR = '+';
const PADDING_CHAR = '0';
const ENCODING_BASE = 20;
const PAIR_CODE_LENGTH = 10;
const GRID_ROWS = 5;
const GRID_COLUMNS = 4;

const PLUS_CODE_TOKEN_REGEX =
  /(?:^|[\s,(])([23456789CFGHJMPQRVWX]{2,8}\+[23456789CFGHJMPQRVWX]{2,4})(?=$|[\s,.)])/i;
const URL_EXTRACT_REGEX = /https?:\/\/[^\s<>"]+/i;
const GOOGLE_HOST_REGEX =
  /^(maps\.app\.goo\.gl|goo\.gl|consent\.google\.com|(www\.|maps\.|m\.)?google\.(com|co\.[a-z]{2}|[a-z]{2}))$/i;
const SHORT_MAPS_HOST_REGEX = /^(maps\.app\.goo\.gl|goo\.gl)$/i;
const LAT_LNG_PAIR_REGEX = /^\s*(-?\d{1,2}(?:\.\d+)?)\s*[,;\s]\s*(-?\d{1,3}(?:\.\d+)?)\s*$/;
const DATA_PIN_REGEX = /!3d(-?\d{1,2}\.\d+)!4d(-?\d{1,3}\.\d+)/g;
const AT_VIEWPORT_REGEX = /@(-?\d{1,2}\.\d+),(-?\d{1,3}\.\d+)/;
const QUERY_COORD_REGEX =
  /(?:[?&](?:q|query|ll|destination|center)=|\/search\/|\/place\/)(-?\d{1,2}\.\d+)(?:,|%2C|\+)(-?\d{1,3}\.\d+)/i;
const PLACE_NAME_REGEX = /\/maps\/place\/([^/@?]+)/i;

function isValidCoordinate(lat: number, lng: number): boolean {
  return (
    Number.isFinite(lat) &&
    Number.isFinite(lng) &&
    lat >= -90 &&
    lat <= 90 &&
    lng >= -180 &&
    lng <= 180 &&
    !(lat === 0 && lng === 0)
  );
}

export function parseLatLngPair(rawInput: string): ResolvedBreakLocation | null {
  const match = LAT_LNG_PAIR_REGEX.exec(rawInput);
  if (!match) return null;
  const lat = Number(match[1]);
  const lng = Number(match[2]);
  if (!isValidCoordinate(lat, lng)) return null;
  return {
    latitude: lat,
    longitude: lng,
    sourceLabel: 'Coordinates',
  };
}

function encodePrefixForReference(lat: number, lng: number, length: number): string {
  const clampedLat = Math.min(90, Math.max(-90, lat));
  let adjustedLat = clampedLat >= 90 ? 90 - 0.0001 : clampedLat;
  let adjustedLng = lng;
  while (adjustedLng < -180) adjustedLng += 360;
  while (adjustedLng >= 180) adjustedLng -= 360;

  adjustedLat += 90;
  adjustedLng += 180;

  let out = '';
  let placeValue = 20.0;
  const pairs = Math.min(4, Math.max(1, Math.trunc(length / 2)));
  for (let i = 0; i < pairs; i++) {
    const latDigit = Math.min(ENCODING_BASE - 1, Math.max(0, Math.floor(adjustedLat / placeValue)));
    const lngDigit = Math.min(ENCODING_BASE - 1, Math.max(0, Math.floor(adjustedLng / placeValue)));
    adjustedLat -= latDigit * placeValue;
    adjustedLng -= lngDigit * placeValue;
    out += CODE_ALPHABET[latDigit] + CODE_ALPHABET[lngDigit];
    placeValue /= ENCODING_BASE;
  }
  return out;
}

function decodeFullPlusCode(fullCode: string): [number, number] | null {
  const cleaned = fullCode.replace(/\+/g, '').toUpperCase();
  if (cleaned.length < 8) return null;

  let latLo = 0.0;
  let lngLo = 0.0;
  let latPlaceValue = 400.0;
  let lngPlaceValue = 400.0;

  const pairLen = Math.min(cleaned.length, PAIR_CODE_LENGTH);
  let i = 0;
  while (i + 1 < pairLen) {
    const latChar = cleaned[i];
    const lngChar = cleaned[i + 1];
    if (latChar === PADDING_CHAR && lngChar === PADDING_CHAR) {
      break;
    }
    const latDigit = CODE_ALPHABET.indexOf(latChar);
    const lngDigit = CODE_ALPHABET.indexOf(lngChar);
    if (latDigit < 0 || lngDigit < 0) return null;
    latPlaceValue /= ENCODING_BASE;
    lngPlaceValue /= ENCODING_BASE;
    latLo += latDigit * latPlaceValue;
    lngLo += lngDigit * lngPlaceValue;
    i += 2;
  }

  if (cleaned.length > PAIR_CODE_LENGTH) {
    for (let j = PAIR_CODE_LENGTH; j < cleaned.length && j < 15; j++) {
      const digit = CODE_ALPHABET.indexOf(cleaned[j]);
      if (digit < 0) return null;
      const row = Math.floor(digit / GRID_COLUMNS);
      const col = digit % GRID_COLUMNS;
      latPlaceValue /= GRID_ROWS;
      lngPlaceValue /= GRID_COLUMNS;
      latLo += row * latPlaceValue;
      lngLo += col * lngPlaceValue;
    }
  }

  const centerLat = latLo + latPlaceValue / 2.0 - 90.0;
  const centerLng = lngLo + lngPlaceValue / 2.0 - 180.0;
  return [centerLat, centerLng];
}

function recoverNearestFullCode(
  shortCode: string,
  referenceLat: number,
  referenceLng: number,
): string | null {
  const sepIndex = shortCode.indexOf(SEPARATOR);
  if (sepIndex !== 2 && sepIndex !== 4 && sepIndex !== 6) return null;
  const paddingLength = 8 - sepIndex;
  const resolution = Math.pow(ENCODING_BASE, 2 - paddingLength / 2);
  const halfRes = resolution / 2.0;

  const prefix = encodePrefixForReference(referenceLat, referenceLng, paddingLength);
  const candidate = prefix + shortCode;
  const decoded = decodeFullPlusCode(candidate);
  if (!decoded) return null;

  let [lat, lng] = decoded;
  if (referenceLat + halfRes < lat && lat - resolution >= -90.0) {
    lat -= resolution;
  } else if (referenceLat - halfRes > lat && lat + resolution <= 90.0) {
    lat += resolution;
  }
  if (referenceLng + halfRes < lng) {
    lng -= resolution;
  } else if (referenceLng - halfRes > lng) {
    lng += resolution;
  }

  return encodePrefixForReference(lat, lng, paddingLength) + shortCode;
}

export function parsePlusCode(
  rawInput: string,
  referenceLat?: number | null,
  referenceLng?: number | null,
): ResolvedBreakLocation | null {
  const match = PLUS_CODE_TOKEN_REGEX.exec(rawInput);
  const token = match?.[1]?.toUpperCase();
  if (!token) return null;

  const sepIndex = token.indexOf(SEPARATOR);
  if (sepIndex < 2 || sepIndex > 8 || sepIndex % 2 !== 0) return null;

  let fullCode: string;
  if (sepIndex < 8) {
    if (
      referenceLat == null ||
      referenceLng == null ||
      !isValidCoordinate(referenceLat, referenceLng)
    ) {
      return null;
    }
    const recovered = recoverNearestFullCode(token, referenceLat, referenceLng);
    if (!recovered) return null;
    fullCode = recovered;
  } else {
    fullCode = token;
  }

  const decoded = decodeFullPlusCode(fullCode);
  if (!decoded) return null;
  const [lat, lng] = decoded;
  if (!isValidCoordinate(lat, lng)) return null;

  return {
    latitude: lat,
    longitude: lng,
    sourceLabel: `Plus Code (${token})`,
  };
}

function extractPlaceName(rawUrl: string): string | null {
  const rawSegment = PLACE_NAME_REGEX.exec(rawUrl)?.[1];
  if (!rawSegment) return null;
  let decoded: string;
  try {
    decoded = decodeURIComponent(rawSegment.replace(/\+/g, ' ')).trim();
  } catch {
    decoded = rawSegment.replace(/\+/g, ' ').trim();
  }
  if (!decoded) return null;
  if (LAT_LNG_PAIR_REGEX.test(decoded)) return null;
  if (PLUS_CODE_TOKEN_REGEX.test(decoded) && decoded.length <= 14) return null;
  return decoded.slice(0, 70);
}

export function isAllowedGoogleMapsUrl(rawUrl: string): boolean {
  try {
    const parsed = new URL(rawUrl);
    if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') return false;
    return GOOGLE_HOST_REGEX.test(parsed.hostname.toLowerCase());
  } catch {
    return false;
  }
}

export function extractCoordinatesFromGoogleMapsUrl(rawUrl: string): ResolvedBreakLocation | null {
  const normalizedUrl = rawUrl.trim();
  if (!isAllowedGoogleMapsUrl(normalizedUrl)) return null;

  const placeName = extractPlaceName(normalizedUrl);

  // Priority 1: Exact place pin (!3dLAT!4dLNG) — use last match (destination pin)
  const pinMatches = Array.from(normalizedUrl.matchAll(DATA_PIN_REGEX));
  for (let i = pinMatches.length - 1; i >= 0; i--) {
    const m = pinMatches[i];
    const lat = Number(m[1]);
    const lng = Number(m[2]);
    if (isValidCoordinate(lat, lng)) {
      return {
        latitude: lat,
        longitude: lng,
        sourceLabel: 'Google Maps Link',
        suggestedName: placeName,
      };
    }
  }

  // Priority 2: Explicit query/path coordinates
  const queryMatch = QUERY_COORD_REGEX.exec(normalizedUrl);
  if (queryMatch) {
    const lat = Number(queryMatch[1]);
    const lng = Number(queryMatch[2]);
    if (isValidCoordinate(lat, lng)) {
      return {
        latitude: lat,
        longitude: lng,
        sourceLabel: 'Google Maps Link',
        suggestedName: placeName,
      };
    }
  }

  // Priority 3: Viewport center (@lat,lng)
  const atMatch = AT_VIEWPORT_REGEX.exec(normalizedUrl);
  if (atMatch) {
    const lat = Number(atMatch[1]);
    const lng = Number(atMatch[2]);
    if (isValidCoordinate(lat, lng)) {
      return {
        latitude: lat,
        longitude: lng,
        sourceLabel: 'Google Maps Link',
        suggestedName: placeName,
      };
    }
  }

  return null;
}

/**
 * Resolves a break location input offline in the browser:
 * 1. Direct "lat, lng" pair
 * 2. Full Google Maps URL (google.com/maps/...)
 * 3. Google Plus Code (full like "87JC8VWX+2G" or short local like "8VWX+2G Boston"
 *    recovered against the marathon course's anchor coordinates)
 */
export function resolveBreakLocationInput(
  rawInput: string,
  referenceLat?: number | null,
  referenceLng?: number | null,
): LocationResolveResult {
  const trimmed = rawInput.trim();
  if (!trimmed) {
    return {
      ok: false,
      message: 'Paste a Google Plus Code, full Google Maps URL, or coordinates.',
    };
  }

  const latLng = parseLatLngPair(trimmed);
  if (latLng) return { ok: true, location: latLng };

  const urlMatch = URL_EXTRACT_REGEX.exec(trimmed)?.[0];
  if (urlMatch) {
    if (!isAllowedGoogleMapsUrl(urlMatch)) {
      return {
        ok: false,
        message: 'Only Google Maps links (google.com/maps) are supported.',
      };
    }
    const extracted = extractCoordinatesFromGoogleMapsUrl(urlMatch);
    if (extracted) return { ok: true, location: extracted };

    try {
      const parsed = new URL(urlMatch);
      if (SHORT_MAPS_HOST_REGEX.test(parsed.hostname.toLowerCase())) {
        return {
          ok: false,
          message:
            'Short maps.app.goo.gl links cannot be expanded in a web browser due to CORS. Open the link and paste the full google.com/maps URL, or copy its Plus Code (works offline!).',
        };
      }
    } catch {
      // Fall through
    }
    return {
      ok: false,
      message:
        'No coordinates found in that Google Maps URL. Copy the full address bar URL after the pin loads, or paste its Plus Code.',
    };
  }

  const plusCode = parsePlusCode(trimmed, referenceLat, referenceLng);
  if (plusCode) return { ok: true, location: plusCode };

  return {
    ok: false,
    message:
      'Could not read that location. Paste a Plus Code (like 8VWX+2G), a full Google Maps URL, or lat, lng.',
  };
}
