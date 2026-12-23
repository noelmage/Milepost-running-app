import fs from 'node:fs';
import path from 'node:path';
import { generateRouteCandidates, rankSuggestions } from './suggestedSpotRanker';
import { describe, expect, it } from 'vitest';
import { snapPointToRoute } from './addressImport';
import { RoutePoint } from './models';
import { haversineKm } from './paceEngine';
import { parseRouteXml, simplifyRoutePoints } from './routeParser';

describe('parseRouteXml', () => {
  it('parses a valid GPX track and generates candidate viewing spots', () => {
    const gpx = fs.readFileSync(path.resolve(__dirname, '../../../shared/riverfront.gpx'), 'utf8');
    const parsed = parseRouteXml(gpx, 'Fallback');
    expect(parsed.name).toBe('Riverfront 10K');
    expect(parsed.totalDistanceKm).toBeGreaterThan(9.5);
    expect(parsed.totalDistanceKm).toBeLessThan(10.5);
    expect(parsed.routePoints.length).toBe(5);
    expect(parsed.candidateSpots.length).toBeGreaterThanOrEqual(4);

    const candidates = generateRouteCandidates(parsed.routePoints, parsed.totalDistanceKm, false);
    const ranking = rankSuggestions({
      candidates, existingSpots: [{ ...candidates[0], id: 's', spotType: 'CHEER' }],
      skippedSpotIds: new Set(['s']), waveStartEpochMillis: 1_800_000_000_000,
      projectedPaceSecPerKm: 300, travelMode: 'WALK', trafficLevel: 'LIGHT', arrivalBufferMinutes: 10,
    });
    expect(ranking.map(item => candidates.indexOf(item.candidate))).toEqual([1, 2, 3, 4, 0]);
  });

  it('parses a KML LineString and downsamples large tracks to <= 95 points', () => {
    const coords = Array.from({ length: 150 }, (_, i) => {
      const lat = 40.7 + i * 0.001;
      const lng = -73.98;
      return `${lng},${lat},0`;
    }).join(' ');

    const kml = `<?xml version="1.0" encoding="UTF-8"?>
      <kml xmlns="http://www.opengis.net/kml/2.2">
        <Document>
          <name>Park Loop</name>
          <Placemark>
            <LineString>
              <coordinates>${coords}</coordinates>
            </LineString>
          </Placemark>
        </Document>
      </kml>`;

    const parsed = parseRouteXml(kml, 'Fallback');
    expect(parsed.name).toBe('Park Loop');
    expect(parsed.routePoints.length).toBeLessThanOrEqual(95);
    expect(parsed.totalDistanceKm).toBeGreaterThan(15);
    expect(parsed.totalDistanceKm).toBeLessThan(18);
  });

  it('rejects empty or invalid route XML', () => {
    expect(() => parseRouteXml('<gpx></gpx>')).toThrow(/valid route track/i);
  });

  it('preserves sharp 90-degree street corners when simplifying dense routes to <= 95 points', () => {
    const dense: RoutePoint[] = [];
    let km = 0;
    for (let i = 0; i <= 100; i++) {
      const lng = -86.6 + i * 0.0005;
      if (dense.length > 0) {
        const prev = dense[dense.length - 1];
        km += haversineKm(prev.lat, prev.lng, 34.725, lng);
      }
      dense.push({ lat: 34.725, lng, km });
    }
    for (let i = 1; i <= 100; i++) {
      const lat = 34.725 + i * 0.0005;
      const prev = dense[dense.length - 1];
      km += haversineKm(prev.lat, prev.lng, lat, -86.55);
      dense.push({ lat, lng: -86.55, km });
    }

    const simplified = simplifyRoutePoints(dense, 95);
    expect(simplified.length).toBeLessThanOrEqual(95);
    expect(simplified[0]).toEqual(dense[0]);
    expect(simplified[simplified.length - 1]).toEqual(dense[dense.length - 1]);

    const cornerSnap = snapPointToRoute(34.725, -86.55, simplified);
    expect(cornerSnap.offCourseMeters).toBeLessThan(25);
  });
});
