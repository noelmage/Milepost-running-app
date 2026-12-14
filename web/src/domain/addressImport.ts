import { RoutePoint, SpotType, ViewingSpot } from './models';
import { haversineKm, interpolatePointAtKm } from './paceEngine';

export interface RouteSnapResult {
  snappedDistanceKm: number;
  snappedLat: number;
  snappedLng: number;
  offCourseMeters: number;
  isOffCourse: boolean;
  isFarFromCourse: boolean;
}

export interface CourseBounds {
  minLat: number;
  maxLat: number;
  minLng: number;
  maxLng: number;
  centerLat: number;
  centerLng: number;
}

export interface ParsedAddressLine {
  rawLine: string;
  queryAddress: string;
  suggestedName: string;
  extractedNote: string;
  suggestedType: SpotType;
}

const LEADING_BULLET_REGEX = /^\s*[-•*–—]+\s*/;
const LEADING_INDEX_REGEX = /^\s*(?:stop\s*#?\s*)?\d+\s*[.):\-]\s+/i;
const PAREN_NOTE_REGEX = /\(([^)]+)\)/g;
const NOTE_PARKING_KEYWORD_REGEX = /\b(park|parking|parked|garage|lot|deck|ramp|valet)\b/i;
const ADDRESS_PARKING_KEYWORD_REGEX =
  /\b(parking|garage|parking\s+lot|parking\s+deck|parking\s+ramp)\b/i;

function clamp(value: number, minVal: number, maxVal: number): number {
  return Math.min(maxVal, Math.max(minVal, value));
}

export function snapPointToRoute(
  lat: number,
  lng: number,
  routePoints: RoutePoint[],
): RouteSnapResult {
  if (routePoints.length === 0) {
    return {
      snappedDistanceKm: 0,
      snappedLat: lat,
      snappedLng: lng,
      offCourseMeters: 0,
      isOffCourse: false,
      isFarFromCourse: false,
    };
  }

  if (routePoints.length === 1) {
    const only = routePoints[0];
    const offMeters = haversineKm(lat, lng, only.lat, only.lng) * 1000;
    return {
      snappedDistanceKm: only.km,
      snappedLat: only.lat,
      snappedLng: only.lng,
      offCourseMeters: offMeters,
      isOffCourse: offMeters >= 120,
      isFarFromCourse: offMeters > 15_000,
    };
  }

  let bestDistMeters = Number.POSITIVE_INFINITY;
  let bestKm = routePoints[0].km;
  let bestLat = routePoints[0].lat;
  let bestLng = routePoints[0].lng;

  for (let i = 0; i < routePoints.length - 1; i++) {
    const p1 = routePoints[i];
    const p2 = routePoints[i + 1];
    const midLatRad = (((p1.lat + p2.lat) * 0.5) * Math.PI) / 180;
    const cosLat = Math.max(0.01, Math.cos(midLatRad));

    const ax = p1.lng * cosLat;
    const ay = p1.lat;
    const bx = p2.lng * cosLat;
    const by = p2.lat;
    const px = lng * cosLat;
    const py = lat;

    const dx = bx - ax;
    const dy = by - ay;
    const lenSq = dx * dx + dy * dy;
    const t = lenSq > 1e-12 ? clamp(((px - ax) * dx + (py - ay) * dy) / lenSq, 0, 1) : 0;

    const projLat = p1.lat + t * (p2.lat - p1.lat);
    const projLng = p1.lng + t * (p2.lng - p1.lng);
    const distMeters = haversineKm(lat, lng, projLat, projLng) * 1000;

    if (distMeters < bestDistMeters) {
      bestDistMeters = distMeters;
      bestLat = projLat;
      bestLng = projLng;
      bestKm = p1.km + t * (p2.km - p1.km);
    }
  }

  return {
    snappedDistanceKm: bestKm,
    snappedLat: bestLat,
    snappedLng: bestLng,
    offCourseMeters: bestDistMeters,
    isOffCourse: bestDistMeters >= 120,
    isFarFromCourse: bestDistMeters > 15_000,
  };
}

