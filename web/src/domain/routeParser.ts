import { CandidateSpot, RoutePoint } from './models';
import { haversineKm, interpolatePointAtKm } from './paceEngine';

export interface ParsedRouteCourse {
  name: string;
  totalDistanceKm: number;
  routePoints: RoutePoint[];
  candidateSpots: CandidateSpot[];
}

function decodeXmlEntities(text: string): string {
  return text
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&apos;/g, "'")
    .trim();
}

function extractFirstTagText(xml: string, tagName: string): string | null {
  const regex = new RegExp(`<${tagName}[^>]*>\\s*(?:<!\\[CDATA\\[([\\s\\S]*?)\\]\\]>|([\\s\\S]*?))\\s*</${tagName}>`, 'i');
  const match = regex.exec(xml);
  if (!match) return null;
  const raw = (match[1] ?? match[2] ?? '').replace(/<[^>]+>/g, '').trim();
  return raw ? decodeXmlEntities(raw) : null;
}

function parseGpxCoords(xml: string): [number, number][] {
  const coords: [number, number][] = [];
  const ptRegex = /<(?:trkpt|rtept)\b([^>]*)>/gi;
  let match: RegExpExecArray | null;
  while ((match = ptRegex.exec(xml)) !== null) {
    const attrs = match[1];
    const latMatch = /\blat\s*=\s*["']([^"']+)["']/i.exec(attrs);
    const lonMatch = /\blon\s*=\s*["']([^"']+)["']/i.exec(attrs);
    if (latMatch && lonMatch) {
      const lat = parseFloat(latMatch[1]);
      const lng = parseFloat(lonMatch[1]);
      if (Number.isFinite(lat) && Number.isFinite(lng) && lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180) {
        coords.push([lat, lng]);
      }
    }
  }
  return coords;
}

function parseKmlCoords(xml: string): [number, number][] {
  const lineBlocks: [number, number][][] = [];
  const lineRegex = /<LineString\b[^>]*>([\s\S]*?)<\/LineString>/gi;
  let match: RegExpExecArray | null;
  while ((match = lineRegex.exec(xml)) !== null) {
    const coordText = extractFirstTagText(match[1], 'coordinates');
    if (!coordText) continue;
    const pts: [number, number][] = [];
    for (const token of coordText.trim().split(/\s+/)) {
      const parts = token.split(',');
      if (parts.length < 2) continue;
      const lng = parseFloat(parts[0]);
      const lat = parseFloat(parts[1]);
      if (Number.isFinite(lat) && Number.isFinite(lng) && lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180) {
        pts.push([lat, lng]);
      }
    }
    if (pts.length >= 2) {
      lineBlocks.push(pts);
    }
  }

  if (lineBlocks.length === 0) {
    // Fallback: collect all <coordinates> blocks if LineString tags aren't explicit
    const anyCoordRegex = /<coordinates\b[^>]*>([\s\S]*?)<\/coordinates>/gi;
    const fallbackPts: [number, number][] = [];
    while ((match = anyCoordRegex.exec(xml)) !== null) {
      for (const token of match[1].trim().split(/\s+/)) {
        const parts = token.split(',');
        if (parts.length < 2) continue;
        const lng = parseFloat(parts[0]);
        const lat = parseFloat(parts[1]);
        if (Number.isFinite(lat) && Number.isFinite(lng) && lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180) {
          fallbackPts.push([lat, lng]);
        }
      }
    }
    return fallbackPts;
  }

  // Merge multi-segment LineStrings in order
  return lineBlocks.flat();
}

function downsampleRoutePoints(points: RoutePoint[], maxPoints = 95): RoutePoint[] {
  if (points.length <= maxPoints) return points;
  const result: RoutePoint[] = [];
  const step = (points.length - 1) / (maxPoints - 1);
  for (let i = 0; i < maxPoints; i++) {
    const idx = i === maxPoints - 1 ? points.length - 1 : Math.round(i * step);
    result.push(points[idx]);
  }
  return result;
}

function generateCandidateSpots(routePoints: RoutePoint[], totalDistanceKm: number): CandidateSpot[] {
  const desiredCount = Math.max(4, Math.min(9, Math.round(totalDistanceKm / 4.5)));
  const spots: CandidateSpot[] = [];

  for (let i = 1; i <= desiredCount; i++) {
    const isFinish = i === desiredCount;
    const targetKm = isFinish
      ? Math.max(0.2, totalDistanceKm - 0.2)
      : (totalDistanceKm * i) / (desiredCount + 0.35);
    const clampedKm = Math.min(totalDistanceKm, Math.max(0.2, Number(targetKm.toFixed(2))));
    const pt = interpolatePointAtKm(routePoints, clampedKm);
    const mileLabel = (clampedKm / 1.60934).toFixed(1);
    spots.push({
      name: isFinish ? 'Finish Area' : `Mile ${mileLabel} Checkpoint`,
      distanceKm: clampedKm,
      latitude: pt.lat,
      longitude: pt.lng,
      crowdNote: isFinish
        ? 'Final stretch near the finish chute — arrive early for a clear rail spot.'
        : 'Auto-generated checkpoint along your imported route.',
      transitTip: 'Check nearby parking or transit approaches before race morning.',
      priorityScore: isFinish ? 1.35 : i === Math.ceil(desiredCount / 2) ? 1.25 : 1.0,
    });
  }

  return spots;
}

/**
 * Parses a GPX or KML XML route string into normalized RoutePoints (<= 95 pts)
 * and candidate viewing spots compatible with Milepost's createCheerPlan API.
 */
export function parseRouteXml(xmlText: string, fallbackName = 'Imported Route'): ParsedRouteCourse {
  const trimmed = xmlText.trim();
  if (!trimmed) {
    throw new Error('The selected route file is empty.');
  }

  const isKml = /<kml\b/i.test(trimmed) || /<LineString\b/i.test(trimmed);
  const rawCoords = isKml ? parseKmlCoords(trimmed) : parseGpxCoords(trimmed);

  if (rawCoords.length < 2) {
    throw new Error(
      'Could not find a valid route track in this file. Please upload a .gpx or .kml file containing a course track.',
    );
  }

  const fullPoints: RoutePoint[] = [];
  let cumulativeKm = 0;
  for (let i = 0; i < rawCoords.length; i++) {
    const [lat, lng] = rawCoords[i];
    if (i > 0) {
      const [prevLat, prevLng] = rawCoords[i - 1];
      const seg = haversineKm(prevLat, prevLng, lat, lng);
      if (seg < 0.001 && i < rawCoords.length - 1) continue;
      cumulativeKm += seg;
    }
    fullPoints.push({
      lat: Number(lat.toFixed(6)),
      lng: Number(lng.toFixed(6)),
      km: Number(cumulativeKm.toFixed(3)),
    });
  }

  const totalDistanceKm = Number(cumulativeKm.toFixed(2));
  if (totalDistanceKm < 0.2) {
    throw new Error('Route distance is too short (must be at least 0.2 km).');
  }
  if (totalDistanceKm > 100) {
    throw new Error('Route distance exceeds the 100 km maximum supported by Milepost.');
  }

  const sampledPoints = downsampleRoutePoints(fullPoints, 95);
  const extractedName = extractFirstTagText(trimmed, 'name');
  const cleanName = (extractedName || fallbackName || 'Imported Route').trim().slice(0, 100);

  return {
    name: cleanName,
    totalDistanceKm,
    routePoints: sampledPoints,
    candidateSpots: generateCandidateSpots(sampledPoints, totalDistanceKm),
  };
}
