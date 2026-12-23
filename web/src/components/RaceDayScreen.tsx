import React, { useEffect, useMemo, useState } from 'react';
import {
  AlertTriangle,
  ArrowDown,
  ArrowLeft,
  ArrowUp,
  ArrowUpDown,
  Car,
  Check,
  CheckCircle2,
  Clock,
  CloudOff,
  Coffee,
  Compass,
  Edit3,
  Eye,
  EyeOff,
  Flag,
  ListChecks,
  Map as MapIcon,
  MapPin,
  Navigation,
  Play,
  Plus,
  RefreshCw,
  RotateCcw,
  Share2,
  Sliders,
  Timer,
  Trash2,
  Trees,
  Undo2,
  UserMinus,
  Users,
  Utensils,
} from 'lucide-react';
import { User } from 'firebase/auth';
import { geocodeSingleAddress, resolveCourseRegionHint } from '../data/addressGeocoder';
import {
  PendingSplit,
  pendingSplitToCheckIn,
} from '../data/pendingSplitQueue';
import {
  BREAK_CATEGORIES,
  BreakCategory,
  CREW_STATUS_LABELS,
  CheerPlan,
  ComputedSpotSchedule,
  CrewMember,
  CrewStatus,
  FEASIBILITY_LABELS,
  RACE_STATUS_LABELS,
  RoutePoint,
  SplitCheckIn,
  SpotType,
  TRAFFIC_LEVELS,
  TRAVEL_MODES,
  TrafficLevel,
  TravelMode,
  ViewingSpot,
  isCheerStop,
  isCrewCheckedInAt,
  isSpotUncovered,
} from '../domain/models';
import {
  buildMapsNavigationUrl,
  formatClockTime,
  formatDistance,
  formatDistanceValue,
  formatDurationHms,
  formatPace,
  formatPaceDelta,
} from '../domain/formatters';
import { countStalePins, snapPointToRoute } from '../domain/addressImport';
import {
  computeSchedule,
  finishedSeconds,
  manualObservationMillis,
  computeTelemetry,
  interpolatePointAtKm,
  mergeOptimizedCheerStops,
  mergeRaceSplits,
  optimizeSpots,
} from '../domain/paceEngine';
import {
  findPresetCourseById,
  resolvePlanRoutePoints,
  resolveSpotNavigationAddress,
} from '../domain/presetCourses';
import { courseCandidatesForPlan, rankSuggestions } from '../domain/suggestedSpotRanker';
import { MilepostRepository } from '../firebase/repository';
import { AddStopModal, AddStopTab, EditBreakTimeModal } from './AddStopModal';
import { NextStopCard } from './NextStopCard';
import { CourseMap } from './CourseMap';
import {
  EditPlanDetailsModal,
  LogSplitModal,
  ReoptimizeModal,
  ShareItineraryModal,
} from './RaceDayModals';

type CommandTab = 'itinerary' | 'map' | 'crew';

interface RaceDayScreenProps {
  user: User;
  planId: string;
  repo: MilepostRepository;
  isOnline: boolean;
  pendingSplits: PendingSplit[];
  storageFailed: boolean;
  onRetryStorage: () => void;
  onQueueSplit: (args: {
    planId: string;
    distanceKm: number;
    elapsedSeconds: number;
    note: string;
    observedAtEpochMillis: number;
  }) => Promise<boolean>;
  onRemovePendingSplit: (splitId: string) => void;
  onReconcileSplits: (planId: string, confirmedIds: Set<string>) => void;
  onSyncNow: () => Promise<void>;
  onBack: () => void;
}

