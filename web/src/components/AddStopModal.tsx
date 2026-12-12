import React, { useEffect, useMemo, useState } from 'react';
import {
  Check,
  Coffee,
  Compass,
  Link2,
  Loader2,
  MapPin,
  Plus,
  RefreshCw,
  Trees,
  Users,
  Utensils,
  X,
} from 'lucide-react';
import {
  NearbyBreakPlace,
  NearbyPlacesState,
  getCachedNearbyPlacesInMemory,
  loadNearbyBreakPlaces,
} from '../data/nearbyBreakPlaces';
import {
  BREAK_CATEGORIES,
  BREAK_CATEGORY_LIST,
  BreakCategory,
  CandidateSpot,
  CheerPlan,
  ComputedSpotSchedule,
  KM_PER_MILE,
  RoutePoint,
  SPOT_DIFFICULTY_LABELS,
  SuggestedSpotOption,
  ViewingSpot,
  isBreakStop,
} from '../domain/models';
import { formatClockTime, formatDistance } from '../domain/formatters';
import { resolveBreakLocationInput } from '../domain/locationResolver';
import { interpolatePointAtKm } from '../domain/paceEngine';
import { BreakTimePickerCard } from './BreakTimePickerCard';

export type AddStopTab = 'suggested' | 'custom' | 'break';

interface AddStopModalProps {
  plan: CheerPlan;
  routePoints: RoutePoint[];
  schedule: ComputedSpotSchedule[];
  suggestions: SuggestedSpotOption[];
  pinnedPoint: RoutePoint | null;
  initialTab?: AddStopTab;
  onClose: () => void;
  onAddSuggestedSpot: (candidate: CandidateSpot) => Promise<void>;
  onAddCustomSpot: (spot: {
    name: string;
    distanceKm: number;
    latitude: number;
    longitude: number;
    crowdNote: string;
    transitTip: string;
  }) => Promise<void>;
  onAddBreakStop: (args: {
    name: string;
    category: BreakCategory;
    distanceKm: number;
    latitude: number;
    longitude: number;
    plannedStayMinutes: number;
    plannedStartEpochMillis: number;
    note: string;
  }) => Promise<void>;
}

const STAY_PRESETS = [15, 25, 35, 45, 60, 90];

function CategoryIcon({ category, className }: { category: BreakCategory; className?: string }) {
  switch (category) {
    case 'COFFEE':
      return <Coffee className={className} />;
    case 'FOOD':
      return <Utensils className={className} />;
    case 'REGROUP':
      return <Users className={className} />;
    case 'REST':
      return <Trees className={className} />;
  }
}

