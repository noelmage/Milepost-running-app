import { User } from 'firebase/auth';
import {
  DocumentData,
  Firestore,
  QuerySnapshot,
  Timestamp,
  Unsubscribe,
  WriteBatch,
  arrayRemove,
  collection,
  deleteDoc,
  doc,
  getDoc,
  onSnapshot,
  orderBy,
  query,
  runTransaction,
  serverTimestamp,
  setDoc,
  updateDoc,
  where,
  writeBatch,
} from 'firebase/firestore';
import { Functions, httpsCallable } from 'firebase/functions';
import { PendingSplit } from '../data/pendingSplitQueue';
import {
  BreakCategory,
  CheerPlan,
  CrewMember,
  CrewStatus,
  MAX_ITINERARY_STOPS,
  RaceStatus,
  RoutePoint,
  SplitCheckIn,
  TrafficLevel,
  TravelMode,
  ViewingSpot,
  parseBreakCategory,
  parseCourseSource,
  parseCrewRole,
  parseCrewStatus,
  parseRaceStatus,
  parseSpotType,
  parseTrafficLevel,
  parseTravelMode,
} from '../domain/models';

function toMillis(val: unknown): number {
  if (val instanceof Timestamp) return val.toMillis();
  if (val && typeof val === 'object' && 'toMillis' in val && typeof (val as { toMillis: unknown }).toMillis === 'function') {
    return (val as { toMillis: () => number }).toMillis();
  }
  if (typeof val === 'number' && Number.isFinite(val)) return val;
  return 0;
}

function parseRoutePoints(raw: unknown): RoutePoint[] {
  if (!Array.isArray(raw)) return [];
  const points: RoutePoint[] = [];
  for (const item of raw) {
    if (item && typeof item === 'object') {
      const obj = item as Record<string, unknown>;
      const lat = typeof obj.lat === 'number' ? obj.lat : null;
      const lng = typeof obj.lng === 'number' ? obj.lng : null;
      const km = typeof obj.km === 'number' ? obj.km : 0;
      if (lat !== null && lng !== null) {
        points.push({ lat, lng, km });
      }
    }
  }
  return points;
}

function mapPlan(id: string, data: DocumentData): CheerPlan {
  return {
    id,
    ownerId: typeof data.ownerId === 'string' ? data.ownerId : '',
    memberUids: Array.isArray(data.memberUids)
      ? data.memberUids.filter((u): u is string => typeof u === 'string')
      : [],
    shareCode: typeof data.shareCode === 'string' ? data.shareCode : '',
    raceName: typeof data.raceName === 'string' ? data.raceName : 'Cheer Plan',
    courseSource: parseCourseSource(data.courseSource),
    presetCourseId: typeof data.presetCourseId === 'string' ? data.presetCourseId : '',
    totalDistanceKm: typeof data.totalDistanceKm === 'number' ? data.totalDistanceKm : 42.195,
    runnerName: typeof data.runnerName === 'string' ? data.runnerName : 'Runner',
    runnerBib: typeof data.runnerBib === 'string' ? data.runnerBib : '',
    waveStartEpochMillis:
      typeof data.waveStartEpochMillis === 'number' ? data.waveStartEpochMillis : 0,
    startTimeSetBySplit: data.startTimeSetBySplit === true,
    startTimeCorrected: data.startTimeCorrected === true,
    targetPaceSecPerKm:
      typeof data.targetPaceSecPerKm === 'number' ? data.targetPaceSecPerKm : 310,
    travelMode: parseTravelMode(data.travelMode),
    trafficLevel: parseTrafficLevel(data.trafficLevel),
    arrivalBufferMinutes:
      typeof data.arrivalBufferMinutes === 'number' ? data.arrivalBufferMinutes : 15,
    useMiles: data.useMiles !== false,
    raceStatus: parseRaceStatus(data.raceStatus),
    routePoints: parseRoutePoints(data.routePoints),
    createdAtMillis: toMillis(data.createdAt),
    updatedAtMillis: toMillis(data.updatedAt),
  };
}

