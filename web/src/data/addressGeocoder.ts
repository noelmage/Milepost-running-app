import {
  CourseBounds,
  ParsedAddressLine,
  computeCourseBounds,
  snapPointToRoute,
} from '../domain/addressImport';
import { resolveBreakLocationInput } from '../domain/locationResolver';
import { RoutePoint, SpotType } from '../domain/models';
import { findPresetCourseById } from '../domain/presetCourses';

export interface GeocodedAddressMatch {
  query: string;
  displayAddress: string;
  suggestedName: string;
  latitude: number;
  longitude: number;
  snappedDistanceKm: number;
  offCourseMeters: number;
  isOffCourse: boolean;
  isFarFromCourse: boolean;
  isApproximate?: boolean;
  sourceLabel: string;
  fromCache: boolean;
}

export interface BulkAddressPreviewItem {
  id: string;
  rawLine: string;
  queryAddress: string;
  name: string;
  address: string;
  note: string;
  spotType: SpotType;
  selected: boolean;
  latitude: number | null;
  longitude: number | null;
  snappedDistanceKm: number | null;
  offCourseMeters: number | null;
  isOffCourse: boolean;
  isFarFromCourse: boolean;
  errorMessage: string | null;
}

interface CachedEntry {
  displayAddress: string;
  latitude: number;
  longitude: number;
  savedAtMillis: number;
  isApproximate?: boolean;
}

interface GeocodeCandidate {
  lat: number;
  lng: number;
  displayName: string;
  precisionRank: number;
  sourceLabel: string;
}

const STORAGE_KEY = 'milepost_geocode_cache_v2';
const CACHE_TTL_MS = 14 * 24 * 60 * 60 * 1000;
const MAX_CACHE_ENTRIES = 300;
const NOMINATIM_MIN_GAP_MS = 1100;
const REQUEST_TIMEOUT_MS = 10_000;
const IN_REGION_MAX_METERS = 35_000;

const PRECISION_STREET_APPROX = 1;
const PRECISION_PLACE = 2;
const PRECISION_EXACT_HOUSE = 3;

const LEADING_HOUSE_NUM_REGEX = /^(\d+[a-zA-Z]?)\s+/;
const TRAILING_US_DIRECTIONAL_REGEX =
  /\b(St|Street|Ave|Avenue|Dr|Drive|Ln|Lane|Rd|Road|Blvd|Boulevard|Pkwy|Parkway|Way|Ct|Court|Pl|Place|Cir|Circle|Ter|Terrace|Trl|Trail)\.?\s+(NE|NW|SE|SW|N|S|E|W)\b/i;

const memoryCache = new Map<string, CachedEntry>();
const regionHintCache = new Map<string, string>();
let storageLoaded = false;
let lastNetworkCallMillis = 0;

export function extractRequestedHouseNumber(query: string): string | null {
  const m = LEADING_HOUSE_NUM_REGEX.exec(query.trim());
  return m?.[1]?.toLowerCase() ?? null;
}

export function stripUsDirectionalSuffix(query: string): string | null {
  const trimmed = query.trim();
  const replaced = trimmed.replace(TRAILING_US_DIRECTIONAL_REGEX, '$1');
  return replaced !== trimmed && replaced.trim().length > 0 ? replaced : null;
}

function expandSearchBounds(bounds: CourseBounds): CourseBounds {
  const latSpan = Math.max(0.02, bounds.maxLat - bounds.minLat);
  const lngSpan = Math.max(0.02, bounds.maxLng - bounds.minLng);
  const padLat = Math.max(0.18, latSpan * 0.45);
  const padLng = Math.max(0.18, lngSpan * 0.45);
  return {
    minLat: Math.max(-85, bounds.minLat - padLat),
    maxLat: Math.min(85, bounds.maxLat + padLat),
    minLng: Math.max(-180, bounds.minLng - padLng),
    maxLng: Math.min(180, bounds.maxLng + padLng),
    centerLat: bounds.centerLat,
    centerLng: bounds.centerLng,
  };
}

