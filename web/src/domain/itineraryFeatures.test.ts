import { describe, expect, it } from 'vitest';
import { parseOverpassNearbyJson } from '../data/nearbyBreakPlaces';
import { buildShareableItineraryText } from './formatters';
import { resolveBreakLocationInput } from './locationResolver';
import { CheerPlan, CrewMember, ViewingSpot, isSpotUncovered } from './models';
import { computeSchedule, computeTelemetry, mergeOptimizedCheerStops } from './paceEngine';
import { BOSTON_COURSE } from './presetCourses';
import { rankSuggestions } from './suggestedSpotRanker';

const BASE_WAVE = 1_776_693_600_000; // 2026-04-20 14:00:00 UTC

function samplePlan(): CheerPlan {
  return {
    id: 'plan-1',
    ownerId: 'u1',
    memberUids: ['u1', 'u2'],
    shareCode: 'BOSTON',
    raceName: 'Boston Marathon',
    courseSource: 'PRESET',
    presetCourseId: 'boston',
    totalDistanceKm: 42.195,
    runnerName: 'Jordan',
    runnerBib: '4219',
    waveStartEpochMillis: BASE_WAVE,
    startTimeSetBySplit: false,
    targetPaceSecPerKm: 300, // 5:00/km
    travelMode: 'TRANSIT_WALK',
    trafficLevel: 'MODERATE',
    arrivalBufferMinutes: 15,
    useMiles: true,
    raceStatus: 'LIVE',
    routePoints: [],
    createdAtMillis: BASE_WAVE,
    updatedAtMillis: BASE_WAVE,
  };
}

function makeSpot(partial: Partial<ViewingSpot> & Pick<ViewingSpot, 'id' | 'name' | 'distanceKm' | 'latitude' | 'longitude'>): ViewingSpot {
  return {
    orderIndex: 0,
    crowdNote: '',
    transitTip: '',
    locked: false,
    transitMinutes: 0,
    congestionMinutes: 0,
    spotType: 'CHEER',
    breakCategory: null,
    plannedStayMinutes: 0,
    plannedStartEpochMillis: 0,
    createdAtMillis: BASE_WAVE,
    updatedAtMillis: BASE_WAVE,
    ...partial,
  };
}