function mapSpot(id: string, data: DocumentData): ViewingSpot {
  const spotType = parseSpotType(data.spotType);
  return {
    id,
    orderIndex: typeof data.orderIndex === 'number' ? data.orderIndex : 0,
    name: typeof data.name === 'string' ? data.name : 'Viewing Spot',
    distanceKm: typeof data.distanceKm === 'number' ? data.distanceKm : 0,
    latitude: typeof data.latitude === 'number' ? data.latitude : 0,
    longitude: typeof data.longitude === 'number' ? data.longitude : 0,
    crowdNote: typeof data.crowdNote === 'string' ? data.crowdNote : '',
    transitTip: typeof data.transitTip === 'string' ? data.transitTip : '',
    locked: data.locked === true,
    transitMinutes: typeof data.transitMinutes === 'number' ? data.transitMinutes : 0,
    congestionMinutes: typeof data.congestionMinutes === 'number' ? data.congestionMinutes : 0,
    spotType,
    breakCategory: spotType === 'BREAK' ? parseBreakCategory(data.breakCategory) ?? 'COFFEE' : null,
    plannedStayMinutes:
      typeof data.plannedStayMinutes === 'number' && Number.isFinite(data.plannedStayMinutes)
        ? Math.max(0, Math.min(240, Math.trunc(data.plannedStayMinutes)))
        : 0,
    plannedStartEpochMillis:
      typeof data.plannedStartEpochMillis === 'number' && Number.isFinite(data.plannedStartEpochMillis)
        ? Math.max(0, Math.trunc(data.plannedStartEpochMillis))
        : 0,
    address: typeof data.address === 'string' ? data.address : '',
    createdAtMillis: toMillis(data.createdAt),
    updatedAtMillis: toMillis(data.updatedAt),
  };
}

function mapSplit(id: string, data: DocumentData): SplitCheckIn {
  return {
    id,
    distanceKm: typeof data.distanceKm === 'number' ? data.distanceKm : 0,
    elapsedSeconds: typeof data.elapsedSeconds === 'number' ? data.elapsedSeconds : 0,
    observedAtEpochMillis:
      typeof data.observedAtEpochMillis === 'number' ? data.observedAtEpochMillis : 0,
    recordedByUid: typeof data.recordedByUid === 'string' ? data.recordedByUid : '',
    verifiedAuthorName:
      typeof data.verifiedAuthorName === 'string' ? data.verifiedAuthorName : 'Crew member',
    note: typeof data.note === 'string' ? data.note : '',
    createdAtMillis: toMillis(data.createdAt),
  };
}

function mapCrewMember(id: string, data: DocumentData): CrewMember {
  return {
    id,
    displayName: typeof data.displayName === 'string' ? data.displayName : 'Crew Supporter',
    role: parseCrewRole(data.role),
    assignedSpotId: typeof data.assignedSpotId === 'string' ? data.assignedSpotId : '',
    status: parseCrewStatus(data.status),
    statusNote: typeof data.statusNote === 'string' ? data.statusNote : '',
    skippedSpotIds: Array.isArray(data.skippedSpotIds)
      ? data.skippedSpotIds.filter((s): s is string => typeof s === 'string' && s.length > 0).slice(0, 50)
      : [],
    createdAtMillis: toMillis(data.createdAt),
    updatedAtMillis: toMillis(data.updatedAt),
  };
}

function clamp(v: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, v));
}

type SpotLocationUpdate = {
  spotId: string;
  latitude: number;
  longitude: number;
  distanceKm: number;
  address: string;
};

