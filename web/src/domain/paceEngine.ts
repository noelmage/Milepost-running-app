import {
  CandidateSpot,
  CheerPlan,
  ComputedSpotSchedule,
  CrewMember,
  CrewSpotCoverage,
  FeasibilityRating,
  LiveRaceTelemetry,
  RoutePoint,
  SplitCheckIn,
  TRAFFIC_LEVELS,
  TRAVEL_MODES,
  TrafficLevel,
  TransferEstimate,
  TravelMode,
  ViewingSpot,
  emptyCrewCoverage,
  isBreakStop,
  isCheerStop,
  isCrewCheckedInAt,
  isCrewSkipping,
  isParkingStop,
  observationEpochMillis,
} from './models';

const EARTH_RADIUS_KM = 6371.0;
const URBAN_DETOUR_FACTOR = 1.28;
const MAX_INT32 = 2147483647;

function toRadians(deg: number): number {
  return (deg * Math.PI) / 180.0;
}

function clamp(value: number, minVal: number, maxVal: number): number {
  return Math.min(maxVal, Math.max(minVal, value));
}

function roundToInt(value: number): number {
  const rounded = Math.round(value);
  return rounded === 0 ? 0 : rounded;
}

export function haversineKm(lat1: number, lng1: number, lat2: number, lng2: number): number {
  const dLat = toRadians(lat2 - lat1);
  const dLng = toRadians(lng2 - lng1);
  const a =
    Math.pow(Math.sin(dLat / 2), 2) +
    Math.cos(toRadians(lat1)) * Math.cos(toRadians(lat2)) * Math.pow(Math.sin(dLng / 2), 2);
  const c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0.0, 1.0 - a)));
  return EARTH_RADIUS_KM * c;
}

export function estimateTransfer(
  fromLat: number,
  fromLng: number,
  toLat: number,
  toLng: number,
  travelMode: TravelMode,
  trafficLevel: TrafficLevel,
): TransferEstimate {
  const straightKm = haversineKm(fromLat, fromLng, toLat, toLng);
  const urbanKm = straightKm * URBAN_DETOUR_FACTOR;

  const effectiveModeId: TravelMode =
    travelMode === 'TRANSIT_WALK' && urbanKm < 1.35 ? 'WALK' : travelMode;
  const effectiveMode = TRAVEL_MODES[effectiveModeId];
  const traffic = TRAFFIC_LEVELS[trafficLevel];

  const rawTravelMins =
    (urbanKm / effectiveMode.speedKmPerHour) * 60.0 + effectiveMode.baseOverheadMinutes;
  const baseMins = clamp(Math.ceil(rawTravelMins), 3, 180);
  const congestionExtra = clamp(
    Math.ceil(rawTravelMins * (traffic.travelMultiplier - 1.0) + traffic.crossingPenaltyMinutes),
    0,
    120,
  );

  return {
    groundDistanceKm: urbanKm,
    baseTransitMinutes: baseMins,
    congestionDelayMinutes: congestionExtra,
    totalMinutes: baseMins + congestionExtra,
  };
}

export const MAX_GENERATED_SPOT_OFF_COURSE_METERS = 75;

function projectOntoRouteSegments(
  lat: number,
  lng: number,
  segments: RoutePoint[],
): { lat: number; lng: number; offCourseMeters: number } {
  let bestDistMeters = Number.POSITIVE_INFINITY;
  let bestLat = segments[0].lat;
  let bestLng = segments[0].lng;

  for (let i = 0; i < segments.length - 1; i++) {
    const p1 = segments[i];
    const p2 = segments[i + 1];
    const midLatRad = (((p1.lat + p2.lat) * 0.5) * Math.PI) / 180;
    const cosLat = Math.max(0.01, Math.cos(midLatRad));

    const ax = p1.lng * cosLat;
    const ay = p1.lat;
    const bx = p2.lng * cosLat;
    const by = p2.lat;
    const px = lng * cosLat;
    const py = lat;

    const dx = bx - ax;
    const dy = by - ay;
    const lenSq = dx * dx + dy * dy;
    const t =
      lenSq > 1e-12
        ? Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / lenSq))
        : 0;

    const projLat = p1.lat + t * (p2.lat - p1.lat);
    const projLng = p1.lng + t * (p2.lng - p1.lng);
    const distMeters = haversineKm(lat, lng, projLat, projLng) * 1000;
    if (distMeters < bestDistMeters) {
      bestDistMeters = distMeters;
      bestLat = projLat;
      bestLng = projLng;
    }
  }
  return { lat: bestLat, lng: bestLng, offCourseMeters: bestDistMeters };
}

