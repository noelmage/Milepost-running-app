import fs from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import {
  CheerPlan,
  FeasibilityRating,
  SplitCheckIn,
  TrafficLevel,
  TravelMode,
  ViewingSpot,
} from './models';
import {
  computePaceFromStartAndFinish,
  computeProjectedPaceSecPerKm,
  computeSchedule,
  finishedSeconds,
  manualObservationMillis,
  computeTelemetry,
  mergeRaceSplits,
  optimizeSpots,
} from './paceEngine';
import { BOSTON_COURSE, ROCKET_CITY_COURSE } from './presetCourses';

interface FixtureSpot {
  id: string;
  orderIndex: number;
  name: string;
  distanceKm: number;
  latitude: number;
  longitude: number;
}

interface FixtureSplit {
  id: string;
  distanceKm: number;
  elapsedSeconds: number;
  observedAtEpochMillis: number;
  createdAtMillis: number;
}

interface ExpectedSpot {
  id: string;
  runnerEtaEpochMillis: number;
  runnerElapsedSeconds: number;
  estimatedTransferMinutes: number;
  baseTransitMinutes: number;
  congestionDelayMinutes: number;
  marginMinutes: number;
  feasibility: FeasibilityRating;
  passedByRunner: boolean;
}

interface FixtureCase {
  name: string;
  plan: {
    waveStartEpochMillis: number;
    targetPaceSecPerKm: number;
    totalDistanceKm: number;
    travelMode: TravelMode;
    trafficLevel: TrafficLevel;
    arrivalBufferMinutes: number;
  };
  effectiveElapsedSeconds: number;
  spots: FixtureSpot[];
  splits: FixtureSplit[];
  expected: {
    projectedPaceSecPerKm: number;
    projectedFinishSeconds: number;
    spots: ExpectedSpot[];
  };
}

interface FixtureFile {
  version: number;
  cases: FixtureCase[];
}

it('uses the sighting time for late entries and never timestamps a future sighting', () => {
  const start = 1_800_000_000_000;
  const now = start + 3_600_000;
  expect(manualObservationMillis(start, 3000, now)).toBe(now - 600_000);
  expect(manualObservationMillis(null, 3000, now)).toBe(now);
  expect(manualObservationMillis(start, 3700, now)).toBe(now);
});

it('freezes the race clock at the same time as Android', () => {
  const csv = fs.readFileSync(path.resolve(__dirname, '../../../shared/finished-race.csv'), 'utf8');
  for (const line of csv.trim().split(/\r?\n/).slice(1)) {
    const [distance, times, expected] = line.split(',');
    const splits = times ? times.split(' ').map(t => {
      const [distanceKm, elapsedSeconds] = t.split(':').map(Number);
      return { distanceKm, elapsedSeconds };
    }) : [];
    expect(finishedSeconds(Number(distance), splits)).toBe(expected ? Number(expected) : null);
  }
});

function loadFixtures(): FixtureFile {
  const fixturePath = path.resolve(__dirname, '../../../shared/eta-parity-fixtures.json');
  return JSON.parse(fs.readFileSync(fixturePath, 'utf-8')) as FixtureFile;
}

function toPlan(f: FixtureCase['plan']): CheerPlan {
  return {
    id: 'parity-plan',
    ownerId: 'owner',
    memberUids: ['owner'],
    shareCode: 'PARITY',
    raceName: 'Parity Test Marathon',
    courseSource: 'PRESET',
    presetCourseId: 'boston',
    totalDistanceKm: f.totalDistanceKm,
    runnerName: 'Runner',
    runnerBib: '101',
    waveStartEpochMillis: f.waveStartEpochMillis,
    startTimeSetBySplit: false,
    targetPaceSecPerKm: f.targetPaceSecPerKm,
    travelMode: f.travelMode,
    trafficLevel: f.trafficLevel,
    arrivalBufferMinutes: f.arrivalBufferMinutes,
    useMiles: true,
    raceStatus: 'LIVE',
    routePoints: [],
    createdAtMillis: f.waveStartEpochMillis,
    updatedAtMillis: f.waveStartEpochMillis,
  };
}

