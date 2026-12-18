import type { User } from 'firebase/auth';
import { getFirestore, writeBatch } from 'firebase/firestore';
import { getFunctions } from 'firebase/functions';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { MAX_ITINERARY_STOPS } from '../domain/models';
import { MilepostRepository } from './repository';

vi.mock('firebase/firestore', () => ({
  collection: vi.fn(() => ({ path: 'cheerPlans/plan/spots' })),
  doc: vi.fn((parent: { path?: string }, ...segments: string[]) => ({
    path: [parent.path, ...segments].filter(Boolean).join('/'),
  })),
  getFirestore: () => ({}),
  serverTimestamp: () => 'timestamp',
  writeBatch: vi.fn(),
}));
vi.mock('firebase/functions', () => ({ getFunctions: () => ({}) }));

function setup() {
  const batch = {
    update: vi.fn(),
    delete: vi.fn(),
    set: vi.fn(),
    commit: vi.fn().mockResolvedValue(undefined),
  };
  vi.mocked(writeBatch).mockReturnValue(batch as unknown as ReturnType<typeof writeBatch>);
  const repo = new MilepostRepository(getFirestore(), getFunctions(), () => ({ uid: 'owner' }) as User);
  return { batch, repo };
}

function draftSpot(index: number) {
  return {
    orderIndex: 0,
    name: 'Stop ' + index,
    distanceKm: index,
    latitude: 42.3,
    longitude: -71.3,
    crowdNote: '',
    transitTip: '',
    locked: false,
    transitMinutes: 0,
    congestionMinutes: 0,
    spotType: 'CHEER' as const,
    breakCategory: null,
    plannedStayMinutes: 0,
    plannedStartEpochMillis: 0,
  };
}

afterEach(() => vi.clearAllMocks());

describe('saving a race-day itinerary', () => {
  it('writes every imported stop and the retained stop order in the same batch', async () => {
    const { batch, repo } = setup();
    const retained = { ...draftSpot(0), id: 'break', orderIndex: 14, spotType: 'BREAK' as const };
    const imports = Array.from({ length: 26 }, (_, i) => draftSpot(i + 1));

    await repo.saveItineraryStops('plan', [retained, ...imports], ['old']);

    expect(batch.delete).toHaveBeenCalledWith({ path: 'cheerPlans/plan/spots/old' });
    expect(batch.update).toHaveBeenCalledWith(
      { path: 'cheerPlans/plan/spots/break' },
      expect.objectContaining({ orderIndex: 0 }),
    );
    expect(batch.set.mock.calls.map(([, fields]) => fields.orderIndex)).toEqual(imports.map((_, i) => i + 1));
    expect(batch.commit).toHaveBeenCalledTimes(1);
  });

  it('rejects an oversized import before staging deletions or writes', async () => {
    const { repo } = setup();
    const imports = Array.from({ length: MAX_ITINERARY_STOPS + 1 }, (_, i) => draftSpot(i));

    await expect(repo.saveItineraryStops('plan', imports, ['old'])).rejects.toThrow('up to 51 stops');
    expect(writeBatch).not.toHaveBeenCalled();
  });

  it('submits the route and pin updates in one commit and propagates a rejected batch', async () => {
    const { batch, repo } = setup();
    const deletedPin = new Error('Stop was removed');
    batch.commit.mockRejectedValue(deletedPin);

    await expect(repo.updatePlanCourseRoute({
      planId: 'plan',
      routePoints: [{ lat: 42, lng: -71, km: 0 }, { lat: 43, lng: -71, km: 10 }],
      totalDistanceKm: 10,
      spotUpdates: [{ spotId: 'spot', latitude: 42, longitude: -71, distanceKm: 3, address: '' }],
    })).rejects.toBe(deletedPin);

    expect(batch.update).toHaveBeenNthCalledWith(
      1, { path: 'cheerPlans/plan' }, expect.objectContaining({ totalDistanceKm: 10 }),
    );
    expect(batch.update).toHaveBeenNthCalledWith(
      2, { path: 'cheerPlans/plan/spots/spot' }, expect.objectContaining({ distanceKm: 3 }),
    );
    expect(batch.commit).toHaveBeenCalledTimes(1);
  });
});