function spotCreatePayload(
  spot: Omit<ViewingSpot, 'id' | 'orderIndex' | 'createdAtMillis' | 'updatedAtMillis'>,
  orderIndex: number,
): Record<string, unknown> {
  const isBreak = spot.spotType === 'BREAK';
  const isParking = spot.spotType === 'PARKING';
  const payload: Record<string, unknown> = {
    orderIndex: clamp(Math.trunc(orderIndex), 0, 50),
    name:
      spot.name.trim().slice(0, 80) ||
      (isBreak ? 'Break Stop' : isParking ? 'Parking Pin' : 'Viewing Spot'),
    distanceKm: clamp(spot.distanceKm, 0, 100),
    latitude: clamp(spot.latitude, -90, 90),
    longitude: clamp(spot.longitude, -180, 180),
    crowdNote: spot.crowdNote.trim().slice(0, 200),
    transitTip: spot.transitTip.trim().slice(0, 200),
    locked: Boolean(spot.locked),
    transitMinutes: clamp(Math.trunc(spot.transitMinutes), 0, 180),
    congestionMinutes: clamp(Math.trunc(spot.congestionMinutes), 0, 120),
    spotType: isBreak ? 'BREAK' : isParking ? 'PARKING' : 'CHEER',
    breakCategory: isBreak ? (spot.breakCategory ?? 'COFFEE') : '',
    plannedStayMinutes: isBreak ? clamp(Math.trunc(spot.plannedStayMinutes || 25), 5, 240) : 0,
    plannedStartEpochMillis: isBreak ? Math.max(0, Math.trunc(spot.plannedStartEpochMillis || 0)) : 0,
    address: (spot.address ?? '').trim().slice(0, 160),
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp(),
  };
  return payload;
}

export class MilepostRepository {
  constructor(
    private readonly db: Firestore,
    private readonly functions: Functions,
    private readonly getUser: () => User | null,
  ) {}

  private requireUser(): User {
    const u = this.getUser();
    if (!u) throw new Error('Please sign in first.');
    return u;
  }

  private displayName(user: User): string {
    return (user.displayName?.trim() || user.email?.split('@')[0] || 'Crew Supporter').slice(0, 60);
  }

  subscribeMyPlans(
    uid: string,
    onData: (plans: CheerPlan[], fromCache: boolean) => void,
    onError: (err: Error) => void,
  ): Unsubscribe {
    const q = query(
      collection(this.db, 'cheerPlans'),
      where('memberUids', 'array-contains', uid),
    );
    return onSnapshot(
      q,
      { includeMetadataChanges: true },
      (snap: QuerySnapshot<DocumentData>) => {
        const list = snap.docs
          .map((d) => mapPlan(d.id, d.data()))
          .sort((a, b) => (b.updatedAtMillis || b.createdAtMillis) - (a.updatedAtMillis || a.createdAtMillis));
        onData(list, snap.metadata.fromCache);
      },
      onError,
    );
  }

  subscribePlan(
    planId: string,
    onData: (plan: CheerPlan | null, fromCache: boolean) => void,
    onError: (err: Error) => void,
  ): Unsubscribe {
    return onSnapshot(
      doc(this.db, 'cheerPlans', planId),
      { includeMetadataChanges: true },
      (snap) => {
        if (!snap.exists()) {
          onData(null, snap.metadata.fromCache);
          return;
        }
        onData(mapPlan(snap.id, snap.data()), snap.metadata.fromCache);
      },
      onError,
    );
  }

  subscribeSpots(
    planId: string,
    onData: (spots: ViewingSpot[]) => void,
    onError: (err: Error) => void,
  ): Unsubscribe {
    const q = query(
      collection(this.db, 'cheerPlans', planId, 'spots'),
      orderBy('distanceKm', 'asc'),
    );
    return onSnapshot(
      q,
      (snap) => {
        const list = snap.docs
          .map((d) => mapSpot(d.id, d.data()))
          .sort((a, b) =>
            a.orderIndex !== b.orderIndex ? a.orderIndex - b.orderIndex : a.distanceKm - b.distanceKm,
          );
        onData(list);
      },
      onError,
    );
  }

  subscribeSplits(
    planId: string,
    onData: (splits: SplitCheckIn[]) => void,
    onError: (err: Error) => void,
  ): Unsubscribe {
    const q = query(
      collection(this.db, 'cheerPlans', planId, 'splits'),
      orderBy('distanceKm', 'asc'),
    );
    return onSnapshot(
      q,
      (snap) => onData(snap.docs.map((d) => mapSplit(d.id, d.data()))),
      onError,
    );
  }