describe('Shared ETA & Pace Projection Parity Gate (Web)', () => {
  const fixtures = loadFixtures();

  for (const tc of fixtures.cases) {
    it(`matches shared fixture: ${tc.name}`, () => {
      const plan = toPlan(tc.plan);
      const spots: ViewingSpot[] = tc.spots.map((s) => ({
        ...s,
        crowdNote: '',
        transitTip: '',
        locked: false,
        transitMinutes: 0,
        congestionMinutes: 0,
        spotType: 'CHEER',
        breakCategory: null,
        plannedStayMinutes: 0,
        plannedStartEpochMillis: 0,
        createdAtMillis: 0,
        updatedAtMillis: 0,
      }));
      const splits: SplitCheckIn[] = tc.splits.map((sp) => ({
        ...sp,
        note: '',
        recordedByUid: 'crew-1',
        verifiedAuthorName: 'Crew',
      }));

      const projectedPace = computeProjectedPaceSecPerKm(plan.targetPaceSecPerKm, splits);
      expect(projectedPace).toBe(tc.expected.projectedPaceSecPerKm);

      const schedule = computeSchedule(plan, spots, splits, tc.effectiveElapsedSeconds);
      expect(schedule).toHaveLength(tc.expected.spots.length);

      schedule.forEach((actual, idx) => {
        const exp = tc.expected.spots[idx];
        expect(actual.spot.id).toBe(exp.id);
        expect(actual.runnerEtaEpochMillis).toBe(exp.runnerEtaEpochMillis);
        expect(actual.runnerElapsedSeconds).toBe(exp.runnerElapsedSeconds);
        expect(actual.estimatedTransferMinutes).toBe(exp.estimatedTransferMinutes);
        expect(actual.baseTransitMinutes).toBe(exp.baseTransitMinutes);
        expect(actual.congestionDelayMinutes).toBe(exp.congestionDelayMinutes);
        expect(actual.marginMinutes).toBe(exp.marginMinutes);
        expect(actual.feasibility).toBe(exp.feasibility);
        expect(actual.passedByRunner).toBe(exp.passedByRunner);
      });

      const telemetry = computeTelemetry(
        plan,
        schedule,
        splits,
        BOSTON_COURSE.routePoints,
        tc.effectiveElapsedSeconds,
        false,
      );
      expect(telemetry.projectedPaceSecPerKm).toBe(tc.expected.projectedPaceSecPerKm);
      expect(telemetry.projectedFinishSeconds).toBe(tc.expected.projectedFinishSeconds);
    });
  }

  it('deduplicates queued split when server echo arrives with same ID', () => {
    const queued: SplitCheckIn = {
      id: 'split-uuid-1',
      distanceKm: 10.0,
      elapsedSeconds: 3200,
      note: 'Looking strong',
      recordedByUid: 'u1',
      verifiedAuthorName: 'Pending sync',
      observedAtEpochMillis: 1776696800000,
      createdAtMillis: 1776696800000,
    };
    const confirmed: SplitCheckIn = {
      ...queued,
      verifiedAuthorName: 'Alex',
    };
    const merged = mergeRaceSplits([confirmed], [queued]);
    expect(merged).toHaveLength(1);
    expect(merged[0].verifiedAuthorName).toBe('Alex');
  });

  it('optimizes Rocket City preset spots deterministically', () => {
    const chosen = optimizeSpots(
      ROCKET_CITY_COURSE.candidateSpots,
      310,
      'TRANSIT_WALK',
      'MODERATE',
      12,
      5,
    );
    expect(chosen.length).toBeGreaterThanOrEqual(2);
    for (let i = 1; i < chosen.length; i++) {
      expect(chosen[i].distanceKm).toBeGreaterThan(chosen[i - 1].distanceKm);
    }
  });

  it('calculates marathon pace from start and expected finish clock times identically to Android', () => {
    const startEpoch = 1_776_693_600_000;
    const res = computePaceFromStartAndFinish(startEpoch, 8, 0, 11, 30, 42.195);
    expect(res.valid).toBe(true);
    if (res.valid) {
      expect(res.paceSecPerKm).toBe(299);
      expect(res.durationSeconds).toBe(12_600);
      expect(res.finishEpochMillis).toBe(startEpoch + 12_600_000);
      expect(res.crossesMidnight).toBe(false);
    }

    const invalid = computePaceFromStartAndFinish(startEpoch, 8, 0, 7, 30, 42.195);
    expect(invalid.valid).toBe(false);

    const overnight = computePaceFromStartAndFinish(startEpoch, 23, 0, 3, 0, 42.195);
    expect(overnight.valid).toBe(true);
    if (overnight.valid) {
      expect(overnight.paceSecPerKm).toBe(341);
      expect(overnight.crossesMidnight).toBe(true);
    }
  });
});