export function filterAndSnapCandidatesToRoute(
  candidates: CandidateSpot[],
  routePoints: RoutePoint[],
  maxOffCourseMeters = MAX_GENERATED_SPOT_OFF_COURSE_METERS,
): CandidateSpot[] {
  if (routePoints.length < 2) return candidates;
  const result: CandidateSpot[] = [];
  for (const candidate of candidates) {
    const window = routePoints.filter((pt) => Math.abs(pt.km - candidate.distanceKm) <= 3.0);
    const snap = projectOntoRouteSegments(
      candidate.latitude,
      candidate.longitude,
      window.length >= 2 ? window : routePoints,
    );
    if (snap.offCourseMeters <= maxOffCourseMeters) {
      result.push({
        ...candidate,
        latitude: snap.lat,
        longitude: snap.lng,
      });
    }
  }
  return result;
}

function buildFallbackOnRouteCandidates(routePoints: RoutePoint[]): CandidateSpot[] {
  if (routePoints.length < 2) return [];
  const totalKm = Math.max(1, routePoints[routePoints.length - 1].km);
  const count = Math.max(5, Math.min(10, Math.round(totalKm / 4)));
  const fallback: CandidateSpot[] = [];
  for (let i = 1; i <= count; i++) {
    const isFinish = i === count;
    const km = isFinish
      ? Math.max(0.2, totalKm - 0.25)
      : Math.max(0.5, Math.min(totalKm - 0.5, (totalKm * i) / (count + 0.35)));
    const pt = interpolatePointAtKm(routePoints, km);
    fallback.push({
      name: isFinish ? 'Finish Approach' : `Course Mile ${(km / 1.60934).toFixed(1)}`,
      distanceKm: km,
      latitude: pt.lat,
      longitude: pt.lng,
      crowdNote: 'Course checkpoint directly on the marathon route.',
      transitTip: 'Check nearest parking or transit stop before race morning.',
      priorityScore: isFinish ? 1.35 : 1.05,
    });
  }
  return fallback;
}

export function optimizeSpots(
  candidates: CandidateSpot[],
  targetPaceSecPerKm: number,
  travelMode: TravelMode,
  trafficLevel: TrafficLevel,
  arrivalBufferMinutes: number,
  maxSpots = 5,
  routePoints: RoutePoint[] = [],
): Omit<ViewingSpot, 'id' | 'createdAtMillis' | 'updatedAtMillis'>[] {
  const onRouteCandidates =
    routePoints.length >= 2
      ? (() => {
          const filtered = filterAndSnapCandidatesToRoute(candidates, routePoints);
          return filtered.length > 0 ? filtered : buildFallbackOnRouteCandidates(routePoints);
        })()
      : candidates;
  const sorted = [...onRouteCandidates].sort((a, b) => a.distanceKm - b.distanceKm);
  if (sorted.length === 0) return [];
  if (sorted.length === 1) {
    const c = sorted[0];
    return [
      {
        orderIndex: 0,
        name: c.name,
        distanceKm: c.distanceKm,
        latitude: c.latitude,
        longitude: c.longitude,
        crowdNote: c.crowdNote,
        transitTip: c.transitTip,
        locked: false,
        transitMinutes: 0,
        congestionMinutes: 0,
        spotType: 'CHEER',
        address: c.address ?? '',
        breakCategory: null,
        plannedStayMinutes: 0,
        plannedStartEpochMillis: 0,
      },
    ];
  }

  const n = sorted.length;
  const bestScore = new Array<number>(n).fill(Number.NEGATIVE_INFINITY);
  const prevIndex = new Array<number>(n).fill(-1);
  const chainLength = new Array<number>(n).fill(1);

  for (let i = 0; i < n; i++) {
    bestScore[i] = sorted[i].priorityScore;
    for (let j = 0; j < i; j++) {
      if (chainLength[j] >= maxSpots) continue;
      const runnerGapMin =
        ((sorted[i].distanceKm - sorted[j].distanceKm) * targetPaceSecPerKm) / 60.0;
      if (runnerGapMin < 14.0) continue;

      const transfer = estimateTransfer(
        sorted[j].latitude,
        sorted[j].longitude,
        sorted[i].latitude,
        sorted[i].longitude,
        travelMode,
        trafficLevel,
      );
      const margin = runnerGapMin - transfer.totalMinutes;
      if (margin >= arrivalBufferMinutes) {
        const comfortBonus = Math.min(margin - arrivalBufferMinutes, 18.0) * 0.02;
        const score = bestScore[j] + sorted[i].priorityScore + comfortBonus;
        if (score > bestScore[i]) {
          bestScore[i] = score;
          prevIndex[i] = j;
          chainLength[i] = chainLength[j] + 1;
        }
      }
    }
  }

  let bestEnd = 0;
  for (let i = 1; i < n; i++) {
    if (bestScore[i] > bestScore[bestEnd]) {
      bestEnd = i;
    }
  }

  const chosen: CandidateSpot[] = [];
  let cursor = bestEnd;
  while (cursor !== -1) {
    chosen.push(sorted[cursor]);
    cursor = prevIndex[cursor];
  }
  chosen.reverse();

  if (chosen.length === 1 && sorted.length >= 2) {
    const first = sorted[0];
    const last = sorted[sorted.length - 1];
    chosen.length = 0;
    chosen.push(first);
    if (last.distanceKm - first.distanceKm > 3.0) {
      chosen.push(last);
    }
  }

  return chosen.map((candidate, idx) => {
    const transfer =
      idx === 0
        ? null
        : estimateTransfer(
            chosen[idx - 1].latitude,
            chosen[idx - 1].longitude,
            candidate.latitude,
            candidate.longitude,
            travelMode,
            trafficLevel,
          );
    return {
      orderIndex: idx,
      name: candidate.name,
      distanceKm: candidate.distanceKm,
      latitude: candidate.latitude,
      longitude: candidate.longitude,
      crowdNote: candidate.crowdNote,
      transitTip: candidate.transitTip,
      locked: false,
      transitMinutes: transfer?.baseTransitMinutes ?? 0,
      congestionMinutes: transfer?.congestionDelayMinutes ?? 0,
      spotType: 'CHEER',
      address: candidate.address ?? '',
      breakCategory: null,
      plannedStayMinutes: 0,
      plannedStartEpochMillis: 0,
    };
  });
}