  subscribeCrew(
    planId: string,
    onData: (crew: CrewMember[]) => void,
    onError: (err: Error) => void,
  ): Unsubscribe {
    return onSnapshot(
      collection(this.db, 'cheerPlans', planId, 'crew'),
      (snap) => {
        const list = snap.docs
          .map((d) => mapCrewMember(d.id, d.data()))
          .sort((a, b) => {
            if (a.role !== b.role) return a.role === 'ORGANIZER' ? -1 : 1;
            return a.displayName.localeCompare(b.displayName);
          });
        onData(list);
      },
      onError,
    );
  }

  async createCheerPlan(args: {
    raceName: string;
    courseSource: 'PRESET' | 'GPX';
    presetCourseId: string;
    totalDistanceKm: number;
    runnerName: string;
    runnerBib: string;
    waveStartEpochMillis: number;
    targetPaceSecPerKm: number;
    travelMode: TravelMode;
    trafficLevel: TrafficLevel;
    arrivalBufferMinutes: number;
    useMiles: boolean;
    customRoutePoints: RoutePoint[];
    initialSpots: Omit<ViewingSpot, 'id' | 'createdAtMillis' | 'updatedAtMillis'>[];
  }): Promise<string> {
    this.requireUser();
    const cleanRace = args.raceName.trim().slice(0, 100);
    const cleanRunner = args.runnerName.trim().slice(0, 60);
    const cleanBib = args.runnerBib.trim().slice(0, 20);
    if (!cleanRace) throw new Error('Please enter a race name.');
    if (!cleanRunner) throw new Error("Please enter your runner's name.");
    if (!(args.totalDistanceKm > 0 && args.totalDistanceKm <= 100)) {
      throw new Error('Course distance must be between 0.1 and 100 km.');
    }

    const payload: Record<string, unknown> = {
      raceName: cleanRace,
      courseSource: args.courseSource,
      presetCourseId: args.courseSource === 'PRESET' ? args.presetCourseId.slice(0, 64) : '',
      totalDistanceKm: args.totalDistanceKm,
      runnerName: cleanRunner,
      runnerBib: cleanBib,
      waveStartEpochMillis: Math.max(1, Math.trunc(args.waveStartEpochMillis)),
      targetPaceSecPerKm: clamp(Math.trunc(args.targetPaceSecPerKm), 150, 900),
      travelMode: args.travelMode,
      trafficLevel: args.trafficLevel,
      arrivalBufferMinutes: clamp(Math.trunc(args.arrivalBufferMinutes), 0, 60),
      useMiles: args.useMiles,
      initialSpots: args.initialSpots.slice(0, 12).map((spot) => ({
        name: spot.name.trim().slice(0, 80) || 'Viewing Spot',
        distanceKm: clamp(spot.distanceKm, 0, 100),
        latitude: clamp(spot.latitude, -90, 90),
        longitude: clamp(spot.longitude, -180, 180),
        crowdNote: spot.crowdNote.trim().slice(0, 200),
        transitTip: spot.transitTip.trim().slice(0, 200),
        locked: Boolean(spot.locked),
        transitMinutes: clamp(Math.trunc(spot.transitMinutes), 0, 180),
        congestionMinutes: clamp(Math.trunc(spot.congestionMinutes), 0, 120),
      })),
    };

    if (args.courseSource === 'GPX' && args.customRoutePoints.length > 0) {
      payload.routePoints = args.customRoutePoints.slice(0, 100).map((pt) => ({
        lat: clamp(pt.lat, -90, 90),
        lng: clamp(pt.lng, -180, 180),
        km: clamp(pt.km, 0, 100),
      }));
    }

    const callable = httpsCallable<Record<string, unknown>, { planId?: string }>(
      this.functions,
      'createCheerPlan',
    );
    const res = await callable(payload);
    const planId = res.data?.planId;
    if (!planId) throw new Error('Could not confirm the new cheer plan.');
    return planId;
  }

