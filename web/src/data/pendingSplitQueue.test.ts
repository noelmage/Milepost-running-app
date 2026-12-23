import { describe, expect, it } from 'vitest';
import { CheerPlan, ViewingSpot } from '../domain/models';
import { computeProjectedPaceSecPerKm, computeSchedule, mergeRaceSplits } from '../domain/paceEngine';
import {
  PendingSplit,
  PendingSplitQueue,
  StorageAdapter,
  pendingSplitToCheckIn,
} from './pendingSplitQueue';

class MemoryStorage implements StorageAdapter {
  private map = new Map<string, string>();
  getItem(key: string): string | null {
    return this.map.get(key) ?? null;
  }
  setItem(key: string, value: string): void {
    this.map.set(key, value);
  }
}

describe('PendingSplitQueue (Web Offline Queue)', () => {
  const sample: Omit<PendingSplit, 'state'> = {
    id: 'split-1',
    userId: 'crew-1',
    planId: 'plan-1',
    distanceKm: 10.0,
    elapsedSeconds: 3600,
    note: 'Spotted at the bridge',
    observedAtEpochMillis: 1_800_000_000_000,
  };

  it('reports quota errors, retries storage and replays the same split once', async () => {
    const storage = new MemoryStorage();
    const write = storage.setItem.bind(storage);
    storage.setItem = () => { throw new Error('Quota exceeded'); };
    const queue = new PendingSplitQueue(storage);
    queue.add(sample);
    expect(queue.storageFailed).toBe(true);
    expect(queue.getAll()[0].id).toBe(sample.id);
    expect(new PendingSplitQueue(storage).getAll()).toEqual([]);
    storage.setItem = write;
    expect(queue.retryStorage()).toBe(true);
    const restored = new PendingSplitQueue(storage);
    const sent: string[] = [];
    for (let i = 0; i < 2; i++) {
      await restored.sendWaiting(sample.userId, () => true, async split => {
        sent.push(split.id);
        return {};
      });
    }
    expect(sent).toEqual([sample.id]);
    restored.reconcileWithServer(sample.planId, new Set(sent));
    expect(new PendingSplitQueue(storage).getAll()).toEqual([]);
  });

  it('preserves previously unreadable splits when storage recovers', () => {
    const storage = new MemoryStorage();
    new PendingSplitQueue(storage).add(sample);
    const read = storage.getItem.bind(storage);
    storage.getItem = () => { throw new Error('Access denied'); };
    const queue = new PendingSplitQueue(storage);
    expect(queue.storageFailed).toBe(true);
    queue.add({ ...sample, id: 'another' });
    storage.getItem = read;
    expect(queue.retryStorage()).toBe(true);
    expect(new PendingSplitQueue(storage).getAll().map(s => s.id)).toEqual([sample.id, 'another']);
  });

  it('marks permanent rejections without blocking later valid sightings', async () => {
    const queue = new PendingSplitQueue(new MemoryStorage());
    queue.add(sample);
    queue.add({ ...sample, id: 'next' });
    const result = await queue.sendWaiting(sample.userId, () => true, async split => {
      if (split.id === sample.id) throw { code: 'functions/failed-precondition', message: 'Race finished' };
      return {};
    });
    expect(result).toEqual({ allProcessed: true, sentCount: 1, rejectedCount: 1 });
    expect(queue.getAll().map(s => s.state)).toEqual(['REJECTED', 'SENT']);
  });

  it('retains identity and observation timestamp across reload', () => {
    const storage = new MemoryStorage();
    const queue = new PendingSplitQueue(storage);
    queue.add(sample);

    const reloaded = new PendingSplitQueue(storage);
    expect(reloaded.getAll()).toEqual([{ ...sample, state: 'WAITING' }]);

    reloaded.setState(sample.id, 'SENT');
    expect(new PendingSplitQueue(storage).getAll()).toEqual([{ ...sample, state: 'SENT' }]);

    reloaded.remove([sample.id]);
    expect(new PendingSplitQueue(storage).getAll()).toEqual([]);
  });

  it('updates local ETA immediately and deduplicates when server echo arrives', () => {
    const plan: CheerPlan = {
      id: 'plan-1',
      ownerId: 'owner',
      memberUids: ['owner', 'crew-1'],
      shareCode: 'TEST01',
      raceName: 'Test Marathon',
      courseSource: 'PRESET',
      presetCourseId: 'boston',
      totalDistanceKm: 42.195,
      runnerName: 'Runner',
      runnerBib: '',
      waveStartEpochMillis: sample.observedAtEpochMillis - 3_000_000,
      startTimeSetBySplit: false,
      targetPaceSecPerKm: 310,
      travelMode: 'TRANSIT_WALK',
      trafficLevel: 'MODERATE',
      arrivalBufferMinutes: 12,
      useMiles: true,
      raceStatus: 'LIVE',
      routePoints: [],
      createdAtMillis: 0,
      updatedAtMillis: 0,
    };
    const spots: ViewingSpot[] = [
      {
        id: 'spot-1',
        orderIndex: 0,
        name: 'Bridge',
        distanceKm: 12.0,
        latitude: 42.28,
        longitude: -71.4,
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
      },
    ];

    const queued = pendingSplitToCheckIn({ ...sample, state: 'WAITING' });
    const localSplits = mergeRaceSplits([], [queued]);
    const originalEta = computeSchedule(plan, spots, [], 3000)[0].runnerEtaEpochMillis;
    const localEta = computeSchedule(plan, spots, localSplits, 3000)[0].runnerEtaEpochMillis;
    const pace = computeProjectedPaceSecPerKm(plan.targetPaceSecPerKm, localSplits);

    expect(localEta).not.toBe(originalEta);
    expect(localEta).toBe(sample.observedAtEpochMillis + 2000 * pace);

    const confirmed = { ...queued, verifiedAuthorName: 'Crew member' };
    const reconciled = mergeRaceSplits([confirmed], [queued]);
    expect(reconciled).toEqual([confirmed]);
    expect(computeSchedule(plan, spots, reconciled, 3000)[0].runnerEtaEpochMillis).toBe(localEta);
  });

  it('retries safely on transient error and never sends splits belonging to another account', async () => {
    const storage = new MemoryStorage();
    const queue = new PendingSplitQueue(storage);
    const other: Omit<PendingSplit, 'state'> = {
      ...sample,
      id: 'split-2',
      userId: 'crew-2',
    };
    queue.add(sample);
    queue.add(other);

    const attempts: PendingSplit[] = [];
    const send = async (sighting: PendingSplit) => {
      attempts.push(sighting);
      if (attempts.length === 1) {
        throw new Error('Network dropped before ack');
      }
      return { removed: false };
    };

    const first = await queue.sendWaiting('crew-1', () => true, send);
    expect(first.allProcessed).toBe(false);
    expect(queue.getAll()[0].state).toBe('WAITING');

    const reopened = new PendingSplitQueue(storage);
    const offline = await reopened.sendWaiting('crew-1', () => false, send);
    expect(offline.allProcessed).toBe(false);

    const second = await reopened.sendWaiting('crew-1', () => true, send);
    expect(second.allProcessed).toBe(true);
    expect(second.sentCount).toBe(1);
    expect(attempts).toHaveLength(2);
    expect(reopened.getAll()).toEqual([
      { ...sample, state: 'SENT' },
      { ...other, state: 'WAITING' },
    ]);
  });
});
