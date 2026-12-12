import { BREAK_CATEGORIES, BreakCategory, parseBreakCategory } from '../domain/models';
import { haversineKm } from '../domain/paceEngine';

export interface NearbyBreakPlace {
  id: number;
  name: string;
  category: BreakCategory;
  subtitle: string;
  latitude: number;
  longitude: number;
  addressHint: string;
  distanceMeters: number;
  estimatedWalkMinutes: number;
}

export type NearbyPlacesState =
  | { status: 'idle' }
  | { status: 'loading' }
  | { status: 'loaded'; places: NearbyBreakPlace[] }
  | { status: 'unavailable' };

const CACHE_PREFIX = 'milepost_nearby_break_v1_';
const CACHE_TTL_MS = 7 * 24 * 60 * 60 * 1000; // 7 days
const SEARCH_RADIUS_METERS = 700;
const MAX_PER_CATEGORY = 8;
const MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
const REQUEST_TIMEOUT_MS = 14_000;

const OVERPASS_ENDPOINTS = [
  'https://maps.mail.ru/osm/tools/overpass/api/interpreter',
  'https://overpass-api.de/api/interpreter',
];

const memoryCache = new Map<string, NearbyBreakPlace[]>();
const inFlight = new Map<string, Promise<NearbyBreakPlace[] | null>>();

export function nearbyCacheKeyFor(lat: number, lng: number): string {
  const qLat = Math.round(lat * 500) / 500;
  const qLng = Math.round(lng * 500) / 500;
  return `v1_${qLat.toFixed(3)}_${qLng.toFixed(3)}`;
}

function rankAgainstAnchor(
  places: NearbyBreakPlace[],
  anchorLat: number,
  anchorLng: number,
): NearbyBreakPlace[] {
  return places
    .map((p) => {
      const distKm = haversineKm(anchorLat, anchorLng, p.latitude, p.longitude);
      const distanceMeters = Math.round(distKm * 1000);
      const estimatedWalkMinutes = Math.max(1, Math.ceil(((distKm * 1.25) / 4.5) * 60));
      return {
        ...p,
        distanceMeters,
        estimatedWalkMinutes,
      };
    })
    .sort((a, b) => a.distanceMeters - b.distanceMeters);
}

function classifyCategory(amenity: string, shop: string, leisure: string): BreakCategory | null {
  if (amenity === 'cafe' || shop === 'bakery' || shop === 'coffee' || shop === 'tea') {
    return 'COFFEE';
  }
  if (amenity === 'restaurant' || amenity === 'fast_food' || amenity === 'food_court') {
    return 'FOOD';
  }
  if (amenity === 'pub' || amenity === 'bar' || amenity === 'biergarten') {
    return 'REGROUP';
  }
  if (leisure === 'park' || leisure === 'garden' || amenity === 'toilets') {
    return 'REST';
  }
  return null;
}

function typeLabelFor(
  amenity: string,
  shop: string,
  leisure: string,
  category: BreakCategory,
): string {
  if (amenity === 'cafe') return 'Cafe';
  if (shop === 'coffee') return 'Coffee Shop';
  if (shop === 'bakery') return 'Bakery';
  if (shop === 'tea') return 'Tea Shop';
  if (amenity === 'restaurant') return 'Restaurant';
  if (amenity === 'fast_food') return 'Quick Bites';
  if (amenity === 'food_court') return 'Food Court';
  if (amenity === 'pub') return 'Pub';
  if (amenity === 'bar') return 'Bar & Lounge';
  if (amenity === 'biergarten') return 'Beer Garden';
  if (leisure === 'park') return 'Park';
  if (leisure === 'garden') return 'Garden';
  if (amenity === 'toilets') return 'Restroom';
  return BREAK_CATEGORIES[category].shortLabel;
}

interface OverpassElement {
  id?: number;
  lat?: number;
  lon?: number;
  center?: { lat?: number; lon?: number };
  tags?: Record<string, string>;
}