  async joinPlanByCode(rawCode: string): Promise<string> {
    this.requireUser();
    const code = rawCode.trim().toUpperCase();
    if (!/^[A-Z0-9]{6}$/.test(code)) {
      throw new Error('Enter a valid 6-character crew code (letters and numbers).');
    }
    const callable = httpsCallable<{ code: string }, { planId?: string }>(
      this.functions,
      'joinCheerPlan',
    );
    const res = await callable({ code });
    const planId = res.data?.planId;
    if (!planId) throw new Error('Could not confirm crew membership.');
    return planId;
  }

  async updateRaceStatus(
    planId: string,
    newStatus: RaceStatus,
    waveStartEpochMillis?: number | null,
  ): Promise<void> {
    this.requireUser();
    const payload: Record<string, unknown> = {
      raceStatus: newStatus,
      updatedAt: serverTimestamp(),
    };
    if (waveStartEpochMillis && waveStartEpochMillis > 0) {
      payload.waveStartEpochMillis = waveStartEpochMillis;
    }
    await updateDoc(doc(this.db, 'cheerPlans', planId), payload);
  }

  async updatePlanTransitAndTraffic(
    planId: string,
    travelMode: TravelMode,
    trafficLevel: TrafficLevel,
    arrivalBufferMinutes: number,
  ): Promise<void> {
    this.requireUser();
    await updateDoc(doc(this.db, 'cheerPlans', planId), {
      travelMode,
      trafficLevel,
      arrivalBufferMinutes: clamp(Math.trunc(arrivalBufferMinutes), 0, 60),
      updatedAt: serverTimestamp(),
    });
  }

  async updatePlanDetails(args: {
    planId: string;
    isOrganizer: boolean;
    raceName: string;
    runnerName: string;
    runnerBib: string;
    waveStartEpochMillis: number | null;
    targetPaceSecPerKm: number;
    useMiles: boolean;
  }): Promise<void> {
    this.requireUser();
    const payload: Record<string, unknown> = {
      updatedAt: serverTimestamp(),
    };
    if (args.isOrganizer) {
      const cleanRace = args.raceName.trim().slice(0, 100);
      const cleanRunner = args.runnerName.trim().slice(0, 60);
      if (!cleanRace) throw new Error('Please enter a race name.');
      if (!cleanRunner) throw new Error("Please enter your runner's name.");
      payload.raceName = cleanRace;
      payload.runnerName = cleanRunner;
      payload.runnerBib = args.runnerBib.trim().slice(0, 20);
      payload.targetPaceSecPerKm = clamp(Math.trunc(args.targetPaceSecPerKm), 150, 900);
      payload.useMiles = args.useMiles;
    }
    if (args.waveStartEpochMillis !== null && args.waveStartEpochMillis > 0) {
      payload.waveStartEpochMillis = Math.trunc(args.waveStartEpochMillis);
    }
    await updateDoc(doc(this.db, 'cheerPlans', args.planId), payload);
  }

  async updatePlanCourseRoute(args: {
    planId: string;
    routePoints: RoutePoint[];
    totalDistanceKm: number;
    spotUpdates: SpotLocationUpdate[];
  }): Promise<void> {
    this.requireUser();
    if (args.routePoints.length < 2) {
      throw new Error('Imported route must contain at least 2 points.');
    }
    const trimmedPoints = args.routePoints.slice(0, 280).map((pt) => ({
      lat: Number(pt.lat.toFixed(6)),
      lng: Number(pt.lng.toFixed(6)),
      km: Number(pt.km.toFixed(3)),
    }));
    const safeKm = clamp(Number(args.totalDistanceKm.toFixed(2)), 0.5, 99.5);
    const batch = writeBatch(this.db);
    batch.update(doc(this.db, 'cheerPlans', args.planId), {
      courseSource: 'GPX',
      presetCourseId: '',
      totalDistanceKm: safeKm,
      routePoints: trimmedPoints,
      updatedAt: serverTimestamp(),
    });
    this.addSpotLocationUpdates(batch, args.planId, args.spotUpdates);
    await batch.commit();
  }