function loadStorageCache(): void {
  if (storageLoaded) return;
  storageLoaded = true;
  if (typeof window === 'undefined' || !window.localStorage) return;
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (!raw) return;
    const parsed = JSON.parse(raw) as Record<string, CachedEntry>;
    const now = Date.now();
    for (const [k, v] of Object.entries(parsed)) {
      if (v && typeof v.savedAtMillis === 'number' && now - v.savedAtMillis <= CACHE_TTL_MS) {
        memoryCache.set(k, v);
      }
    }
  } catch {
    // Ignore corrupt cache
  }
}

function saveCacheEntry(key: string, entry: CachedEntry): void {
  memoryCache.set(key, entry);
  if (memoryCache.size > MAX_CACHE_ENTRIES) {
    let oldestKey: string | null = null;
    let oldestTime = Number.POSITIVE_INFINITY;
    for (const [k, v] of memoryCache.entries()) {
      if (v.savedAtMillis < oldestTime) {
        oldestTime = v.savedAtMillis;
        oldestKey = k;
      }
    }
    if (oldestKey) memoryCache.delete(oldestKey);
  }
  if (typeof window === 'undefined' || !window.localStorage) return;
  try {
    const obj: Record<string, CachedEntry> = {};
    for (const [k, v] of memoryCache.entries()) {
      obj[k] = v;
    }
    window.localStorage.setItem(STORAGE_KEY, JSON.stringify(obj));
  } catch {
    // Ignore storage quota errors
  }
}

function buildCacheKey(query: string, regionHint: string): string {
  return `${query.trim().toLowerCase()}|${regionHint.trim().toLowerCase()}`;
}

function formatCleanDisplayAddress(nominatimDisplay: string, fallbackQuery: string): string {
  if (!nominatimDisplay.trim()) return fallbackQuery.slice(0, 160);
  const parts = nominatimDisplay
    .split(',')
    .map((p) => p.trim())
    .filter(Boolean);
  const condensed = parts.length >= 4 ? parts.slice(0, 4).join(', ') : parts.join(', ');
  return (condensed || fallbackQuery).slice(0, 160);
}

async function throttleNominatim(signal?: AbortSignal): Promise<void> {
  const elapsed = Date.now() - lastNetworkCallMillis;
  if (elapsed >= 0 && elapsed < NOMINATIM_MIN_GAP_MS) {
    const waitMs = NOMINATIM_MIN_GAP_MS - elapsed;
    await new Promise<void>((resolve, reject) => {
      const timer = setTimeout(() => {
        signal?.removeEventListener('abort', onAbort);
        resolve();
      }, waitMs);
      const onAbort = () => {
        clearTimeout(timer);
        reject(new DOMException('Aborted', 'AbortError'));
      };
      if (signal?.aborted) {
        onAbort();
      } else {
        signal?.addEventListener('abort', onAbort, { once: true });
      }
    });
  }
  lastNetworkCallMillis = Date.now();
}

async function fetchJsonWithTimeout(url: string, signal?: AbortSignal): Promise<unknown> {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS);
  const onParentAbort = () => controller.abort();
  signal?.addEventListener('abort', onParentAbort, { once: true });

  try {
    const res = await fetch(url, {
      method: 'GET',
      headers: { Accept: 'application/json' },
      signal: controller.signal,
    });
    if (!res.ok) return null;
    return await res.json();
  } finally {
    clearTimeout(timeout);
    signal?.removeEventListener('abort', onParentAbort);
  }
}

