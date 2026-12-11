import { describe, expect, it } from 'vitest';
import { parseRouteXml } from './routeParser';

describe('parseRouteXml', () => {
  it('parses a valid GPX track and generates candidate viewing spots', () => {
    const gpx = `<?xml version="1.0" encoding="UTF-8"?>
      <gpx version="1.1">
        <trk>
          <name>Riverfront 10K</name>
          <trkseg>
            <trkpt lat="34.7267" lon="-86.5906" />
            <trkpt lat="34.7450" lon="-86.5906" />
            <trkpt lat="34.7650" lon="-86.5906" />
            <trkpt lat="34.7900" lon="-86.5906" />
            <trkpt lat="34.8165" lon="-86.5906" />
          </trkseg>
        </trk>
      </gpx>`;

    const parsed = parseRouteXml(gpx, 'Fallback');
    expect(parsed.name).toBe('Riverfront 10K');
    expect(parsed.totalDistanceKm).toBeGreaterThan(9.5);
    expect(parsed.totalDistanceKm).toBeLessThan(10.5);
    expect(parsed.routePoints.length).toBe(5);
    expect(parsed.candidateSpots.length).toBeGreaterThanOrEqual(4);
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
});
