import { openDB, type DBSchema, type IDBPDatabase } from 'idb';
import { SplitCheckIn } from '../domain/models';

export type SplitSyncState = 'WAITING' | 'SENT' | 'REJECTED';

export interface PendingSplit {
  id: string;
  userId: string;
  planId: string;
  distanceKm: number;
  elapsedSeconds: number;
  note: string;
  observedAtEpochMillis: number;
  state: SplitSyncState;
  errorMessage?: string;
}

export interface StorageAdapter {
  getItem(key: string): string | null;
  removeItem(key: string): void;
}

const DEFAULT_STORAGE_KEY = 'milepost_pending_splits_v1';

export function createPendingSplitId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `split-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

export function pendingSplitToCheckIn(pending: PendingSplit): SplitCheckIn {
  return {
    id: pending.id,
    distanceKm: pending.distanceKm,
    elapsedSeconds: pending.elapsedSeconds,
    observedAtEpochMillis: pending.observedAtEpochMillis,
    recordedByUid: pending.userId,
    verifiedAuthorName:
      pending.state === 'REJECTED' ? 'Sync failed' : 'Your split',
    note: pending.note,
    createdAtMillis: pending.observedAtEpochMillis,
  };
}

type Change = (items: Map<string, PendingSplit>) => void;

interface SplitDatabase extends DBSchema {
  splits: { key: string; value: PendingSplit };
  migrated: { key: string; value: boolean };
}

function parseLegacy(raw: string): PendingSplit[] {
  const items = JSON.parse(raw);
  if (!Array.isArray(items) || !items.every(item =>
    item && typeof item.id === 'string' && typeof item.userId === 'string' &&
    typeof item.planId === 'string' && Number.isFinite(item.distanceKm) &&
    Number.isFinite(item.elapsedSeconds) && Number.isFinite(item.observedAtEpochMillis) &&
    ['WAITING', 'SENT', 'REJECTED'].includes(item.state)
  )) throw new Error('Invalid split queue');
  return items;
}

export class PendingSplitQueue {
  private items: PendingSplit[] = [];
  private listeners = new Set<(items: PendingSplit[]) => void>();
  private channel?: BroadcastChannel;
  private sending = false;
  private serial = Promise.resolve();
  private unsaved: Change[] = [];
  storageFailed = false;

  constructor(private readonly legacy: StorageAdapter | null = typeof window === 'undefined' ? null : {
    getItem: key => window.localStorage.getItem(key),
    removeItem: key => window.localStorage.removeItem(key),
  }) {}

  // Serialize retries in this tab. IndexedDB serializes read/write transactions
  // across tabs. Replay only individual changes, never a stale tab's snapshot.
  private update(change?: Change): Promise<void> {
    this.serial = this.serial.then(async () => {
      if (change) this.unsaved.push(change);
      let changed = false;
      let db: IDBPDatabase<SplitDatabase> | undefined;
      try {
        db = await openDB<SplitDatabase>('milepost-split-queue', 1, {
          upgrade(database) {
            database.createObjectStore('splits', { keyPath: 'id' });
            database.createObjectStore('migrated');
          },
        });
        const raw = this.legacy?.getItem(DEFAULT_STORAGE_KEY);
        const legacy = raw ? parseLegacy(raw) : [];
        const tx = db.transaction(['splits', 'migrated'], 'readwrite');
        const store = tx.objectStore('splits');
        const migrated = tx.objectStore('migrated');
        try {
          const original = new Map((await store.getAll()).map(item => [item.id, item]));
          const next = new Map(original);
          // Another tab can have read the old queue before we committed and
          // removed it. A marker prevents it from restoring acknowledged splits.
          for (const item of legacy) {
            if (await migrated.get(item.id)) continue;
            if (!next.has(item.id)) next.set(item.id, item);
            await migrated.put(true, item.id);
          }
          for (const apply of this.unsaved) apply(next);
          for (const [id, item] of next) {
            if (original.get(id) === item) continue;
            await store.put(item);
            changed = true;
          }
          for (const id of original.keys()) {
            if (next.has(id)) continue;
            await store.delete(id);
            changed = true;
          }
          await tx.done;
          this.items = [...next.values()].sort((a, b) => a.observedAtEpochMillis - b.observedAtEpochMillis);
          this.unsaved = [];
          this.storageFailed = false;
        } catch (error) {
          try { tx.abort(); } catch { /* already aborted */ }
          await tx.done.catch(() => undefined);
          throw error;
        }
        if (raw && this.legacy?.getItem(DEFAULT_STORAGE_KEY) === raw) {
          this.legacy.removeItem(DEFAULT_STORAGE_KEY);
        }
      } catch {
        this.storageFailed = true;
        changed = false;
        const fallback = new Map(this.items.map(item => [item.id, item]));
        change?.(fallback);
        this.items = [...fallback.values()];
      } finally {
        db?.close();
      }
      if (changed) this.channel?.postMessage('changed');
      this.listeners.forEach(fn => fn([...this.items]));
    });
    return this.serial;
  }

  async retryStorage(): Promise<boolean> {
    await this.update();
    return !this.storageFailed;
  }

  subscribe(listener: (items: PendingSplit[]) => void): () => void {
    this.listeners.add(listener);
    listener([...this.items]);
    if (!this.channel && typeof BroadcastChannel !== 'undefined') {
      this.channel = new BroadcastChannel('milepost-split-queue');
      this.channel.onmessage = () => { void this.update(); };
    }
    void this.update();
    return () => {
      this.listeners.delete(listener);
      if (!this.listeners.size) {
        this.channel?.close();
        this.channel = undefined;
      }
    };
  }

  getAll(): PendingSplit[] {
    return [...this.items];
  }

  forPlan(userId: string, planId: string): PendingSplit[] {
    return this.items.filter((i) => i.userId === userId && i.planId === planId);
  }

  add(split: Omit<PendingSplit, 'state'>): Promise<void> {
    return this.update(items => {
      if (!items.has(split.id)) items.set(split.id, { ...split, state: 'WAITING' });
    });
  }

  setState(id: string, state: SplitSyncState, errorMessage?: string): Promise<void> {
    return this.update(items => {
      const item = items.get(id);
      if (item) items.set(id, { ...item, state, errorMessage });
    });
  }

  remove(ids: string[]): Promise<void> {
    return this.update(items => ids.forEach(id => items.delete(id)));
  }

  reconcileWithServer(userId: string, planId: string, confirmed: Set<string>): Promise<void> {
    return this.update(items => {
      for (const id of confirmed) {
        const item = items.get(id);
        if (item?.userId === userId && item.planId === planId) items.delete(id);
      }
    });
  }

  /**
   * Sends waiting splits belonging ONLY to `userId`.
   * Returns true if all waiting splits for `userId` were processed (sent or removed),
   * false if a transient network/server error left splits waiting for retry.
   */
  async sendWaiting(
    userId: string,
    isOnline: () => boolean,
    send: (split: PendingSplit) => Promise<{ removed?: boolean }>,
  ): Promise<{ allProcessed: boolean; sentCount: number; rejectedCount: number }> {
    if (this.sending) {
      return { allProcessed: false, sentCount: 0, rejectedCount: 0 };
    }
    this.sending = true;
    let sentCount = 0;
    let rejectedCount = 0;
    let allProcessed = true;

    const flush = async () => {
      await this.update();
      const waiting = this.items.filter(
        (item) => item.userId === userId && item.state === 'WAITING',
      );
      for (const split of waiting) {
        if (!isOnline()) {
          allProcessed = false;
          break;
        }
        try {
          const result = await send(split);
          if (result.removed) {
            await this.remove([split.id]);
          } else {
            await this.setState(split.id, 'SENT');
            sentCount += 1;
          }
        } catch (err) {
          const code = (err as { code?: string })?.code ?? '';
          const msg = (err as Error)?.message ?? 'Could not sync split.';
          if (
            code === 'functions/permission-denied' ||
            code === 'functions/invalid-argument' ||
            code === 'functions/not-found' ||
            code === 'functions/failed-precondition' ||
            code === 'functions/already-exists' ||
            code === 'permission-denied' ||
            code === 'invalid-argument'
          ) {
            await this.setState(split.id, 'REJECTED', msg);
            rejectedCount += 1;
          } else {
            // Transient network/unavailable error: keep WAITING for next foreground/online flush
            allProcessed = false;
            break;
          }
        }
      }
      return { allProcessed, sentCount, rejectedCount };
    };
    try {
      return typeof navigator !== 'undefined' && navigator.locks
        ? await navigator.locks.request('milepost-sync-' + userId, flush)
        : await flush();
    } finally {
      this.sending = false;
    }
  }
}
