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
  setItem(key: string, value: string): void;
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

export class PendingSplitQueue {
  private readonly storage: StorageAdapter | null;
  private readonly storageKey: string;
  private items: PendingSplit[] = [];
  private listeners = new Set<(items: PendingSplit[]) => void>();
  private sending = false;
  private readFailed = false;
  private writeFailed = false;

  get storageFailed(): boolean {
    return this.readFailed || this.writeFailed;
  }

  constructor(storage?: StorageAdapter | null, storageKey = DEFAULT_STORAGE_KEY) {
    this.storage =
      storage !== undefined
        ? storage
        : typeof window !== 'undefined'
          ? {
              // Access to the property itself can throw in private browsing.
              getItem: key => window.localStorage.getItem(key),
              setItem: (key, value) => window.localStorage.setItem(key, value),
            }
          : null;
    this.storageKey = storageKey;
    this.items = this.load();
  }

  private load(): PendingSplit[] {
    if (!this.storage) return [];
    try {
      const raw = this.storage.getItem(this.storageKey);
      this.readFailed = false;
      if (!raw) return [];
      const parsed = JSON.parse(raw);
      if (!Array.isArray(parsed)) throw new Error('Invalid split queue');
      return parsed.filter(
        (item): item is PendingSplit =>
          item &&
          typeof item.id === 'string' &&
          typeof item.userId === 'string' &&
          typeof item.planId === 'string' &&
          typeof item.distanceKm === 'number' &&
          typeof item.elapsedSeconds === 'number' &&
          typeof item.observedAtEpochMillis === 'number',
      );
    } catch {
      this.readFailed = true;
      return [];
    }
  }

  retryStorage(): boolean {
    this.persist();
    return !this.storageFailed;
  }

  private persist(): void {
    // Never overwrite an unread queue. Merge by stable ID when reads recover.
    if (this.readFailed) {
      const stored = this.load();
      const ids = new Set(this.items.map(item => item.id));
      this.items = [...stored.filter(item => !ids.has(item.id)), ...this.items];
    }
    this.writeFailed = true;
    if (this.storage && !this.readFailed) {
      try {
        this.storage.setItem(this.storageKey, JSON.stringify(this.items));
        this.writeFailed = false;
      } catch {
        // Keep the in-memory copy available for immediate sync and retry.
      }
    }
    const snapshot = [...this.items];
    this.listeners.forEach((fn) => fn(snapshot));
  }

  subscribe(listener: (items: PendingSplit[]) => void): () => void {
    this.listeners.add(listener);
    listener([...this.items]);
    return () => {
      this.listeners.delete(listener);
    };
  }

  getAll(): PendingSplit[] {
    return [...this.items];
  }

  forPlan(userId: string, planId: string): PendingSplit[] {
    return this.items.filter((i) => i.userId === userId && i.planId === planId);
  }

  add(split: Omit<PendingSplit, 'state'>): PendingSplit {
    const entry: PendingSplit = { ...split, state: 'WAITING' };
    this.items = [...this.items.filter((i) => i.id !== entry.id), entry];
    this.persist();
    return entry;
  }

  setState(id: string, state: SplitSyncState, errorMessage?: string): void {
    this.items = this.items.map((item) =>
      item.id === id ? { ...item, state, errorMessage } : item,
    );
    this.persist();
  }

  remove(ids: Set<string> | string[]): void {
    const idSet = ids instanceof Set ? ids : new Set(ids);
    if (idSet.size === 0) return;
    const next = this.items.filter((item) => !idSet.has(item.id));
    if (next.length !== this.items.length) {
      this.items = next;
      this.persist();
    }
  }

  /**
   * Reconciles confirmed server splits against local queue, dropping any queued splits
   * that are now echoed back by Firestore.
   */
  reconcileWithServer(planId: string, confirmedSplitIds: Set<string>): void {
    const toRemove = this.items
      .filter((item) => item.planId === planId && confirmedSplitIds.has(item.id))
      .map((item) => item.id);
    if (toRemove.length > 0) {
      this.remove(toRemove);
    }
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

    try {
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
            this.remove([split.id]);
          } else {
            this.setState(split.id, 'SENT');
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
            this.setState(split.id, 'REJECTED', msg);
            rejectedCount += 1;
          } else {
            // Transient network/unavailable error: keep WAITING for next foreground/online flush
            allProcessed = false;
            break;
          }
        }
      }
      return { allProcessed, sentCount, rejectedCount };
    } finally {
      this.sending = false;
    }
  }
}