async function queryNominatim(
  query: string,
  bounds: CourseBounds | null,
  bounded: boolean,
  requestedHouseNum: string | null,
  signal?: AbortSignal,
): Promise<GeocodeCandidate[]> {
  await throttleNominatim(signal);
  const encoded = encodeURIComponent(query);
  const viewbox = bounds
    ? `&viewbox=${bounds.minLng.toFixed(5)},${bounds.maxLat.toFixed(5)},${bounds.maxLng.toFixed(5)},${bounds.minLat.toFixed(5)}&bounded=${bounded ? 1 : 0}`
    : '';
  const url = `https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&limit=6${viewbox}&q=${encoded}`;
  const raw = await fetchJsonWithTimeout(url, signal);
  if (!Array.isArray(raw)) return [];

  const hits: GeocodeCandidate[] = [];
  for (const item of raw) {
    if (!item || typeof item !== 'object') continue;
    const rec = item as {
      lat?: string;
      lon?: string;
      display_name?: string;
      category?: string;
      addresstype?: string;
      address?: { house_number?: string };
    };
    const lat = Number(rec.lat);
    const lng = Number(rec.lon);
    if (!Number.isFinite(lat) || !Number.isFinite(lng)) continue;
    if (lat < -90 || lat > 90 || lng < -180 || lng > 180) continue;

    const houseNum = (rec.address?.house_number ?? '').trim().toLowerCase();
    const category = (rec.category ?? '').toLowerCase();
    const addrType = (rec.addresstype ?? '').toLowerCase();
    let precisionRank = PRECISION_STREET_APPROX;
    if (requestedHouseNum && houseNum === requestedHouseNum) {
      precisionRank = PRECISION_EXACT_HOUSE;
    } else if (!requestedHouseNum && category !== 'highway') {
      precisionRank = PRECISION_PLACE;
    } else if (
      houseNum.length > 0 ||
      addrType === 'building' ||
      addrType === 'house' ||
      addrType === 'amenity' ||
      addrType === 'shop' ||
      addrType === 'place'
    ) {
      precisionRank = PRECISION_PLACE;
    }

    hits.push({
      lat,
      lng,
      displayName: typeof rec.display_name === 'string' ? rec.display_name.trim() : '',
      precisionRank,
      sourceLabel: 'OpenStreetMap',
    });
  }
  return hits;
}

async function queryPhoton(
  query: string,
  bounds: CourseBounds | null,
  requestedHouseNum: string | null,
  signal?: AbortSignal,
): Promise<GeocodeCandidate[]> {
  try {
    const encoded = encodeURIComponent(query);
    const bias = bounds
      ? `&lat=${bounds.centerLat.toFixed(5)}&lon=${bounds.centerLng.toFixed(5)}&bbox=${bounds.minLng.toFixed(5)},${bounds.minLat.toFixed(5)},${bounds.maxLng.toFixed(5)},${bounds.maxLat.toFixed(5)}`
      : '';
    const url = `https://photon.komoot.io/api/?limit=6${bias}&q=${encoded}`;
    const raw = (await fetchJsonWithTimeout(url, signal)) as {
      features?: Array<{
        geometry?: { coordinates?: [number, number] };
        properties?: {
          housenumber?: string;
          street?: string;
          name?: string;
          city?: string;
          state?: string;
          osm_key?: string;
        };
      }>;
    } | null;

    if (!raw?.features || !Array.isArray(raw.features)) return [];
    const hits: GeocodeCandidate[] = [];
    for (const feat of raw.features) {
      const coords = feat.geometry?.coordinates;
      if (!coords || coords.length < 2) continue;
      const lng = Number(coords[0]);
      const lat = Number(coords[1]);
      if (!Number.isFinite(lat) || !Number.isFinite(lng)) continue;
      if (lat < -90 || lat > 90 || lng < -180 || lng > 180) continue;

      const props = feat.properties ?? {};
      const houseNum = (props.housenumber ?? '').trim().toLowerCase();
      const osmKey = (props.osm_key ?? '').toLowerCase();
      const streetLine = [props.housenumber, props.street].filter(Boolean).join(' ').trim();
      const displayParts = [streetLine || props.name, props.city, props.state].filter(Boolean);

      let precisionRank = PRECISION_STREET_APPROX;
      if (requestedHouseNum && houseNum === requestedHouseNum) {
        precisionRank = PRECISION_EXACT_HOUSE;
      } else if (!requestedHouseNum && osmKey !== 'highway') {
        precisionRank = PRECISION_PLACE;
      } else if (houseNum.length > 0 || osmKey === 'building' || osmKey === 'amenity') {
        precisionRank = PRECISION_PLACE;
      }

      hits.push({
        lat,
        lng,
        displayName: displayParts.join(', ') || query,
        precisionRank,
        sourceLabel: 'Photon OSM',
      });
    }
    return hits;
  } catch (err) {
    if (err instanceof DOMException && err.name === 'AbortError') throw err;
    return [];
  }
}