export function parseOverpassNearbyJson(
  rawJson: unknown,
  anchorLat: number,
  anchorLng: number,
): NearbyBreakPlace[] {
  if (!rawJson || typeof rawJson !== 'object') return [];
  const elements = (rawJson as { elements?: unknown }).elements;
  if (!Array.isArray(elements)) return [];

  const rawPlaces: NearbyBreakPlace[] = [];

  for (let i = 0; i < elements.length; i++) {
    const el = elements[i] as OverpassElement | null;
    if (!el || typeof el !== 'object' || !el.tags) continue;
    const tags = el.tags;
    const lat = typeof el.center?.lat === 'number' ? el.center.lat : el.lat;
    const lng = typeof el.center?.lon === 'number' ? el.center.lon : el.lon;
    if (typeof lat !== 'number' || typeof lng !== 'number' || !Number.isFinite(lat) || !Number.isFinite(lng)) {
      continue;
    }

    const amenity = (tags.amenity ?? '').toLowerCase();
    const shop = (tags.shop ?? '').toLowerCase();
    const leisure = (tags.leisure ?? '').toLowerCase();
    const rawName = (tags.name ?? '').trim();

    const category = classifyCategory(amenity, shop, leisure);
    if (!category) continue;

    let displayName: string;
    if (rawName.length > 0) {
      displayName = rawName.slice(0, 75);
    } else if (amenity === 'toilets') {
      displayName = 'Public Restroom';
    } else {
      continue;
    }

    const house = (tags['addr:housenumber'] ?? '').trim();
    const street = (tags['addr:street'] ?? '').trim();
    const addressHint = [house, street].filter(Boolean).join(' ').slice(0, 60);

    const rawCuisine = (tags.cuisine ?? '')
      .split(/[;,]/)
      .map((s) => s.trim())
      .find((s) => s.length > 0);
    const cuisine = rawCuisine
      ? rawCuisine.replace(/_/g, ' ').replace(/^[a-z]/, (c) => c.toUpperCase())
      : null;

    const typeLabel = typeLabelFor(amenity, shop, leisure, category);
    const subtitleParts = [typeLabel];
    if (cuisine && cuisine.toLowerCase() !== typeLabel.toLowerCase()) {
      subtitleParts.push(cuisine);
    }
    if (addressHint) {
      subtitleParts.push(addressHint);
    }

    const distKm = haversineKm(anchorLat, anchorLng, lat, lng);
    const distanceMeters = Math.round(distKm * 1000);
    const estimatedWalkMinutes = Math.max(1, Math.ceil(((distKm * 1.25) / 4.5) * 60));

    rawPlaces.push({
      id: typeof el.id === 'number' ? el.id : i,
      name: displayName,
      category,
      subtitle: subtitleParts.join(' · '),
      latitude: lat,
      longitude: lng,
      addressHint,
      distanceMeters,
      estimatedWalkMinutes,
    });
  }

  return deduplicateAndLimit(rawPlaces);
}

function deduplicateAndLimit(places: NearbyBreakPlace[]): NearbyBreakPlace[] {
  const sorted = [...places].sort((a, b) => a.distanceMeters - b.distanceMeters);
  const kept: NearbyBreakPlace[] = [];
  const counts: Record<BreakCategory, number> = {
    COFFEE: 0,
    FOOD: 0,
    REGROUP: 0,
    REST: 0,
  };

  for (const place of sorted) {
    if (counts[place.category] >= MAX_PER_CATEGORY) continue;
    const isDuplicate = kept.some(
      (existing) =>
        existing.category === place.category &&
        existing.name.toLowerCase() === place.name.toLowerCase() &&
        haversineKm(existing.latitude, existing.longitude, place.latitude, place.longitude) < 0.12,
    );
    if (isDuplicate) continue;
    kept.push(place);
    counts[place.category] += 1;
  }

  return kept;
}

interface StoredNearbyCache {
  savedAt: number;
  places: {
    id: number;
    name: string;
    category: BreakCategory;
    subtitle: string;
    lat: number;
    lng: number;
    addr: string;
  }[];
}

function readLocalCache(key: string, ignoreTtl = false): NearbyBreakPlace[] | null {
  if (typeof window === 'undefined' || !window.localStorage) return null;
  try {
    const raw = window.localStorage.getItem(CACHE_PREFIX + key);
    if (!raw || raw.length > MAX_RESPONSE_BYTES) return null;
    const parsed = JSON.parse(raw) as StoredNearbyCache;
    if (!parsed || typeof parsed.savedAt !== 'number' || !Array.isArray(parsed.places)) {
      return null;
    }
    if (!ignoreTtl && Date.now() - parsed.savedAt > CACHE_TTL_MS) {
      return null;
    }
    const result: NearbyBreakPlace[] = [];
    for (const p of parsed.places) {
      const cat = parseBreakCategory(p.category);
      if (!cat || typeof p.lat !== 'number' || typeof p.lng !== 'number') continue;
      result.push({
        id: typeof p.id === 'number' ? p.id : result.length,
        name: typeof p.name === 'string' ? p.name : '',
        category: cat,
        subtitle: typeof p.subtitle === 'string' ? p.subtitle : '',
        latitude: p.lat,
        longitude: p.lng,
        addressHint: typeof p.addr === 'string' ? p.addr : '',
        distanceMeters: 0,
        estimatedWalkMinutes: 1,
      });
    }
    return result;
  } catch {
    return null;
  }
}