export const AddStopModal: React.FC<AddStopModalProps> = ({
  plan,
  routePoints,
  schedule,
  suggestions,
  pinnedPoint,
  initialTab,
  onClose,
  onAddSuggestedSpot,
  onAddCustomSpot,
  onAddBreakStop,
}) => {
  const defaultTab: AddStopTab = pinnedPoint ? 'custom' : (initialTab ?? 'suggested');
  const [activeTab, setActiveTab] = useState<AddStopTab>(defaultTab);
  const [busy, setBusy] = useState(false);
  const [addingCandidateName, setAddingCandidateName] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  // --- Custom Pin state ---
  const defaultKm = pinnedPoint ? pinnedPoint.km : Math.min(plan.totalDistanceKm / 2, 16.0);
  const [customName, setCustomName] = useState(
    pinnedPoint ? `Pin at ${formatDistance(pinnedPoint.km, plan.useMiles)}` : '',
  );
  const [customDistInput, setCustomDistInput] = useState(
    plan.useMiles ? (defaultKm / KM_PER_MILE).toFixed(1) : defaultKm.toFixed(1),
  );
  const [customCrowdNote, setCustomCrowdNote] = useState('');
  const [customTransitTip, setCustomTransitTip] = useState('');

  // --- Break Stop state ---
  const cheerScheduleItems = useMemo(
    () => schedule.filter((item) => !item.isBreakStop),
    [schedule],
  );
  // anchorIndex: -1 = before first cheer spot; 0..n-1 = after cheerScheduleItems[i]
  const [anchorIndex, setAnchorIndex] = useState<number>(() =>
    cheerScheduleItems.length > 0 ? 0 : -1,
  );
  const [breakCategory, setBreakCategory] = useState<BreakCategory>('COFFEE');
  const [breakName, setBreakName] = useState('');
  const [stayMinutes, setStayMinutes] = useState(BREAK_CATEGORIES.COFFEE.defaultStayMinutes);
  const [stayTouched, setStayTouched] = useState(false);
  const [breakNote, setBreakNote] = useState('');

  const [locationInput, setLocationInput] = useState('');
  const [resolvedLoc, setResolvedLoc] = useState<{
    lat: number;
    lng: number;
    label: string;
  } | null>(null);
  const [locationError, setLocationError] = useState<string | null>(null);

  const [nearbyState, setNearbyState] = useState<NearbyPlacesState>({ status: 'idle' });
  const [showAllNearbyCategories, setShowAllNearbyCategories] = useState(false);

  const anchorCoords = useMemo(() => {
    if (anchorIndex >= 0 && anchorIndex < cheerScheduleItems.length) {
      const s = cheerScheduleItems[anchorIndex].spot;
      return { lat: s.latitude, lng: s.longitude, name: s.name };
    }
    if (cheerScheduleItems.length > 0) {
      const s = cheerScheduleItems[0].spot;
      return { lat: s.latitude, lng: s.longitude, name: s.name };
    }
    if (routePoints.length > 0) {
      return { lat: routePoints[0].lat, lng: routePoints[0].lng, name: 'Course Start' };
    }
    return { lat: 42.35, lng: -71.08, name: 'Course Area' };
  }, [anchorIndex, cheerScheduleItems, routePoints]);

  const computeSuggestedMeetupEpoch = (idx: number): number => {
    if (idx < 0) {
      if (cheerScheduleItems.length > 0) {
        return Math.max(
          plan.waveStartEpochMillis - 60 * 60_000,
          cheerScheduleItems[0].runnerEtaEpochMillis - 45 * 60_000,
        );
      }
      return plan.waveStartEpochMillis - 30 * 60_000;
    }
    const anchorItem = cheerScheduleItems[idx];
    if (!anchorItem) return plan.waveStartEpochMillis + 30 * 60_000;
    return anchorItem.runnerEtaEpochMillis + 10 * 60_000;
  };

  const suggestedMeetupEpoch = useMemo(
    () => computeSuggestedMeetupEpoch(anchorIndex),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [anchorIndex, cheerScheduleItems, plan.waveStartEpochMillis],
  );
  const [meetupEpochMillis, setMeetupEpochMillis] = useState<number>(() =>
    computeSuggestedMeetupEpoch(cheerScheduleItems.length > 0 ? 0 : -1),
  );
  const [timeTouched, setTimeTouched] = useState(false);

  useEffect(() => {
    if (!timeTouched) {
      setMeetupEpochMillis(suggestedMeetupEpoch);
    }
  }, [suggestedMeetupEpoch, timeTouched]);

  // Auto-load nearby Overpass break places when Break tab is open or anchor changes
  useEffect(() => {
    if (activeTab !== 'break') return;
    let cancelled = false;
    const cached = getCachedNearbyPlacesInMemory(anchorCoords.lat, anchorCoords.lng);
    if (cached) {
      setNearbyState({ status: 'loaded', places: cached });
      return;
    }
    setNearbyState({ status: 'loading' });
    loadNearbyBreakPlaces(anchorCoords.lat, anchorCoords.lng).then((places) => {
      if (cancelled) return;
      if (places) {
        setNearbyState({ status: 'loaded', places });
      } else {
        setNearbyState({ status: 'unavailable' });
      }
    });
    return () => {
      cancelled = true;
    };
  }, [activeTab, anchorCoords.lat, anchorCoords.lng]);

  const handleRefreshNearby = async () => {
    setNearbyState({ status: 'loading' });
    const places = await loadNearbyBreakPlaces(anchorCoords.lat, anchorCoords.lng, true);
    if (places) {
      setNearbyState({ status: 'loaded', places });
    } else {
      setNearbyState({ status: 'unavailable' });
    }
  };

  const filteredNearbyPlaces = useMemo(() => {
    if (nearbyState.status !== 'loaded') return [];
    if (showAllNearbyCategories) return nearbyState.places.slice(0, 12);
    const matched = nearbyState.places.filter((p) => p.category === breakCategory);
    return matched.length > 0 ? matched : nearbyState.places.slice(0, 8);
  }, [breakCategory, nearbyState, showAllNearbyCategories]);

  const handlePickNearbyPlace = (place: NearbyBreakPlace) => {
    setBreakName(place.name);
    setBreakCategory(place.category);
    if (!stayTouched) {
      setStayMinutes(BREAK_CATEGORIES[place.category].defaultStayMinutes);
    }
    setResolvedLoc({
      lat: place.latitude,
      lng: place.longitude,
      label: `OpenStreetMap · ~${place.estimatedWalkMinutes}m walk`,
    });
    setLocationInput(`${place.latitude.toFixed(5)}, ${place.longitude.toFixed(5)}`);
    setLocationError(null);
    if (!breakNote.trim() && place.subtitle) {
      setBreakNote(place.subtitle);
    }
  };

  const handleResolveLocation = () => {
    setLocationError(null);
    const res = resolveBreakLocationInput(locationInput, anchorCoords.lat, anchorCoords.lng);
    if (res.ok) {
      setResolvedLoc({
        lat: res.location.latitude,
        lng: res.location.longitude,
        label: res.location.sourceLabel,
      });
      if (!breakName.trim() && res.location.suggestedName) {
        setBreakName(res.location.suggestedName);
      }
    } else {
      setResolvedLoc(null);
      setLocationError(res.message);
    }
  };

  const computeBreakDistanceKm = (): number => {
    if (anchorIndex < 0) {
      if (cheerScheduleItems.length > 0) {
        return Math.max(0, cheerScheduleItems[0].spot.distanceKm - 0.05);
      }
      return 0;
    }
    const afterSpot = cheerScheduleItems[anchorIndex]?.spot;
    const nextSpot = cheerScheduleItems[anchorIndex + 1]?.spot;
    if (!afterSpot) return 0;
    if (nextSpot) {
      const span = Math.max(0.02, nextSpot.distanceKm - afterSpot.distanceKm);
      return Math.min(plan.totalDistanceKm, afterSpot.distanceKm + Math.min(0.15, span * 0.25));
    }
    return Math.min(plan.totalDistanceKm, afterSpot.distanceKm + 0.05);
  };

  const handleSubmitCustom = async (e: React.FormEvent) => {
    e.preventDefault();
    const cleanName = customName.trim();
    if (!cleanName) {
      setError('Give this viewing spot a name.');
      return;
    }
    const rawDist = parseFloat(customDistInput);
    if (!Number.isFinite(rawDist) || rawDist < 0) {
      setError('Enter a valid distance along the course.');
      return;
    }
    const km = Math.min(plan.totalDistanceKm, plan.useMiles ? rawDist * KM_PER_MILE : rawDist);
    const coord =
      pinnedPoint && Math.abs(pinnedPoint.km - km) < 0.2
        ? pinnedPoint
        : interpolatePointAtKm(routePoints, km);

    setBusy(true);
    setError(null);
    try {
      await onAddCustomSpot({
        name: cleanName,
        distanceKm: km,
        latitude: coord.lat,
        longitude: coord.lng,
        crowdNote: customCrowdNote.trim(),
        transitTip: customTransitTip.trim(),
      });
      onClose();
    } catch (err) {
      setError((err as Error)?.message || 'Could not add viewing spot.');
    } finally {
      setBusy(false);
    }
  };

  const handleSubmitBreak = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    const cleanName = breakName.trim();
    if (!cleanName) {
      setError('Enter a name for this break stop or pick a nearby suggestion.');
      return;
    }

    let lat = resolvedLoc?.lat ?? anchorCoords.lat;
    let lng = resolvedLoc?.lng ?? anchorCoords.lng;

    // If user typed something in locationInput without clicking Resolve, resolve it now
    if (locationInput.trim() && !resolvedLoc) {
      const res = resolveBreakLocationInput(locationInput, anchorCoords.lat, anchorCoords.lng);
      if (!res.ok) {
        setLocationError(res.message);
        return;
      }
      lat = res.location.latitude;
      lng = res.location.longitude;
    }

    setBusy(true);
    try {
      await onAddBreakStop({
        name: cleanName,
        category: breakCategory,
        distanceKm: computeBreakDistanceKm(),
        latitude: lat,
        longitude: lng,
        plannedStayMinutes: stayMinutes,
        plannedStartEpochMillis: meetupEpochMillis,
        note: breakNote.trim(),
      });
      onClose();
    } catch (err) {
      setError((err as Error)?.message || 'Could not add break stop.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-end justify-center bg-black/50 p-3 sm:items-center sm:p-4"
      role="dialog"
      aria-modal="true"
      aria-label="Expand Your Race-Day Plan"
    >
      <div className="max-h-[92vh] w-full max-w-xl overflow-y-auto rounded-3xl border border-[var(--border)] bg-[var(--surface)] p-5 shadow-xl sm:p-6">
        {/* Header */}
        <div className="flex items-start justify-between gap-3">
          <div>
            <p className="editorial-kicker text-[var(--primary)]">Add to Itinerary</p>
            <h2 className="font-display text-xl font-bold text-[var(--foreground)]">
              Expand Your Race-Day Plan
            </h2>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close modal"
            className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full text-[var(--muted)] hover:bg-[var(--surface-variant)]"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        {/* 3-Tab Switcher */}
        <div className="mt-4 grid grid-cols-3 gap-1.5 rounded-2xl border border-[var(--border)] bg-[var(--background)] p-1">
          {(
            [
              { id: 'suggested', label: 'Suggested', icon: Compass },
              { id: 'custom', label: 'Custom Pin', icon: MapPin },
              { id: 'break', label: 'Food / Break', icon: Coffee },
            ] as const
          ).map((tab) => {
            const Icon = tab.icon;
            const active = activeTab === tab.id;
            return (
              <button
                key={tab.id}
                type="button"
                onClick={() => {
                  setActiveTab(tab.id);
                  setError(null);
                }}
                className={`flex min-h-[42px] items-center justify-center gap-1.5 rounded-xl px-2 text-xs font-semibold transition ${
                  active
                    ? 'bg-[var(--primary)] text-white shadow-xs'
                    : 'text-[var(--muted)] hover:text-[var(--foreground)]'
                }`}
              >
                <Icon className="h-3.5 w-3.5 shrink-0" />
                <span className="truncate">{tab.label}</span>
              </button>
            );
          })}
        </div>

        {/* Tab 1: Difficulty-Ranked Suggested Cheer Spots */}
        {activeTab === 'suggested' ? (
          <div className="mt-4 space-y-2.5">
            <p className="text-xs text-[var(--muted)]">
              Ranked by transfer feasibility against your active (non-skipped) stations.
            </p>
            {suggestions.length === 0 ? (
              <div className="rounded-2xl border border-dashed border-[var(--border)] bg-[var(--background)] p-5 text-center text-xs text-[var(--muted)]">
                No course suggestions available. Use <strong>Custom Pin</strong> or press-and-hold
                the map to add a cheer spot.
              </div>
            ) : (
              <div className="max-h-[54vh] space-y-2 overflow-y-auto pr-0.5">
                {suggestions.map((opt) => {
                  const diffBadge =
                    opt.difficulty === 'EASY'
                      ? 'bg-[var(--secondary-container)] text-[var(--on-secondary-container)]'
                      : opt.difficulty === 'TIGHT'
                        ? 'bg-[var(--accent-container)] text-[var(--on-accent-container)]'
                        : 'bg-[var(--destructive-container)] text-[var(--on-destructive-container)]';
                  const isAdding = addingCandidateName === opt.candidate.name;

                  return (
                    <div
                      key={`${opt.candidate.name}-${opt.candidate.distanceKm}`}
                      className={`rounded-2xl border p-3.5 transition ${
                        opt.alreadyInPlan
                          ? 'border-[var(--border)]/70 bg-[var(--background)]/60 opacity-70'
                          : 'border-[var(--border)] bg-[var(--background)]'
                      }`}
                    >
                      <div className="flex items-start justify-between gap-2.5">
                        <div className="min-w-0">
                          <div className="flex flex-wrap items-center gap-1.5">
                            <span className="font-display text-sm font-bold text-[var(--foreground)]">
                              {opt.candidate.name}
                            </span>
                            <span className={`rounded-full px-2 py-0.5 text-[10px] font-bold ${diffBadge}`}>
                              {SPOT_DIFFICULTY_LABELS[opt.difficulty]}
                            </span>
                          </div>
                          <div className="font-mono-num mt-0.5 text-[11px] font-semibold text-[var(--muted)]">
                            {formatDistance(opt.candidate.distanceKm, plan.useMiles)} · ETA{' '}
                            {formatClockTime(opt.runnerEtaEpochMillis)}
                          </div>
                          <p className="mt-1 text-xs text-[var(--foreground)]/85">
                            {opt.reasonText}
                          </p>
                          {opt.candidate.transitTip ? (
                            <p className="mt-0.5 text-[11px] text-[var(--secondary)]">
                              {opt.candidate.transitTip}
                            </p>
                          ) : null}
                        </div>

                        {opt.alreadyInPlan ? (
                          <span className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-[var(--surface-variant)] px-2.5 py-1.5 text-[11px] font-semibold text-[var(--muted)]">
                            <Check className="h-3.5 w-3.5" />
                            In Plan
                          </span>
                        ) : (
                          <button
                            type="button"
                            disabled={busy}
                            onClick={async () => {
                              setBusy(true);
                              setAddingCandidateName(opt.candidate.name);
                              setError(null);
                              try {
                                await onAddSuggestedSpot(opt.candidate);
                                onClose();
                              } catch (err) {
                                setError(
                                  (err as Error)?.message || 'Could not add suggested spot.',
                                );
                              } finally {
                                setBusy(false);
                                setAddingCandidateName(null);
                              }
                            }}
                            className="inline-flex min-h-[38px] shrink-0 items-center gap-1 rounded-xl bg-[var(--primary)] px-3 text-xs font-semibold text-white hover:bg-[var(--primary-dark)] disabled:opacity-50"
                          >
                            <Plus className="h-3.5 w-3.5" />
                            {isAdding ? 'Adding…' : 'Add'}
                          </button>
                        )}
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
            {error ? (
              <p className="rounded-xl bg-[var(--destructive-container)] px-3 py-2 text-xs text-[var(--on-destructive-container)]">
                {error}
              </p>
            ) : null}
          </div>
        ) : null}

        {/* Tab 2: Custom Course Pin */}
        {activeTab === 'custom' ? (
          <form onSubmit={handleSubmitCustom} className="mt-4 space-y-3.5">
            {pinnedPoint ? (
              <p className="rounded-xl bg-[var(--secondary-container)] px-3 py-2 text-xs font-medium text-[var(--on-secondary-container)]">
                Pinned on course at {formatDistance(pinnedPoint.km, plan.useMiles)}
              </p>
            ) : null}

            <div>
              <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                Spot Name
              </label>
              <input
                type="text"
                value={customName}
                maxLength={80}
                onChange={(e) => setCustomName(e.target.value)}
                placeholder="e.g. Corner of 1st Ave & 72nd"
                className="w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
              />
            </div>

            <div>
              <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                Course Marker ({plan.useMiles ? 'Miles' : 'Kilometers'})
              </label>
              <input
                type="number"
                step="0.1"
                min="0"
                value={customDistInput}
                onChange={(e) => setCustomDistInput(e.target.value)}
                className="font-mono-num w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm font-semibold text-[var(--foreground)]"
              />
            </div>

            <div>
              <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                Curb / Sightline Note (optional)
              </label>
              <input
                type="text"
                value={customCrowdNote}
                maxLength={200}
                onChange={(e) => setCustomCrowdNote(e.target.value)}
                placeholder="e.g. Stand on the sunny north curb by the coffee shop"
                className="w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm text-[var(--foreground)]"
              />
            </div>

            <div>
              <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                Transit / Parking Tip (optional)
              </label>
              <input
                type="text"
                value={customTransitTip}
                maxLength={200}
                onChange={(e) => setCustomTransitTip(e.target.value)}
                placeholder="e.g. Green Line to Kenmore, 3 min walk"
                className="w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm text-[var(--foreground)]"
              />
            </div>

            {error ? (
              <p className="rounded-xl bg-[var(--destructive-container)] px-3 py-2 text-xs text-[var(--on-destructive-container)]">
                {error}
              </p>
            ) : null}

            <div className="flex gap-2.5 pt-1">
              <button
                type="button"
                onClick={onClose}
                className="min-h-[46px] flex-1 rounded-2xl border border-[var(--border)] px-4 text-sm font-semibold text-[var(--muted)]"
              >
                Cancel
              </button>
              <button
                type="submit"
                disabled={busy}
                className="min-h-[46px] flex-1 rounded-2xl bg-[var(--primary)] px-4 text-sm font-semibold text-white hover:bg-[var(--primary-dark)] disabled:opacity-50"
              >
                {busy ? 'Adding…' : 'Add Spot'}
              </button>
            </div>
          </form>
        ) : null}

        {/* Tab 3: Food / Coffee / Regroup / Rest Break Stop */}
        {activeTab === 'break' ? (
          <form onSubmit={handleSubmitBreak} className="mt-4 space-y-4">
            {/* Category Selector (non-clipping responsive layout) */}
            <div>
              <label className="mb-1.5 block text-xs font-semibold text-[var(--muted)]">
                Category
              </label>
              <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
                {BREAK_CATEGORY_LIST.map((cat) => {
                  const cfg = BREAK_CATEGORIES[cat];
                  const selected = breakCategory === cat;
                  return (
                    <button
                      key={cat}
                      type="button"
                      onClick={() => {
                        setBreakCategory(cat);
                        if (!stayTouched) {
                          setStayMinutes(cfg.defaultStayMinutes);
                        }
                      }}
                      className={`flex min-h-[54px] flex-col items-center justify-center gap-1 rounded-2xl border px-2 py-2 text-center transition ${
                        selected
                          ? 'border-[var(--accent)] bg-[var(--accent-container)] text-[var(--on-accent-container)]'
                          : 'border-[var(--border)] bg-[var(--background)] text-[var(--muted)] hover:text-[var(--foreground)]'
                      }`}
                    >
                      <CategoryIcon category={cat} className="h-4 w-4 shrink-0" />
                      <span className="text-xs leading-tight font-bold">{cfg.shortLabel}</span>
                    </button>
                  );
                })}
              </div>
            </div>

            {/* Itinerary Anchor Placement */}
            <div>
              <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                Schedule Position
              </label>
              <select
                value={anchorIndex}
                onChange={(e) => {
                  setAnchorIndex(parseInt(e.target.value, 10));
                  setTimeTouched(false);
                }}
                aria-label="Schedule position for break stop"
                className="min-h-[44px] w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3 text-xs font-semibold text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
              >
                <option value={-1}>
                  Before first cheer spot
                  {cheerScheduleItems[0] ? ` (${cheerScheduleItems[0].spot.name})` : ''}
                </option>
                {cheerScheduleItems.map((item, idx) => (
                  <option key={item.spot.id} value={idx}>
                    After #{idx + 1} {item.spot.name} (ETA{' '}
                    {formatClockTime(item.runnerEtaEpochMillis)})
                  </option>
                ))}
              </select>
            </div>

            {/* Nearby Place Suggestions (OpenStreetMap Overpass, cached 7 days) */}
            <div className="rounded-2xl border border-[var(--border)] bg-[var(--background)] p-3.5">
              <div className="flex items-center justify-between gap-2">
                <div className="min-w-0">
                  <div className="text-xs font-bold text-[var(--foreground)]">
                    Nearby {BREAK_CATEGORIES[breakCategory].shortLabel} Places
                  </div>
                  <div className="truncate text-[11px] text-[var(--muted)]">
                    Near {anchorCoords.name} · OpenStreetMap
                  </div>
                </div>
                <div className="flex shrink-0 items-center gap-1.5">
                  <button
                    type="button"
                    onClick={() => setShowAllNearbyCategories((v) => !v)}
                    className={`rounded-lg border px-2 py-1 text-[11px] font-semibold transition ${
                      showAllNearbyCategories
                        ? 'border-[var(--accent)] bg-[var(--accent-container)] text-[var(--on-accent-container)]'
                        : 'border-[var(--border)] bg-[var(--surface)] text-[var(--muted)]'
                    }`}
                  >
                    {showAllNearbyCategories ? 'Showing All' : 'All Types'}
                  </button>
                  <button
                    type="button"
                    onClick={handleRefreshNearby}
                    aria-label="Refresh nearby places"
                    className="flex h-7 w-7 items-center justify-center rounded-lg border border-[var(--border)] bg-[var(--surface)] text-[var(--muted)] hover:text-[var(--foreground)]"
                  >
                    <RefreshCw
                      className={`h-3.5 w-3.5 ${nearbyState.status === 'loading' ? 'animate-spin' : ''}`}
                    />
                  </button>
                </div>
              </div>

              {nearbyState.status === 'loading' ? (
                <div className="mt-3 flex items-center gap-2 text-xs text-[var(--muted)]">
                  <Loader2 className="h-4 w-4 animate-spin text-[var(--accent)]" />
                  <span>Finding nearby cafes, restaurants, and parks…</span>
                </div>
              ) : nearbyState.status === 'loaded' && filteredNearbyPlaces.length > 0 ? (
                <div className="mt-2.5 flex max-h-40 flex-col gap-1.5 overflow-y-auto pr-0.5">
                  {filteredNearbyPlaces.map((place) => {
                    const isPicked =
                      breakName === place.name &&
                      resolvedLoc &&
                      Math.abs(resolvedLoc.lat - place.latitude) < 0.0001;
                    return (
                      <button
                        key={`${place.id}-${place.name}`}
                        type="button"
                        onClick={() => handlePickNearbyPlace(place)}
                        className={`flex items-center justify-between gap-2 rounded-xl border px-3 py-2 text-left transition ${
                          isPicked
                            ? 'border-[var(--accent)] bg-[var(--accent-container)] text-[var(--on-accent-container)]'
                            : 'border-[var(--border)] bg-[var(--surface)] hover:border-[var(--accent)]/60'
                        }`}
                      >
                        <div className="min-w-0">
                          <div className="truncate text-xs font-bold text-[var(--foreground)]">
                            {place.name}
                          </div>
                          <div className="truncate text-[11px] text-[var(--muted)]">
                            {place.subtitle}
                          </div>
                        </div>
                        <span className="font-mono-num shrink-0 text-[11px] font-semibold text-[var(--accent)]">
                          ~{place.estimatedWalkMinutes}m walk
                        </span>
                      </button>
                    );
                  })}
                </div>
              ) : nearbyState.status === 'unavailable' ? (
                <p className="mt-2 text-[11px] text-[var(--muted)]">
                  Nearby suggestions unavailable offline. Enter the place name and Plus Code below.
                </p>
              ) : (
                <p className="mt-2 text-[11px] text-[var(--muted)]">
                  No mapped places in this immediate radius. Enter any spot below.
                </p>
              )}
            </div>

            {/* Name */}
            <div>
              <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                Place Name *
              </label>
              <input
                type="text"
                value={breakName}
                maxLength={80}
                onChange={(e) => setBreakName(e.target.value)}
                placeholder="e.g. Tatte Bakery, Peet's Coffee, Courtyard Meetup"
                className="w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
              />
            </div>

            {/* Flexible Location Input: Plus Code / Full Google Maps URL / Lat,Lng */}
            <div>
              <label className="mb-1 flex items-center gap-1.5 text-xs font-semibold text-[var(--muted)]">
                <Link2 className="h-3.5 w-3.5" />
                Location (Plus Code, Google Maps URL, or Lat/Lng)
              </label>
              <div className="flex gap-2">
                <input
                  type="text"
                  value={locationInput}
                  onChange={(e) => {
                    setLocationInput(e.target.value);
                    setResolvedLoc(null);
                    setLocationError(null);
                  }}
                  placeholder="e.g. 8VWX+2G or google.com/maps/place/..."
                  className="min-w-0 flex-1 rounded-xl border border-[var(--border)] bg-[var(--background)] px-3 py-2 text-xs text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
                />
                <button
                  type="button"
                  onClick={handleResolveLocation}
                  disabled={!locationInput.trim()}
                  className="min-h-[40px] shrink-0 rounded-xl border border-[var(--border)] bg-[var(--surface-variant)] px-3 text-xs font-semibold text-[var(--foreground)] hover:border-[var(--primary)] disabled:opacity-45"
                >
                  Resolve
                </button>
              </div>
              {resolvedLoc ? (
                <p className="mt-1 text-[11px] font-semibold text-[var(--secondary)]">
                  ✓ {resolvedLoc.label} ({resolvedLoc.lat.toFixed(4)}, {resolvedLoc.lng.toFixed(4)})
                </p>
              ) : locationError ? (
                <p className="mt-1 text-[11px] text-[var(--destructive)]">{locationError}</p>
              ) : (
                <p className="mt-1 text-[11px] text-[var(--muted)]">
                  Optional — leave blank to pin right next to {anchorCoords.name}. Plus Codes work
                  100% offline.
                </p>
              )}
            </div>

            {/* Compact Wave Gun Time-style Break Time Picker */}
            <BreakTimePickerCard
              label="Meetup Time"
              valueEpochMillis={meetupEpochMillis}
              autoSuggestedEpochMillis={suggestedMeetupEpoch}
              onChangeEpochMillis={(next) => {
                setMeetupEpochMillis(next);
                setTimeTouched(true);
              }}
              helperText="Set the exact time your crew plans to meet here."
            />

            {/* Stay Duration Chips */}
            <div>
              <label className="mb-1.5 block text-xs font-semibold text-[var(--muted)]">
                Planned Stay Duration
              </label>
              <div className="grid grid-cols-6 gap-1.5">
                {STAY_PRESETS.map((mins) => (
                  <button
                    key={mins}
                    type="button"
                    onClick={() => {
                      setStayMinutes(mins);
                      setStayTouched(true);
                    }}
                    className={`font-mono-num min-h-[38px] rounded-xl border text-xs font-semibold transition ${
                      stayMinutes === mins
                        ? 'border-[var(--accent)] bg-[var(--accent-container)] text-[var(--on-accent-container)]'
                        : 'border-[var(--border)] bg-[var(--background)] text-[var(--muted)]'
                    }`}
                  >
                    {mins}m
                  </button>
                ))}
              </div>
            </div>

            {/* Note */}
            <div>
              <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                Crew Note (optional)
              </label>
              <input
                type="text"
                value={breakNote}
                maxLength={200}
                onChange={(e) => setBreakNote(e.target.value)}
                placeholder="e.g. Grabbing coffee before heading to the rail"
                className="w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm text-[var(--foreground)]"
              />
            </div>

            {error ? (
              <p className="rounded-xl bg-[var(--destructive-container)] px-3 py-2 text-xs text-[var(--on-destructive-container)]">
                {error}
              </p>
            ) : null}

            <div className="flex gap-2.5 pt-1">
              <button
                type="button"
                onClick={onClose}
                className="min-h-[46px] flex-1 rounded-2xl border border-[var(--border)] px-4 text-sm font-semibold text-[var(--muted)]"
              >
                Cancel
              </button>
              <button
                type="submit"
                disabled={busy}
                className="min-h-[46px] flex-1 rounded-2xl bg-[var(--accent)] px-4 text-sm font-semibold text-white hover:opacity-90 disabled:opacity-50"
              >
                {busy ? 'Adding…' : 'Add Break Stop'}
              </button>
            </div>
          </form>
        ) : null}
      </div>
    </div>
  );
};

/* ── Edit Break Meetup Time Modal ── */
interface EditBreakTimeModalProps {
  spot: ViewingSpot;
  currentMeetupEpochMillis: number;
  onClose: () => void;
  onSave: (plannedStartEpochMillis: number) => Promise<void>;
}

export const EditBreakTimeModal: React.FC<EditBreakTimeModalProps> = ({
  spot,
  currentMeetupEpochMillis,
  onClose,
  onSave,
}) => {
  const [epochMillis, setEpochMillis] = useState(
    spot.plannedStartEpochMillis > 0 ? spot.plannedStartEpochMillis : currentMeetupEpochMillis,
  );
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (!isBreakStop(spot)) return null;

  const handleSave = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await onSave(epochMillis);
      onClose();
    } catch (err) {
      setError((err as Error)?.message || 'Could not update meetup time.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-end justify-center bg-black/50 p-3 sm:items-center sm:p-4"
      role="dialog"
      aria-modal="true"
      aria-label={`Edit meetup time for ${spot.name}`}
    >
      <div className="w-full max-w-md rounded-3xl border border-[var(--border)] bg-[var(--surface)] p-5 shadow-xl sm:p-6">
        <div className="flex items-start justify-between gap-3">
          <div>
            <p className="editorial-kicker text-[var(--accent)]">Break Timing</p>
            <h2 className="font-display text-lg font-bold text-[var(--foreground)]">
              {spot.name}
            </h2>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close modal"
            className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full text-[var(--muted)] hover:bg-[var(--surface-variant)]"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        <form onSubmit={handleSave} className="mt-4 space-y-4">
          <BreakTimePickerCard
            label="Break Meetup Time"
            valueEpochMillis={epochMillis}
            onChangeEpochMillis={setEpochMillis}
            helperText={`Planned stay: ${spot.plannedStayMinutes || 25}m · Syncs to your crew immediately.`}
          />

          {error ? (
            <p className="rounded-xl bg-[var(--destructive-container)] px-3 py-2 text-xs text-[var(--on-destructive-container)]">
              {error}
            </p>
          ) : null}

          <div className="flex gap-2.5">
            <button
              type="button"
              onClick={onClose}
              className="min-h-[44px] flex-1 rounded-2xl border border-[var(--border)] px-4 text-sm font-semibold text-[var(--muted)]"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={busy}
              className="min-h-[44px] flex-1 rounded-2xl bg-[var(--primary)] px-4 text-sm font-semibold text-white hover:bg-[var(--primary-dark)] disabled:opacity-50"
            >
              {busy ? 'Saving…' : 'Save Time'}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
};