export function mergeOptimizedCheerStops<T extends Pick<ViewingSpot, 'distanceKm'>>(
  current: readonly ViewingSpot[],
  optimized: readonly T[],
): Array<ViewingSpot | T> {
  const retainedBefore: ViewingSpot[][] = Array.from(
    { length: optimized.length + 1 },
    () => [],
  );
  let nextIndex = optimized.length;
  // Keep parking pins and breaks with the replacement closest to their next cheer stop.
  for (let i = current.length - 1; i >= 0; i--) {
    const spot = current[i];
    if (!isCheerStop(spot)) {
      retainedBefore[nextIndex].push(spot);
      continue;
    }
    let closestDistance = Infinity;
    for (const [index, replacement] of optimized.entries()) {
      const distance = Math.abs(replacement.distanceKm - spot.distanceKm);
      if (distance < closestDistance) {
        nextIndex = index;
        closestDistance = distance;
      }
    }
  }
  return [
    ...optimized.flatMap((spot, index) => [...retainedBefore[index].reverse(), spot]),
    ...retainedBefore[optimized.length].reverse(),
  ];
}

export function interpolatePointAtKm(routePoints: RoutePoint[], targetKm: number): RoutePoint {
  if (routePoints.length === 0) return { lat: 0, lng: 0, km: 0 };
  if (targetKm <= routePoints[0].km) return routePoints[0];
  if (targetKm >= routePoints[routePoints.length - 1].km) return routePoints[routePoints.length - 1];

  for (let i = 1; i < routePoints.length; i++) {
    const p1 = routePoints[i - 1];
    const p2 = routePoints[i];
    if (targetKm >= p1.km && targetKm <= p2.km) {
      const span = p2.km - p1.km;
      const frac = span > 0.0001 ? (targetKm - p1.km) / span : 0.0;
      return {
        lat: p1.lat + (p2.lat - p1.lat) * frac,
        lng: p1.lng + (p2.lng - p1.lng) * frac,
        km: targetKm,
      };
    }
  }
  return routePoints[routePoints.length - 1];
}

function compareSplits(a: SplitCheckIn, b: SplitCheckIn): number {
  if (a.distanceKm !== b.distanceKm) return a.distanceKm - b.distanceKm;
  return observationEpochMillis(a) - observationEpochMillis(b);
}

export function mergeRaceSplits(shared: SplitCheckIn[], queued: SplitCheckIn[]): SplitCheckIn[] {
  const seen = new Set<string>();
  const combined: SplitCheckIn[] = [];
  for (const s of [...shared, ...queued]) {
    if (!seen.has(s.id)) {
      seen.add(s.id);
      combined.push(s);
    }
  }
  return combined.sort(compareSplits);
}

export function manualObservationMillis(start: number | null, elapsedSeconds: number, now: number): number {
  return start && start > 0 ? Math.min(start + elapsedSeconds * 1000, now) : now;
}

export function finishedSeconds(distanceKm: number, confirmed: Pick<SplitCheckIn, 'distanceKm' | 'elapsedSeconds'>[]): number | null {
  const times = new Set(confirmed
    .filter(split => split.distanceKm === distanceKm && split.elapsedSeconds > 0 && split.elapsedSeconds <= 43200)
    .map(split => split.elapsedSeconds));
  return times.size === 1 ? [...times][0] : null;
}

function projectionEpochMillis(split: SplitCheckIn, plan: CheerPlan): number {
  return split.observedAtEpochMillis > 0
    ? split.observedAtEpochMillis
    : plan.waveStartEpochMillis + split.elapsedSeconds * 1000;
}