async function reverseGeocodeRegion(
  lat: number,
  lng: number,
  signal?: AbortSignal,
): Promise<string> {
  try {
    await throttleNominatim(signal);
    const url = `https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=10&lat=${lat.toFixed(5)}&lon=${lng.toFixed(5)}`;
    const raw = (await fetchJsonWithTimeout(url, signal)) as {
      address?: Record<string, string>;
    } | null;
    const addr = raw?.address;
    if (!addr) return '';
    const city =
      addr.city || addr.town || addr.village || addr.municipality || addr.county || '';
    const state = addr.state || '';
    const country = (addr.country_code || '').toUpperCase();
    return [city.trim(), state.trim(), country && country !== 'US' ? country : '']
      .filter(Boolean)
      .join(', ');
  } catch (err) {
    if (err instanceof DOMException && err.name === 'AbortError') throw err;
    return '';
  }
}

export async function resolveCourseRegionHint(
  presetCourseId: string,
  routePoints: RoutePoint[],
  signal?: AbortSignal,
): Promise<string> {
  const presetCity = findPresetCourseById(presetCourseId)?.city?.trim() ?? '';
  if (presetCity) return presetCity;

  const bounds = computeCourseBounds(routePoints);
  if (!bounds) return '';

  const key = `region_${bounds.centerLat.toFixed(2)}_${bounds.centerLng.toFixed(2)}`;
  const mem = regionHintCache.get(key);
  if (mem !== undefined) return mem;

  loadStorageCache();
  const cached = memoryCache.get(key);
  if (cached && Date.now() - cached.savedAtMillis <= CACHE_TTL_MS) {
    regionHintCache.set(key, cached.displayAddress);
    return cached.displayAddress;
  }

  const fetched = await reverseGeocodeRegion(bounds.centerLat, bounds.centerLng, signal);
  if (fetched) {
    regionHintCache.set(key, fetched);
    saveCacheEntry(key, {
      displayAddress: fetched,
      latitude: bounds.centerLat,
      longitude: bounds.centerLng,
      savedAtMillis: Date.now(),
    });
  }
  return fetched;
}

export type SingleGeocodeResult =
  | { ok: true; match: GeocodedAddressMatch }
  | { ok: false; message: string };

