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
}

interface NominatimHit {
  lat: number;
  lng: number;
  displayName: string;
}

const STORAGE_KEY = 'milepost_geocode_cache_v1';
const CACHE_TTL_MS = 14 * 24 * 60 * 60 * 1000;
const MAX_CACHE_ENTRIES = 300;
const NOMINATIM_MIN_GAP_MS = 1100;
const REQUEST_TIMEOUT_MS = 10_000;

const memoryCache = new Map<string, CachedEntry>();
const regionHintCache = new Map<string, string>();
let storageLoaded = false;
let lastNetworkCallMillis = 0;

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
  signal?: AbortSignal,
): Promise<NominatimHit[]> {
  await throttleNominatim(signal);
  const encoded = encodeURIComponent(query);
  const viewbox = bounds
    ? `&viewbox=${bounds.minLng.toFixed(5)},${bounds.maxLat.toFixed(5)},${bounds.maxLng.toFixed(5)},${bounds.minLat.toFixed(5)}&bounded=0`
    : '';
  const url = `https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&limit=3${viewbox}&q=${encoded}`;
  const raw = await fetchJsonWithTimeout(url, signal);
  if (!Array.isArray(raw)) return [];

  const hits: NominatimHit[] = [];
  for (const item of raw) {
    if (!item || typeof item !== 'object') continue;
    const rec = item as { lat?: string; lon?: string; display_name?: string };
    const lat = Number(rec.lat);
    const lng = Number(rec.lon);
    if (!Number.isFinite(lat) || !Number.isFinite(lng)) continue;
    if (lat < -90 || lat > 90 || lng < -180 || lng > 180) continue;
    hits.push({
      lat,
      lng,
      displayName: typeof rec.display_name === 'string' ? rec.display_name.trim() : '',
    });
  }
  return hits;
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
  signal?: AbortSignal;
}): Promise<SingleGeocodeResult> {
  const { rawInput, routePoints, regionHint, signal } = args;
  const trimmed = rawInput.trim();
  if (!trimmed) {
    return { ok: false, message: 'Enter a street address, Plus Code, or Maps link.' };
  }

  const bounds = computeCourseBounds(routePoints);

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
  const cached = memoryCache.get(cacheKey);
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
        sourceLabel: 'Cached Address',
        fromCache: true,
      },
    };
  }

  try {
    const hasCityComma = trimmed.includes(',');
    let candidates: NominatimHit[] = [];

    if (!hasCityComma && regionHint.trim()) {
      candidates = await queryNominatim(`${trimmed}, ${regionHint}`, bounds, signal);
    }
    if (candidates.length === 0) {
      candidates = await queryNominatim(trimmed, bounds, signal);
    }

    if (candidates.length === 0) {
      return {
        ok: false,
        message: `Address not found. Try adding the city and state (e.g. "${trimmed}, ${regionHint || 'City, ST'}").`,
      };
    }

    // Pick closest match to the marathon polyline
    let best = candidates[0];
    let bestSnap = snapPointToRoute(best.lat, best.lng, routePoints);
    for (let i = 1; i < candidates.length; i++) {
      const cand = candidates[i];
      const snap = snapPointToRoute(cand.lat, cand.lng, routePoints);
      if (snap.offCourseMeters < bestSnap.offCourseMeters) {
        best = cand;
        bestSnap = snap;
      }
    }

    const cleanDisplay = formatCleanDisplayAddress(best.displayName, trimmed);
    saveCacheEntry(cacheKey, {
      displayAddress: cleanDisplay,
      latitude: best.lat,
      longitude: best.lng,
      savedAtMillis: Date.now(),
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
        sourceLabel: 'OpenStreetMap',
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