function writeLocalCache(key: string, places: NearbyBreakPlace[]): void {
  if (typeof window === 'undefined' || !window.localStorage) return;
  try {
    const payload: StoredNearbyCache = {
      savedAt: Date.now(),
      places: places.map((p) => ({
        id: p.id,
        name: p.name,
        category: p.category,
        subtitle: p.subtitle,
        lat: p.latitude,
        lng: p.longitude,
        addr: p.addressHint,
      })),
    };
    window.localStorage.setItem(CACHE_PREFIX + key, JSON.stringify(payload));
  } catch {
    // Ignore storage quota errors
  }
}

async function fetchSingleEndpoint(
  endpoint: string,
  body: string,
  anchorLat: number,
  anchorLng: number,
): Promise<NearbyBreakPlace[]> {
  const controller = new AbortController();
  const timeout = window.setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS);
  try {
    const res = await fetch(endpoint, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8',
        Accept: 'application/json',
      },
      body,
      signal: controller.signal,
    });
    if (!res.ok) {
      throw new Error(`HTTP ${res.status}`);
    }
    const text = await res.text();
    if (text.length > MAX_RESPONSE_BYTES) {
      throw new Error('Response too large');
    }
    const json: unknown = JSON.parse(text);
    return parseOverpassNearbyJson(json, anchorLat, anchorLng);
  } finally {
    window.clearTimeout(timeout);
  }
}

async function fetchFromOverpassParallel(
  anchorLat: number,
  anchorLng: number,
): Promise<NearbyBreakPlace[] | null> {
  const latStr = anchorLat.toFixed(5);
  const lngStr = anchorLng.toFixed(5);
  const query = `[out:json][timeout:14];(nwr["amenity"~"^(cafe|restaurant|fast_food|food_court|pub|bar|biergarten|toilets)$"](around:${SEARCH_RADIUS_METERS},${latStr},${lngStr});nwr["shop"~"^(bakery|coffee|tea)$"](around:${SEARCH_RADIUS_METERS},${latStr},${lngStr});nwr["leisure"~"^(park|garden)$"]["name"](around:${SEARCH_RADIUS_METERS},${latStr},${lngStr}););out center tags 120;`;
  const body = `data=${encodeURIComponent(query)}`;

  try {
    return await Promise.any(
      OVERPASS_ENDPOINTS.map((endpoint) =>
        fetchSingleEndpoint(endpoint, body, anchorLat, anchorLng),
      ),
    );
  } catch {
    return null;
  }
}

export function getCachedNearbyPlacesInMemory(
  anchorLat: number,
  anchorLng: number,
): NearbyBreakPlace[] | null {
  const cached = memoryCache.get(nearbyCacheKeyFor(anchorLat, anchorLng));
  return cached ? rankAgainstAnchor(cached, anchorLat, anchorLng) : null;
}

export async function loadNearbyBreakPlaces(
  anchorLat: number,
  anchorLng: number,
  forceRefresh = false,
): Promise<NearbyBreakPlace[] | null> {
  const key = nearbyCacheKeyFor(anchorLat, anchorLng);
  if (!forceRefresh) {
    const mem = memoryCache.get(key);
    if (mem) return rankAgainstAnchor(mem, anchorLat, anchorLng);
    const local = readLocalCache(key);
    if (local) {
      memoryCache.set(key, local);
      return rankAgainstAnchor(local, anchorLat, anchorLng);
    }
  }

  const existingPromise = !forceRefresh ? inFlight.get(key) : null;
  if (existingPromise) {
    const res = await existingPromise;
    return res ? rankAgainstAnchor(res, anchorLat, anchorLng) : null;
  }

  const task = (async () => {
    const fetched = await fetchFromOverpassParallel(anchorLat, anchorLng);
    if (fetched) {
      memoryCache.set(key, fetched);
      writeLocalCache(key, fetched);
      return fetched;
    }
    const stale = readLocalCache(key, true);
    if (stale) {
      memoryCache.set(key, stale);
      return stale;
    }
    return null;
  })();

  inFlight.set(key, task);
  try {
    const res = await task;
    return res ? rankAgainstAnchor(res, anchorLat, anchorLng) : null;
  } finally {
    inFlight.delete(key);
  }
}