export async function geocodeSingleAddress(args: {
  rawInput: string;
  routePoints: RoutePoint[];
  regionHint: string;
  bypassCache?: boolean;
  signal?: AbortSignal;
}): Promise<SingleGeocodeResult> {
  const { rawInput, routePoints, regionHint, bypassCache = false, signal } = args;
  const trimmed = rawInput.trim();
  if (!trimmed) {
    return { ok: false, message: 'Enter a street address, Plus Code, or Maps link.' };
  }

  const bounds = computeCourseBounds(routePoints);
  const searchBounds = bounds ? expandSearchBounds(bounds) : null;

  // 1. Direct offline path: coordinates, full Google Maps URL, or Plus Code
  const direct = resolveBreakLocationInput(trimmed, bounds?.centerLat, bounds?.centerLng);
  if (direct.ok) {
    const snap = snapPointToRoute(direct.location.latitude, direct.location.longitude, routePoints);
    const label = direct.location.suggestedName?.trim() || trimmed.slice(0, 80);
    return {
      ok: true,
      match: {
        query: trimmed,
        displayAddress: trimmed.slice(0, 160),
        suggestedName: label,
        latitude: direct.location.latitude,
        longitude: direct.location.longitude,
        snappedDistanceKm: snap.snappedDistanceKm,
        offCourseMeters: snap.offCourseMeters,
        isOffCourse: snap.isOffCourse,
        isFarFromCourse: snap.isFarFromCourse,
        sourceLabel: direct.location.sourceLabel,
        fromCache: true,
      },
    };
  }

  loadStorageCache();
  const cacheKey = buildCacheKey(trimmed, regionHint);
  const cached = !bypassCache ? memoryCache.get(cacheKey) : undefined;
  if (cached && Date.now() - cached.savedAtMillis <= CACHE_TTL_MS) {
    const snap = snapPointToRoute(cached.latitude, cached.longitude, routePoints);
    return {
      ok: true,
      match: {
        query: trimmed,
        displayAddress: cached.displayAddress.slice(0, 160),
        suggestedName: (trimmed.split(',')[0]?.trim() || cached.displayAddress).slice(0, 80),
        latitude: cached.latitude,
        longitude: cached.longitude,
        snappedDistanceKm: snap.snappedDistanceKm,
        offCourseMeters: snap.offCourseMeters,
        isOffCourse: snap.isOffCourse,
        isFarFromCourse: snap.isFarFromCourse,
        isApproximate: cached.isApproximate ?? false,
        sourceLabel: 'Cached Address',
        fromCache: true,
      },
    };
  }

  try {
    const hasCityComma = trimmed.includes(',');
    const requestedHouseNum = extractRequestedHouseNumber(trimmed);
    const primaryQuery = !hasCityComma && regionHint.trim() ? `${trimmed}, ${regionHint}` : trimmed;
    const strippedBase = stripUsDirectionalSuffix(trimmed);
    const strippedQuery = strippedBase
      ? !strippedBase.includes(',') && regionHint.trim()
        ? `${strippedBase}, ${regionHint}`
        : strippedBase
      : null;

    const candidates: GeocodeCandidate[] = [];

    const hasExactInRegion = (): boolean =>
      candidates.some((cand) => {
        const snap = snapPointToRoute(cand.lat, cand.lng, routePoints);
        return (
          snap.offCourseMeters <= IN_REGION_MAX_METERS &&
          (requestedHouseNum === null || cand.precisionRank >= PRECISION_EXACT_HOUSE)
        );
      });

    // 2. Bounded Nominatim first (high precision inside the race city)
    candidates.push(
      ...(await queryNominatim(
        primaryQuery,
        searchBounds,
        searchBounds !== null,
        requestedHouseNum,
        signal,
      )),
    );

    // 3. Directional-stripped retry (e.g. "2250 Oakwood Ave SE" -> "2250 Oakwood Ave NE")
    if (!hasExactInRegion() && strippedQuery) {
      candidates.push(
        ...(await queryNominatim(
          strippedQuery,
          searchBounds,
          searchBounds !== null,
          requestedHouseNum,
          signal,
        )),
      );
    }

    // 4. Photon OSM fallback (CORS-enabled, often has house numbers Nominatim misses)
    if (!hasExactInRegion()) {
      candidates.push(
        ...(await queryPhoton(primaryQuery, searchBounds, requestedHouseNum, signal)),
      );
      if (!hasExactInRegion() && strippedQuery) {
        candidates.push(
          ...(await queryPhoton(strippedQuery, searchBounds, requestedHouseNum, signal)),
        );
      }
    }

    // 5. Unbounded fallback only if nothing found in the course region
    if (candidates.length === 0) {
      candidates.push(
        ...(await queryNominatim(primaryQuery, searchBounds, false, requestedHouseNum, signal)),
      );
      if (candidates.length === 0 && primaryQuery !== trimmed) {
        candidates.push(
          ...(await queryNominatim(trimmed, searchBounds, false, requestedHouseNum, signal)),
        );
      }
    }

    if (candidates.length === 0) {
      return {
        ok: false,
        message: `Address not found. Try adding the city and state (e.g. "${trimmed}, ${regionHint || 'City, ST'}").`,
      };
    }

    // Rank by: (1) inside course region, (2) house-number precision, (3) closest to course polyline
    const scored = candidates.map((cand) => {
      const snap = snapPointToRoute(cand.lat, cand.lng, routePoints);
      return { cand, snap, inRegion: snap.offCourseMeters <= IN_REGION_MAX_METERS };
    });
    scored.sort((a, b) => {
      if (a.inRegion !== b.inRegion) return a.inRegion ? -1 : 1;
      if (a.cand.precisionRank !== b.cand.precisionRank) {
        return b.cand.precisionRank - a.cand.precisionRank;
      }
      return a.snap.offCourseMeters - b.snap.offCourseMeters;
    });

    const best = scored[0].cand;
    const bestSnap = scored[0].snap;
    const isApprox = requestedHouseNum !== null && best.precisionRank < PRECISION_EXACT_HOUSE;
    const cleanDisplay = formatCleanDisplayAddress(best.displayName, trimmed);

    saveCacheEntry(cacheKey, {
      displayAddress: cleanDisplay,
      latitude: best.lat,
      longitude: best.lng,
      savedAtMillis: Date.now(),
      isApproximate: isApprox,
    });

    return {
      ok: true,
      match: {
        query: trimmed,
        displayAddress: cleanDisplay,
        suggestedName: (trimmed.split(',')[0]?.trim() || cleanDisplay).slice(0, 80),
        latitude: best.lat,
        longitude: best.lng,
        snappedDistanceKm: bestSnap.snappedDistanceKm,
        offCourseMeters: bestSnap.offCourseMeters,
        isOffCourse: bestSnap.isOffCourse,
        isFarFromCourse: bestSnap.isFarFromCourse,
        isApproximate: isApprox,
        sourceLabel: best.sourceLabel,
        fromCache: false,
      },
    };
  } catch (err) {
    if (err instanceof DOMException && err.name === 'AbortError') {
      throw err;
    }
    return {
      ok: false,
      message: 'Could not reach address lookup. Check connection or paste coordinates/Plus Code.',
    };
  }
}