function elapsedAt(plan: CheerPlan, epochMillis: number): number {
  return clamp(Math.trunc((epochMillis - plan.waveStartEpochMillis) / 1000), 0, MAX_INT32);
}

export function computeProjectedPaceSecPerKm(
  targetPaceSecPerKm: number,
  splits: SplitCheckIn[],
): number {
  const validSplits = splits
    .filter((s) => s.distanceKm >= 1.0 && s.elapsedSeconds > 0)
    .sort(compareSplits);

  if (validSplits.length === 0) return targetPaceSecPerKm;

  const latest = validSplits[validSplits.length - 1];
  const observedOverallPace = latest.elapsedSeconds / latest.distanceKm;

  let recentSegmentPace = observedOverallPace;
  if (validSplits.length >= 2) {
    const prev = validSplits[validSplits.length - 2];
    const deltaKm = latest.distanceKm - prev.distanceKm;
    const deltaSec = latest.elapsedSeconds - prev.elapsedSeconds;
    if (deltaKm >= 1.5 && deltaSec > 0) {
      recentSegmentPace = deltaSec / deltaKm;
    }
  }

  const progressWeight = clamp(latest.distanceKm / 12.0, 0.35, 0.85);
  const observedBlend = observedOverallPace * 0.55 + recentSegmentPace * 0.45;
  const projected = observedBlend * progressWeight + targetPaceSecPerKm * (1.0 - progressWeight);
  return clamp(roundToInt(projected), 150, 900);
}