describe('Web v15.0 Itinerary Features', () => {
  it('keeps late parking and break stops before the cheer stop that replaces their next stop', () => {
    const spot = (name: string, distanceKm: number, spotType: ViewingSpot['spotType'] = 'CHEER') =>
      makeSpot({ id: name, name, distanceKm, spotType, latitude: 42.3, longitude: -71.3 });
    const parking = spot('Parking', 29, 'PARKING');
    const rest = spot('Break', 25, 'BREAK');
    const trailing = spot('Post-race break', 42, 'BREAK');
    const current = [spot('Old early stop', 10), rest, parking, spot('Old late stop', 30), trailing];
    const replacement = [spot('New early stop', 11), spot('New late stop', 31)];

    expect(mergeOptimizedCheerStops(current, replacement)).toEqual([
      replacement[0], rest, parking, replacement[1], trailing,
    ]);
  });

  it('recalculates personal transfers when skipping a cheer spot and computes crew coverage', () => {
    const plan = samplePlan();
    const spots: ViewingSpot[] = [
      makeSpot({ id: 's1', orderIndex: 0, name: 'Framingham', distanceKm: 10, latitude: 42.279, longitude: -71.416 }),
      makeSpot({ id: 's2', orderIndex: 1, name: 'Wellesley', distanceKm: 20, latitude: 42.296, longitude: -71.292 }),
      makeSpot({ id: 's3', orderIndex: 2, name: 'Kenmore', distanceKm: 40, latitude: 42.349, longitude: -71.095 }),
    ];
    const crew: CrewMember[] = [
      {
        id: 'u1',
        displayName: 'Alex',
        role: 'ORGANIZER',
        assignedSpotId: 's1',
        status: 'AT_SPOT',
        statusNote: '',
        skippedSpotIds: ['s2'],
        createdAtMillis: BASE_WAVE,
        updatedAtMillis: BASE_WAVE,
      },
      {
        id: 'u2',
        displayName: 'Sam',
        role: 'SUPPORTER',
        assignedSpotId: '',
        status: 'PLANNING',
        statusNote: '',
        skippedSpotIds: ['s2'],
        createdAtMillis: BASE_WAVE,
        updatedAtMillis: BASE_WAVE,
      },
    ];

    const schedule = computeSchedule(plan, spots, [], 0, new Set(['s2']), crew);
    expect(schedule).toHaveLength(3);

    // Spot 2 is skipped by u1 and uncovered because both crew members skipped it
    expect(schedule[1].isSkippedByMe).toBe(true);
    expect(schedule[1].recommendedLeavePrevEpochMillis).toBeNull();
    expect(isSpotUncovered(schedule[1].crewCoverage)).toBe(true);

    // Spot 3 transfers directly from Spot 1 (Framingham), skipping Wellesley
    expect(schedule[2].isSkippedByMe).toBe(false);
    expect(schedule[2].previousAttendedSpotName).toBe('Framingham');
    expect(schedule[2].estimatedTransferMinutes).toBeGreaterThan(0);

    // Telemetry skips skipped spots when choosing nextSpot after s1 has been passed
    const scheduleAfterS1 = computeSchedule(plan, spots, [], 3200, new Set(['s2']), crew);
    const telemetry = computeTelemetry(plan, scheduleAfterS1, [], BOSTON_COURSE.routePoints, 3200, false);
    expect(telemetry.nextSpot?.spot.id).toBe('s3');
  });

  it('honors explicit plannedStartEpochMillis on pre-race break stops and flags tight windows', () => {
    const plan = samplePlan();
    const preRaceMeetup = BASE_WAVE - 30 * 60_000;
    const spots: ViewingSpot[] = [
      makeSpot({
        id: 'b1',
        orderIndex: 0,
        name: 'Tatte Bakery',
        distanceKm: 0,
        latitude: 42.349,
        longitude: -71.095,
        spotType: 'BREAK',
        breakCategory: 'COFFEE',
        plannedStayMinutes: 25,
        plannedStartEpochMillis: preRaceMeetup,
      }),
      makeSpot({
        id: 's1',
        orderIndex: 1,
        name: 'Kenmore Square',
        distanceKm: 10,
        latitude: 42.349,
        longitude: -71.095,
      }),
    ];

    const schedule = computeSchedule(plan, spots, [], 0);
    expect(schedule[0].isBreakStop).toBe(true);
    expect(schedule[0].breakArriveEpochMillis).toBe(preRaceMeetup);
    expect(schedule[0].nextAttendedCheerSpotName).toBe('Kenmore Square');
    expect(schedule[0].breakAvailableMinutes).toBeGreaterThan(25);
    expect(schedule[0].breakExceedsWindow).toBe(false);

    const text = buildShareableItineraryText(plan, schedule, 'https://milepost.app');
    expect(text).toContain('[Coffee] Tatte Bakery');
    expect(text).toContain('Kenmore Square');
  });

  it('ranks suggested cheering points by reachability difficulty and puts existing spots last', () => {
    const plan = samplePlan();
    const existing: ViewingSpot[] = [
      makeSpot({
        id: 's1',
        name: BOSTON_COURSE.candidateSpots[0].name,
        distanceKm: BOSTON_COURSE.candidateSpots[0].distanceKm,
        latitude: BOSTON_COURSE.candidateSpots[0].latitude,
        longitude: BOSTON_COURSE.candidateSpots[0].longitude,
      }),
    ];

    const ranked = rankSuggestions({
      candidates: BOSTON_COURSE.candidateSpots,
      existingSpots: existing,
      skippedSpotIds: new Set(),
      waveStartEpochMillis: plan.waveStartEpochMillis,
      projectedPaceSecPerKm: plan.targetPaceSecPerKm,
      travelMode: plan.travelMode,
      trafficLevel: plan.trafficLevel,
      arrivalBufferMinutes: plan.arrivalBufferMinutes,
    });

    expect(ranked.length).toBe(BOSTON_COURSE.candidateSpots.length);
    // Already-in-plan spot must sort at the end
    expect(ranked[ranked.length - 1].alreadyInPlan).toBe(true);
    expect(ranked[0].alreadyInPlan).toBe(false);
  });

  it('resolves full Plus Codes, short local Plus Codes, Google Maps URLs, and coordinates', () => {
    // Full Plus Code near Boston (Fenway / Kenmore)
    const full = resolveBreakLocationInput('87JC8WX4+22');
    expect(full.ok).toBe(true);
    if (full.ok) {
      expect(full.location.latitude).toBeGreaterThan(42.2);
      expect(full.location.latitude).toBeLessThan(42.5);
      expect(full.location.longitude).toBeGreaterThan(-71.2);
      expect(full.location.longitude).toBeLessThan(-70.9);
    }

    // Short Plus Code recovered near Boston
    const short = resolveBreakLocationInput('8WX4+22 Boston, MA', 42.349, -71.095);
    expect(short.ok).toBe(true);
    if (short.ok && full.ok) {
      expect(Math.abs(short.location.latitude - full.location.latitude)).toBeLessThan(0.01);
      expect(Math.abs(short.location.longitude - full.location.longitude)).toBeLessThan(0.01);
    }

    // Full Google Maps place URL
    const mapsUrl = resolveBreakLocationInput(
      'https://www.google.com/maps/place/Tatte+Bakery/@42.3495,-71.0942,17z/data=!3m1!4b1!4m6!3m5!1s0x0!8m2!3d42.34912!4d-71.09501',
    );
    expect(mapsUrl.ok).toBe(true);
    if (mapsUrl.ok) {
      expect(mapsUrl.location.latitude).toBeCloseTo(42.34912, 4);
      expect(mapsUrl.location.longitude).toBeCloseTo(-71.09501, 4);
      expect(mapsUrl.location.suggestedName).toBe('Tatte Bakery');
    }

    // Direct coordinates
    const coords = resolveBreakLocationInput('42.3501, -71.0785');
    expect(coords.ok).toBe(true);

    // Shortened maps.app.goo.gl returns clear browser CORS guidance
    const shortLink = resolveBreakLocationInput('https://maps.app.goo.gl/abc123XYZ');
    expect(shortLink.ok).toBe(false);
    if (!shortLink.ok) {
      expect(shortLink.message).toContain('Plus Code');
    }
  });

  it('parses and deduplicates Overpass nearby break places by category', () => {
    const sampleOverpass = {
      elements: [
        {
          id: 1,
          lat: 42.3491,
          lon: -71.0951,
          tags: { name: 'Tatte Bakery', amenity: 'cafe', 'addr:street': 'Boylston St' },
        },
        {
          id: 2,
          lat: 42.34915,
          lon: -71.09512,
          tags: { name: 'Tatte Bakery', amenity: 'cafe' }, // near-duplicate
        },
        {
          id: 3,
          center: { lat: 42.3502, lon: -71.094 },
          tags: { name: 'Eastern Standard', amenity: 'restaurant', cuisine: 'american' },
        },
        {
          id: 4,
          lat: 42.351,
          lon: -71.093,
          tags: { amenity: 'toilets' }, // unnamed restroom should get fallback label
        },
      ],
    };

    const places = parseOverpassNearbyJson(sampleOverpass, 42.349, -71.095);
    expect(places).toHaveLength(3);
    expect(places.find((p) => p.name === 'Tatte Bakery')?.category).toBe('COFFEE');
    expect(places.find((p) => p.name === 'Eastern Standard')?.category).toBe('FOOD');
    expect(places.find((p) => p.name === 'Public Restroom')?.category).toBe('REST');
  });
});
