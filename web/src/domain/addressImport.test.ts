import { describe, expect, it } from 'vitest';
import { computeCourseBounds, parseAddressList, snapPointToRoute } from './addressImport';
import { CheerPlan, RoutePoint, ViewingSpot } from './models';
import { computeSchedule, computeTelemetry } from './paceEngine';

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
});