export function computeSchedule(
  plan: CheerPlan,
  spots: ViewingSpot[],
  splits: SplitCheckIn[],
  effectiveElapsedSeconds: number,
  skippedSpotIds: ReadonlySet<string> = new Set(),
  crew: CrewMember[] = [],
): ComputedSpotSchedule[] {
  const sortedSpots = [...spots].sort((a, b) =>
    a.orderIndex !== b.orderIndex ? a.orderIndex - b.orderIndex : a.distanceKm - b.distanceKm,
  );
  const validSplits = splits.filter((s) => s.distanceKm > 0.0).sort(compareSplits);
  const latestSplit = validSplits.length > 0 ? validSplits[validSplits.length - 1] : null;
  const projectedPace = computeProjectedPaceSecPerKm(plan.targetPaceSecPerKm, validSplits);

  const cheerEtaEpoch = (distanceKm: number): number => {
    if (latestSplit !== null && distanceKm > latestSplit.distanceKm) {
      const remainingKm = distanceKm - latestSplit.distanceKm;
      return projectionEpochMillis(latestSplit, plan) + roundToInt(remainingKm * projectedPace) * 1000;
    }
    if (latestSplit !== null && Math.abs(distanceKm - latestSplit.distanceKm) < 0.15) {
      return projectionEpochMillis(latestSplit, plan);
    }
    return plan.waveStartEpochMillis + roundToInt(distanceKm * projectedPace) * 1000;
  };

  const coverageFor = (spotId: string): CrewSpotCoverage => {
    if (crew.length === 0) return emptyCrewCoverage();
    const skipping = crew.filter((m) => isCrewSkipping(m, spotId));
    const attending = crew.filter((m) => !isCrewSkipping(m, spotId));
    const checkedIn = attending.filter((m) => isCrewCheckedInAt(m, spotId));
    return {
      attendingMembers: attending,
      checkedInMembers: checkedIn,
      skippingMembers: skipping,
    };
  };

  let prevAttendedSpot: ViewingSpot | null = null;
  let prevAttendedDepartureEpoch: number | null = null;
  let prevAttendedCheerElapsedSec: number | null = null;
  let prevParkingHadPriorStop = false;
  let attendedIndex = 0;

  return sortedSpots.map((spot, idx) => {
    const isBreak = isBreakStop(spot);
    const isParking = isParkingStop(spot);
    const isSkipped = spot.id.trim().length > 0 && skippedSpotIds.has(spot.id);
    const coverage = coverageFor(spot.id);

    if (isSkipped) {
      const etaEpoch =
        isBreak && spot.plannedStartEpochMillis > 0
          ? spot.plannedStartEpochMillis
          : cheerEtaEpoch(spot.distanceKm);
      const runnerElapsedSec = elapsedAt(plan, etaEpoch);
      const passed = effectiveElapsedSeconds > runnerElapsedSec + 120;
      return {
        spot,
        runnerEtaEpochMillis: etaEpoch,
        runnerElapsedSeconds: runnerElapsedSec,
        recommendedLeavePrevEpochMillis: null,
        estimatedTransferMinutes: 0,
        baseTransitMinutes: 0,
        congestionDelayMinutes: 0,
        marginMinutes: 0,
        feasibility: 'COMFORTABLE',
        passedByRunner: passed,
        distanceFromPrevKm: null,
        isSkippedByMe: true,
        isBreakStop: isBreak,
        isParkingStop: isParking,
        parkByEpochMillis: null,
        parkingWalkMinutes: null,
        parkingWalkDistanceKm: null,
        inboundFromParking: false,
        breakArriveEpochMillis: null,
        breakAvailableMinutes: null,
        breakExceedsWindow: false,
        previousAttendedSpotName: null,
        nextAttendedCheerSpotName: null,
        crewCoverage: coverage,
      };
    }

    if (isParking) {
      const priorSpot = prevAttendedSpot;
      const transferIn =
        priorSpot === null
          ? null
          : estimateTransfer(
              priorSpot.latitude,
              priorSpot.longitude,
              spot.latitude,
              spot.longitude,
              plan.travelMode,
              plan.trafficLevel,
            );

      const nextAttendedCheer =
        sortedSpots
          .slice(idx + 1)
          .find((s) => isCheerStop(s) && (!s.id.trim() || !skippedSpotIds.has(s.id))) ?? null;

      const walkToCheer = nextAttendedCheer
        ? estimateTransfer(
            spot.latitude,
            spot.longitude,
            nextAttendedCheer.latitude,
            nextAttendedCheer.longitude,
            'WALK',
            plan.trafficLevel,
          )
        : null;

      const targetAnchorEta = nextAttendedCheer
        ? cheerEtaEpoch(nextAttendedCheer.distanceKm)
        : cheerEtaEpoch(spot.distanceKm);

      const walkMins = walkToCheer?.totalMinutes ?? 0;
      const parkByEpoch = targetAnchorEta - (walkMins + plan.arrivalBufferMinutes) * 60_000;
      const leavePrevEpoch =
        transferIn !== null ? parkByEpoch - transferIn.totalMinutes * 60_000 : parkByEpoch;

      let marginMins: number;
      if (priorSpot === null || transferIn === null) {
        marginMins = plan.arrivalBufferMinutes + 10;
      } else {
        const departPrev = prevAttendedDepartureEpoch ?? plan.waveStartEpochMillis;
        const gapToParkByMins = roundToInt((parkByEpoch - departPrev) / 60_000.0);
        marginMins = gapToParkByMins - transferIn.totalMinutes + plan.arrivalBufferMinutes;
      }

      let rating: FeasibilityRating;
      if (priorSpot === null || marginMins >= plan.arrivalBufferMinutes) {
        rating = 'COMFORTABLE';
      } else if (marginMins >= 4) {
        rating = 'TIGHT';
      } else {
        rating = 'AT_RISK';
      }

      const parkElapsedSec = elapsedAt(plan, parkByEpoch);
      const passed = effectiveElapsedSeconds > elapsedAt(plan, targetAnchorEta) + 120;

      const arrivedAtParkingEpoch =
        priorSpot !== null && transferIn !== null
          ? (prevAttendedDepartureEpoch ?? plan.waveStartEpochMillis) +
            transferIn.totalMinutes * 60_000
          : parkByEpoch;

      prevParkingHadPriorStop = priorSpot !== null;
      prevAttendedSpot = spot;
      prevAttendedDepartureEpoch = arrivedAtParkingEpoch;
      attendedIndex++;

      return {
        spot,
        runnerEtaEpochMillis: targetAnchorEta,
        runnerElapsedSeconds: parkElapsedSec,
        recommendedLeavePrevEpochMillis: leavePrevEpoch,
        estimatedTransferMinutes: transferIn?.totalMinutes ?? 0,
        baseTransitMinutes: transferIn?.baseTransitMinutes ?? 0,
        congestionDelayMinutes: transferIn?.congestionDelayMinutes ?? 0,
        marginMinutes: marginMins,
        feasibility: rating,
        passedByRunner: passed,
        distanceFromPrevKm: transferIn?.groundDistanceKm ?? null,
        isSkippedByMe: false,
        isBreakStop: false,
        isParkingStop: true,
        parkByEpochMillis: parkByEpoch,
        parkingWalkMinutes: walkToCheer?.totalMinutes ?? null,
        parkingWalkDistanceKm: walkToCheer?.groundDistanceKm ?? null,
        inboundFromParking: false,
        breakArriveEpochMillis: null,
        breakAvailableMinutes: null,
        breakExceedsWindow: false,
        previousAttendedSpotName: priorSpot?.name ?? null,
        nextAttendedCheerSpotName: nextAttendedCheer?.name ?? null,
        crewCoverage: coverage,
      };
    }

    if (isBreak) {
      const priorSpot = prevAttendedSpot;
      const inboundMode: TravelMode =
        priorSpot !== null && isParkingStop(priorSpot) ? 'WALK' : plan.travelMode;
      const transferIn =
        priorSpot === null
          ? null
          : estimateTransfer(
              priorSpot.latitude,
              priorSpot.longitude,
              spot.latitude,
              spot.longitude,
              inboundMode,
              plan.trafficLevel,
            );

      const departPrevEpoch = prevAttendedDepartureEpoch ?? plan.waveStartEpochMillis;
      const autoArriveEpoch = departPrevEpoch + (transferIn?.totalMinutes ?? 0) * 60_000;
      const arriveBreakEpoch =
        spot.plannedStartEpochMillis > 0 ? spot.plannedStartEpochMillis : autoArriveEpoch;

      const nextAttendedNonBreak =
        sortedSpots
          .slice(idx + 1)
          .find((s) => !isBreakStop(s) && (!s.id.trim() || !skippedSpotIds.has(s.id))) ?? null;
      const nextAttendedCheer =
        sortedSpots
          .slice(idx + 1)
          .find((s) => isCheerStop(s) && (!s.id.trim() || !skippedSpotIds.has(s.id))) ?? null;

      const plannedStay = Math.max(5, spot.plannedStayMinutes);
      let leaveBreakByEpoch: number | null;
      let availableMinutes: number | null;
      let exceedsWindow: boolean;
      let rating: FeasibilityRating;
      let marginMins: number;

      if (nextAttendedCheer !== null) {
        const nextEta = cheerEtaEpoch(nextAttendedCheer.distanceKm);
        let totalOutMins: number;
        if (nextAttendedNonBreak !== null && isParkingStop(nextAttendedNonBreak)) {
          const toParking = estimateTransfer(
            spot.latitude,
            spot.longitude,
            nextAttendedNonBreak.latitude,
            nextAttendedNonBreak.longitude,
            plan.travelMode,
            plan.trafficLevel,
          );
          const walkFromParking = estimateTransfer(
            nextAttendedNonBreak.latitude,
            nextAttendedNonBreak.longitude,
            nextAttendedCheer.latitude,
            nextAttendedCheer.longitude,
            'WALK',
            plan.trafficLevel,
          );
          totalOutMins = toParking.totalMinutes + walkFromParking.totalMinutes;
        } else {
          totalOutMins = estimateTransfer(
            spot.latitude,
            spot.longitude,
            nextAttendedCheer.latitude,
            nextAttendedCheer.longitude,
            plan.travelMode,
            plan.trafficLevel,
          ).totalMinutes;
        }
        const leaveEpoch = nextEta - (totalOutMins + plan.arrivalBufferMinutes) * 60_000;
        const avail = Math.trunc((leaveEpoch - arriveBreakEpoch) / 60_000);
        leaveBreakByEpoch = leaveEpoch;
        availableMinutes = avail;
        exceedsWindow = avail < plannedStay;
        marginMins = avail - plannedStay;
        if (avail >= plannedStay) {
          rating = 'COMFORTABLE';
        } else if (avail >= 10) {
          rating = 'TIGHT';
        } else {
          rating = 'AT_RISK';
        }
      } else {
        leaveBreakByEpoch = null;
        availableMinutes = null;
        exceedsWindow = false;
        marginMins = plan.arrivalBufferMinutes + 10;
        rating = 'COMFORTABLE';
      }

      const breakElapsedSec = elapsedAt(plan, arriveBreakEpoch);
      const breakEndEpoch = arriveBreakEpoch + plannedStay * 60_000;
      const passed =
        effectiveElapsedSeconds > elapsedAt(plan, leaveBreakByEpoch ?? breakEndEpoch) + 120;

      prevAttendedSpot = spot;
      prevAttendedDepartureEpoch =
        leaveBreakByEpoch !== null
          ? Math.max(arriveBreakEpoch, Math.min(breakEndEpoch, leaveBreakByEpoch))
          : breakEndEpoch;
      attendedIndex++;

      return {
        spot,
        runnerEtaEpochMillis: arriveBreakEpoch,
        runnerElapsedSeconds: breakElapsedSec,
        recommendedLeavePrevEpochMillis: leaveBreakByEpoch,
        estimatedTransferMinutes: transferIn?.totalMinutes ?? 0,
        baseTransitMinutes: transferIn?.baseTransitMinutes ?? 0,
        congestionDelayMinutes: transferIn?.congestionDelayMinutes ?? 0,
        marginMinutes: marginMins,
        feasibility: rating,
        passedByRunner: passed,
        distanceFromPrevKm: transferIn?.groundDistanceKm ?? null,
        isSkippedByMe: false,
        isBreakStop: true,
        isParkingStop: false,
        parkByEpochMillis: null,
        parkingWalkMinutes: null,
        parkingWalkDistanceKm: null,
        inboundFromParking: priorSpot !== null && isParkingStop(priorSpot),
        breakArriveEpochMillis: arriveBreakEpoch,
        breakAvailableMinutes: availableMinutes,
        breakExceedsWindow: exceedsWindow,
        previousAttendedSpotName: priorSpot?.name ?? null,
        nextAttendedCheerSpotName: nextAttendedCheer?.name ?? null,
        crewCoverage: coverage,
      };
    }

    // Attended CHEER spot
    const etaEpoch = cheerEtaEpoch(spot.distanceKm);
    const runnerElapsedSec = elapsedAt(plan, etaEpoch);

    const priorSpot = prevAttendedSpot;
    const fromParking = priorSpot !== null && isParkingStop(priorSpot);
    const transfer =
      attendedIndex === 0 || priorSpot === null
        ? null
        : estimateTransfer(
            priorSpot.latitude,
            priorSpot.longitude,
            spot.latitude,
            spot.longitude,
            fromParking ? 'WALK' : plan.travelMode,
            plan.trafficLevel,
          );

    let marginMinutes: number;
    if (transfer === null) {
      marginMinutes = plan.arrivalBufferMinutes + 10;
    } else if (fromParking && !prevParkingHadPriorStop) {
      marginMinutes = plan.arrivalBufferMinutes + 10;
    } else if (priorSpot !== null && isCheerStop(priorSpot) && prevAttendedCheerElapsedSec !== null) {
      const gapMinutes = roundToInt((runnerElapsedSec - prevAttendedCheerElapsedSec) / 60.0);
      marginMinutes = gapMinutes - transfer.totalMinutes;
    } else {
      const departPrev = prevAttendedDepartureEpoch ?? plan.waveStartEpochMillis;
      const gapMinutes = roundToInt((etaEpoch - departPrev) / 60_000.0);
      marginMinutes = gapMinutes - transfer.totalMinutes;
    }

    const leaveByEpoch =
      transfer !== null
        ? etaEpoch - (transfer.totalMinutes + plan.arrivalBufferMinutes) * 60_000
        : etaEpoch - plan.arrivalBufferMinutes * 60_000;

    let feasibility: FeasibilityRating;
    if (
      attendedIndex === 0 ||
      (fromParking && !prevParkingHadPriorStop) ||
      marginMinutes >= plan.arrivalBufferMinutes
    ) {
      feasibility = 'COMFORTABLE';
    } else if (marginMinutes >= 4) {
      feasibility = 'TIGHT';
    } else {
      feasibility = 'AT_RISK';
    }

    const passedByRunner = effectiveElapsedSeconds > runnerElapsedSec + 120;

    prevAttendedCheerElapsedSec = runnerElapsedSec;
    prevAttendedDepartureEpoch = etaEpoch;
    prevAttendedSpot = spot;
    prevParkingHadPriorStop = false;
    attendedIndex++;

    return {
      spot,
      runnerEtaEpochMillis: etaEpoch,
      runnerElapsedSeconds: runnerElapsedSec,
      recommendedLeavePrevEpochMillis: leaveByEpoch,
      estimatedTransferMinutes: transfer?.totalMinutes ?? 0,
      baseTransitMinutes: transfer?.baseTransitMinutes ?? 0,
      congestionDelayMinutes: transfer?.congestionDelayMinutes ?? 0,
      marginMinutes,
      feasibility,
      passedByRunner,
      distanceFromPrevKm: transfer?.groundDistanceKm ?? null,
      isSkippedByMe: false,
      isBreakStop: false,
      isParkingStop: false,
      parkByEpochMillis: null,
      parkingWalkMinutes: null,
      parkingWalkDistanceKm: null,
      inboundFromParking: fromParking,
      breakArriveEpochMillis: null,
      breakAvailableMinutes: null,
      breakExceedsWindow: false,
      previousAttendedSpotName: priorSpot?.name ?? null,
      nextAttendedCheerSpotName: null,
      crewCoverage: coverage,
    };
  });
}

