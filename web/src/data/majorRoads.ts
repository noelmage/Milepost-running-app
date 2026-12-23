import { RoutePoint } from '../domain/models';

export type RoadTier = 'MOTORWAY' | 'TRUNK' | 'PRIMARY' | 'SECONDARY' | 'TERTIARY';

export interface RoadPolyline {
  tier: RoadTier;
  points: [number, number][]; // [lat, lng]
}

const CACHE_PREFIX = 'milepost_osm_roads_v2_';
const CACHE_TTL_MS = 14 * 24 * 60 * 60 * 1000;
const OVERPASS_ENDPOINTS = [
  'https://maps.mail.ru/osm/tools/overpass/api/interpreter',
  'https://overpass-api.de/api/interpreter',
];

const memoryCache = new Map<string, RoadPolyline[]>();

function boundsKey(routePoints: RoutePoint[]): {
  key: string;
  minLat: number;
  maxLat: number;
  minLng: number;
  maxLng: number;
} | null {
  if (routePoints.length < 2) return null;
  let minLat = Infinity;
  let maxLat = -Infinity;
  let minLng = Infinity;
  let maxLng = -Infinity;
  for (const p of routePoints) {
    if (p.lat < minLat) minLat = p.lat;
    if (p.lat > maxLat) maxLat = p.lat;
    if (p.lng < minLng) minLng = p.lng;
    if (p.lng > maxLng) maxLng = p.lng;
  }
  const latPad = Math.max((maxLat - minLat) * 0.2, 0.018);
  const lngPad = Math.max((maxLng - minLng) * 0.2, 0.022);
  minLat -= latPad;
  maxLat += latPad;
  minLng -= lngPad;
  maxLng += lngPad;

  const key = `${minLat.toFixed(2)}_${maxLat.toFixed(2)}_${minLng.toFixed(2)}_${maxLng.toFixed(2)}`;
  return { key, minLat, maxLat, minLng, maxLng };
}

function classifyTier(highway: string): RoadTier | null {
  if (highway === 'motorway' || highway === 'motorway_link') return 'MOTORWAY';
  if (highway === 'trunk' || highway === 'trunk_link') return 'TRUNK';
  if (highway === 'primary' || highway === 'primary_link') return 'PRIMARY';
  if (highway === 'secondary' || highway === 'secondary_link') return 'SECONDARY';
  if (highway === 'tertiary' || highway === 'tertiary_link') return 'TERTIARY';
  return null;
}

function perpendicularDistance(
  pt: [number, number],
  start: [number, number],
  end: [number, number],
): number {
  const dx = end[1] - start[1];
  const dy = end[0] - start[0];
  if (dx === 0 && dy === 0) {
    return Math.hypot(pt[1] - start[1], pt[0] - start[0]);
  }
  const t = ((pt[1] - start[1]) * dx + (pt[0] - start[0]) * dy) / (dx * dx + dy * dy);
  const clamped = Math.max(0, Math.min(1, t));
  const projLng = start[1] + clamped * dx;
  const projLat = start[0] + clamped * dy;
  return Math.hypot(pt[1] - projLng, pt[0] - projLat);
}

function simplifyDouglasPeucker(
  pts: [number, number][],
  epsilon: number,
): [number, number][] {
  if (pts.length <= 2) return pts;
  let maxDist = 0;
  let index = 0;
  const end = pts.length - 1;
  for (let i = 1; i < end; i++) {
    const dist = perpendicularDistance(pts[i], pts[0], pts[end]);
    if (dist > maxDist) {
      maxDist = dist;
      index = i;
    }
  }
  if (maxDist > epsilon) {
    const left = simplifyDouglasPeucker(pts.slice(0, index + 1), epsilon);
    const right = simplifyDouglasPeucker(pts.slice(index), epsilon);
    return [...left.slice(0, -1), ...right];
  }
  return [pts[0], pts[end]];
}

async function queryEndpoint(endpoint: string, query: string, signal: AbortSignal): Promise<RoadPolyline[]> {
  const res = await fetch(endpoint, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' },
    body: `data=${encodeURIComponent(query)}`,
    signal,
  });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  const json = (await res.json()) as {
    elements?: Array<{
      tags?: { highway?: string };
      geometry?: Array<{ lat: number; lon: number }>;
    }>;
  };
  const roads: RoadPolyline[] = [];
  for (const el of json.elements ?? []) {
    const tier = classifyTier(el.tags?.highway ?? '');
    if (!tier || !el.geometry || el.geometry.length < 2) continue;
    const rawPts: [number, number][] = el.geometry.map((g) => [g.lat, g.lon]);
    const simplified = simplifyDouglasPeucker(rawPts, 0.00010);
    if (simplified.length >= 2) {
      roads.push({ tier, points: simplified });
    }
    if (roads.length >= 1800) break;
  }
  return roads;
}

export async function loadMajorRoadsForRoute(
  routePoints: RoutePoint[],
  signal?: AbortSignal,
): Promise<RoadPolyline[]> {
  const bounds = boundsKey(routePoints);
  if (!bounds) return [];

  const cachedMem = memoryCache.get(bounds.key);
  if (cachedMem) return cachedMem;

  // Check localStorage 14-day cache
  try {
    const raw = window.localStorage.getItem(CACHE_PREFIX + bounds.key);
    if (raw) {
      const parsed = JSON.parse(raw) as { ts: number; roads: RoadPolyline[] };
      if (Date.now() - parsed.ts < CACHE_TTL_MS && Array.isArray(parsed.roads)) {
        memoryCache.set(bounds.key, parsed.roads);
        return parsed.roads;
      }
    }
  } catch {
    // Ignore storage read errors
  }

  const bbox = `${bounds.minLat.toFixed(4)},${bounds.minLng.toFixed(4)},${bounds.maxLat.toFixed(4)},${bounds.maxLng.toFixed(4)}`;
  const maxSpan = Math.max(bounds.maxLat - bounds.minLat, bounds.maxLng - bounds.minLng);
  const highwayRegex =
    maxSpan <= 0.25
      ? '^(motorway|trunk|primary|secondary|tertiary)$'
      : '^(motorway|trunk|primary|secondary)$';
  const query = `[out:json][timeout:10];(way["highway"~"${highwayRegex}"](${bbox}););out geom qt 1800;`;

  if (signal?.aborted) return [];
  const controller = new AbortController();
  const abort = () => controller.abort();
  signal?.addEventListener('abort', abort, { once: true });
  const timer = window.setTimeout(abort, 9000);
  try {
    const roads = await Promise.any(OVERPASS_ENDPOINTS.map(ep => queryEndpoint(ep, query, controller.signal)));
    memoryCache.set(bounds.key, roads);
    try {
      window.localStorage.setItem(
        CACHE_PREFIX + bounds.key,
        JSON.stringify({ ts: Date.now(), roads }),
      );
    } catch {
      // Ignore storage quota errors
    }
    return roads;
  } catch {
    return [];
  } finally {
    window.clearTimeout(timer);
    signal?.removeEventListener('abort', abort);
    abort(); // Cancel any slower mirror after the first response.
  }
}
