import {
  CandidateSpot,
  RoutePoint,
  SPOT_DIFFICULTY_ORDER,
  SplitCheckIn,
  SpotDifficulty,
  SuggestedSpotOption,
  TrafficLevel,
  TravelMode,
  ViewingSpot,
  isCheerStop,
} from './models';
import { formatDistance } from './formatters';
import {
  estimateTransfer,
  filterAndSnapCandidatesToRoute,
  interpolatePointAtKm,
} from './paceEngine';
import { findPresetCourseById } from './presetCourses';

function clamp(v: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, v));
}

export function courseCandidatesForPlan(
  presetCourseId: string,
  routePoints: RoutePoint[],
  totalDistanceKm: number,
  useMiles: boolean,
): CandidateSpot[] {
  const preset = findPresetCourseById(presetCourseId);
  if (preset) {
    const onRoute = filterAndSnapCandidatesToRoute(preset.candidateSpots, routePoints);
    if (onRoute.length > 0) return onRoute;
  }
  return generateRouteCandidates(routePoints, totalDistanceKm, useMiles);
}

export function generateRouteCandidates(
  routePoints: RoutePoint[],
  totalDistanceKm: number,
  useMiles: boolean,
): CandidateSpot[] {
  if (routePoints.length < 2 || totalDistanceKm <= 0.5) return [];
  const count = clamp(Math.round(totalDistanceKm / 3.5), 5, 12);
  const spots: CandidateSpot[] = [];

  for (let i = 1; i <= count; i++) {
    const isFinish = i === count;
    const km = isFinish
      ? Math.max(0.2, totalDistanceKm - 0.25)
      : clamp((totalDistanceKm * i) / (count + 0.35), 0.5, totalDistanceKm - 0.5);
    const pt = interpolatePointAtKm(routePoints, km);
    const marker = formatDistance(km, useMiles);
    const title = isFinish
      ? `Finish Chute Approach (${marker})`
      : Math.abs(km - totalDistanceKm / 2.0) < 1.5
        ? `Halfway Boost (${marker})`
        : `${marker} Course Checkpoint`;

    spots.push({
      name: title,
      distanceKm: km,
      latitude: pt.lat,
      longitude: pt.lng,
      crowdNote: isFinish
        ? 'Final stretch before the finish line — stake a rail spot early.'
        : 'Spaced course checkpoint to spread out cheer coverage.',
      transitTip: 'Check nearest cross-street parking or transit stop before race morning.',
      priorityScore: isFinish ? 1.35 : 1.05,
    });
  }

  return spots;
}