  async saveItineraryStops(
    planId: string,
    orderedSpots: Array<Omit<ViewingSpot, 'id' | 'createdAtMillis' | 'updatedAtMillis'> & { id?: string }>,
    replaceSpotIds: string[],
  ): Promise<void> {
    this.requireUser();
    if (orderedSpots.length > MAX_ITINERARY_STOPS) {
      throw new Error(`An itinerary can contain up to ${MAX_ITINERARY_STOPS} stops.`);
    }
    const spots = collection(this.db, 'cheerPlans', planId, 'spots');
    const batch = writeBatch(this.db);
    for (const oldId of replaceSpotIds) {
      batch.delete(doc(spots, oldId));
    }
    orderedSpots.forEach((spot, index) => {
      if (!spot.id) {
        batch.set(doc(spots), spotCreatePayload(spot, index));
      } else if (spot.orderIndex !== index) {
        batch.update(doc(spots, spot.id), { orderIndex: index, updatedAt: serverTimestamp() });
      }
    });
    await batch.commit();
  }

  async addSpot(
    planId: string,
    spot: Omit<ViewingSpot, 'id' | 'createdAtMillis' | 'updatedAtMillis'>,
  ): Promise<string> {
    this.requireUser();
    if (!spot.name.trim()) throw new Error('Spot name is required.');
    const ref = doc(collection(this.db, 'cheerPlans', planId, 'spots'));
    await setDoc(ref, spotCreatePayload(spot, spot.orderIndex));
    return ref.id;
  }

  async insertSpotAt(
    planId: string,
    spot: Omit<ViewingSpot, 'id' | 'orderIndex' | 'createdAtMillis' | 'updatedAtMillis'>,
    existingOrderedSpots: ViewingSpot[],
    insertIndex: number,
  ): Promise<string> {
    this.requireUser();
    if (!spot.name.trim()) throw new Error('Spot name is required.');
    const safeExisting = existingOrderedSpots.filter((s) => s.id.trim().length > 0);
    const clampedIndex = clamp(Math.trunc(insertIndex), 0, Math.min(50, safeExisting.length));
    const batch = writeBatch(this.db);
    const newRef = doc(collection(this.db, 'cheerPlans', planId, 'spots'));

    batch.set(newRef, spotCreatePayload(spot, clampedIndex));

    safeExisting.forEach((existing, oldIdx) => {
      const nextIdx = clamp(oldIdx >= clampedIndex ? oldIdx + 1 : oldIdx, 0, 50);
      if (existing.orderIndex !== nextIdx) {
        batch.update(doc(this.db, 'cheerPlans', planId, 'spots', existing.id), {
          orderIndex: nextIdx,
          updatedAt: serverTimestamp(),
        });
      }
    });

    await batch.commit();
    return newRef.id;
  }

  async reorderSpots(planId: string, orderedSpots: ViewingSpot[]): Promise<void> {
    this.requireUser();
    const valid = orderedSpots.filter((s) => s.id.trim().length > 0).slice(0, 51);
    if (valid.length === 0) return;
    const batch = writeBatch(this.db);
    let hasChanges = false;
    valid.forEach((spot, idx) => {
      const targetIndex = clamp(idx, 0, 50);
      if (spot.orderIndex !== targetIndex) {
        batch.update(doc(this.db, 'cheerPlans', planId, 'spots', spot.id), {
          orderIndex: targetIndex,
          updatedAt: serverTimestamp(),
        });
        hasChanges = true;
      }
    });
    if (hasChanges) {
      await batch.commit();
    }
  }

  async updateSpotLocationsBatch(planId: string, updates: SpotLocationUpdate[]): Promise<void> {
    this.requireUser();
    const batch = writeBatch(this.db);
    this.addSpotLocationUpdates(batch, planId, updates);
    await batch.commit();
  }

  private addSpotLocationUpdates(
    batch: WriteBatch,
    planId: string,
    updates: SpotLocationUpdate[],
  ): void {
    for (const update of updates) {
      batch.update(doc(this.db, 'cheerPlans', planId, 'spots', update.spotId), {
        latitude: clamp(update.latitude, -90, 90),
        longitude: clamp(update.longitude, -180, 180),
        distanceKm: clamp(update.distanceKm, 0, 100),
        address: update.address.trim().slice(0, 160),
        updatedAt: serverTimestamp(),
      });
    }
  }

