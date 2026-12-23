import 'fake-indexeddb/auto';
import { IDBFactory } from 'fake-indexeddb';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { CheerPlan, ViewingSpot } from '../domain/models';
import { manualObservationMillis, computeProjectedPaceSecPerKm, computeSchedule, mergeRaceSplits } from '../domain/paceEngine';
import {
  PendingSplit,
  PendingSplitQueue,
  StorageAdapter,
  pendingSplitToCheckIn,
} from './pendingSplitQueue';

class MemoryStorage implements StorageAdapter {
  private map = new Map<string, string>();
  removeItem(key: string) { this.map.delete(key); }
  getItem(key: string): string | null {
    return this.map.get(key) ?? null;
  }
  setItem(key: string, value: string): void {
    this.map.set(key, value);
  }
}

beforeEach(() => {
  vi.stubGlobal('indexedDB', new IDBFactory());
});

async function readStored(storage: MemoryStorage) {
  const queue = new PendingSplitQueue(storage);
  await queue.retryStorage();
  return queue.getAll();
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
    const write = vi.spyOn(IDBObjectStore.prototype, 'put').mockImplementation(() => {
      throw new Error('Quota exceeded');
    });
    const queue = new PendingSplitQueue(storage);
    await queue.add(sample);
    expect(queue.storageFailed).toBe(true);
    expect(queue.getAll()[0].id).toBe(sample.id);
    expect((await readStored(storage))).toEqual([]);
    write.mockRestore();
    expect(await queue.retryStorage()).toBe(true);
    const restored = new PendingSplitQueue(storage);
    const sent: string[] = [];
    for (let i = 0; i < 2; i++) {
      await restored.sendWaiting(sample.userId, () => true, async split => {
        sent.push(split.id);
        return {};
      });
    }
    expect(sent).toEqual([sample.id]);
    await restored.reconcileWithServer(sample.userId, sample.planId, new Set(sent));
    expect((await readStored(storage))).toEqual([]);
  });

  it('preserves previously unreadable splits when storage recovers', async () => {
    const storage = new MemoryStorage();
    storage.setItem('milepost_pending_splits_v1', JSON.stringify([{ ...sample, state: 'WAITING' }]));
    const read = storage.getItem.bind(storage);
    storage.getItem = () => { throw new Error('Access denied'); };
    const queue = new PendingSplitQueue(storage);
    await queue.retryStorage();
    expect(queue.storageFailed).toBe(true);
    await queue.add({ ...sample, id: 'another' });
    storage.getItem = read;
    expect(await queue.retryStorage()).toBe(true);
    expect((await readStored(storage)).map(s => s.id)).toEqual(['another', sample.id]);
    expect(storage.getItem('milepost_pending_splits_v1')).toBeNull();
  });

  it('merges concurrent tabs and prevents late responses from resurrecting an echo', async () => {
    const a = new PendingSplitQueue();
    const b = new PendingSplitQueue();
    await Promise.all([a.add(sample), b.add({ ...sample, id: 'split-2' })]);
    await a.reconcileWithServer('other', sample.planId, new Set([sample.id]));
    expect(a.getAll()).toHaveLength(2);
    await a.reconcileWithServer(sample.userId, sample.planId, new Set([sample.id]));
    await b.setState(sample.id, 'SENT');
    expect(b.getAll().map(item => item.id)).toEqual(['split-2']);
  });

  it('marks permanent rejections without blocking later valid sightings', async () => {
    const queue = new PendingSplitQueue(new MemoryStorage());
    await queue.add(sample);
    await queue.add({ ...sample, id: 'next', observedAtEpochMillis: sample.observedAtEpochMillis + 1 });
    const result = await queue.sendWaiting(sample.userId, () => true, async split => {
      if (split.id === sample.id) throw { code: 'functions/failed-precondition', message: 'Race finished' };
      return {};
    });
    expect(result).toEqual({ allProcessed: true, sentCount: 1, rejectedCount: 1 });
    expect(queue.getAll().map(s => s.state)).toEqual(['REJECTED', 'SENT']);
  });

  it('retains identity and observation timestamp across reload', async () => {
    const storage = new MemoryStorage();
    const queue = new PendingSplitQueue(storage);
    await queue.add(sample);

    const reloaded = new PendingSplitQueue(storage);
    await reloaded.retryStorage();
    expect(reloaded.getAll()).toEqual([{ ...sample, state: 'WAITING' }]);

    await reloaded.setState(sample.id, 'SENT');
    expect((await readStored(storage))).toEqual([{ ...sample, state: 'SENT' }]);

    await reloaded.remove([sample.id]);
    expect((await readStored(storage))).toEqual([]);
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

    const start = plan.waveStartEpochMillis;
    const observedAtEpochMillis = manualObservationMillis(start, 3000, start + 3600000);
    const delayed = pendingSplitToCheckIn({ ...sample, elapsedSeconds: 3000, observedAtEpochMillis, state: 'WAITING' });
    const next = computeSchedule({ ...plan, targetPaceSecPerKm: 300 },
      [{ ...spots[0], distanceKm: 15 }], [delayed], 3600)[0];
    expect(next.runnerEtaEpochMillis).toBe(start + 75 * 60000);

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
    await queue.add(sample);
    await queue.add(other);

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