export function computeTelemetry(
  plan: CheerPlan,
  schedule: ComputedSpotSchedule[],
  splits: SplitCheckIn[],
  routePoints: RoutePoint[],
  effectiveElapsedSeconds: number,
  previewModeActive: boolean,
): LiveRaceTelemetry {
  const validSplits = splits.filter((s) => s.distanceKm > 0.0).sort(compareSplits);
  const latestSplit = validSplits.length > 0 ? validSplits[validSplits.length - 1] : null;
  const latestElapsed =
    latestSplit !== null ? elapsedAt(plan, projectionEpochMillis(latestSplit, plan)) : 0;
  const projectedPace = computeProjectedPaceSecPerKm(plan.targetPaceSecPerKm, validSplits);
  const paceDelta = projectedPace - plan.targetPaceSecPerKm;

  let estimatedKm: number;
  if (effectiveElapsedSeconds <= 0) {
    estimatedKm = 0.0;
  } else if (latestSplit !== null && effectiveElapsedSeconds >= latestElapsed) {
    const extraSec = effectiveElapsedSeconds - latestElapsed;
    estimatedKm = clamp(latestSplit.distanceKm + extraSec / projectedPace, 0.0, plan.totalDistanceKm);
  } else {
    estimatedKm = clamp(effectiveElapsedSeconds / projectedPace, 0.0, plan.totalDistanceKm);
  }

  const projectedFinishSeconds =
    latestSplit !== null
      ? latestElapsed +
        roundToInt(Math.max(0.0, plan.totalDistanceKm - latestSplit.distanceKm) * projectedPace)
      : roundToInt(plan.totalDistanceKm * projectedPace);

  const runnerPosition = interpolatePointAtKm(routePoints, estimatedKm);
  // A sighting takes precedence over the ETA grace period, except when
  // rehearsing an earlier part of the course.
  const seenKm = latestSplit && (!previewModeActive || effectiveElapsedSeconds >= latestElapsed)
    ? latestSplit.distanceKm : -1;
  const nextSpot = schedule.find(s => !s.passedByRunner && !s.isSkippedByMe &&
    !s.isBreakStop && !s.isParkingStop && s.spot.distanceKm > seenKm) ?? null;
  const minutesUntilNextSpot =
    nextSpot !== null
      ? Math.max(0, roundToInt((nextSpot.runnerElapsedSeconds - effectiveElapsedSeconds) / 60.0))
      : null;

  return {
    effectiveElapsedSeconds: Math.max(0, effectiveElapsedSeconds),
    estimatedDistanceKm: estimatedKm,
    projectedPaceSecPerKm: projectedPace,
    paceDeltaSecPerKm: paceDelta,
    projectedFinishSeconds,
    runnerPosition,
    latestSplit,
    nextSpot,
    minutesUntilNextSpot,
    previewModeActive,
  };
}