export function computeCourseBounds(
  routePoints: RoutePoint[],
  paddingDegrees = 0.14,
): CourseBounds | null {
  if (routePoints.length === 0) return null;
  let minLat = Number.POSITIVE_INFINITY;
  let maxLat = Number.NEGATIVE_INFINITY;
  let minLng = Number.POSITIVE_INFINITY;
  let maxLng = Number.NEGATIVE_INFINITY;

  for (const pt of routePoints) {
    if (pt.lat < minLat) minLat = pt.lat;
    if (pt.lat > maxLat) maxLat = pt.lat;
    if (pt.lng < minLng) minLng = pt.lng;
    if (pt.lng > maxLng) maxLng = pt.lng;
  }

  return {
    minLat: clamp(minLat - paddingDegrees, -89.9, 89.9),
    maxLat: clamp(maxLat + paddingDegrees, -89.9, 89.9),
    minLng: clamp(minLng - paddingDegrees, -179.9, 179.9),
    maxLng: clamp(maxLng + paddingDegrees, -179.9, 179.9),
    centerLat: (minLat + maxLat) * 0.5,
    centerLng: (minLng + maxLng) * 0.5,
  };
}

export function parseAddressList(rawText: string): ParsedAddressLine[] {
  const result: ParsedAddressLine[] = [];
  const lines = rawText.split(/\r?\n/);

  for (const rawLine of lines) {
    const trimmed = rawLine.trim();
    if (!trimmed) continue;

    // Ignore pure header lines like "Stops in order:"
    if (trimmed.endsWith(':') && !/\d/.test(trimmed)) continue;

    let cleaned = trimmed.replace(LEADING_BULLET_REGEX, '');
    cleaned = cleaned.replace(LEADING_INDEX_REGEX, '').trim();
    if (!cleaned) continue;

    const notes: string[] = [];
    const withoutParens = cleaned.replace(PAREN_NOTE_REGEX, (_full, inner: string) => {
      const noteChunk = inner.trim();
      if (noteChunk) notes.push(noteChunk);
      return ' ';
    });

    const queryAddress = withoutParens
      .replace(/\s+/g, ' ')
      .trim()
      .replace(/[-–—;,]+$/, '')
      .trim();

    if (!queryAddress) continue;

    const extractedNote = notes.join(' · ').slice(0, 200);
    const isParking =
      NOTE_PARKING_KEYWORD_REGEX.test(extractedNote) ||
      ADDRESS_PARKING_KEYWORD_REGEX.test(queryAddress);

    const firstCommaPart = queryAddress.split(',')[0]?.trim() || queryAddress;
    const suggestedName = firstCommaPart.slice(0, 80);

    result.push({
      rawLine: trimmed,
      queryAddress,
      suggestedName,
      extractedNote,
      suggestedType: isParking ? 'PARKING' : 'CHEER',
    });
  }

  return result;
}

const LEADING_HOUSE_NUMBER_REGEX = /^\d+[a-zA-Z]?\s+/;

/**
 * Counts saved non-break stops whose stored coordinates or snapped course distances
 * have drifted out of sync with the active route polyline.
 */
export function countStalePins(spots: ViewingSpot[], routePoints: RoutePoint[]): number {
  if (routePoints.length < 2) return 0;
  const maxKm = Math.max(1, routePoints[routePoints.length - 1].km);
  let staleCount = 0;

  for (const spot of spots) {
    if (spot.spotType === 'BREAK') continue;
    const isAddressOrParking =
      spot.spotType === 'PARKING' ||
      (spot.address ?? '').trim().length > 0 ||
      LEADING_HOUSE_NUMBER_REGEX.test(spot.name.trim());

    if (isAddressOrParking) {
      const snap = snapPointToRoute(spot.latitude, spot.longitude, routePoints);
      if (!snap.isFarFromCourse && Math.abs(snap.snappedDistanceKm - spot.distanceKm) > 0.35) {
        staleCount += 1;
      }
    } else {
      const safeKm = clamp(spot.distanceKm, 0, maxKm);
      const expected = interpolatePointAtKm(routePoints, safeKm);
      const driftMeters = haversineKm(spot.latitude, spot.longitude, expected.lat, expected.lng) * 1000;
      if (driftMeters > 120) {
        staleCount += 1;
      }
    }
  }
  return staleCount;
}