export function rankSuggestions(args: {
  candidates: CandidateSpot[];
  existingSpots: Pick<ViewingSpot, 'id' | 'name' | 'distanceKm' | 'latitude' | 'longitude' | 'spotType'>[];
  skippedSpotIds: ReadonlySet<string>;
  waveStartEpochMillis: number;
  projectedPaceSecPerKm: number;
  travelMode: TravelMode;
  trafficLevel: TrafficLevel;
  arrivalBufferMinutes: number;
  latestSplit?: SplitCheckIn | null;
}): SuggestedSpotOption[] {
  const {
    candidates,
    existingSpots,
    skippedSpotIds,
    waveStartEpochMillis,
    projectedPaceSecPerKm,
    travelMode,
    trafficLevel,
    arrivalBufferMinutes,
    latestSplit = null,
  } = args;

  const existingCheerSpots = existingSpots.filter((s) => isCheerStop(s));
  const attendedCheerSpots = existingCheerSpots
    .filter((s) => !s.id.trim() || !skippedSpotIds.has(s.id))
    .sort((a, b) => a.distanceKm - b.distanceKm);

  const etaEpochForKm = (km: number): number => {
    if (latestSplit && km > latestSplit.distanceKm) {
      const baseEpoch =
        latestSplit.observedAtEpochMillis > 0
          ? latestSplit.observedAtEpochMillis
          : waveStartEpochMillis + latestSplit.elapsedSeconds * 1000;
      return baseEpoch + Math.round((km - latestSplit.distanceKm) * projectedPaceSecPerKm) * 1000;
    }
    return waveStartEpochMillis + Math.round(km * projectedPaceSecPerKm) * 1000;
  };

  return candidates
    .map((candidate): SuggestedSpotOption => {
      const alreadyInPlan = existingCheerSpots.some(
        (existing) =>
          existing.name.toLowerCase() === candidate.name.toLowerCase() ||
          Math.abs(existing.distanceKm - candidate.distanceKm) < 0.45,
      );

      const candidateEta = etaEpochForKm(candidate.distanceKm);
      const prevSpot =
        [...attendedCheerSpots]
          .reverse()
          .find((s) => s.distanceKm < candidate.distanceKm - 0.15) ?? null;
      const nextSpot =
        attendedCheerSpots.find((s) => s.distanceKm > candidate.distanceKm + 0.15) ?? null;

      const inTransfer = prevSpot
        ? estimateTransfer(
            prevSpot.latitude,
            prevSpot.longitude,
            candidate.latitude,
            candidate.longitude,
            travelMode,
            trafficLevel,
          )
        : null;
      const outTransfer = nextSpot
        ? estimateTransfer(
            candidate.latitude,
            candidate.longitude,
            nextSpot.latitude,
            nextSpot.longitude,
            travelMode,
            trafficLevel,
          )
        : null;

      const inMargin =
        prevSpot && inTransfer
          ? Math.round((candidateEta - etaEpochForKm(prevSpot.distanceKm)) / 60_000) -
            inTransfer.totalMinutes
          : null;
      const outMargin =
        nextSpot && outTransfer
          ? Math.round((etaEpochForKm(nextSpot.distanceKm) - candidateEta) / 60_000) -
            outTransfer.totalMinutes
          : null;

      let limitingMargin: number;
      if (inMargin !== null && outMargin !== null) {
        limitingMargin = Math.min(inMargin, outMargin);
      } else if (inMargin !== null) {
        limitingMargin = inMargin;
      } else if (outMargin !== null) {
        limitingMargin = outMargin;
      } else {
        limitingMargin = arrivalBufferMinutes + 15;
      }

      const primaryTransferMins = inTransfer?.totalMinutes ?? outTransfer?.totalMinutes ?? 0;
      const difficulty: SpotDifficulty =
        limitingMargin >= arrivalBufferMinutes
          ? 'EASY'
          : limitingMargin >= 4
            ? 'TIGHT'
            : 'STRETCH';

      let reasonText: string;
      if (prevSpot === null && nextSpot === null) {
        reasonText = 'Great starting cheer station';
      } else if (difficulty === 'EASY' && inTransfer && prevSpot) {
        reasonText = `${inTransfer.totalMinutes}m from ${prevSpot.name} · +${limitingMargin}m margin`;
      } else if (difficulty === 'EASY' && outTransfer && nextSpot) {
        reasonText = `${outTransfer.totalMinutes}m to ${nextSpot.name} · +${limitingMargin}m margin`;
      } else if (
        difficulty === 'TIGHT' &&
        inMargin !== null &&
        (outMargin === null || inMargin <= outMargin)
      ) {
        reasonText = `Tight from ${prevSpot?.name} (${inTransfer?.totalMinutes}m move · +${inMargin}m margin)`;
      } else if (difficulty === 'TIGHT') {
        reasonText = `Tight before ${nextSpot?.name} (${outTransfer?.totalMinutes}m move · +${outMargin}m margin)`;
      } else if (inMargin !== null && (outMargin === null || inMargin <= outMargin)) {
        reasonText = `Overlap with ${prevSpot?.name} — skip it or split your squad`;
      } else {
        reasonText = `Tight before ${nextSpot?.name} — split your squad to cover both`;
      }

      return {
        candidate,
        difficulty,
        runnerEtaEpochMillis: candidateEta,
        estimatedTransferMinutes: primaryTransferMins,
        limitingMarginMinutes: limitingMargin,
        reasonText,
        alreadyInPlan,
      };
    })
    .sort((a, b) => {
      if (a.alreadyInPlan !== b.alreadyInPlan) return a.alreadyInPlan ? 1 : -1;
      const diffDelta = SPOT_DIFFICULTY_ORDER[a.difficulty] - SPOT_DIFFICULTY_ORDER[b.difficulty];
      if (diffDelta !== 0) return diffDelta;
      if (b.limitingMarginMinutes !== a.limitingMarginMinutes) {
        return b.limitingMarginMinutes - a.limitingMarginMinutes;
      }
      return a.candidate.distanceKm - b.candidate.distanceKm;
    });
}