  async addBreakStop(args: {
    planId: string;
    name: string;
    category: BreakCategory;
    distanceKm: number;
    latitude: number;
    longitude: number;
    plannedStayMinutes: number;
    plannedStartEpochMillis: number;
    note: string;
    orderIndex: number;
  }): Promise<string> {
    this.requireUser();
    const cleanName = args.name.trim();
    if (!cleanName) throw new Error('Enter a name for this break stop.');
    return this.addSpot(args.planId, {
      orderIndex: args.orderIndex,
      name: cleanName,
      distanceKm: args.distanceKm,
      latitude: args.latitude,
      longitude: args.longitude,
      crowdNote: args.note.trim(),
      transitTip: '',
      locked: false,
      transitMinutes: 0,
      congestionMinutes: 0,
      spotType: 'BREAK',
      breakCategory: args.category,
      plannedStayMinutes: clamp(Math.trunc(args.plannedStayMinutes), 5, 240),
      plannedStartEpochMillis: Math.max(0, Math.trunc(args.plannedStartEpochMillis)),
      address: '',
    });
  }

  async updateBreakStartTime(
    planId: string,
    spotId: string,
    plannedStartEpochMillis: number,
  ): Promise<void> {
    this.requireUser();
    await updateDoc(doc(this.db, 'cheerPlans', planId, 'spots', spotId), {
      plannedStartEpochMillis: Math.max(0, Math.trunc(plannedStartEpochMillis)),
      updatedAt: serverTimestamp(),
    });
  }

  async deleteSpot(planId: string, spotId: string): Promise<void> {
    this.requireUser();
    await deleteDoc(doc(this.db, 'cheerPlans', planId, 'spots', spotId));
  }

  async syncSplit(split: PendingSplit): Promise<{ removed?: boolean; startedRace?: boolean }> {
    const user = this.requireUser();
    if (user.uid !== split.userId) {
      throw new Error('Cannot sync split belonging to another account.');
    }
    const callable = httpsCallable<
      {
        planId: string;
        splitId: string;
        distanceKm: number;
        elapsedSeconds: number;
        note: string;
        observedAtEpochMillis: number;
        expectedAuthorUid: string;
      },
      { removed?: boolean; startedRace?: boolean }
    >(this.functions, 'logSplitCheckIn');

    const res = await callable({
      planId: split.planId,
      splitId: split.id,
      distanceKm: split.distanceKm,
      elapsedSeconds: split.elapsedSeconds,
      note: split.note,
      observedAtEpochMillis: split.observedAtEpochMillis,
      expectedAuthorUid: split.userId,
    });
    return res.data ?? {};
  }

  async deleteSplitCheckIn(planId: string, splitId: string): Promise<void> {
    this.requireUser();
    await deleteDoc(doc(this.db, 'cheerPlans', planId, 'splits', splitId));
  }

  async updateMyCrewStatus(args: {
    planId: string;
    assignedSpotId: string;
    status: CrewStatus;
    statusNote: string;
    isOrganizer: boolean;
  }): Promise<void> {
    const user = this.requireUser();
    const crewRef = doc(this.db, 'cheerPlans', args.planId, 'crew', user.uid);
    const snap = await getDoc(crewRef);
    const name = this.displayName(user);
    if (snap.exists()) {
      await updateDoc(crewRef, {
        displayName: name,
        assignedSpotId: args.assignedSpotId.slice(0, 128),
        status: args.status,
        statusNote: args.statusNote.trim().slice(0, 140),
        updatedAt: serverTimestamp(),
      });
    } else {
      await setDoc(crewRef, {
        displayName: name,
        role: args.isOrganizer ? 'ORGANIZER' : 'SUPPORTER',
        assignedSpotId: args.assignedSpotId.slice(0, 128),
        status: args.status,
        statusNote: args.statusNote.trim().slice(0, 140),
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp(),
      });
    }
  }

