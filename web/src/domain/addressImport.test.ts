import { describe, expect, it } from 'vitest';
import { extractRequestedHouseNumber, stripUsDirectionalSuffix } from '../data/addressGeocoder';
import { computeCourseBounds, countStalePins, parseAddressList, snapPointToRoute } from './addressImport';
import { CheerPlan, RoutePoint, ViewingSpot } from './models';
import { computeSchedule, computeTelemetry, haversineKm, interpolatePointAtKm } from './paceEngine';
import { ROCKET_CITY_COURSE, resolvePlanRoutePoints } from './presetCourses';

const sampleRoute: RoutePoint[] = [
  { lat: 34.725, lng: -86.586, km: 0 },
  { lat: 34.725, lng: -86.564, km: 2 },
  { lat: 34.725, lng: -86.542, km: 4 },
  { lat: 34.725, lng: -86.476, km: 10 },
];

describe('addressImport & parking schedule engine', () => {
  it('parses bulleted address lists with parenthetical notes and parking hints', () => {
    const raw = `
Stops in order:
- 508 Madison Street SE
- 1413 McClung Ave SE
- 2250 Oakwood Ave SE
- 401 Pratt Ave NE
- 3414 Governors Drive SW
- 5000 Technology Drive NW (will be a walk to the route but didn't know another good place to park)
- 2305 Jordan Lane SW
- 682 St Clair Ave SW (I think this is where I plan to park to get to the finish line)
    `;
    const parsed = parseAddressList(raw);
    expect(parsed).toHaveLength(8);
    expect(parsed[0].queryAddress).toBe('508 Madison Street SE');
    expect(parsed[0].suggestedType).toBe('CHEER');
    expect(parsed[5].queryAddress).toBe('5000 Technology Drive NW');
    expect(parsed[5].suggestedType).toBe('PARKING');
    expect(parsed[5].extractedNote).toContain('walk to the route');
    expect(parsed[6].suggestedType).toBe('CHEER');
    expect(parsed[7].queryAddress).toBe('682 St Clair Ave SW');
    expect(parsed[7].suggestedType).toBe('PARKING');
    expect(parsed[7].extractedNote).toContain('finish line');
  });

  it('snaps off-course addresses to nearest route mile while preserving off-course walk distance', () => {
    const snap = snapPointToRoute(34.73, -86.564, sampleRoute);
    expect(snap.snappedDistanceKm).toBeCloseTo(2.0, 1);
    expect(snap.isOffCourse).toBe(true);
    expect(snap.isFarFromCourse).toBe(false);
    expect(snap.offCourseMeters).toBeGreaterThan(450);
    expect(snap.offCourseMeters).toBeLessThan(650);

    const farSnap = snapPointToRoute(34.95, -86.564, sampleRoute);
    expect(farSnap.isFarFromCourse).toBe(true);

    const bounds = computeCourseBounds(sampleRoute);
    expect(bounds).not.toBeNull();
    expect(bounds!.minLat).toBeLessThan(34.725);
    expect(bounds!.maxLng).toBeGreaterThan(-86.476);
  });

  it('folds parking walk time into Park By & Leave By and excludes parking from next cheer telemetry', () => {
    const waveStart = 1_700_000_000_000;
    const plan: CheerPlan = {
      id: 'rcm',
      ownerId: 'u1',
      memberUids: ['u1'],
      shareCode: 'ABC123',
      raceName: 'Rocket City Marathon',
      courseSource: 'GPX',
      presetCourseId: '',
      totalDistanceKm: 42.195,
      runnerName: 'Alex',
      runnerBib: '42',
      waveStartEpochMillis: waveStart,
      startTimeSetBySplit: false,
      targetPaceSecPerKm: 300,
      travelMode: 'TRANSIT_WALK',
      trafficLevel: 'LIGHT',
      arrivalBufferMinutes: 10,
      useMiles: true,
      raceStatus: 'PLANNED',
      routePoints: sampleRoute,
      createdAtMillis: 0,
      updatedAtMillis: 0,
    };

    const spots: ViewingSpot[] = [
      {
        id: 'cheer1',
        orderIndex: 0,
        name: 'Start Cheer',
        distanceKm: 2,
        latitude: 34.725,
        longitude: -86.564,
        crowdNote: '',
        transitTip: '',
        locked: false,
        transitMinutes: 0,
        congestionMinutes: 0,
        spotType: 'CHEER',
        address: '',
        breakCategory: null,
        plannedStayMinutes: 0,
        plannedStartEpochMillis: 0,
        createdAtMillis: 0,
        updatedAtMillis: 0,
      },
      {
        id: 'park2',
        orderIndex: 1,
        name: 'St Clair Garage',
        distanceKm: 9.9,
        latitude: 34.7322,
        longitude: -86.476,
        crowdNote: 'Park here for finish line',
        transitTip: '',
        locked: true,
        transitMinutes: 0,
        congestionMinutes: 0,
        spotType: 'PARKING',
        address: '682 St Clair Ave SW',
        breakCategory: null,
        plannedStayMinutes: 0,
        plannedStartEpochMillis: 0,
        createdAtMillis: 0,
        updatedAtMillis: 0,
      },
      {
        id: 'cheer2',
        orderIndex: 2,
        name: 'Finish Line',
        distanceKm: 10,
        latitude: 34.725,
        longitude: -86.476,
        crowdNote: '',
        transitTip: '',
        locked: true,
        transitMinutes: 0,
        congestionMinutes: 0,
        spotType: 'CHEER',
        address: '',
        breakCategory: null,
        plannedStayMinutes: 0,
        plannedStartEpochMillis: 0,
        createdAtMillis: 0,
        updatedAtMillis: 0,
      },
    ];

    const schedule = computeSchedule(plan, spots, [], 0, new Set(), []);
    expect(schedule).toHaveLength(3);

    const parkEntry = schedule[1];
    const cheer2Entry = schedule[2];
    expect(parkEntry.isParkingStop).toBe(true);
    expect(parkEntry.nextAttendedCheerSpotName).toBe('Finish Line');
    expect(parkEntry.parkingWalkMinutes).not.toBeNull();
    expect(parkEntry.parkingWalkMinutes!).toBeGreaterThanOrEqual(10);
    expect(parkEntry.parkByEpochMillis).not.toBeNull();
    expect(parkEntry.recommendedLeavePrevEpochMillis).not.toBeNull();

    const maxParkBy =
      cheer2Entry.runnerEtaEpochMillis -
      (plan.arrivalBufferMinutes + parkEntry.parkingWalkMinutes!) * 60_000;
    expect(parkEntry.parkByEpochMillis!).toBeLessThanOrEqual(maxParkBy);
    expect(parkEntry.recommendedLeavePrevEpochMillis!).toBeLessThan(parkEntry.parkByEpochMillis!);

    expect(cheer2Entry.inboundFromParking).toBe(true);
    expect(cheer2Entry.previousAttendedSpotName).toBe('St Clair Garage');

    const scheduleAt900 = computeSchedule(plan, spots, [], 900, new Set(), []);
    const telemetry = computeTelemetry(plan, scheduleAt900, [], sampleRoute, 900, true);
    expect(telemetry.nextSpot?.spot.id).toBe('cheer2');
  });

  it('respects explicit orderIndex even when a parking or cheer stop has a higher snapped distanceKm', () => {
    const waveStart = 1_700_000_000_000;
    const plan: CheerPlan = {
      id: 'rcm-order',
      ownerId: 'u1',
      memberUids: ['u1'],
      shareCode: 'ORD123',
      raceName: 'Rocket City Marathon',
      courseSource: 'GPX',
      presetCourseId: '',
      totalDistanceKm: 42.195,
      runnerName: 'Alex',
      runnerBib: '42',
      waveStartEpochMillis: waveStart,
      startTimeSetBySplit: false,
      targetPaceSecPerKm: 300,
      travelMode: 'TRANSIT_WALK',
      trafficLevel: 'MODERATE',
      arrivalBufferMinutes: 10,
      useMiles: true,
      raceStatus: 'PLANNED',
      routePoints: sampleRoute,
      createdAtMillis: 0,
      updatedAtMillis: 0,
    };

    const base = {
      crowdNote: '',
      transitTip: '',
      locked: true,
      transitMinutes: 0,
      congestionMinutes: 0,
      address: '',
      breakCategory: null,
      plannedStayMinutes: 0,
      plannedStartEpochMillis: 0,
      createdAtMillis: 0,
      updatedAtMillis: 0,
    };

    const spots: ViewingSpot[] = [
      {
        ...base,
        id: 'c_finish',
        orderIndex: 2,
        name: 'Finish Line',
        distanceKm: 10.0,
        latitude: 34.725,
        longitude: -86.476,
        spotType: 'CHEER',
      },
      {
        ...base,
        id: 'p_finish',
        orderIndex: 1,
        name: '682 St Clair Parking',
        distanceKm: 10.5,
        latitude: 34.73,
        longitude: -86.476,
        spotType: 'PARKING',
      },
      {
        ...base,
        id: 'c1',
        orderIndex: 0,
        name: 'Mile 2 Cheer',
        distanceKm: 2.0,
        latitude: 34.725,
        longitude: -86.564,
        spotType: 'CHEER',
      },
    ];

    const schedule = computeSchedule(plan, spots, [], 0, new Set(), []);
    expect(schedule.map((s) => s.spot.id)).toEqual(['c1', 'p_finish', 'c_finish']);
    expect(schedule[1].nextAttendedCheerSpotName).toBe('Finish Line');
    expect(schedule[2].inboundFromParking).toBe(true);
    expect(schedule[2].previousAttendedSpotName).toBe('682 St Clair Parking');
  });

  it('aligns Rocket City preset route streets closely with Huntsville stops in race order', () => {
    const route = ROCKET_CITY_COURSE.routePoints;
    expect(route.length).toBeGreaterThanOrEqual(70);

    let rawKm = 0;
    for (let i = 1; i < route.length; i++) {
      rawKm += haversineKm(route[i - 1].lat, route[i - 1].lng, route[i].lat, route[i].lng);
    }
    expect(rawKm).toBeGreaterThan(41.0);
    expect(rawKm).toBeLessThan(43.5);

    // Regression check: Mile 14.1 must pin within 50m of PCM5+8V8 (34.73328, -86.59032)
    const mile141 = interpolatePointAtKm(route, 14.1 * 1.60934);
    const distFromPcm5Meters = haversineKm(mile141.lat, mile141.lng, 34.73328, -86.59032) * 1000;
    expect(distFromPcm5Meters).toBeLessThan(50);

    const stops: [string, number, number][] = [
      ['508 Madison Street SE', 34.7271, -86.5838],
      ['1413 McClung Ave SE', 34.7299, -86.5634],
      ['2250 Oakwood Ave NE', 34.7484, -86.5507],
      ['401 Pratt Ave NE', 34.7391, -86.5824],
      ['3414 Governors Drive SW', 34.72115, -86.6134],
      ['5000 Technology Drive NW', 34.7189, -86.6467],
      ['2305 Jordan Lane SW', 34.7075, -86.6062],
      ['682 St Clair Ave SW', 34.7222, -86.5896],
    ];

    const snappedKms: number[] = [];
    stops.forEach(([, lat, lng], idx) => {
      const snap = snapPointToRoute(lat, lng, route);
      snappedKms.push(snap.snappedDistanceKm);
      if (idx === 5) {
        expect(snap.offCourseMeters).toBeLessThan(1200);
      } else if (idx === 7) {
        expect(snap.offCourseMeters).toBeLessThan(100);
      } else {
        expect(snap.offCourseMeters).toBeLessThan(50);
      }
    });

    for (let i = 1; i < snappedKms.length; i++) {
      expect(snappedKms[i]).toBeGreaterThan(snappedKms[i - 1]);
    }
  });

  it('extracts requested house numbers and strips US directional suffixes for fallback queries', () => {
    expect(extractRequestedHouseNumber('2250 Oakwood Ave SE')).toBe('2250');
    expect(extractRequestedHouseNumber('508 Madison Street SE')).toBe('508');
    expect(extractRequestedHouseNumber('Big Spring Park')).toBeNull();

    expect(stripUsDirectionalSuffix('2250 Oakwood Ave SE')).toBe('2250 Oakwood Ave');
    expect(stripUsDirectionalSuffix('3414 Governors Drive SW')).toBe('3414 Governors Drive');
    expect(stripUsDirectionalSuffix('Big Spring Park, Huntsville, AL')).toBeNull();
  });

  it('prefers live preset routePoints over stale cached doc routePoints for PRESET plans and detects stale PCJ7+6H2 Mile 2.8 pins', () => {
    const staleCachedRoute: RoutePoint[] = [
      { lat: 34.726, lng: -86.591, km: 0 },
      { lat: 34.7306, lng: -86.5861, km: 4.5 }, // Old PCJ7+6H2 Courthouse Square at Mile 2.8
      { lat: 34.7262, lng: -86.5912, km: 42.195 },
    ];
    const presetPlan: CheerPlan = {
      id: 'rcm-stored',
      ownerId: 'u1',
      memberUids: ['u1'],
      shareCode: 'RCM123',
      raceName: 'Rocket City Marathon',
      courseSource: 'PRESET',
      presetCourseId: 'rocket_city',
      totalDistanceKm: 42.195,
      runnerName: 'Alex',
      runnerBib: '42',
      waveStartEpochMillis: 1_700_000_000_000,
      startTimeSetBySplit: false,
      targetPaceSecPerKm: 300,
      travelMode: 'TRANSIT_WALK',
      trafficLevel: 'MODERATE',
      arrivalBufferMinutes: 10,
      useMiles: true,
      raceStatus: 'PLANNED',
      routePoints: staleCachedRoute,
      createdAtMillis: 0,
      updatedAtMillis: 0,
    };

    // Stored PRESET plan must resolve to the updated 80-point preset, NOT the stale 3-point cached doc route
    const resolvedPreset = resolvePlanRoutePoints(presetPlan);
    expect(resolvedPreset.length).toBe(ROCKET_CITY_COURSE.routePoints.length);

    // Custom GPX plan must preserve its imported doc routePoints
    const gpxPlan: CheerPlan = { ...presetPlan, courseSource: 'GPX', presetCourseId: '' };
    expect(resolvePlanRoutePoints(gpxPlan)).toEqual(staleCachedRoute);

    // Spot 1 stored from old plan at Mile 2.8 (4.5 km) with old PCJ7+6H2 coords (34.7306, -86.5861)
    const staleSpot1: ViewingSpot = {
      id: 'spot1',
      orderIndex: 0,
      name: 'Downtown Courthouse Square',
      distanceKm: 4.5,
      latitude: 34.7306,
      longitude: -86.5861,
      crowdNote: '',
      transitTip: '',
      locked: false,
      transitMinutes: 0,
      congestionMinutes: 0,
      spotType: 'CHEER',
      address: '',
      breakCategory: null,
      plannedStayMinutes: 0,
      plannedStartEpochMillis: 0,
      createdAtMillis: 0,
      updatedAtMillis: 0,
    };
    expect(countStalePins([staleSpot1], resolvedPreset)).toBe(1);

    // Once re-synced to interpolated Mile 2.8, stalePinCount drops to 0
    const resyncedPt = interpolatePointAtKm(resolvedPreset, 4.5);
    const fixedSpot1: ViewingSpot = { ...staleSpot1, latitude: resyncedPt.lat, longitude: resyncedPt.lng };
    expect(countStalePins([fixedSpot1], resolvedPreset)).toBe(0);
  });
});