export const RaceDayScreen: React.FC<RaceDayScreenProps> = ({
  user,
  planId,
  repo,
  isOnline,
  pendingSplits,
  storageFailed,
  onRetryStorage,
  onQueueSplit,
  onRemovePendingSplit,
  onReconcileSplits,
  onSyncNow,
  onBack,
}) => {
  const [plan, setPlan] = useState<CheerPlan | null>(null);
  const [cacheMiss, setCacheMiss] = useState(false);
  const [planMissing, setPlanMissing] = useState(false);
  const [spots, setSpots] = useState<ViewingSpot[]>([]);
  const [serverSplits, setServerSplits] = useState<SplitCheckIn[]>([]);
  const [crew, setCrew] = useState<CrewMember[]>([]);
  const [retry, setRetry] = useState(0);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [bannerMsg, setBannerMsg] = useState<string | null>(null);

  const [activeTab, setActiveTab] = useState<CommandTab>('itinerary');
  const [selectedSpotId, setSelectedSpotId] = useState<string | null>(null);
  const [nowMillis, setNowMillis] = useState(() => Date.now());
  const [previewActive, setPreviewActive] = useState(false);
  const [previewSeconds, setPreviewSeconds] = useState(0);
  const [syncingNow, setSyncingNow] = useState(false);

  // Modals
  const [logSplitOpen, setLogSplitOpen] = useState(false);
  const [addSpotPin, setAddSpotPin] = useState<RoutePoint | null>(null);
  const [addStopInitialTab, setAddStopInitialTab] = useState<AddStopTab>('suggested');
  const [addStopInitialSpotType, setAddStopInitialSpotType] = useState<SpotType>('CHEER');
  const [addSpotOpen, setAddSpotOpen] = useState(false);
  const [editingBreakItem, setEditingBreakItem] = useState<ComputedSpotSchedule | null>(null);
  const [reoptOpen, setReoptOpen] = useState(false);
  const [editOpen, setEditOpen] = useState(false);
  const [shareOpen, setShareOpen] = useState(false);
  const [isReordering, setIsReordering] = useState(false);
  const [reorderingBusy, setReorderingBusy] = useState(false);

  // Crew status form
  const myMember = useMemo(() => crew.find((c) => c.id === user.uid) ?? null, [crew, user.uid]);
  const mySkippedIds = useMemo(
    () => new Set(myMember?.skippedSpotIds ?? []),
    [myMember],
  );
  // Untouched fields follow live snapshots. Only local edits override them.
  const [draft, setDraft] = useState<Partial<Pick<CrewMember, 'status' | 'assignedSpotId' | 'statusNote'>>>({});
  const myStatusDraft = draft.status ?? myMember?.status ?? 'PLANNING';
  const mySpotDraft = draft.assignedSpotId ?? myMember?.assignedSpotId ?? '';
  const myNoteDraft = draft.statusNote ?? myMember?.statusNote ?? '';
  const [savingStatus, setSavingStatus] = useState(false);

  // Firestore real-time subscriptions
  useEffect(() => {
    setPlanMissing(false);
    setCacheMiss(false);
    setLoadError(null);
    const unsubs = [
      repo.subscribePlan(
        planId,
        (nextPlan, fromCache) => {
          if (!nextPlan) {
            if (fromCache) {
              setCacheMiss(true);
              return;
            }
            setPlanMissing(true);
            setPlan(null);
          } else {
            setPlanMissing(false);
            setCacheMiss(false);
            setPlan(nextPlan);
          }
        },
        (err) => setLoadError(err.message),
      ),
      repo.subscribeSpots(planId, setSpots, (err) => setLoadError(err.message)),
      repo.subscribeSplits(
        planId,
        (nextSplits) => {
          setServerSplits(nextSplits);
          onReconcileSplits(planId, new Set(nextSplits.map((s) => s.id)));
        },
        (err) => setLoadError(err.message),
      ),
      repo.subscribeCrew(planId, setCrew, (err) => setLoadError(err.message)),
    ];
    return () => unsubs.forEach((u) => u());
  }, [onReconcileSplits, planId, repo, retry]);

  const planPendingSplits = useMemo(
    () => pendingSplits.filter((p) => p.planId === planId && p.userId === user.uid),
    [pendingSplits, planId, user.uid],
  );

  const waitingSplits = useMemo(
    () => planPendingSplits.filter((p) => p.state === 'WAITING'),
    [planPendingSplits],
  );

  const rejectedSplits = useMemo(
    () => planPendingSplits.filter((p) => p.state === 'REJECTED'),
    [planPendingSplits],
  );

  const mergedSplits = useMemo(() => {
    const queuedCheckIns = planPendingSplits
      .filter((p) => p.state !== 'REJECTED')
      .map(pendingSplitToCheckIn);
    return mergeRaceSplits(serverSplits, queuedCheckIns);
  }, [planPendingSplits, serverSplits]);

  const routePoints = useMemo(() => (plan ? resolvePlanRoutePoints(plan) : []), [plan]);

  const provisionalStart = useMemo(() => {
    if (plan?.raceStatus !== 'PLANNED') return null;
    const first = planPendingSplits.filter(s => s.state !== 'REJECTED')
      .sort((a, b) => a.observedAtEpochMillis - b.observedAtEpochMillis)[0];
    return first ? Math.max(1, first.observedAtEpochMillis - first.elapsedSeconds * 1000) : null;
  }, [plan?.raceStatus, planPendingSplits]);

  const projectionPlan = useMemo(() => plan && provisionalStart !== null
    ? { ...plan, waveStartEpochMillis: provisionalStart } : plan, [plan, provisionalStart]);

  useEffect(() => {
    if (previewActive || (plan?.raceStatus !== 'LIVE' && provisionalStart === null)) return;
    const tick = () => setNowMillis(Date.now());
    tick();
    const timer = window.setInterval(tick, 1000);
    return () => window.clearInterval(timer);
  }, [plan?.raceStatus, previewActive, provisionalStart]);

  const effectiveElapsedSeconds = useMemo(() => {
    if (!plan) return 0;
    if (previewActive) return previewSeconds;
    if (plan.raceStatus === 'FINISHED') {
      return finishedSeconds(plan.totalDistanceKm, serverSplits) ?? 0;
    }
    if (plan.raceStatus === 'PLANNED' && provisionalStart === null) return 0;
    return Math.max(0, Math.trunc((nowMillis - (provisionalStart ?? plan.waveStartEpochMillis)) / 1000));
  }, [nowMillis, plan, previewActive, previewSeconds, serverSplits, provisionalStart]);

  const schedule = useMemo(() => {
    if (!projectionPlan) return [];
    return computeSchedule(projectionPlan, spots, mergedSplits, effectiveElapsedSeconds, mySkippedIds, crew);
  }, [crew, effectiveElapsedSeconds, mergedSplits, mySkippedIds, projectionPlan, spots]);

  useEffect(() => {
    if (!plan || plan.raceStatus === 'FINISHED' || schedule.length < 2) {
      setIsReordering(false);
    }
  }, [plan, schedule.length]);

  const telemetry = useMemo(() => {
    if (!projectionPlan) return null;
    return computeTelemetry(
      projectionPlan,
      schedule,
      mergedSplits,
      routePoints,
      effectiveElapsedSeconds,
      previewActive,
    );
  }, [effectiveElapsedSeconds, mergedSplits, projectionPlan, previewActive, routePoints, schedule]);

  const candidates = useMemo(() => plan
    ? courseCandidatesForPlan(plan.presetCourseId, routePoints, plan.totalDistanceKm, plan.useMiles)
    : [], [plan, routePoints]);
  const projectedPace = telemetry?.projectedPaceSecPerKm;
  const latestSplit = telemetry?.latestSplit ?? null;
  const suggestedSpots = useMemo(() => {
    if (!projectionPlan || projectedPace === undefined) return [];
    return rankSuggestions({
      candidates,
      existingSpots: spots,
      skippedSpotIds: mySkippedIds,
      waveStartEpochMillis: projectionPlan.waveStartEpochMillis,
      projectedPaceSecPerKm: projectedPace,
      travelMode: projectionPlan.travelMode,
      trafficLevel: projectionPlan.trafficLevel,
      arrivalBufferMinutes: projectionPlan.arrivalBufferMinutes,
      latestSplit,
    });
  }, [mySkippedIds, projectionPlan, candidates, spots, projectedPace, latestSplit]);

  const isOrganizer = plan?.ownerId === user.uid;
  const presetCourse = useMemo(
    () => (plan ? findPresetCourseById(plan.presetCourseId) : null),
    [plan],
  );

  const showToast = (msg: string) => {
    setBannerMsg(msg);
    window.setTimeout(() => {
      setBannerMsg((prev) => (prev === msg ? null : prev));
    }, 3600);
  };

  const hasSyncableStops = useMemo(
    () => schedule.some((item) => !item.isBreakStop),
    [schedule],
  );

  const stalePinCount = useMemo(
    () => countStalePins(spots, routePoints),
    [spots, routePoints],
  );

  if (planMissing) {
    return (
      <div className="safe-top safe-bottom flex min-h-full flex-col items-center justify-center px-5 text-center">
        <h2 className="font-display text-2xl font-bold text-[var(--foreground)]">
          Plan no longer available
        </h2>
        <p className="mt-2 max-w-sm text-sm text-[var(--muted)]">
          This cheer plan may have been deleted by the organizer or you were removed from the crew.
        </p>
        <button
          type="button"
          onClick={onBack}
          className="mt-5 inline-flex min-h-[48px] items-center gap-2 rounded-2xl bg-[var(--primary)] px-6 text-sm font-semibold text-white"
        >
          <ArrowLeft className="h-4 w-4" />
          Back to Plans
        </button>
      </div>
    );
  }

  const retryButton = (
    <button type="button" className="ml-3 min-h-11 underline" onClick={() => setRetry(n => n + 1)}>
      Retry
    </button>
  );
  if (!plan && (loadError || (cacheMiss && !isOnline))) {
    return (
      <main className="mx-auto max-w-md p-6 text-center">
        <h2 className="font-display text-xl">Could not load this plan</h2>
        <p role="alert">{loadError || 'This plan is not cached. Reconnect and retry.'}</p>
        <button type="button" onClick={onBack} className="min-h-11 underline">Back to Plans</button>
        {retryButton}
      </main>
    );
  }

  if (!plan || !telemetry) {
    return (
      <div className="safe-top safe-bottom flex min-h-full items-center justify-center p-6">
        <div className="text-center">
          <div className="mx-auto h-8 w-8 animate-spin rounded-full border-3 border-[var(--primary)] border-t-transparent" />
          <p className="mt-3 text-sm text-[var(--muted)]">Loading race-day command center…</p>
        </div>
      </div>
    );
  }

  const maxScrubSeconds = Math.max(
    14400,
    Math.round(plan.totalDistanceKm * plan.targetPaceSecPerKm * 1.35),
  );

  const handleStartGun = async () => {
    if (previewActive) return;
    try {
      await repo.updateRaceStatus(plan.id, 'LIVE', Date.now());
      setPreviewActive(false);
      showToast('Race clock started live!');
    } catch (err) {
      showToast((err as Error)?.message || 'Could not start race clock.');
    }
  };

  const handleFinishRace = async () => {
    if (previewActive) return;
    try {
      await repo.updateRaceStatus(plan.id, 'FINISHED');
      showToast('Race marked as finished!');
    } catch (err) {
      showToast((err as Error)?.message || 'Could not finish race.');
    }
  };

  const handleReopenRace = async () => {
    if (previewActive) return;
    try {
      await repo.updateRaceStatus(plan.id, 'LIVE');
      showToast('Race reopened — live clock resumed.');
    } catch (err) {
      showToast((err as Error)?.message || 'Could not reopen race.');
    }
  };

  const handleJustPassedSpot = async (item: ComputedSpotSchedule) => {
    if (previewActive) return;
    const observedAt = Date.now();
    const elapsed =
      plan.raceStatus === 'PLANNED' && provisionalStart === null
        ? Math.max(1, Math.round(item.spot.distanceKm * telemetry.projectedPaceSecPerKm))
        : Math.max(1, Math.trunc((observedAt - (provisionalStart ?? plan.waveStartEpochMillis)) / 1000));
    const persisted = await onQueueSplit({
      planId: plan.id,
      distanceKm: item.spot.distanceKm,
      elapsedSeconds: elapsed,
      note: `Passed ${item.spot.name}`,
      observedAtEpochMillis: observedAt,
    });
    if (!persisted) return;
    showToast(
      isOnline
        ? `Logged split at ${item.spot.name} — ETAs updated!`
        : `Saved split at ${item.spot.name} locally — ETAs updated!`,
    );
  };

  const findSpotSplitByMe = (spot: ViewingSpot): SplitCheckIn | null => {
    return (
      mergedSplits.find(
        (s) =>
          Math.abs(s.distanceKm - spot.distanceKm) < 0.25 &&
          (s.recordedByUid === user.uid || isOrganizer),
      ) ?? null
    );
  };

  const handleUndoSplit = async (split: SplitCheckIn) => {
    const pendingMatch = planPendingSplits.find((p) => p.id === split.id);
    if (pendingMatch && pendingMatch.state === 'WAITING') {
      onRemovePendingSplit(split.id);
      showToast('Removed unsent split.');
      return;
    }
    try {
      await repo.deleteSplitCheckIn(plan.id, split.id);
      onRemovePendingSplit(split.id);
      showToast('Split check-in removed.');
    } catch (err) {
      showToast((err as Error)?.message || 'Could not delete split.');
    }
  };

  const handleCheckInToggle = async (spot: ViewingSpot) => {
    if (previewActive || plan.raceStatus === 'FINISHED') return;
    const alreadyHere = myMember ? isCrewCheckedInAt(myMember, spot.id) : false;
    try {
      if (alreadyHere) {
        await repo.undoSpotCheckIn(plan.id, spot.id);
        showToast(`Checked out of ${spot.name}.`);
      } else {
        await repo.updateMyCrewStatus({
          planId: plan.id,
          assignedSpotId: spot.id,
          status: 'AT_SPOT',
          statusNote: `At ${spot.name}`,
          isOrganizer,
        });
        showToast(`Checked in at ${spot.name}!`);
      }
    } catch (err) {
      showToast((err as Error)?.message || 'Could not update check-in status.');
    }
  };

  const handleSaveMyCrewStatus = async (e: React.FormEvent) => {
    e.preventDefault();
    setSavingStatus(true);
    try {
      await repo.updateMyCrewStatus({
        planId: plan.id,
        assignedSpotId: mySpotDraft,
        status: myStatusDraft,
        statusNote: myNoteDraft,
        isOrganizer,
      });
      setDraft(current => current === draft ? {} : current);
      showToast('Crew status updated.');
    } catch (err) {
      showToast((err as Error)?.message || 'Could not update crew status.');
    } finally {
      setSavingStatus(false);
    }
  };

  const handleToggleSkipSpot = async (item: ComputedSpotSchedule) => {
    if (previewActive || plan.raceStatus === 'FINISHED') return;
    const nextSkip = !item.isSkippedByMe;
    try {
      await repo.toggleSkipSpot(plan.id, item.spot.id, nextSkip, isOrganizer);
      showToast(
        nextSkip
          ? `Skipped "${item.spot.name}" — your personal route updated.`
          : `Rejoined "${item.spot.name}".`,
      );
    } catch (err) {
      showToast((err as Error)?.message || 'Could not update skip status.');
    }
  };

  const handleSaveReoptimize = async (args: {
    travelMode: TravelMode;
    trafficLevel: TrafficLevel;
    arrivalBufferMinutes: number;
    regenerateSpots: boolean;
  }) => {
    await repo.updatePlanTransitAndTraffic(
      plan.id,
      args.travelMode,
      args.trafficLevel,
      args.arrivalBufferMinutes,
    );
    if (args.regenerateSpots && presetCourse) {
      const optimized = optimizeSpots(
        presetCourse.candidateSpots,
        telemetry.projectedPaceSecPerKm,
        args.travelMode,
        args.trafficLevel,
        args.arrivalBufferMinutes,
        5,
        routePoints,
      );
      if (optimized.length === 0) {
        showToast('Transit & crowd settings updated. No new cheer stations were found.');
        return;
      }
      const cheerIdsToReplace = spots.filter(isCheerStop).map((spot) => spot.id);
      const itinerary = mergeOptimizedCheerStops(orderedExistingSpots, optimized);
      await repo.saveItineraryStops(plan.id, itinerary, cheerIdsToReplace);
      showToast('Cheer stations re-optimized (parking & break stops preserved)!');
    } else {
      showToast('Transit & crowd settings updated.');
    }
  };

  const handleManualSync = async () => {
    setSyncingNow(true);
    try {
      await onSyncNow();
    } finally {
      setSyncingNow(false);
    }
  };

  const orderedExistingSpots = schedule.map((s) => s.spot);

  const autoInsertIndexForDistance = (distanceKm: number): number => {
    const idx = orderedExistingSpots.findIndex((s) => s.distanceKm > distanceKm);
    return idx < 0 ? orderedExistingSpots.length : idx;
  };

  const handleMoveSpot = async (spotId: string, delta: number) => {
    if (reorderingBusy || plan.raceStatus === 'FINISHED') return;
    const currentIndex = orderedExistingSpots.findIndex((s) => s.id === spotId);
    const targetIndex = currentIndex + delta;
    if (currentIndex < 0 || targetIndex < 0 || targetIndex >= orderedExistingSpots.length) {
      return;
    }
    const next = [...orderedExistingSpots];
    const [moved] = next.splice(currentIndex, 1);
    next.splice(targetIndex, 0, moved);
    setReorderingBusy(true);
    try {
      await repo.reorderSpots(plan.id, next);
    } catch (err) {
      showToast((err as Error)?.message || 'Could not reorder stops.');
    } finally {
      setReorderingBusy(false);
    }
  };

  const handleResetOrderByMile = async () => {
    if (reorderingBusy || plan.raceStatus === 'FINISHED' || orderedExistingSpots.length < 2) {
      return;
    }
    const sorted = [...orderedExistingSpots].sort(
      (a, b) => a.distanceKm - b.distanceKm || a.orderIndex - b.orderIndex,
    );
    setReorderingBusy(true);
    try {
      await repo.reorderSpots(plan.id, sorted);
      showToast(`Sorted stops by course ${plan.useMiles ? 'mile' : 'km'}.`);
    } catch (err) {
      showToast((err as Error)?.message || 'Could not sort stops.');
    } finally {
      setReorderingBusy(false);
    }
  };

  const handleRefreshAddressPins = async () => {
    if (reorderingBusy || plan.raceStatus === 'FINISHED') return;
    const targets = schedule.filter((item) => !item.isBreakStop);
    if (targets.length === 0) return;

    setReorderingBusy(true);
    try {
      const addressRegex = /^\d+[a-zA-Z]?\s+/;
      const needsGeocode = targets.some(
        (item) => (item.spot.address ?? '').trim().length > 0 || addressRegex.test(item.spot.name.trim()),
      );
      const regionHint = needsGeocode
        ? await resolveCourseRegionHint(plan.presetCourseId, routePoints)
        : '';
      const maxKm = Math.max(1, plan.totalDistanceKm);
      const updates: Array<{
        spotId: string;
        latitude: number;
        longitude: number;
        distanceKm: number;
        address: string;
      }> = [];

      for (const item of targets) {
        const spot = item.spot;
        const hasLeadingHouseNum = addressRegex.test(spot.name.trim());
        const isAddressStop = (spot.address ?? '').trim().length > 0 || hasLeadingHouseNum;

        if (isAddressStop) {
          const query = hasLeadingHouseNum ? spot.name.trim() : (spot.address ?? '').trim();
          const res = await geocodeSingleAddress({
            rawInput: query,
            routePoints,
            regionHint,
            bypassCache: true,
          });
          if (res.ok && !res.match.isFarFromCourse) {
            updates.push({
              spotId: spot.id,
              latitude: res.match.latitude,
              longitude: res.match.longitude,
              distanceKm: Math.min(maxKm, Math.max(0.05, res.match.snappedDistanceKm)),
              address: res.match.displayAddress,
            });
          } else {
            const snap = snapPointToRoute(spot.latitude, spot.longitude, routePoints);
            if (!snap.isFarFromCourse) {
              updates.push({
                spotId: spot.id,
                latitude: spot.latitude,
                longitude: spot.longitude,
                distanceKm: Math.min(maxKm, Math.max(0.05, snap.snappedDistanceKm)),
                address: spot.address ?? '',
              });
            }
          }
        } else if (item.isParkingStop) {
          const snap = snapPointToRoute(spot.latitude, spot.longitude, routePoints);
          if (!snap.isFarFromCourse) {
            updates.push({
              spotId: spot.id,
              latitude: spot.latitude,
              longitude: spot.longitude,
              distanceKm: Math.min(maxKm, Math.max(0.05, snap.snappedDistanceKm)),
              address: spot.address ?? '',
            });
          }
        } else if (routePoints.length >= 2) {
          const safeKm = Math.min(maxKm, Math.max(0.05, spot.distanceKm));
          const pt = interpolatePointAtKm(routePoints, safeKm);
          updates.push({
            spotId: spot.id,
            latitude: pt.lat,
            longitude: pt.lng,
            distanceKm: safeKm,
            address: '',
          });
        }
      }

      if (updates.length === 0) {
        showToast('Could not refresh pin locations right now. Check connection.');
      } else {
        await repo.updateSpotLocationsBatch(plan.id, updates);
        showToast(
          `Re-synced ${updates.length} stop pin${updates.length === 1 ? '' : 's'} to the updated course streets.`,
        );
      }
    } catch (err) {
      showToast((err as Error)?.message || 'Could not refresh pin locations.');
    } finally {
      setReorderingBusy(false);
    }
  };

  const selectedSchedule = schedule.find((s) => s.spot.id === selectedSpotId) ?? null;

  /* ── Shared Telemetry Card ── */
  const finished = plan.raceStatus === 'FINISHED' && !previewActive;
  const result = finished ? finishedSeconds(plan.totalDistanceKm, serverSplits) : null;
  const lastConfirmed = finished
    ? [...serverSplits].sort((a, b) => b.elapsedSeconds - a.elapsedSeconds)[0]
    : null;
  const telemetryCard = finished ? (
    <section className="rounded-3xl border border-[var(--border)] bg-[var(--surface)] p-5">
      <h2 className="font-semibold">Race finished</h2>
      <p className="mt-1 text-xl font-bold">
        {result === null ? 'Finish time unknown' : 'Finish sighting · ' + formatDurationHms(result)}
      </p>
      {result === null && lastConfirmed && (
        <p className="mt-1 text-sm">
          Last sighting · {formatDistance(lastConfirmed.distanceKm, plan.useMiles)} · {formatDurationHms(lastConfirmed.elapsedSeconds)}
        </p>
      )}
      <button type="button" onClick={handleReopenRace}
        className="mt-3 inline-flex min-h-[44px] items-center gap-2 rounded-xl border border-[var(--primary)] px-4 text-sm font-semibold text-[var(--primary)]">
        <RotateCcw className="h-4 w-4" /> Reopen Race
      </button>
    </section>
  ) : (
    <section className="rounded-3xl border border-[var(--border)] bg-[var(--surface)] p-4 shadow-xs sm:p-5">
      <NextStopCard
        key={[plan.id, telemetry.nextSpot?.spot.id, myMember?.assignedSpotId, myMember?.status, previewActive].join('/')}
        plan={plan}
        schedule={schedule}
        telemetry={telemetry}
        now={previewActive ? (provisionalStart ?? plan.waveStartEpochMillis) + previewSeconds * 1000
          : plan.raceStatus === 'LIVE' || provisionalStart !== null ? nowMillis : null}
        member={myMember}
        confirmed={serverSplits}
        onCheckIn={item => void handleCheckInToggle(item.spot)}
        onSkip={item => void handleToggleSkipSpot(item)}
      />
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <div className="flex items-center gap-2">
            <span
              className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-0.5 text-[11px] font-bold uppercase ${
                previewActive
                  ? 'bg-[var(--accent-container)] text-[var(--on-accent-container)]'
                  : plan.raceStatus === 'LIVE'
                    ? 'bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                    : plan.raceStatus === 'FINISHED'
                      ? 'bg-[var(--secondary-container)] text-[var(--on-secondary-container)]'
                      : 'bg-[var(--surface-variant)] text-[var(--muted)]'
              }`}
            >
              {previewActive ? 'Dry-Run Rehearsal' : RACE_STATUS_LABELS[plan.raceStatus]}
            </span>
            <span className="font-mono-num text-xs font-semibold text-[var(--muted)]">
              {formatDistance(telemetry.estimatedDistanceKm, plan.useMiles)} /{' '}
              {formatDistance(plan.totalDistanceKm, plan.useMiles)}
            </span>
          </div>

          <div className="font-mono-num mt-1.5 text-3xl font-bold tracking-tight text-[var(--foreground)] sm:text-4xl">
            {formatDurationHms(telemetry.effectiveElapsedSeconds)}
            {(plan.startTimeSetBySplit || provisionalStart !== null) && (
              <div className="text-xs font-medium">{plan.startTimeCorrected ? 'Start corrected by organizer' : 'Start inferred from first sighting'}</div>
            )}
          </div>
        </div>

        <div className="flex flex-col items-end gap-1">
          <div className="font-mono-num text-sm font-bold text-[var(--foreground)]">
            {formatPace(telemetry.projectedPaceSecPerKm, plan.useMiles)}
          </div>
          <span
            className={`font-mono-num rounded-full px-2 py-0.5 text-[11px] font-semibold ${
              Math.abs(telemetry.paceDeltaSecPerKm) < 2
                ? 'bg-[var(--secondary-container)] text-[var(--on-secondary-container)]'
                : telemetry.paceDeltaSecPerKm < 0
                  ? 'bg-[var(--secondary-container)] text-[var(--on-secondary-container)]'
                  : 'bg-[var(--accent-container)] text-[var(--on-accent-container)]'
            }`}
          >
            {formatPaceDelta(telemetry.paceDeltaSecPerKm, plan.useMiles)}
          </span>
          <span className="text-[11px] text-[var(--muted)]">
            Est. Finish {formatDurationHms(telemetry.projectedFinishSeconds)}
          </span>
        </div>
      </div>

      {/* Only the timeline and map are interactive during rehearsal. */}
      {!previewActive && <div className="mt-4 flex flex-wrap gap-2">
        <button
          type="button"
          disabled={plan.raceStatus === 'FINISHED'}
          onClick={() => setLogSplitOpen(true)}
          className="disabled:opacity-50 inline-flex min-h-[42px] flex-1 items-center justify-center gap-1.5 rounded-xl bg-[var(--primary)] px-3.5 py-2 text-xs font-semibold text-white hover:bg-[var(--primary-dark)] sm:text-sm"
        >
          <Timer className="h-4 w-4" />
          Log Split
        </button>

        {plan.raceStatus === 'PLANNED' ? (
          <button
            type="button"
            onClick={handleStartGun}
            className="inline-flex min-h-[42px] items-center justify-center gap-1.5 rounded-xl bg-[var(--secondary)] px-3.5 py-2 text-xs font-semibold text-white hover:opacity-90 sm:text-sm"
          >
            <Play className="h-4 w-4" />
            Start Gun
          </button>
        ) : plan.raceStatus === 'LIVE' ? (
          <button
            type="button"
            onClick={handleFinishRace}
            className="inline-flex min-h-[42px] items-center justify-center gap-1.5 rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2 text-xs font-semibold text-[var(--foreground)] hover:bg-[var(--surface-variant)] sm:text-sm"
          >
            <Flag className="h-4 w-4" />
            Finish Race
          </button>
        ) : (
          null
        )}

        <button type="button" onClick={() => {
          setPreviewSeconds(effectiveElapsedSeconds);
          setPreviewActive(true);
        }} className="inline-flex min-h-[44px] items-center gap-1.5 rounded-xl border border-[var(--border)] px-3 text-xs font-semibold">
          <Compass className="h-4 w-4" /> Dry-Run
        </button>
      </div>}

      {/* Dry-Run Timeline Scrubber */}
      {previewActive ? (
        <div className="mt-3 rounded-2xl border border-[var(--accent)]/40 bg-[var(--accent-container)]/50 p-3">
          <div className="mb-1 flex items-center justify-between text-[11px] font-semibold text-[var(--on-accent-container)]">
            <span>Scrub Race Timeline</span>
            <span className="font-mono-num">{formatDurationHms(previewSeconds)}</span>
          </div>
          <input
            type="range"
            aria-label="Rehearsal elapsed time"
            min={0}
            max={maxScrubSeconds}
            step={60}
            value={previewSeconds}
            onChange={(e) => setPreviewSeconds(parseInt(e.target.value, 10))}
            className="w-full accent-[var(--accent)]"
          />
        </div>
      ) : null}
    </section>
  );

  /* ── Itinerary List Pane ── */
  // Keep rehearsal outside the live action tree, including dialogs and crew edits.
  if (previewActive) {
    return (
      <main className="safe-top safe-bottom mx-auto max-w-3xl space-y-4 p-4">
        <div className="flex items-center justify-between gap-3">
          <div>
            <h1 className="font-display text-xl font-bold">{plan.raceName}</h1>
            <p className="text-sm">Read-only rehearsal. Your crew won't see this preview.</p>
          </div>
          <button type="button" autoFocus onClick={() => setPreviewActive(false)}
            className="min-h-12 shrink-0 rounded-xl bg-[var(--primary)] px-4 font-semibold text-white">
            Exit Dry-Run
          </button>
        </div>
        {storageFailed && <p role="alert">Device storage unavailable. Exit rehearsal to retry before closing this tab.</p>}
        {telemetryCard}
        <CourseMap routePoints={routePoints} schedule={schedule} runnerPosition={telemetry.runnerPosition}
          useMiles={plan.useMiles} selectedSpotId={selectedSpotId} onSelectSpot={setSelectedSpotId}
          className="h-[38vh] min-h-[240px]" />
        <ol className="space-y-2">
          {schedule.map(item => (
            <li key={item.spot.id} className="rounded-xl bg-[var(--surface)] p-3">
              <strong>{item.spot.name}</strong>
              <p>{formatClockTime(item.runnerEtaEpochMillis)} · {item.isSkippedByMe ? 'Skipped' :
                item.passedByRunner ? 'Passed' : item.spot.id === telemetry.nextSpot?.spot.id ? 'Next stop' : 'Upcoming'}</p>
            </li>
          ))}
        </ol>
      </main>
    );
  }

  const itineraryPane = (
    <div className="space-y-3.5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-2 text-xs text-[var(--muted)]">
          <span className="rounded-lg bg-[var(--surface-variant)] px-2.5 py-1 font-semibold text-[var(--foreground)]">
            {TRAVEL_MODES[plan.travelMode].shortLabel}
          </span>
          <span className="rounded-lg bg-[var(--surface-variant)] px-2.5 py-1 font-semibold text-[var(--foreground)]">
            {TRAFFIC_LEVELS[plan.trafficLevel].label} Crowds
          </span>
          <span className="font-mono-num rounded-lg bg-[var(--surface-variant)] px-2.5 py-1 font-semibold text-[var(--foreground)]">
            {plan.arrivalBufferMinutes}m Buffer
          </span>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          {schedule.length >= 1 && plan.raceStatus !== 'FINISHED' ? (
            <button
              type="button"
              onClick={() => setIsReordering((v) => !v)}
              className={`inline-flex min-h-[38px] items-center gap-1 rounded-xl border px-3 text-xs font-semibold transition ${
                isReordering
                  ? 'border-[var(--secondary)] bg-[var(--secondary)] text-white'
                  : 'border-[var(--border)] bg-[var(--surface)] text-[var(--foreground)] hover:bg-[var(--surface-variant)]'
              }`}
            >
              {isReordering ? (
                <>
                  <Check className="h-3.5 w-3.5" />
                  Done
                </>
              ) : (
                <>
                  <ArrowUpDown className="h-3.5 w-3.5" />
                  Reorder
                </>
              )}
            </button>
          ) : null}
          <button
            type="button"
            onClick={() => setReoptOpen(true)}
            className="inline-flex min-h-[38px] items-center gap-1 rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3 text-xs font-semibold text-[var(--foreground)] hover:bg-[var(--surface-variant)]"
          >
            <Sliders className="h-3.5 w-3.5" />
            Optimize
          </button>
          <button
            type="button"
            onClick={() => {
              setAddSpotPin(null);
              setAddStopInitialTab('custom');
              setAddStopInitialSpotType('PARKING');
              setAddSpotOpen(true);
            }}
            className="inline-flex min-h-[38px] items-center gap-1 rounded-xl border border-[var(--parking)]/45 bg-[var(--parking-container)] px-3 text-xs font-semibold text-[var(--on-parking-container)]"
          >
            <Car className="h-3.5 w-3.5" />
            Parking
          </button>
          <button
            type="button"
            onClick={() => {
              setAddSpotPin(null);
              setAddStopInitialTab('break');
              setAddStopInitialSpotType('CHEER');
              setAddSpotOpen(true);
            }}
            className="inline-flex min-h-[38px] items-center gap-1 rounded-xl border border-[var(--accent)]/45 bg-[var(--accent-container)] px-3 text-xs font-semibold text-[var(--on-accent-container)]"
          >
            <Coffee className="h-3.5 w-3.5" />
            Break
          </button>
          <button
            type="button"
            onClick={() => {
              setAddSpotPin(null);
              setAddStopInitialTab('suggested');
              setAddStopInitialSpotType('CHEER');
              setAddSpotOpen(true);
            }}
            className="inline-flex min-h-[38px] items-center gap-1 rounded-xl border border-[var(--primary)]/40 bg-[var(--primary-container)] px-3 text-xs font-semibold text-[var(--on-primary-container)]"
          >
            <Plus className="h-3.5 w-3.5" />
            Add Spot
          </button>
        </div>
      </div>

      {isReordering && plan.raceStatus !== 'FINISHED' ? (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-[var(--secondary)]/40 bg-[var(--secondary-container)]/75 px-3.5 py-2.5 text-xs text-[var(--on-secondary-container)]">
          <div>
            <div className="editorial-kicker">Reorder Itinerary</div>
            <p className="text-[11px] opacity-90">
              Use the arrows on any stop card to move it up or down.
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              disabled={reorderingBusy}
              onClick={() => void handleResetOrderByMile()}
              className="min-h-[34px] rounded-xl border border-[var(--secondary)]/40 bg-[var(--surface)] px-3 text-xs font-semibold text-[var(--foreground)] hover:bg-[var(--surface-variant)] disabled:opacity-50"
            >
              Sort by {plan.useMiles ? 'Mile' : 'Km'}
            </button>
            {hasSyncableStops ? (
              <button
                type="button"
                disabled={reorderingBusy}
                onClick={() => void handleRefreshAddressPins()}
                className="min-h-[34px] rounded-xl border border-[var(--secondary)]/40 bg-[var(--surface)] px-3 text-xs font-semibold text-[var(--foreground)] hover:bg-[var(--surface-variant)] disabled:opacity-50"
              >
                {reorderingBusy ? 'Re-syncing…' : 'Re-sync Pins'}
              </button>
            ) : null}
            <button
              type="button"
              onClick={() => setIsReordering(false)}
              className="min-h-[34px] rounded-xl bg-[var(--secondary)] px-3 text-xs font-semibold text-white"
            >
              Done
            </button>
          </div>
        </div>
      ) : null}

      {stalePinCount > 0 && plan.raceStatus !== 'FINISHED' ? (
        <div className="flex flex-wrap items-center justify-between gap-2.5 rounded-2xl border border-[var(--primary)]/45 bg-[var(--primary-container)] px-4 py-3 text-[var(--on-primary-container)]">
          <div className="min-w-0 flex-1">
            <div className="editorial-kicker flex items-center gap-1.5">
              <AlertTriangle className="h-3.5 w-3.5" />
              Course Pins Out of Sync
            </div>
            <p className="mt-0.5 text-xs opacity-90">
              {stalePinCount} saved stop pin{stalePinCount === 1 ? '' : 's'} still use older coordinates
              from before the course update.
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              disabled={reorderingBusy}
              onClick={() => void handleRefreshAddressPins()}
              className="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl bg-[var(--primary)] px-3.5 text-xs font-semibold text-white disabled:opacity-50"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${reorderingBusy ? 'animate-spin' : ''}`} />
              {reorderingBusy ? 'Re-syncing…' : 'Re-sync Pins Now'}
            </button>
            {isOrganizer ? (
              <button
                type="button"
                onClick={() => setEditOpen(true)}
                className="min-h-[38px] rounded-xl border border-[var(--primary)]/40 bg-[var(--surface)] px-3 text-xs font-semibold text-[var(--foreground)] hover:bg-[var(--surface-variant)]"
              >
                Import GPX/KML
              </button>
            ) : null}
          </div>
        </div>
      ) : null}

      {schedule.length === 0 ? (
        <div className="rounded-2xl border border-dashed border-[var(--border)] bg-[var(--surface)] p-6 text-center text-sm text-[var(--muted)]">
          No viewing spots yet. Tap <strong>Add Spot</strong> or press-and-hold the course map to
          pin one.
        </div>
      ) : (
        <div className="space-y-3">
          {(() => {
            let cheerNumber = 0;
            return schedule.map((item, scheduleIdx) => {
              if (!item.isBreakStop && !item.isParkingStop) {
                cheerNumber += 1;
              }
              const displayCheerNum = cheerNumber;
              const amIHere = myMember ? isCrewCheckedInAt(myMember, item.spot.id) : false;
              const isSelected = selectedSpotId === item.spot.id;
              const { attendingMembers, checkedInMembers, skippingMembers } = item.crewCoverage;
              const uncovered = isCheerStop(item.spot) && isSpotUncovered(item.crewCoverage);

              const reorderBar =
                isReordering && plan.raceStatus !== 'FINISHED' ? (
                  <div
                    onClick={(e) => e.stopPropagation()}
                    className="mb-3 flex items-center justify-between gap-2 rounded-xl border border-[var(--secondary)]/35 bg-[var(--secondary-container)]/55 px-3 py-1.5"
                  >
                    <span className="editorial-kicker text-[var(--on-secondary-container)]">
                      Stop #{scheduleIdx + 1} of {schedule.length}
                    </span>
                    <div className="flex items-center gap-1.5">
                      <button
                        type="button"
                        aria-label={`Move ${item.spot.name} earlier`}
                        disabled={reorderingBusy || scheduleIdx === 0}
                        onClick={(e) => {
                          e.stopPropagation();
                          void handleMoveSpot(item.spot.id, -1);
                        }}
                        className="inline-flex min-h-[36px] min-w-[36px] items-center justify-center rounded-lg border border-[var(--border)] bg-[var(--surface)] text-[var(--foreground)] hover:border-[var(--primary)] disabled:opacity-35"
                      >
                        <ArrowUp className="h-4 w-4" />
                      </button>
                      <button
                        type="button"
                        aria-label={`Move ${item.spot.name} later`}
                        disabled={reorderingBusy || scheduleIdx === schedule.length - 1}
                        onClick={(e) => {
                          e.stopPropagation();
                          void handleMoveSpot(item.spot.id, 1);
                        }}
                        className="inline-flex min-h-[36px] min-w-[36px] items-center justify-center rounded-lg border border-[var(--border)] bg-[var(--surface)] text-[var(--foreground)] hover:border-[var(--primary)] disabled:opacity-35"
                      >
                        <ArrowDown className="h-4 w-4" />
                      </button>
                    </div>
                  </div>
                ) : null;

              const badgeClass =
                item.feasibility === 'COMFORTABLE'
                  ? 'bg-[var(--secondary-container)] text-[var(--on-secondary-container)]'
                  : item.feasibility === 'TIGHT'
                    ? 'bg-[var(--accent-container)] text-[var(--on-accent-container)]'
                    : 'bg-[var(--destructive-container)] text-[var(--on-destructive-container)]';

              const renderBreakIcon = (cat: BreakCategory | null) => {
                switch (cat) {
                  case 'FOOD':
                    return <Utensils className="h-4 w-4" />;
                  case 'REGROUP':
                    return <Users className="h-4 w-4" />;
                  case 'REST':
                    return <Trees className="h-4 w-4" />;
                  default:
                    return <Coffee className="h-4 w-4" />;
                }
              };

              /* ── Break Stop Card ── */
              if (item.isBreakStop) {
                const catCfg = BREAK_CATEGORIES[item.spot.breakCategory ?? 'COFFEE'];
                const arriveEpoch = item.breakArriveEpochMillis ?? item.runnerEtaEpochMillis;
                const stayMins = item.spot.plannedStayMinutes || catCfg.defaultStayMinutes;

                return (
                  <article
                    key={item.spot.id}
                    onClick={() => setSelectedSpotId(item.spot.id)}
                    className={`rounded-2xl border p-4 transition ${
                      item.isSkippedByMe
                        ? 'border-dashed border-[var(--border)] bg-[var(--surface)]/75 opacity-70'
                        : isSelected
                          ? 'border-[var(--accent)] bg-[var(--surface)] ring-2 ring-[var(--accent)]/25'
                          : 'border-[var(--accent)]/45 bg-[var(--surface)]'
                    } ${item.passedByRunner && !item.isSkippedByMe ? 'opacity-80' : ''}`}
                  >
                    {reorderBar}
                    <div className="flex items-start justify-between gap-3">
                      <div className="flex items-start gap-3">
                        <span
                          className={`flex h-8 w-8 shrink-0 items-center justify-center rounded-xl text-white ${
                            item.isSkippedByMe ? 'bg-[var(--muted)]' : 'bg-[var(--accent)]'
                          }`}
                        >
                          {renderBreakIcon(item.spot.breakCategory)}
                        </span>
                        <div>
                          <div className="flex flex-wrap items-center gap-1.5">
                            <span className="rounded-full bg-[var(--accent-container)] px-2 py-0.5 text-[10px] font-bold text-[var(--on-accent-container)] uppercase">
                              {catCfg.shortLabel} Break · {stayMins}m
                            </span>
                            {item.isSkippedByMe ? (
                              <span className="rounded-full bg-[var(--surface-variant)] px-2 py-0.5 text-[10px] font-bold text-[var(--muted)]">
                                Skipped by you
                              </span>
                            ) : null}
                          </div>
                          <h3 className="font-display mt-1 text-base leading-snug font-bold text-[var(--foreground)]">
                            {item.spot.name}
                          </h3>
                        </div>
                      </div>

                      <div className="shrink-0 text-right">
                        <div className="font-mono-num text-base font-bold text-[var(--foreground)]">
                          {formatClockTime(arriveEpoch)}
                        </div>
                        <div className="font-mono-num text-[11px] text-[var(--muted)]">
                          {item.recommendedLeavePrevEpochMillis !== null && !item.isSkippedByMe
                            ? `Leave ${formatClockTime(item.recommendedLeavePrevEpochMillis)}`
                            : 'Meetup'}
                        </div>
                      </div>
                    </div>

                    {/* Transfer & Break Window Feedback */}
                    {!item.isSkippedByMe && item.previousAttendedSpotName && item.estimatedTransferMinutes > 0 ? (
                      <div className="mt-2.5 rounded-xl bg-[var(--background)] px-3 py-1.5 text-[11px] text-[var(--muted)]">
                        From {item.previousAttendedSpotName}:{' '}
                        <strong className="font-mono-num text-[var(--foreground)]">
                          {item.estimatedTransferMinutes}m
                        </strong>{' '}
                        ({item.baseTransitMinutes}m move + {item.congestionDelayMinutes}m crowd)
                      </div>
                    ) : null}

                    {!item.isSkippedByMe && item.breakAvailableMinutes !== null && item.nextAttendedCheerSpotName ? (
                      <div
                        className={`mt-2 rounded-xl px-3 py-1.5 text-[11px] font-medium ${
                          item.breakExceedsWindow
                            ? 'bg-[var(--destructive-container)] text-[var(--on-destructive-container)]'
                            : 'bg-[var(--secondary-container)]/70 text-[var(--on-secondary-container)]'
                        }`}
                      >
                        {item.breakExceedsWindow
                          ? `Tight window: ~${Math.max(0, item.breakAvailableMinutes)}m available before leaving for ${item.nextAttendedCheerSpotName}`
                          : `Comfortable: ~${item.breakAvailableMinutes}m available before leaving for ${item.nextAttendedCheerSpotName}`}
                      </div>
                    ) : null}

                    {item.spot.crowdNote ? (
                      <p className="mt-2 text-xs leading-relaxed text-[var(--muted)]">
                        {item.spot.crowdNote}
                      </p>
                    ) : null}

                    {/* Crew Coverage Row */}
                    {crew.length > 0 ? (
                      <div className="mt-2.5 flex flex-wrap items-center gap-1.5">
                        {checkedInMembers.map((member) => (
                          <span
                            key={member.id}
                            className="inline-flex items-center gap-1 rounded-full bg-[var(--secondary-container)] px-2.5 py-0.5 text-[11px] font-semibold text-[var(--on-secondary-container)]"
                          >
                            <CheckCircle2 className="h-3 w-3" />
                            {member.displayName}
                          </span>
                        ))}
                        {attendingMembers.length > checkedInMembers.length ? (
                          <span className="inline-flex items-center gap-1 rounded-full bg-[var(--surface-variant)] px-2.5 py-0.5 text-[11px] font-medium text-[var(--muted)]">
                            <Users className="h-3 w-3" />
                            {attendingMembers.length} going
                          </span>
                        ) : null}
                        {skippingMembers.length > 0 ? (
                          <span className="rounded-full bg-[var(--surface-variant)] px-2 py-0.5 text-[11px] text-[var(--muted)]">
                            {skippingMembers.length} skipping
                          </span>
                        ) : null}
                      </div>
                    ) : null}

                    {/* Action Row */}
                    <div className="mt-3 flex flex-wrap items-center gap-2 border-t border-[var(--border)]/60 pt-3">
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          setEditingBreakItem(item);
                        }}
                        className="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border border-[var(--accent)]/50 bg-[var(--accent-container)] px-3 text-xs font-semibold text-[var(--on-accent-container)]"
                      >
                        <Clock className="h-3.5 w-3.5" />
                        Edit Time
                      </button>

                      {!item.isSkippedByMe ? (
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            handleCheckInToggle(item.spot);
                          }}
                          className={`inline-flex min-h-[38px] items-center gap-1.5 rounded-xl px-3 text-xs font-semibold transition ${
                            amIHere
                              ? 'bg-[var(--secondary)] text-white'
                              : 'border border-[var(--border)] bg-[var(--background)] text-[var(--foreground)] hover:bg-[var(--surface-variant)]'
                          }`}
                        >
                          <MapPin className="h-3.5 w-3.5" />
                          {amIHere ? "I'm Here (Undo)" : "I'm Here"}
                        </button>
                      ) : null}

                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          void handleToggleSkipSpot(item);
                        }}
                        className={`inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border px-3 text-xs font-semibold transition ${
                          item.isSkippedByMe
                            ? 'border-[var(--primary)] bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                            : 'border-[var(--border)] bg-[var(--background)] text-[var(--muted)] hover:text-[var(--foreground)]'
                        }`}
                      >
                        {item.isSkippedByMe ? (
                          <>
                            <Eye className="h-3.5 w-3.5" />
                            Rejoin
                          </>
                        ) : (
                          <>
                            <EyeOff className="h-3.5 w-3.5" />
                            Skip
                          </>
                        )}
                      </button>

                      <a
                        href={buildMapsNavigationUrl(
                          item.spot.latitude,
                          item.spot.longitude,
                          item.spot.name,
                          'transit',
                          resolveSpotNavigationAddress(plan, item.spot),
                        )}
                        target="_blank"
                        rel="noopener noreferrer"
                        onClick={(e) => e.stopPropagation()}
                        className="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border border-[var(--border)] bg-[var(--background)] px-3 text-xs font-semibold text-[var(--foreground)] hover:bg-[var(--surface-variant)]"
                      >
                        <Navigation className="h-3.5 w-3.5" />
                        Directions
                      </a>

                      <button
                        type="button"
                        aria-label={`Remove ${item.spot.name}`}
                        onClick={(e) => {
                          e.stopPropagation();
                          repo.deleteSpot(plan.id, item.spot.id).catch((err) =>
                            showToast((err as Error)?.message || 'Could not remove break stop.'),
                          );
                        }}
                        className="ml-auto flex h-[38px] w-[38px] items-center justify-center rounded-xl text-[var(--subtle)] hover:bg-[var(--destructive-container)] hover:text-[var(--on-destructive-container)]"
                      >
                        <Trash2 className="h-4 w-4" />
                      </button>
                    </div>
                  </article>
                );
              }

              /* ── Standalone Parking Pin Card ── */
              if (item.isParkingStop) {
                const parkByEpoch = item.parkByEpochMillis ?? item.runnerEtaEpochMillis;
                const isFirstAttended = item.previousAttendedSpotName === null;

                return (
                  <article
                    key={item.spot.id}
                    onClick={() => setSelectedSpotId(item.spot.id)}
                    className={`rounded-2xl border p-4 transition ${
                      item.isSkippedByMe
                        ? 'border-dashed border-[var(--border)] bg-[var(--surface)]/75 opacity-70'
                        : isSelected
                          ? 'border-[var(--parking)] bg-[var(--surface)] ring-2 ring-[var(--parking)]/25'
                          : 'border-[var(--parking)]/45 bg-[var(--surface)]'
                    }`}
                  >
                    {reorderBar}
                    <div className="flex items-start justify-between gap-3">
                      <div className="flex items-start gap-3">
                        <span
                          className={`font-mono-num flex h-8 w-8 shrink-0 items-center justify-center rounded-xl text-sm font-extrabold text-white ${
                            item.isSkippedByMe ? 'bg-[var(--muted)]' : 'bg-[var(--parking)]'
                          }`}
                        >
                          P
                        </span>
                        <div>
                          <div className="flex flex-wrap items-center gap-1.5">
                            <span className="rounded-full bg-[var(--parking-container)] px-2 py-0.5 text-[10px] font-bold text-[var(--on-parking-container)] uppercase">
                              Parking Pin
                            </span>
                            {item.isSkippedByMe ? (
                              <span className="rounded-full bg-[var(--surface-variant)] px-2 py-0.5 text-[10px] font-bold text-[var(--muted)]">
                                Skipped by you
                              </span>
                            ) : (
                              <span
                                className={`rounded-full px-2 py-0.5 text-[10px] font-bold ${badgeClass}`}
                              >
                                {FEASIBILITY_LABELS[item.feasibility]}
                                {!isFirstAttended
                                  ? ` (${item.marginMinutes >= 0 ? '+' : ''}${item.marginMinutes}m)`
                                  : ''}
                              </span>
                            )}
                          </div>
                          <h3 className="font-display mt-1 text-base leading-snug font-bold text-[var(--foreground)]">
                            {item.spot.name}
                          </h3>
                          {item.spot.address ? (
                            <p className="mt-0.5 text-xs text-[var(--muted)]">{item.spot.address}</p>
                          ) : null}
                        </div>
                      </div>

                      <div className="shrink-0 text-right">
                        <div className="font-mono-num text-base font-bold text-[var(--parking)]">
                          {formatClockTime(parkByEpoch)}
                        </div>
                        <div className="font-mono-num text-[11px] text-[var(--muted)]">
                          {!item.isSkippedByMe && item.recommendedLeavePrevEpochMillis !== null
                            ? isFirstAttended
                              ? 'Park by'
                              : `Leave ${formatClockTime(item.recommendedLeavePrevEpochMillis)}`
                            : 'Park by'}
                        </div>
                      </div>
                    </div>

                    {!item.isSkippedByMe &&
                    (item.parkingWalkMinutes ?? 0) > 0 &&
                    item.nextAttendedCheerSpotName ? (
                      <div className="mt-2.5 rounded-xl bg-[var(--parking-container)]/55 px-3 py-1.5 text-[11px] font-semibold text-[var(--on-parking-container)]">
                        ~{item.parkingWalkMinutes}m walk (
                        {formatDistanceValue(item.parkingWalkDistanceKm ?? 0, plan.useMiles)}) to{' '}
                        {item.nextAttendedCheerSpotName}
                      </div>
                    ) : null}

                    {!item.isSkippedByMe &&
                    item.previousAttendedSpotName &&
                    item.estimatedTransferMinutes > 0 ? (
                      <div className="mt-2 rounded-xl bg-[var(--background)] px-3 py-1.5 text-[11px] text-[var(--muted)]">
                        Drive from {item.previousAttendedSpotName}:{' '}
                        <strong className="font-mono-num text-[var(--foreground)]">
                          {item.estimatedTransferMinutes}m
                        </strong>{' '}
                        ({item.baseTransitMinutes}m move + {item.congestionDelayMinutes}m crowd)
                      </div>
                    ) : null}

                    {item.spot.crowdNote || item.spot.transitTip ? (
                      <div className="mt-2 space-y-1 text-xs leading-relaxed text-[var(--muted)]">
                        {item.spot.crowdNote ? <p>{item.spot.crowdNote}</p> : null}
                        {item.spot.transitTip ? (
                          <p className="font-medium text-[var(--parking)]">{item.spot.transitTip}</p>
                        ) : null}
                      </div>
                    ) : null}

                    {crew.length > 0 && checkedInMembers.length > 0 ? (
                      <div className="mt-2.5 flex flex-wrap items-center gap-1.5">
                        {checkedInMembers.map((member) => (
                          <span
                            key={member.id}
                            className="inline-flex items-center gap-1 rounded-full bg-[var(--parking-container)] px-2.5 py-0.5 text-[11px] font-semibold text-[var(--on-parking-container)]"
                          >
                            <CheckCircle2 className="h-3 w-3" />
                            {member.displayName} parked
                          </span>
                        ))}
                      </div>
                    ) : null}

                    <div className="mt-3 flex flex-wrap items-center gap-2 border-t border-[var(--border)]/60 pt-3">
                      {!item.isSkippedByMe ? (
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            void handleCheckInToggle(item.spot);
                          }}
                          className={`inline-flex min-h-[38px] items-center gap-1.5 rounded-xl px-3 text-xs font-semibold transition ${
                            amIHere
                              ? 'bg-[var(--parking)] text-white'
                              : 'border border-[var(--border)] bg-[var(--background)] text-[var(--foreground)] hover:bg-[var(--surface-variant)]'
                          }`}
                        >
                          <Car className="h-3.5 w-3.5" />
                          {amIHere ? 'Parked (Undo)' : 'Parked'}
                        </button>
                      ) : null}

                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          void handleToggleSkipSpot(item);
                        }}
                        className={`inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border px-3 text-xs font-semibold transition ${
                          item.isSkippedByMe
                            ? 'border-[var(--parking)] bg-[var(--parking-container)] text-[var(--on-parking-container)]'
                            : 'border-[var(--border)] bg-[var(--background)] text-[var(--muted)] hover:text-[var(--foreground)]'
                        }`}
                      >
                        {item.isSkippedByMe ? (
                          <>
                            <Eye className="h-3.5 w-3.5" />
                            Use Parking
                          </>
                        ) : (
                          <>
                            <EyeOff className="h-3.5 w-3.5" />
                            Skip
                          </>
                        )}
                      </button>

                      <a
                        href={buildMapsNavigationUrl(
                          item.spot.latitude,
                          item.spot.longitude,
                          item.spot.name,
                          'driving',
                          resolveSpotNavigationAddress(plan, item.spot),
                        )}
                        target="_blank"
                        rel="noopener noreferrer"
                        onClick={(e) => e.stopPropagation()}
                        className="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl bg-[var(--parking)] px-3 text-xs font-semibold text-white hover:opacity-90"
                      >
                        <Navigation className="h-3.5 w-3.5" />
                        Drive
                      </a>

                      <button
                        type="button"
                        aria-label={`Remove ${item.spot.name}`}
                        onClick={(e) => {
                          e.stopPropagation();
                          repo.deleteSpot(plan.id, item.spot.id).catch((err) =>
                            showToast((err as Error)?.message || 'Could not remove parking pin.'),
                          );
                        }}
                        className="ml-auto flex h-[38px] w-[38px] items-center justify-center rounded-xl text-[var(--subtle)] hover:bg-[var(--destructive-container)] hover:text-[var(--on-destructive-container)]"
                      >
                        <Trash2 className="h-4 w-4" />
                      </button>
                    </div>
                  </article>
                );
              }

              /* ── Cheer Station Card ── */
              const mySplitHere = findSpotSplitByMe(item.spot);
              const isFirstAttended = item.previousAttendedSpotName === null;

              return (
                <article
                  key={item.spot.id}
                  onClick={() => setSelectedSpotId(item.spot.id)}
                  className={`rounded-2xl border p-4 transition ${
                    item.isSkippedByMe
                      ? 'border-dashed border-[var(--border)] bg-[var(--surface)]/75 opacity-70'
                      : isSelected
                        ? 'border-[var(--primary)] bg-[var(--surface)] ring-2 ring-[var(--primary)]/20'
                        : 'border-[var(--border)] bg-[var(--surface)]'
                  } ${item.passedByRunner && !item.isSkippedByMe ? 'opacity-75' : ''}`}
                >
                  {reorderBar}
                  {/* Header */}
                  <div className="flex items-start justify-between gap-3">
                    <div className="flex items-start gap-3">
                      <span
                        className={`font-mono-num flex h-8 w-8 shrink-0 items-center justify-center rounded-full text-xs font-bold text-white ${
                          item.isSkippedByMe
                            ? 'bg-[var(--muted)]'
                            : item.feasibility === 'COMFORTABLE'
                              ? 'bg-[var(--secondary)]'
                              : item.feasibility === 'TIGHT'
                                ? 'bg-[var(--accent)]'
                                : 'bg-[var(--destructive)]'
                        }`}
                      >
                        {displayCheerNum}
                      </span>
                      <div>
                        <h3 className="font-display text-base leading-snug font-bold text-[var(--foreground)]">
                          {item.spot.name}
                        </h3>
                        {resolveSpotNavigationAddress(plan, item.spot) ? (
                          <p className="mt-0.5 text-xs text-[var(--muted)]">
                            {resolveSpotNavigationAddress(plan, item.spot)}
                          </p>
                        ) : null}
                        <div className="mt-0.5 flex flex-wrap items-center gap-1.5 text-xs text-[var(--muted)]">
                          <span className="font-mono-num font-semibold text-[var(--foreground)]">
                            {formatDistance(item.spot.distanceKm, plan.useMiles)}
                          </span>
                          {item.isSkippedByMe ? (
                            <span className="rounded-full bg-[var(--surface-variant)] px-2 py-0.5 text-[10px] font-bold text-[var(--muted)]">
                              Skipped by you
                            </span>
                          ) : (
                            <span
                              className={`rounded-full px-2 py-0.5 text-[10px] font-bold ${badgeClass}`}
                            >
                              {FEASIBILITY_LABELS[item.feasibility]}
                              {!isFirstAttended
                                ? ` (${item.marginMinutes >= 0 ? '+' : ''}${item.marginMinutes}m)`
                                : ''}
                            </span>
                          )}
                          {item.passedByRunner ? (
                            <span className="rounded-full bg-[var(--surface-variant)] px-2 py-0.5 text-[10px] font-semibold text-[var(--muted)]">
                              Passed
                            </span>
                          ) : null}
                        </div>
                      </div>
                    </div>

                    <div className="shrink-0 text-right">
                      <div className="font-mono-num text-base font-bold text-[var(--foreground)]">
                        {formatClockTime(item.runnerEtaEpochMillis)}
                      </div>
                      {!item.isSkippedByMe && item.recommendedLeavePrevEpochMillis !== null ? (
                        <div className="font-mono-num text-[11px] text-[var(--muted)]">
                          {item.inboundFromParking
                            ? 'Walk by'
                            : isFirstAttended
                              ? 'Arrive'
                              : 'Leave'}{' '}
                          {formatClockTime(item.recommendedLeavePrevEpochMillis)}
                        </div>
                      ) : (
                        <div className="text-[11px] text-[var(--muted)]">Runner ETA</div>
                      )}
                    </div>
                  </div>

                  {/* Transfer breakdown */}
                  {!item.isSkippedByMe &&
                  item.previousAttendedSpotName &&
                  item.estimatedTransferMinutes > 0 ? (
                    <div
                      className={`mt-2.5 rounded-xl px-3 py-1.5 text-[11px] ${
                        item.inboundFromParking
                          ? 'bg-[var(--parking-container)]/45 text-[var(--on-parking-container)]'
                          : 'bg-[var(--background)] text-[var(--muted)]'
                      }`}
                    >
                      {item.inboundFromParking ? 'Walk from ' : 'Transfer from '}
                      {item.previousAttendedSpotName}:{' '}
                      <strong className="font-mono-num">
                        {item.estimatedTransferMinutes}m
                      </strong>{' '}
                      ({item.baseTransitMinutes}m {item.inboundFromParking ? 'walk' : 'move'} +{' '}
                      {item.congestionDelayMinutes}m crowd)
                    </div>
                  ) : null}

                  {/* Notes */}
                  {item.spot.crowdNote || item.spot.transitTip ? (
                    <div className="mt-2.5 space-y-1 text-xs leading-relaxed text-[var(--muted)]">
                      {item.spot.crowdNote ? <p>{item.spot.crowdNote}</p> : null}
                      {item.spot.transitTip ? (
                        <p className="font-medium text-[var(--secondary)]">
                          Transit: {item.spot.transitTip}
                        </p>
                      ) : null}
                    </div>
                  ) : null}

                  {/* Live Crew Coverage Badges */}
                  {crew.length > 0 ? (
                    <div className="mt-2.5 flex flex-wrap items-center gap-1.5">
                      {uncovered ? (
                        <span className="inline-flex items-center gap-1 rounded-full bg-[var(--destructive-container)] px-2.5 py-0.5 text-[11px] font-bold text-[var(--on-destructive-container)]">
                          <AlertTriangle className="h-3 w-3" />
                          No one covering
                        </span>
                      ) : null}
                      {checkedInMembers.map((member) => (
                        <span
                          key={member.id}
                          className="inline-flex items-center gap-1 rounded-full bg-[var(--secondary-container)] px-2.5 py-0.5 text-[11px] font-semibold text-[var(--on-secondary-container)]"
                        >
                          <CheckCircle2 className="h-3 w-3" />
                          {member.displayName}
                        </span>
                      ))}
                      {!uncovered &&
                      (crew.length > 1 || skippingMembers.length > 0) &&
                      attendingMembers.length > checkedInMembers.length ? (
                        <span className="inline-flex items-center gap-1 rounded-full bg-[var(--surface-variant)] px-2.5 py-0.5 text-[11px] font-medium text-[var(--muted)]">
                          <Users className="h-3 w-3" />
                          {attendingMembers.length} covering
                        </span>
                      ) : null}
                      {skippingMembers.length > 0 ? (
                        <span className="rounded-full bg-[var(--surface-variant)] px-2 py-0.5 text-[11px] text-[var(--muted)]">
                          {skippingMembers.length} skipping
                        </span>
                      ) : null}
                    </div>
                  ) : null}

                  {/* Action Row */}
                  <div className="mt-3 flex flex-wrap items-center gap-2 border-t border-[var(--border)]/60 pt-3">
                    {!item.isSkippedByMe ? (
                      <>
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            handleCheckInToggle(item.spot);
                          }}
                          className={`inline-flex min-h-[38px] items-center gap-1.5 rounded-xl px-3 text-xs font-semibold transition ${
                            amIHere
                              ? 'bg-[var(--secondary)] text-white'
                              : 'border border-[var(--border)] bg-[var(--background)] text-[var(--foreground)] hover:bg-[var(--surface-variant)]'
                          }`}
                        >
                          <MapPin className="h-3.5 w-3.5" />
                          {amIHere ? "I'm Here (Undo)" : "I'm Here"}
                        </button>

                        {mySplitHere ? (
                          <button
                            type="button"
                            onClick={(e) => {
                              e.stopPropagation();
                              handleUndoSplit(mySplitHere);
                            }}
                            className="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border border-[var(--accent)] bg-[var(--accent-container)] px-3 text-xs font-semibold text-[var(--on-accent-container)]"
                          >
                            <Undo2 className="h-3.5 w-3.5" />
                            Undo Passed
                          </button>
                        ) : (
                          <button
                            type="button"
                            onClick={(e) => {
                              e.stopPropagation();
                              handleJustPassedSpot(item);
                            }}
                            disabled={plan.raceStatus === 'FINISHED'}
                            className="disabled:opacity-50 inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border border-[var(--primary)]/40 bg-[var(--primary-container)] px-3 text-xs font-semibold text-[var(--on-primary-container)] hover:opacity-90"
                          >
                            <Clock className="h-3.5 w-3.5" />
                            Just Passed
                          </button>
                        )}
                      </>
                    ) : null}

                    <button
                      type="button"
                      onClick={(e) => {
                        e.stopPropagation();
                        void handleToggleSkipSpot(item);
                      }}
                      className={`inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border px-3 text-xs font-semibold transition ${
                        item.isSkippedByMe
                          ? 'border-[var(--primary)] bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                          : 'border-[var(--border)] bg-[var(--background)] text-[var(--muted)] hover:text-[var(--foreground)]'
                      }`}
                    >
                      {item.isSkippedByMe ? (
                        <>
                          <Eye className="h-3.5 w-3.5" />
                          Rejoin Spot
                        </>
                      ) : (
                        <>
                          <EyeOff className="h-3.5 w-3.5" />
                          Skip
                        </>
                      )}
                    </button>

                    <a
                      href={buildMapsNavigationUrl(
                        item.spot.latitude,
                        item.spot.longitude,
                        item.spot.name,
                        'transit',
                        resolveSpotNavigationAddress(plan, item.spot),
                      )}
                      target="_blank"
                      rel="noopener noreferrer"
                      onClick={(e) => e.stopPropagation()}
                      className="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border border-[var(--border)] bg-[var(--background)] px-3 text-xs font-semibold text-[var(--foreground)] hover:bg-[var(--surface-variant)]"
                    >
                      <Navigation className="h-3.5 w-3.5" />
                      Directions
                    </a>

                    <button
                      type="button"
                      aria-label={`Remove ${item.spot.name}`}
                      onClick={(e) => {
                        e.stopPropagation();
                        repo.deleteSpot(plan.id, item.spot.id).catch((err) =>
                          showToast((err as Error)?.message || 'Could not remove spot.'),
                        );
                      }}
                      className="ml-auto flex h-[38px] w-[38px] items-center justify-center rounded-xl text-[var(--subtle)] hover:bg-[var(--destructive-container)] hover:text-[var(--on-destructive-container)]"
                    >
                      <Trash2 className="h-4 w-4" />
                    </button>
                  </div>
                </article>
              );
            });
          })()}
        </div>
      )}
    </div>
  );

  /* ── Crew & Splits Pane ── */
  const crewAndSplitsPane = (
    <div className="space-y-5">
      {/* My Crew Status Form */}
      <form
        onSubmit={handleSaveMyCrewStatus}
        className="rounded-3xl border border-[var(--border)] bg-[var(--surface)] p-5 shadow-xs"
      >
        <h3 className="font-display text-lg font-bold text-[var(--foreground)]">
          My Crew Check-In
        </h3>
        <div className="mt-3 flex flex-wrap gap-1.5">
          {(Object.keys(CREW_STATUS_LABELS) as CrewStatus[]).map((st) => (
            <button
              key={st}
              type="button"
              onClick={() => setDraft({ ...draft, status: st })}
              className={`min-h-[36px] rounded-xl border px-3 text-xs font-semibold transition ${
                myStatusDraft === st
                  ? 'border-[var(--primary)] bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                  : 'border-[var(--border)] bg-[var(--background)] text-[var(--muted)]'
              }`}
            >
              {CREW_STATUS_LABELS[st]}
            </button>
          ))}
        </div>

        <div className="mt-3 grid gap-2.5 sm:grid-cols-2">
          <select
            value={mySpotDraft}
            onChange={(e) => setDraft({ ...draft, assignedSpotId: e.target.value })}
            aria-label="Assigned viewing spot"
            className="min-h-[42px] rounded-xl border border-[var(--border)] bg-[var(--background)] px-3 text-xs font-medium text-[var(--foreground)]"
          >
            <option value="">No specific spot</option>
            {schedule.map((item, idx) => (
              <option key={item.spot.id} value={item.spot.id}>
                #{idx + 1} {item.spot.name}
              </option>
            ))}
          </select>

          <input
            type="text"
            value={myNoteDraft}
            maxLength={140}
            onChange={(e) => setDraft({ ...draft, statusNote: e.target.value })}
            placeholder="Quick crew note (e.g. holding cowbells on east curb)"
            className="min-h-[42px] rounded-xl border border-[var(--border)] bg-[var(--background)] px-3 text-xs text-[var(--foreground)]"
          />
        </div>

        <button
          type="submit"
          disabled={savingStatus}
          className="mt-3 min-h-[42px] rounded-xl bg-[var(--secondary)] px-4 text-xs font-semibold text-white hover:opacity-90 disabled:opacity-50"
        >
          {savingStatus ? 'Updating…' : 'Broadcast My Status'}
        </button>
        {Object.keys(draft).length > 0 && (
          <button type="button" disabled={savingStatus} className="ml-3 min-h-11 text-sm underline"
            onClick={() => setDraft({})}>
            Discard edits
          </button>
        )}
      </form>

      {/* Crew Roster & Organizer Code Controls */}
      <section className="rounded-3xl border border-[var(--border)] bg-[var(--surface)] p-5 shadow-xs">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h3 className="font-display text-lg font-bold text-[var(--foreground)]">
              Cheer Crew ({crew.length})
            </h3>
            <p className="text-xs text-[var(--muted)]">
              Join code: <strong className="font-mono-num text-[var(--foreground)]">{plan.shareCode}</strong>
            </p>
          </div>
          {isOrganizer ? (
            <button
              type="button"
              onClick={async () => {
                try {
                  await repo.rotateCrewCode(plan.id);
                  showToast('Generated a fresh crew join code!');
                } catch (err) {
                  showToast((err as Error)?.message || 'Could not rotate code.');
                }
              }}
              className="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border border-[var(--border)] bg-[var(--background)] px-3 text-xs font-semibold text-[var(--foreground)] hover:bg-[var(--surface-variant)]"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              Rotate Code
            </button>
          ) : null}
        </div>

        <div className="mt-3.5 divide-y divide-[var(--border)]/60">
          {crew.map((member) => {
            const spotName = spots.find((s) => s.id === member.assignedSpotId)?.name;
            return (
              <div key={member.id} className="flex items-center justify-between gap-3 py-3">
                <div className="min-w-0">
                  <div className="flex items-center gap-2">
                    <span className="truncate text-sm font-semibold text-[var(--foreground)]">
                      {member.displayName}
                      {member.id === user.uid ? ' (You)' : ''}
                    </span>
                    <span className="rounded-full bg-[var(--surface-variant)] px-2 py-0.5 text-[10px] font-bold text-[var(--muted)] uppercase">
                      {member.role === 'ORGANIZER' ? 'Organizer' : 'Crew'}
                    </span>
                  </div>
                  <div className="mt-0.5 text-xs text-[var(--muted)]">
                    <strong className="text-[var(--secondary)]">
                      {CREW_STATUS_LABELS[member.status]}
                    </strong>
                    {spotName ? ` · ${spotName}` : ''}
                    {member.statusNote ? ` — "${member.statusNote}"` : ''}
                  </div>
                </div>

                {isOrganizer && member.id !== user.uid ? (
                  <button
                    type="button"
                    aria-label={`Remove ${member.displayName}`}
                    onClick={async () => {
                      try {
                        await repo.removeCrewMember(plan.id, member.id);
                        showToast(`Removed ${member.displayName} from crew.`);
                      } catch (err) {
                        showToast((err as Error)?.message || 'Could not remove crew member.');
                      }
                    }}
                    className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl text-[var(--subtle)] hover:bg-[var(--destructive-container)] hover:text-[var(--on-destructive-container)]"
                  >
                    <UserMinus className="h-4 w-4" />
                  </button>
                ) : null}
              </div>
            );
          })}
        </div>
      </section>

      {/* Split Check-In Log */}
      <section className="rounded-3xl border border-[var(--border)] bg-[var(--surface)] p-5 shadow-xs">
        <div className="flex items-center justify-between gap-2">
          <h3 className="font-display text-lg font-bold text-[var(--foreground)]">
            Runner Split Log ({mergedSplits.length})
          </h3>
          <button
            type="button"
            disabled={plan.raceStatus === 'FINISHED'}
            onClick={() => setLogSplitOpen(true)}
            className="disabled:opacity-50 inline-flex min-h-[36px] items-center gap-1 rounded-xl bg-[var(--primary-container)] px-3 text-xs font-semibold text-[var(--on-primary-container)]"
          >
            <Plus className="h-3.5 w-3.5" />
            Log Split
          </button>
        </div>

        {mergedSplits.length === 0 ? (
          <p className="mt-3 text-xs text-[var(--muted)]">
            No runner splits recorded yet. Tap <strong>Just Passed</strong> on a viewing spot or{' '}
            <strong>Log Split</strong> to recalculate live projections.
          </p>
        ) : (
          <div className="mt-3 divide-y divide-[var(--border)]/60">
            {[...mergedSplits].reverse().map((sp) => {
              const isPending = planPendingSplits.some(
                (p) => p.id === sp.id && p.state === 'WAITING',
              );
              const canDelete = isOrganizer || sp.recordedByUid === user.uid;
              return (
                <div key={sp.id} className="flex items-center justify-between gap-3 py-3">
                  <div>
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="font-mono-num text-sm font-bold text-[var(--foreground)]">
                        {formatDistance(sp.distanceKm, plan.useMiles)}
                      </span>
                      <span className="font-mono-num text-sm font-semibold text-[var(--primary)]">
                        {formatDurationHms(sp.elapsedSeconds)}
                      </span>
                      {isPending ? (
                        <span className="rounded-full bg-[var(--accent-container)] px-2 py-0.5 text-[10px] font-bold text-[var(--on-accent-container)]">
                          Waiting to sync
                        </span>
                      ) : null}
                    </div>
                    <p className="mt-0.5 text-xs text-[var(--muted)]">
                      {sp.verifiedAuthorName}
                      {sp.note ? ` · ${sp.note}` : ''}
                    </p>
                  </div>

                  {canDelete ? (
                    <button
                      type="button"
                      onClick={() => handleUndoSplit(sp)}
                      aria-label="Delete split"
                      className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl text-[var(--subtle)] hover:bg-[var(--destructive-container)] hover:text-[var(--on-destructive-container)]"
                    >
                      <Trash2 className="h-4 w-4" />
                    </button>
                  ) : null}
                </div>
              );
            })}
          </div>
        )}
      </section>
    </div>
  );

  return (
    <div className="safe-top flex min-h-full flex-col pb-20 lg:pb-6">
      {/* Top Command Header */}
      <header className="sticky top-0 z-20 border-b border-[var(--border)] bg-[var(--background)]/94 backdrop-blur-md">
        <div className="mx-auto flex max-w-6xl items-center justify-between gap-2 px-3 py-3 sm:px-6">
          <div className="flex min-w-0 items-center gap-2.5">
            <button
              type="button"
              onClick={onBack}
              aria-label="Back to plans"
              className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl border border-[var(--border)] bg-[var(--surface)] text-[var(--foreground)] hover:bg-[var(--surface-variant)]"
            >
              <ArrowLeft className="h-4 w-4" />
            </button>
            <div className="min-w-0">
              <h1 className="font-display truncate text-base leading-tight font-bold text-[var(--foreground)] sm:text-lg">
                {plan.raceName}
              </h1>
              <p className="truncate text-xs text-[var(--muted)]">
                {plan.runnerName}
                {plan.runnerBib ? ` · #${plan.runnerBib}` : ''} · Code{' '}
                <strong className="font-mono-num text-[var(--foreground)]">{plan.shareCode}</strong>
              </p>
            </div>
          </div>

          <div className="flex shrink-0 items-center gap-1.5">
            <button
              type="button"
              onClick={() => setEditOpen(true)}
              aria-label="Edit plan details"
              title="Edit plan details"
              className="flex h-10 w-10 items-center justify-center rounded-xl border border-[var(--border)] bg-[var(--surface)] text-[var(--foreground)] hover:bg-[var(--surface-variant)]"
            >
              <Edit3 className="h-4 w-4" />
            </button>
            <button
              type="button"
              onClick={() => setShareOpen(true)}
              aria-label="Share itinerary"
              title="Share itinerary"
              className="flex h-10 items-center gap-1.5 rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3 text-xs font-semibold text-[var(--foreground)] hover:bg-[var(--surface-variant)]"
            >
              <Share2 className="h-4 w-4" />
              <span className="hidden sm:inline">Share</span>
            </button>
          </div>
        </div>
      </header>

      {/* Main Content */}
      <main className="mx-auto w-full max-w-6xl flex-1 space-y-4 px-3 py-4 sm:px-6">
        {/* Offline & Honest Pending Sync Banners */}
        {storageFailed && (
          <div role="alert" className="rounded-2xl bg-[var(--destructive-container)] p-4 text-sm text-[var(--on-destructive-container)]">
            Device storage unavailable. Unsynced splits may be lost if you close Milepost.
            Keep this tab open until storage recovers or your crew confirms the splits.
            <button type="button" onClick={onRetryStorage} className="ml-2 min-h-11 underline">
              Retry storage
            </button>
          </div>
        )}
        {!isOnline ? (
          <div className="flex items-center gap-2.5 rounded-2xl border border-[var(--accent)]/40 bg-[var(--accent-container)] px-4 py-2.5 text-xs font-medium text-[var(--on-accent-container)]">
            <CloudOff className="h-4 w-4 shrink-0" />
            <span>
              Offline. New splits update local ETAs immediately. Reconnect to share them with your crew.
            </span>
          </div>
        ) : null}

        {waitingSplits.length > 0 && !storageFailed ? (
          <div className="flex flex-wrap items-center justify-between gap-2.5 rounded-2xl border border-[var(--primary)]/35 bg-[var(--primary-container)] px-4 py-2.5 text-xs text-[var(--on-primary-container)]">
            <div className="flex items-center gap-2">
              <RefreshCw className={`h-4 w-4 shrink-0 ${syncingNow ? 'animate-spin' : ''}`} />
              <span>
                <strong>
                  {waitingSplits.length} split{waitingSplits.length === 1 ? '' : 's'} saved on this
                  device
                </strong>{' '}
                — reopen Milepost when back online to sync with your crew.
              </span>
            </div>
            <button
              type="button"
              onClick={handleManualSync}
              disabled={!isOnline || syncingNow}
              className="min-h-[34px] rounded-xl bg-[var(--primary)] px-3 py-1 text-xs font-semibold text-white disabled:opacity-50"
            >
              {syncingNow ? 'Syncing…' : 'Sync Now'}
            </button>
          </div>
        ) : null}

        {rejectedSplits.length > 0 ? (
          <div className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-[var(--destructive)]/40 bg-[var(--destructive-container)] px-4 py-2.5 text-xs text-[var(--on-destructive-container)]">
            <div className="flex items-center gap-2">
              <AlertTriangle className="h-4 w-4 shrink-0" />
              <span>
                {rejectedSplits[0].errorMessage || 'A queued split could not be accepted by the server.'}
              </span>
            </div>
            <button
              type="button"
              onClick={() => onRemovePendingSplit(rejectedSplits[0].id)}
              className="rounded-lg border border-current px-2.5 py-1 text-xs font-semibold"
            >
              Dismiss
            </button>
          </div>
        ) : null}

        {loadError ? (
          <div className="rounded-2xl border border-[var(--destructive)]/30 bg-[var(--destructive-container)] px-4 py-2.5 text-xs text-[var(--on-destructive-container)]">
            Updates paused. {loadError} {retryButton}
          </div>
        ) : null}

        {bannerMsg ? (
          <div
            role="status"
            className="rounded-2xl border border-[var(--secondary)]/30 bg-[var(--secondary-container)] px-4 py-2.5 text-xs font-semibold text-[var(--on-secondary-container)]"
          >
            {bannerMsg}
          </div>
        ) : null}

        {/* Desktop Tab Switcher (Itinerary+Map vs Crew&Splits) */}
        <div className="hidden items-center gap-2 lg:flex">
          <button
            type="button"
            onClick={() => setActiveTab('itinerary')}
            className={`inline-flex min-h-[40px] items-center gap-2 rounded-xl px-4 text-sm font-semibold transition ${
              activeTab !== 'crew'
                ? 'bg-[var(--primary)] text-white'
                : 'border border-[var(--border)] bg-[var(--surface)] text-[var(--muted)]'
            }`}
          >
            <ListChecks className="h-4 w-4" />
            Itinerary &amp; Course Map
          </button>
          <button
            type="button"
            onClick={() => setActiveTab('crew')}
            className={`inline-flex min-h-[40px] items-center gap-2 rounded-xl px-4 text-sm font-semibold transition ${
              activeTab === 'crew'
                ? 'bg-[var(--primary)] text-white'
                : 'border border-[var(--border)] bg-[var(--surface)] text-[var(--muted)]'
            }`}
          >
            <Users className="h-4 w-4" />
            Crew &amp; Splits ({crew.length})
          </button>
        </div>

        {/* Adaptive Layout: Desktop Side-by-Side Split View / Mobile Tab View */}
        <div className="grid gap-5 lg:grid-cols-12">
          {/* Left / Primary Column */}
          <div
            className={`space-y-4 ${
              activeTab === 'map' ? 'hidden lg:col-span-6 lg:block' : 'lg:col-span-6'
            }`}
          >
            {telemetryCard}
            {activeTab === 'crew' ? crewAndSplitsPane : itineraryPane}
          </div>

          {/* Right / Map Column (Always visible on desktop, active on Map tab for mobile) */}
          <div
            className={`${
              activeTab === 'map' ? 'block' : 'hidden lg:block'
            } lg:col-span-6`}
          >
            <div className="space-y-3 lg:sticky lg:top-20">
              <CourseMap
                routePoints={routePoints}
                schedule={schedule}
                runnerPosition={finished ? null : telemetry.runnerPosition}
                useMiles={plan.useMiles}
                selectedSpotId={selectedSpotId}
                onSelectSpot={setSelectedSpotId}
                onLongPressRoute={(pt) => {
                  setAddSpotPin(pt);
                  setAddStopInitialTab('custom');
                  setAddStopInitialSpotType('CHEER');
                  setAddSpotOpen(true);
                }}
                className="h-[58vh] min-h-[340px] lg:h-[calc(100vh-140px)]"
              />

              {selectedSchedule ? (
                <div className="flex items-center justify-between gap-3 rounded-2xl border border-[var(--border)] bg-[var(--surface)] p-3.5 shadow-xs">
                  <div className="min-w-0">
                    <div className="truncate text-sm font-bold text-[var(--foreground)]">
                      {selectedSchedule.spot.name}
                    </div>
                    <div className="font-mono-num text-xs text-[var(--muted)]">
                      {selectedSchedule.isBreakStop
                        ? `Meet ${formatClockTime(selectedSchedule.breakArriveEpochMillis ?? selectedSchedule.runnerEtaEpochMillis)} · ${selectedSchedule.spot.plannedStayMinutes || 25}m Break`
                        : selectedSchedule.isParkingStop
                          ? `Parking · Park by ${formatClockTime(selectedSchedule.parkByEpochMillis ?? selectedSchedule.runnerEtaEpochMillis)}${(selectedSchedule.parkingWalkMinutes ?? 0) > 0 ? ` · ${selectedSchedule.parkingWalkMinutes}m walk` : ''}`
                          : `${formatDistance(selectedSchedule.spot.distanceKm, plan.useMiles)} · ETA ${formatClockTime(selectedSchedule.runnerEtaEpochMillis)} · ${FEASIBILITY_LABELS[selectedSchedule.feasibility]}`}
                      {selectedSchedule.isSkippedByMe ? ' · Skipped' : ''}
                    </div>
                  </div>
                  <a
                    href={buildMapsNavigationUrl(
                      selectedSchedule.spot.latitude,
                      selectedSchedule.spot.longitude,
                      selectedSchedule.spot.name,
                      selectedSchedule.isParkingStop ? 'driving' : 'transit',
                      resolveSpotNavigationAddress(plan, selectedSchedule.spot),
                    )}
                    target="_blank"
                    rel="noopener noreferrer"
                    className={`inline-flex min-h-[38px] shrink-0 items-center gap-1.5 rounded-xl px-3 text-xs font-semibold text-white ${
                      selectedSchedule.isParkingStop ? 'bg-[var(--parking)]' : 'bg-[var(--primary)]'
                    }`}
                  >
                    <Navigation className="h-3.5 w-3.5" />
                    {selectedSchedule.isParkingStop ? 'Drive' : 'Go'}
                  </a>
                </div>
              ) : null}
            </div>
          </div>
        </div>
      </main>

      {/* Mobile Bottom Navigation Bar */}
      <nav
        aria-label="Race day sections"
        className="safe-bottom fixed inset-x-0 bottom-0 z-30 border-t border-[var(--border)] bg-[var(--surface)]/95 backdrop-blur-md lg:hidden"
      >
        <div className="mx-auto grid max-w-md grid-cols-3">
          {(
            [
              { id: 'itinerary', label: 'Itinerary', icon: ListChecks },
              { id: 'map', label: 'Course Map', icon: MapIcon },
              { id: 'crew', label: 'Crew & Splits', icon: Users },
            ] as const
          ).map((tab) => {
            const Icon = tab.icon;
            const active = activeTab === tab.id;
            return (
              <button
                key={tab.id}
                type="button"
                onClick={() => setActiveTab(tab.id)}
                className={`flex min-h-[56px] flex-col items-center justify-center gap-1 text-[11px] font-semibold transition ${
                  active ? 'text-[var(--primary)]' : 'text-[var(--muted)]'
                }`}
              >
                <Icon className="h-5 w-5" />
                <span>{tab.label}</span>
              </button>
            );
          })}
        </div>
      </nav>

      {/* Modals */}
      {logSplitOpen ? (
        <LogSplitModal
          plan={plan}
          clockKnown={plan.raceStatus === 'LIVE' || provisionalStart !== null}
          defaultElapsedSeconds={Math.min(43200, Math.max(1, effectiveElapsedSeconds || 60))}
          defaultDistanceKm={Math.max(1.0, telemetry.estimatedDistanceKm)}
          onClose={() => setLogSplitOpen(false)}
          onSubmit={async ({ distanceKm, elapsedSeconds, note }) => {
            if (previewActive) return;
            const persisted = await onQueueSplit({
              planId: plan.id,
              distanceKm,
              elapsedSeconds,
              note,
              observedAtEpochMillis: manualObservationMillis(
                plan.raceStatus === 'LIVE' ? plan.waveStartEpochMillis : provisionalStart,
                elapsedSeconds, Date.now(),
              ),
            });
            if (!persisted) return;
            showToast(
              isOnline
                ? 'Split logged — projections updated!'
                : 'Split saved on this device — projections updated!',
            );
          }}
        />
      ) : null}

      {addSpotOpen ? (
        <AddStopModal
          plan={plan}
          routePoints={routePoints}
          schedule={schedule}
          suggestions={suggestedSpots}
          pinnedPoint={addSpotPin}
          initialTab={addStopInitialTab}
          initialSpotType={addStopInitialSpotType}
          onClose={() => {
            setAddSpotOpen(false);
            setAddSpotPin(null);
          }}
          onAddSuggestedSpot={async (candidate) => {
            const targetIdx = autoInsertIndexForDistance(candidate.distanceKm);
            await repo.insertSpotAt(
              plan.id,
              {
                name: candidate.name,
                distanceKm: candidate.distanceKm,
                latitude: candidate.latitude,
                longitude: candidate.longitude,
                crowdNote: candidate.crowdNote,
                transitTip: candidate.transitTip,
                locked: false,
                transitMinutes: 0,
                congestionMinutes: 0,
                spotType: 'CHEER',
                breakCategory: null,
                plannedStayMinutes: 0,
                plannedStartEpochMillis: 0,
                address: candidate.address ?? '',
              },
              orderedExistingSpots,
              targetIdx,
            );
            showToast(`Added "${candidate.name}" as stop #${targetIdx + 1}.`);
          }}
          onAddCustomSpot={async (spot) => {
            const targetIdx =
              spot.insertIndex !== null
                ? Math.max(0, Math.min(orderedExistingSpots.length, spot.insertIndex))
                : autoInsertIndexForDistance(spot.distanceKm);
            await repo.insertSpotAt(
              plan.id,
              {
                name: spot.name,
                distanceKm: spot.distanceKm,
                latitude: spot.latitude,
                longitude: spot.longitude,
                crowdNote: spot.crowdNote,
                transitTip: spot.transitTip,
                locked: false,
                transitMinutes: 0,
                congestionMinutes: 0,
                spotType: 'CHEER',
                breakCategory: null,
                plannedStayMinutes: 0,
                plannedStartEpochMillis: 0,
                address: '',
              },
              orderedExistingSpots,
              targetIdx,
            );
            showToast(`Added "${spot.name}" as stop #${targetIdx + 1}.`);
          }}
          onAddAddressSpot={async (spot) => {
            const targetIdx =
              spot.insertIndex !== null
                ? Math.max(0, Math.min(orderedExistingSpots.length, spot.insertIndex))
                : autoInsertIndexForDistance(spot.distanceKm);
            await repo.insertSpotAt(
              plan.id,
              {
                name: spot.name,
                distanceKm: spot.distanceKm,
                latitude: spot.latitude,
                longitude: spot.longitude,
                crowdNote: spot.crowdNote,
                transitTip:
                  spot.transitTip ||
                  (spot.spotType === 'PARKING'
                    ? 'Tap Drive for turn-by-turn directions to this parking spot.'
                    : 'Tap Directions for live walking or transit routing.'),
                locked: true,
                transitMinutes: 0,
                congestionMinutes: 0,
                spotType: spot.spotType,
                breakCategory: null,
                plannedStayMinutes: 0,
                plannedStartEpochMillis: 0,
                address: spot.address,
              },
              orderedExistingSpots,
              targetIdx,
            );
            showToast(
              spot.spotType === 'PARKING'
                ? `Added parking pin "${spot.name}" as stop #${targetIdx + 1}!`
                : `Added "${spot.name}" as stop #${targetIdx + 1}.`,
            );
          }}
          onImportBulkStops={async (items, replaceExisting) => {
            const ready = items.filter(
              (i) => i.selected && i.latitude !== null && i.longitude !== null,
            );
            if (ready.length === 0) return;

            const maxKm = Math.max(1, plan.totalDistanceKm);
            const existingKept = replaceExisting
              ? orderedExistingSpots.filter((s) => s.spotType === 'BREAK')
              : orderedExistingSpots;

            const builtSpots = ready.map((item) => {
              const rawKm = Math.min(maxKm, Math.max(0.05, item.snappedDistanceKm ?? 0.5));
              const offMeters = item.offCourseMeters ?? 0;
              const offTip =
                offMeters >= 120
                  ? `~${formatDistanceValue(offMeters / 1000, plan.useMiles)} ${
                      item.spotType === 'PARKING'
                        ? 'from course · Tap Drive for parking directions.'
                        : 'off course · Tap Directions for walking route.'
                    }`
                  : item.spotType === 'PARKING'
                    ? 'Tap Drive for turn-by-turn parking directions.'
                    : 'Tap Directions for live routing.';

              return {
                orderIndex: 0,
                name: (item.name.trim() || item.queryAddress).slice(0, 80),
                distanceKm: rawKm,
                latitude: item.latitude as number,
                longitude: item.longitude as number,
                crowdNote: item.note.trim().slice(0, 200),
                transitTip: offTip.slice(0, 200),
                locked: true,
                transitMinutes: 0,
                congestionMinutes: 0,
                spotType: item.spotType,
                breakCategory: null,
                plannedStayMinutes: 0,
                plannedStartEpochMillis: 0,
                address: item.address.trim().slice(0, 160),
              };
            });

            const replaceIds = replaceExisting
              ? spots.filter((s) => s.spotType !== 'BREAK').map((s) => s.id)
              : [];

            await repo.saveItineraryStops(plan.id, [...existingKept, ...builtSpots], replaceIds);
            const pCount = builtSpots.filter((s) => s.spotType === 'PARKING').length;
            const cCount = builtSpots.length - pCount;
            showToast(
              `Imported ${builtSpots.length} stops in order (${cCount} cheer${pCount > 0 ? `, ${pCount} parking` : ''})!`,
            );
          }}
          onAddBreakStop={async (breakArgs) => {
            const targetIdx =
              breakArgs.insertIndex !== null
                ? Math.max(0, Math.min(orderedExistingSpots.length, breakArgs.insertIndex))
                : autoInsertIndexForDistance(breakArgs.distanceKm);
            await repo.insertSpotAt(
              plan.id,
              {
                name: breakArgs.name.trim().slice(0, 80),
                distanceKm: Math.max(0, breakArgs.distanceKm),
                latitude: breakArgs.latitude,
                longitude: breakArgs.longitude,
                crowdNote: breakArgs.note.trim().slice(0, 200),
                transitTip: '',
                locked: true,
                transitMinutes: 0,
                congestionMinutes: 0,
                spotType: 'BREAK',
                breakCategory: breakArgs.category,
                plannedStayMinutes: Math.max(5, Math.min(180, Math.round(breakArgs.plannedStayMinutes))),
                plannedStartEpochMillis: Math.max(0, Math.round(breakArgs.plannedStartEpochMillis)),
                address: '',
              },
              orderedExistingSpots,
              targetIdx,
            );
            showToast(`Added break stop "${breakArgs.name}" as stop #${targetIdx + 1}!`);
          }}
        />
      ) : null}

      {editingBreakItem ? (
        <EditBreakTimeModal
          spot={editingBreakItem.spot}
          currentMeetupEpochMillis={
            editingBreakItem.breakArriveEpochMillis ?? editingBreakItem.runnerEtaEpochMillis
          }
          onClose={() => setEditingBreakItem(null)}
          onSave={async (nextEpochMillis) => {
            await repo.updateBreakStartTime(plan.id, editingBreakItem.spot.id, nextEpochMillis);
            showToast(`Updated meetup time for "${editingBreakItem.spot.name}".`);
          }}
        />
      ) : null}

      {reoptOpen ? (
        <ReoptimizeModal
          plan={plan}
          hasPresetCandidates={Boolean(presetCourse && presetCourse.candidateSpots.length >= 2)}
          onClose={() => setReoptOpen(false)}
          onSaveSettings={handleSaveReoptimize}
        />
      ) : null}

      {editOpen ? (
        <EditPlanDetailsModal
          onCorrectStart={async (expected, corrected) => {
            if (previewActive) return;
            await repo.correctInferredStart(plan.id, expected, corrected);
            showToast('Race clock corrected. Existing split records are unchanged.');
          }}
          plan={plan}
          isOrganizer={isOrganizer}
          currentRoutePointCount={routePoints.length}
          onClose={() => setEditOpen(false)}
          onReplaceCourseRoute={
            isOrganizer && plan.raceStatus !== 'FINISHED'
              ? async (parsed) => {
                  const newRoute = parsed.routePoints;
                  const maxKm = Math.max(1, parsed.totalDistanceKm);
                  const addressRegex = /^\d+[a-zA-Z]?\s+/;
                  const updates: Array<{
                    spotId: string;
                    latitude: number;
                    longitude: number;
                    distanceKm: number;
                    address: string;
                  }> = [];
                  for (const item of schedule) {
                    if (item.isBreakStop) continue;
                    const spot = item.spot;
                    const isAddressOrParking =
                      item.isParkingStop ||
                      (spot.address ?? '').trim().length > 0 ||
                      addressRegex.test(spot.name.trim());
                    if (isAddressOrParking) {
                      const snap = snapPointToRoute(spot.latitude, spot.longitude, newRoute);
                      if (!snap.isFarFromCourse) {
                        updates.push({
                          spotId: spot.id,
                          latitude: spot.latitude,
                          longitude: spot.longitude,
                          distanceKm: Math.min(maxKm, Math.max(0.05, snap.snappedDistanceKm)),
                          address: spot.address ?? '',
                        });
                      }
                    } else {
                      const safeKm = Math.min(maxKm, Math.max(0.05, spot.distanceKm));
                      const pt = interpolatePointAtKm(newRoute, safeKm);
                      updates.push({
                        spotId: spot.id,
                        latitude: pt.lat,
                        longitude: pt.lng,
                        distanceKm: safeKm,
                        address: '',
                      });
                    }
                  }
                  await repo.updatePlanCourseRoute({
                    planId: plan.id,
                    routePoints: newRoute,
                    totalDistanceKm: parsed.totalDistanceKm,
                    spotUpdates: updates,
                  });
                  showToast(
                    updates.length > 0
                      ? `Loaded official route (${newRoute.length} pts) and re-synced ${updates.length} stop pin${updates.length === 1 ? '' : 's'}!`
                      : `Loaded official route (${newRoute.length} pts)!`,
                  );
                }
              : undefined
          }
          onSave={async (details) => {
            await repo.updatePlanDetails({
              planId: plan.id,
              isOrganizer,
              ...details,
            });
            showToast('Plan details updated.');
          }}
        />
      ) : null}

      {shareOpen ? (
        <ShareItineraryModal
          managePreview={isOrganizer ? action => repo.managePlanPreview(plan.id, action) : undefined}
          plan={plan}
          schedule={schedule}
          onClose={() => setShareOpen(false)}
        />
      ) : null}
    </div>
  );
};