  async undoSpotCheckIn(planId: string, spotId: string): Promise<boolean> {
    const user = this.requireUser();
    const crewRef = doc(this.db, 'cheerPlans', planId, 'crew', user.uid);
    return runTransaction(this.db, async (tx) => {
      const snap = await tx.get(crewRef);
      if (!snap.exists()) return false;
      const member = mapCrewMember(snap.id, snap.data());
      if (member.assignedSpotId !== spotId || member.status !== 'AT_SPOT') {
        return false;
      }
      tx.update(crewRef, {
        assignedSpotId: '',
        status: 'PLANNING',
        statusNote: '',
        updatedAt: serverTimestamp(),
      });
      return true;
    });
  }

  async toggleSkipSpot(
    planId: string,
    spotId: string,
    skip: boolean,
    isOrganizer: boolean,
  ): Promise<void> {
    const user = this.requireUser();
    const cleanSpotId = spotId.trim();
    if (!cleanSpotId) return;
    const crewRef = doc(this.db, 'cheerPlans', planId, 'crew', user.uid);
    const name = this.displayName(user);

    await runTransaction(this.db, async (tx) => {
      const snap = await tx.get(crewRef);
      if (snap.exists()) {
        const member = mapCrewMember(snap.id, snap.data());
        const nextSkipped = skip
          ? Array.from(new Set([...member.skippedSpotIds, cleanSpotId])).slice(0, 50)
          : member.skippedSpotIds.filter((id) => id !== cleanSpotId);

        const updates: Record<string, unknown> = {
          skippedSpotIds: nextSkipped,
          updatedAt: serverTimestamp(),
        };
        if (skip && member.assignedSpotId === cleanSpotId) {
          updates.assignedSpotId = '';
          updates.status = 'PLANNING';
          updates.statusNote = '';
        }
        tx.update(crewRef, updates);
      } else {
        tx.set(crewRef, {
          displayName: name,
          role: isOrganizer ? 'ORGANIZER' : 'SUPPORTER',
          assignedSpotId: '',
          status: 'PLANNING',
          statusNote: '',
          skippedSpotIds: skip ? [cleanSpotId] : [],
          createdAt: serverTimestamp(),
          updatedAt: serverTimestamp(),
        });
      }
    });
  }

  async correctInferredStart(planId: string, expectedStart: number, correctedStart: number): Promise<void> {
    await httpsCallable(this.functions, 'correctInferredStart')({ planId, expectedStart, correctedStart });
  }

  async managePlanPreview(planId: string, action: 'publish' | 'revoke') {
    this.requireUser();
    const change = httpsCallable<{ planId: string; action: string }, { token?: string; expires?: number }>(
      this.functions, 'managePlanPreview',
    );
    return (await change({ planId, action })).data;
  }

  async rotateCrewCode(planId: string): Promise<void> {
    this.requireUser();
    const callable = httpsCallable<{ planId: string }, unknown>(
      this.functions,
      'rotateCrewCode',
    );
    await callable({ planId });
  }

  async removeCrewMember(planId: string, memberUid: string): Promise<void> {
    this.requireUser();
    const callable = httpsCallable<{ planId: string; memberUid: string }, unknown>(
      this.functions,
      'removeCrewMember',
    );
    await callable({ planId, memberUid });
  }

  async deleteOrLeavePlan(plan: CheerPlan): Promise<void> {
    const user = this.requireUser();
    if (plan.ownerId === user.uid) {
      const callable = httpsCallable<{ planId: string }, unknown>(
        this.functions,
        'deleteCheerPlan',
      );
      await callable({ planId: plan.id });
    } else {
      const batch = writeBatch(this.db);
      batch.delete(doc(this.db, 'cheerPlans', plan.id, 'crew', user.uid));
      batch.update(doc(this.db, 'cheerPlans', plan.id), {
        memberUids: arrayRemove(user.uid),
        updatedAt: serverTimestamp(),
      });
      await batch.commit();
    }
  }
}