export const MIN_PACE_SEC_PER_KM = 150;
export const MAX_PACE_SEC_PER_KM = 900;

export type FinishTimePaceResult =
  | {
      valid: true;
      paceSecPerKm: number;
      durationSeconds: number;
      finishEpochMillis: number;
      crossesMidnight: boolean;
    }
  | {
      valid: false;
      message: string;
    };

export function computePaceFromStartAndFinish(
  startEpochMillis: number,
  startHour: number,
  startMinute: number,
  finishHour: number,
  finishMinute: number,
  totalDistanceKm: number,
): FinishTimePaceResult {
  if (totalDistanceKm <= 0.1) {
    return { valid: false, message: 'Course distance must be greater than zero.' };
  }

  const startTotalMins = clamp(startHour, 0, 23) * 60 + clamp(startMinute, 0, 59);
  const finishTotalMins = clamp(finishHour, 0, 23) * 60 + clamp(finishMinute, 0, 59);
  const rawDiffMins = finishTotalMins - startTotalMins;

  let durationMins: number;
  let crossesMidnight: boolean;
  if (rawDiffMins > 0) {
    durationMins = rawDiffMins;
    crossesMidnight = false;
  } else {
    const rolloverMins = rawDiffMins + 24 * 60;
    const rolloverPace = roundToInt((rolloverMins * 60.0) / totalDistanceKm);
    if (
      rolloverMins > 0 &&
      rolloverPace >= MIN_PACE_SEC_PER_KM &&
      rolloverPace <= MAX_PACE_SEC_PER_KM
    ) {
      durationMins = rolloverMins;
      crossesMidnight = true;
    } else {
      return {
        valid: false,
        message: 'Expected finish time must be after the wave start time.',
      };
    }
  }

  const durationSeconds = durationMins * 60;
  const paceSecPerKm = roundToInt(durationSeconds / totalDistanceKm);
  if (paceSecPerKm < MIN_PACE_SEC_PER_KM) {
    return {
      valid: false,
      message: 'Finish time is too fast for this course (faster than 2:30/km).',
    };
  }
  if (paceSecPerKm > MAX_PACE_SEC_PER_KM) {
    return {
      valid: false,
      message: 'Finish time exceeds the supported pace range (slower than 15:00/km).',
    };
  }

  return {
    valid: true,
    paceSecPerKm,
    durationSeconds,
    finishEpochMillis: startEpochMillis + durationSeconds * 1000,
    crossesMidnight,
  };
}

export function projectedFinishClockTime(
  startHour: number,
  startMinute: number,
  projectedDurationSeconds: number,
): { hour: number; minute: number } {
  const addMinutes = Math.max(1, roundToInt(projectedDurationSeconds / 60.0));
  const total = (clamp(startHour, 0, 23) * 60 + clamp(startMinute, 0, 59) + addMinutes) % (24 * 60);
  return {
    hour: Math.floor(total / 60),
    minute: total % 60,
  };
}