export async function geocodeBulkAddressList(args: {
  parsedLines: ParsedAddressLine[];
  presetCourseId: string;
  routePoints: RoutePoint[];
  signal?: AbortSignal;
  onProgress?: (completed: number, total: number, currentQuery: string) => void;
}): Promise<BulkAddressPreviewItem[]> {
  const { parsedLines, presetCourseId, routePoints, signal, onProgress } = args;
  if (parsedLines.length === 0) return [];

  const regionHint = await resolveCourseRegionHint(presetCourseId, routePoints, signal);
  const items: BulkAddressPreviewItem[] = [];

  for (let idx = 0; idx < parsedLines.length; idx++) {
    if (signal?.aborted) {
      throw new DOMException('Aborted', 'AbortError');
    }
    const line = parsedLines[idx];
    onProgress?.(idx, parsedLines.length, line.queryAddress);

    const res = await geocodeSingleAddress({
      rawInput: line.queryAddress,
      routePoints,
      regionHint,
      signal,
    });

    if (res.ok) {
      const m = res.match;
      items.push({
        id: `bulk_${idx}_${Date.now()}`,
        rawLine: line.rawLine,
        queryAddress: line.queryAddress,
        name: line.suggestedName || m.suggestedName,
        address: m.displayAddress,
        note: line.extractedNote,
        spotType: line.suggestedType,
        selected: !m.isFarFromCourse,
        latitude: m.latitude,
        longitude: m.longitude,
        snappedDistanceKm: m.snappedDistanceKm,
        offCourseMeters: m.offCourseMeters,
        isOffCourse: m.isOffCourse,
        isFarFromCourse: m.isFarFromCourse,
        errorMessage: m.isFarFromCourse
          ? 'Far from race course — verify city/state or edit address'
          : m.isApproximate
            ? 'Approximate street match (house number not found) — verify pin on map'
            : null,
      });
    } else {
      items.push({
        id: `bulk_${idx}_${Date.now()}`,
        rawLine: line.rawLine,
        queryAddress: line.queryAddress,
        name: line.suggestedName,
        address: line.queryAddress.slice(0, 160),
        note: line.extractedNote,
        spotType: line.suggestedType,
        selected: false,
        latitude: null,
        longitude: null,
        snappedDistanceKm: null,
        offCourseMeters: null,
        isOffCourse: false,
        isFarFromCourse: false,
        errorMessage: res.message,
      });
    }
  }

  onProgress?.(parsedLines.length, parsedLines.length, '');
  return items;
}
