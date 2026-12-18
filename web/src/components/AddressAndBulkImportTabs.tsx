import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertTriangle,
  ArrowDown,
  ArrowUp,
  Car,
  CheckCircle2,
  Flag,
  Loader2,
  MapPin,
  RefreshCw,
  Search,
  X,
} from 'lucide-react';
import {
  BulkAddressPreviewItem,
  GeocodedAddressMatch,
  geocodeBulkAddressList,
  geocodeSingleAddress,
  resolveCourseRegionHint,
} from '../data/addressGeocoder';
import { parseAddressList } from '../domain/addressImport';
import { formatDistance, formatDistanceValue } from '../domain/formatters';
import {
  CheerPlan,
  ComputedSpotSchedule,
  KM_PER_MILE,
  MAX_ITINERARY_STOPS,
  RoutePoint,
  SpotType,
} from '../domain/models';
import { interpolatePointAtKm } from '../domain/paceEngine';

export interface SingleAddressSpotPayload {
  name: string;
  address: string;
  distanceKm: number;
  latitude: number;
  longitude: number;
  spotType: SpotType;
  crowdNote: string;
  transitTip: string;
  insertIndex: number | null;
}

interface PinOrAddressTabProps {
  plan: CheerPlan;
  routePoints: RoutePoint[];
  schedule: ComputedSpotSchedule[];
  pinnedPoint: RoutePoint | null;
  initialSpotType?: SpotType;
  onCancel: () => void;
  onAddByCourseMile: (spot: {
    name: string;
    distanceKm: number;
    latitude: number;
    longitude: number;
    crowdNote: string;
    transitTip: string;
    insertIndex: number | null;
  }) => Promise<void>;
  onAddByAddress: (spot: SingleAddressSpotPayload) => Promise<void>;
}

export const PinOrAddressTabContent: React.FC<PinOrAddressTabProps> = ({
  plan,
  routePoints,
  schedule,
  pinnedPoint,
  initialSpotType = 'CHEER',
  onCancel,
  onAddByCourseMile,
  onAddByAddress,
}) => {
  const [spotType, setSpotType] = useState<SpotType>(initialSpotType);
  const [useAddressLookup, setUseAddressLookup] = useState<boolean>(
    initialSpotType === 'PARKING' || pinnedPoint === null,
  );

  const defaultKm = pinnedPoint ? pinnedPoint.km : Math.min(plan.totalDistanceKm / 2, 16.0);
  const [name, setName] = useState(
    pinnedPoint ? `Pin at ${formatDistance(pinnedPoint.km, plan.useMiles)}` : '',
  );
  const [distInput, setDistInput] = useState(
    plan.useMiles ? (defaultKm / KM_PER_MILE).toFixed(1) : defaultKm.toFixed(1),
  );
  const [addressQuery, setAddressQuery] = useState('');
  const [regionHint, setRegionHint] = useState('');
  const [isSearching, setIsSearching] = useState(false);
  const [resolvedMatch, setResolvedMatch] = useState<GeocodedAddressMatch | null>(null);
  const [searchError, setSearchError] = useState<string | null>(null);
  const [insertIndexStr, setInsertIndexStr] = useState<string>('');
  const [note, setNote] = useState('');
  const [transitTip, setTransitTip] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const selectedInsertIndex: number | null = useMemo(() => {
    if (insertIndexStr === '') return null;
    const parsed = parseInt(insertIndexStr, 10);
    return Number.isFinite(parsed) ? Math.max(0, Math.min(schedule.length, parsed)) : null;
  }, [insertIndexStr, schedule.length]);

  const autoInsertPosition = useMemo(() => {
    let targetKm: number | null = null;
    if (useAddressLookup) {
      targetKm = resolvedMatch?.snappedDistanceKm ?? null;
    } else {
      const parsed = parseFloat(distInput);
      if (Number.isFinite(parsed) && parsed >= 0) {
        targetKm = Math.min(plan.totalDistanceKm, plan.useMiles ? parsed * KM_PER_MILE : parsed);
      }
    }
    if (targetKm === null) return null;
    const idx = schedule.findIndex((item) => item.spot.distanceKm > targetKm);
    return idx < 0 ? schedule.length + 1 : idx + 1;
  }, [distInput, plan.totalDistanceKm, plan.useMiles, resolvedMatch, schedule, useAddressLookup]);

  useEffect(() => {
    const controller = new AbortController();
    resolveCourseRegionHint(plan.presetCourseId, routePoints, controller.signal)
      .then((hint) => setRegionHint(hint))
      .catch(() => {});
    return () => controller.abort();
  }, [plan.presetCourseId, routePoints]);

  const handleLocateAddress = async () => {
    if (!addressQuery.trim()) return;
    setIsSearching(true);
    setSearchError(null);
    setError(null);
    try {
      const hint =
        regionHint ||
        (await resolveCourseRegionHint(plan.presetCourseId, routePoints).then((h) => {
          setRegionHint(h);
          return h;
        }));
      const res = await geocodeSingleAddress({
        rawInput: addressQuery,
        routePoints,
        regionHint: hint,
      });
      if (res.ok) {
        setResolvedMatch(res.match);
        if (!name.trim()) {
          setName(res.match.suggestedName);
        }
      } else {
        setResolvedMatch(null);
        setSearchError(res.message);
      }
    } catch (err) {
      setSearchError((err as Error)?.message || 'Address lookup failed.');
    } finally {
      setIsSearching(false);
    }
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);

    if (useAddressLookup) {
      if (!resolvedMatch) {
        setError('Click Find to locate the street address before adding.');
        return;
      }
      const computedTip =
        transitTip.trim() ||
        (resolvedMatch.isOffCourse
          ? `~${formatDistanceValue(resolvedMatch.offCourseMeters / 1000, plan.useMiles)} from course`
          : '');

      setBusy(true);
      try {
        await onAddByAddress({
          name: name.trim() || resolvedMatch.suggestedName,
          address: resolvedMatch.displayAddress,
          distanceKm: Math.min(plan.totalDistanceKm, Math.max(0.05, resolvedMatch.snappedDistanceKm)),
          latitude: resolvedMatch.latitude,
          longitude: resolvedMatch.longitude,
          spotType,
          crowdNote: note.trim(),
          transitTip: computedTip,
          insertIndex: selectedInsertIndex,
        });
      } catch (err) {
        setError((err as Error)?.message || 'Could not add stop.');
      } finally {
        setBusy(false);
      }
      return;
    }

    const cleanName = name.trim();
    if (!cleanName) {
      setError('Give this viewing spot a name.');
      return;
    }
    const rawDist = parseFloat(distInput);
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
    try {
      await onAddByCourseMile({
        name: cleanName,
        distanceKm: km,
        latitude: coord.lat,
        longitude: coord.lng,
        crowdNote: note.trim(),
        transitTip: transitTip.trim(),
        insertIndex: selectedInsertIndex,
      });
    } catch (err) {
      setError((err as Error)?.message || 'Could not add viewing spot.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <form onSubmit={handleSubmit} className="mt-4 space-y-3.5">
      {/* Stop Type Toggle: Cheer Spot vs Parking Pin */}
      <div className="grid grid-cols-2 gap-2">
        <button
          type="button"
          onClick={() => setSpotType('CHEER')}
          className={`flex min-h-[46px] items-center justify-center gap-2 rounded-2xl border px-3 text-xs font-bold transition ${
            spotType === 'CHEER'
              ? 'border-[var(--primary)] bg-[var(--primary-container)] text-[var(--on-primary-container)]'
              : 'border-[var(--border)] bg-[var(--background)] text-[var(--muted)] hover:text-[var(--foreground)]'
          }`}
        >
          <Flag className="h-4 w-4" />
          Cheer Spot
        </button>
        <button
          type="button"
          onClick={() => {
            setSpotType('PARKING');
            setUseAddressLookup(true);
          }}
          className={`flex min-h-[46px] items-center justify-center gap-2 rounded-2xl border px-3 text-xs font-bold transition ${
            spotType === 'PARKING'
              ? 'border-[var(--parking)] bg-[var(--parking-container)] text-[var(--on-parking-container)]'
              : 'border-[var(--border)] bg-[var(--background)] text-[var(--muted)] hover:text-[var(--foreground)]'
          }`}
        >
          <Car className="h-4 w-4" />
          Parking Pin
        </button>
      </div>

      {/* Cheer placement mode toggle */}
      {spotType === 'CHEER' ? (
        <div className="flex gap-2">
          <button
            type="button"
            onClick={() => setUseAddressLookup(true)}
            className={`min-h-[36px] flex-1 rounded-xl border px-3 text-xs font-semibold transition ${
              useAddressLookup
                ? 'border-[var(--primary)] bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                : 'border-[var(--border)] bg-[var(--background)] text-[var(--muted)]'
            }`}
          >
            By Street Address
          </button>
          <button
            type="button"
            onClick={() => setUseAddressLookup(false)}
            className={`min-h-[36px] flex-1 rounded-xl border px-3 text-xs font-semibold transition ${
              !useAddressLookup
                ? 'border-[var(--primary)] bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                : 'border-[var(--border)] bg-[var(--background)] text-[var(--muted)]'
            }`}
          >
            By Course {plan.useMiles ? 'Mile' : 'Km'}
          </button>
        </div>
      ) : null}

      {useAddressLookup ? (
        <div className="space-y-2.5">
          <div>
            <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
              {spotType === 'PARKING' ? 'Parking Street Address' : 'Cheer Spot Street Address'}
              {regionHint ? ` · Biased to ${regionHint}` : ''}
            </label>
            <div className="flex gap-2">
              <input
                type="text"
                value={addressQuery}
                maxLength={180}
                onChange={(e) => {
                  setAddressQuery(e.target.value);
                  setSearchError(null);
                  if (resolvedMatch) setResolvedMatch(null);
                }}
                onKeyDown={(e) => {
                  if (e.key === 'Enter' && !resolvedMatch) {
                    e.preventDefault();
                    void handleLocateAddress();
                  }
                }}
                placeholder="e.g. 508 Madison Street SE, Plus Code, or Maps link"
                className="min-w-0 flex-1 rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
              />
              <button
                type="button"
                onClick={() => void handleLocateAddress()}
                disabled={!addressQuery.trim() || isSearching}
                className="inline-flex min-h-[44px] shrink-0 items-center gap-1.5 rounded-xl border border-[var(--border)] bg-[var(--surface-variant)] px-3.5 text-xs font-semibold text-[var(--foreground)] hover:border-[var(--primary)] disabled:opacity-45"
              >
                {isSearching ? (
                  <Loader2 className="h-4 w-4 animate-spin" />
                ) : (
                  <Search className="h-4 w-4" />
                )}
                Find
              </button>
            </div>
            {searchError ? (
              <p className="mt-1 text-xs text-[var(--destructive)]">{searchError}</p>
            ) : null}
          </div>

          {resolvedMatch ? (
            <div
              className={`rounded-2xl border p-3 text-xs ${
                resolvedMatch.isFarFromCourse
                  ? 'border-[var(--destructive)]/50 bg-[var(--destructive-container)] text-[var(--on-destructive-container)]'
                  : 'border-[var(--secondary)]/40 bg-[var(--secondary-container)]/75 text-[var(--on-secondary-container)]'
              }`}
            >
              <div className="flex items-start justify-between gap-2">
                <div className="flex items-center gap-1.5 font-bold">
                  {resolvedMatch.isFarFromCourse ? (
                    <AlertTriangle className="h-4 w-4 shrink-0" />
                  ) : (
                    <CheckCircle2 className="h-4 w-4 shrink-0" />
                  )}
                  <span className="font-mono-num">
                    Snapped to {formatDistance(resolvedMatch.snappedDistanceKm, plan.useMiles)}
                  </span>
                </div>
                <button
                  type="button"
                  onClick={() => setResolvedMatch(null)}
                  aria-label="Clear located address"
                  className="rounded-lg p-1 opacity-75 hover:opacity-100"
                >
                  <X className="h-3.5 w-3.5" />
                </button>
              </div>
              <p className="mt-1 opacity-90">{resolvedMatch.displayAddress}</p>
              {resolvedMatch.isFarFromCourse ? (
                <p className="mt-1 font-semibold">
                  Warning: Over 9 miles from the race route — try adding city &amp; state.
                </p>
              ) : resolvedMatch.isOffCourse ? (
                <p className="mt-1 opacity-85">
                  Exact pin kept · ~
                  {formatDistanceValue(resolvedMatch.offCourseMeters / 1000, plan.useMiles)} walk to
                  course
                </p>
              ) : null}
            </div>
          ) : null}

        </div>
      ) : (
        <div className="space-y-3">
          {pinnedPoint ? (
            <p className="rounded-xl bg-[var(--secondary-container)] px-3 py-2 text-xs font-medium text-[var(--on-secondary-container)]">
              Pinned on course at {formatDistance(pinnedPoint.km, plan.useMiles)}
            </p>
          ) : null}
          <div>
            <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
              Course Marker ({plan.useMiles ? 'Miles' : 'Kilometers'})
            </label>
            <input
              type="number"
              step="0.1"
              min="0"
              value={distInput}
              onChange={(e) => setDistInput(e.target.value)}
              className="font-mono-num w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm font-semibold text-[var(--foreground)]"
            />
          </div>
        </div>
      )}

      {schedule.length > 0 ? (
        <div>
          <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
            Itinerary Order
          </label>
          <select
            aria-label="Itinerary order for new stop"
            value={insertIndexStr}
            onChange={(e) => setInsertIndexStr(e.target.value)}
            className="min-h-[44px] w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3 text-xs font-semibold text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
          >
            <option value="">
              {autoInsertPosition !== null
                ? `Auto (#${autoInsertPosition} by course ${plan.useMiles ? 'mile' : 'km'})`
                : `Auto (by course ${plan.useMiles ? 'mile' : 'km'})`}
            </option>
            <option value="0">1st · Start of itinerary</option>
            {schedule.map((item, idx) => {
              const typeTag = item.isParkingStop
                ? 'Parking'
                : item.isBreakStop
                  ? 'Break'
                  : 'Cheer';
              return (
                <option key={item.spot.id} value={String(idx + 1)}>
                  After #{idx + 1} · {item.spot.name} ({typeTag})
                </option>
              );
            })}
          </select>
        </div>
      ) : null}

      <div>
        <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
          {spotType === 'PARKING' ? 'Parking Label' : 'Spot Name / Intersection'}
        </label>
        <input
          type="text"
          value={name}
          maxLength={80}
          onChange={(e) => setName(e.target.value)}
          placeholder={
            spotType === 'PARKING'
              ? 'e.g. Finish Line Garage, St Clair Lot'
              : 'e.g. Corner of Madison St SE'
          }
          className="w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
        />
      </div>

      <div>
        <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
          {spotType === 'PARKING' ? 'Parking Note (Garage, Fee, Walk)' : 'Curb / Landmark Note (optional)'}
        </label>
        <input
          type="text"
          value={note}
          maxLength={200}
          onChange={(e) => setNote(e.target.value)}
          placeholder={
            spotType === 'PARKING'
              ? 'e.g. Enter off St Clair Ave, 6 min walk to finish'
              : 'e.g. Stand on the sunny curb by the library steps'
          }
          className="w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm text-[var(--foreground)]"
        />
      </div>

      {spotType === 'CHEER' && !useAddressLookup ? (
        <div>
          <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
            Transit / Walking Tip (optional)
          </label>
          <input
            type="text"
            value={transitTip}
            maxLength={200}
            onChange={(e) => setTransitTip(e.target.value)}
            placeholder="e.g. Green Line to Kenmore, 3 min walk"
            className="w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm text-[var(--foreground)]"
          />
        </div>
      ) : null}

      {error ? (
        <p className="rounded-xl bg-[var(--destructive-container)] px-3 py-2 text-xs text-[var(--on-destructive-container)]">
          {error}
        </p>
      ) : null}

      <div className="flex gap-2.5 pt-1">
        <button
          type="button"
          onClick={onCancel}
          className="min-h-[46px] flex-1 rounded-2xl border border-[var(--border)] px-4 text-sm font-semibold text-[var(--muted)]"
        >
          Cancel
        </button>
        <button
          type="submit"
          disabled={busy || (useAddressLookup && !resolvedMatch)}
          className={`min-h-[46px] flex-1 rounded-2xl px-4 text-sm font-semibold text-white transition disabled:opacity-50 ${
            spotType === 'PARKING'
              ? 'bg-[var(--parking)] hover:opacity-90'
              : 'bg-[var(--primary)] hover:bg-[var(--primary-dark)]'
          }`}
        >
          {busy
            ? 'Adding…'
            : spotType === 'PARKING'
              ? 'Add Parking Pin'
              : 'Add Cheer Spot'}
        </button>
      </div>
    </form>
  );
};

interface BulkImportTabProps {
  plan: CheerPlan;
  routePoints: RoutePoint[];
  existingStopCount: number;
  existingNonBreakCount: number;
  onCancel: () => void;
  onImportStops: (items: BulkAddressPreviewItem[], replaceExisting: boolean) => Promise<void>;
}

export const BulkAddressImportTabContent: React.FC<BulkImportTabProps> = ({
  plan,
  routePoints,
  existingStopCount,
  existingNonBreakCount,
  onCancel,
  onImportStops,
}) => {
  const [rawText, setRawText] = useState('');
  const [previewItems, setPreviewItems] = useState<BulkAddressPreviewItem[]>([]);
  const [isLocating, setIsLocating] = useState(false);
  const [progress, setProgress] = useState({ done: 0, total: 0, query: '' });
  const [replaceExisting, setReplaceExisting] = useState(false);
  const [retryingId, setRetryingId] = useState<string | null>(null);
  const [retryDrafts, setRetryDrafts] = useState<Record<string, string>>({});
  const [regionHint, setRegionHint] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const abortRef = useRef<AbortController | null>(null);

  useEffect(() => () => abortRef.current?.abort(), []);

  const parsedLines = useMemo(() => parseAddressList(rawText), [rawText]);

  const handleLocateAll = async () => {
    if (parsedLines.length === 0) return;
    abortRef.current?.abort();
    const controller = new AbortController();
    abortRef.current = controller;

    setIsLocating(true);
    setError(null);
    setProgress({ done: 0, total: parsedLines.length, query: parsedLines[0].queryAddress });

    try {
      const hint = await resolveCourseRegionHint(
        plan.presetCourseId,
        routePoints,
        controller.signal,
      );
      setRegionHint(hint);

      const results = await geocodeBulkAddressList({
        parsedLines,
        presetCourseId: plan.presetCourseId,
        routePoints,
        signal: controller.signal,
        onProgress: (done, total, query) => setProgress({ done, total, query }),
      });
      setPreviewItems(results);
      const drafts: Record<string, string> = {};
      results.forEach((item) => {
        drafts[item.id] = item.queryAddress;
      });
      setRetryDrafts(drafts);
    } catch (err) {
      if (!(err instanceof DOMException && err.name === 'AbortError')) {
        setError((err as Error)?.message || 'Could not locate addresses.');
      }
    } finally {
      setIsLocating(false);
    }
  };

  const handleRetryRow = async (item: BulkAddressPreviewItem) => {
    const query = (retryDrafts[item.id] ?? item.queryAddress).trim();
    if (!query) return;
    setRetryingId(item.id);
    try {
      const hint =
        regionHint ||
        (await resolveCourseRegionHint(plan.presetCourseId, routePoints).then((h) => {
          setRegionHint(h);
          return h;
        }));
      const res = await geocodeSingleAddress({
        rawInput: query,
        routePoints,
        regionHint: hint,
      });
      setPreviewItems((prev) =>
        prev.map((row) => {
          if (row.id !== item.id) return row;
          if (res.ok) {
            const m = res.match;
            return {
              ...row,
              queryAddress: query,
              name: m.suggestedName,
              address: m.displayAddress,
              selected: !m.isFarFromCourse,
              latitude: m.latitude,
              longitude: m.longitude,
              snappedDistanceKm: m.snappedDistanceKm,
              offCourseMeters: m.offCourseMeters,
              isOffCourse: m.isOffCourse,
              isFarFromCourse: m.isFarFromCourse,
              errorMessage: m.isFarFromCourse
                ? 'Far from race course — verify city/state or edit address'
                : null,
            };
          }
          return {
            ...row,
            queryAddress: query,
            errorMessage: res.message,
          };
        }),
      );
    } finally {
      setRetryingId(null);
    }
  };

  const movePreviewRow = (idx: number, delta: number) => {
    setPreviewItems((prev) => {
      const target = idx + delta;
      if (idx < 0 || idx >= prev.length || target < 0 || target >= prev.length) return prev;
      const next = [...prev];
      const [moved] = next.splice(idx, 1);
      next.splice(target, 0, moved);
      return next;
    });
  };

  const selectedReady = previewItems.filter(
    (item) => item.selected && item.latitude !== null && item.longitude !== null,
  );
  const cheerCount = selectedReady.filter((i) => i.spotType === 'CHEER').length;
  const parkingCount = selectedReady.filter((i) => i.spotType === 'PARKING').length;

  const keptCount = replaceExisting ? existingStopCount - existingNonBreakCount : existingStopCount;
  const availableSlots = Math.max(0, MAX_ITINERARY_STOPS - keptCount);
  const exceedsCapacity = selectedReady.length > availableSlots;

  const handleConfirmImport = async () => {
    if (selectedReady.length === 0 || exceedsCapacity) return;
    setBusy(true);
    setError(null);
    try {
      await onImportStops(previewItems, replaceExisting);
    } catch (err) {
      setError((err as Error)?.message || 'Could not import stops.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="mt-4 space-y-3.5">
      <p className="text-xs leading-relaxed text-[var(--muted)]">
        Paste a list of street addresses (one per line). Notes in parentheses are saved automatically,
        and lines mentioning parking are pre-tagged as <strong>Parking</strong>.
      </p>

      <div>
        <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
          Paste Stop Addresses
        </label>
        <textarea
          rows={5}
          value={rawText}
          maxLength={4000}
          onChange={(e) => setRawText(e.target.value)}
          placeholder={
            '- 508 Madison Street SE\n- 1413 McClung Ave SE\n- 682 St Clair Ave SW (park here for finish line)'
          }
          className="w-full rounded-2xl border border-[var(--border)] bg-[var(--background)] p-3 text-xs leading-relaxed text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
        />
      </div>

      <div className="flex gap-2">
        <button
          type="button"
          onClick={() => void handleLocateAll()}
          disabled={parsedLines.length === 0 || isLocating}
          className="inline-flex min-h-[44px] flex-1 items-center justify-center gap-1.5 rounded-xl bg-[var(--primary)] px-4 text-xs font-semibold text-white hover:bg-[var(--primary-dark)] disabled:opacity-45"
        >
          {isLocating ? <Loader2 className="h-4 w-4 animate-spin" /> : <MapPin className="h-4 w-4" />}
          {parsedLines.length === 0
            ? 'Locate Stops'
            : `Locate ${parsedLines.length} Stop${parsedLines.length === 1 ? '' : 's'}`}
        </button>
        {isLocating ? (
          <button
            type="button"
            onClick={() => abortRef.current?.abort()}
            className="min-h-[44px] rounded-xl border border-[var(--border)] px-3.5 text-xs font-semibold text-[var(--muted)]"
          >
            Cancel
          </button>
        ) : null}
      </div>

      {isLocating && progress.total > 0 ? (
        <div className="rounded-2xl border border-[var(--border)] bg-[var(--background)] p-3">
          <div className="font-mono-num truncate text-[11px] font-semibold text-[var(--foreground)]">
            Locating {Math.min(progress.done + 1, progress.total)} of {progress.total}:{' '}
            {progress.query}
          </div>
          <div className="mt-2 h-2 w-full overflow-hidden rounded-full bg-[var(--surface-variant)]">
            <div
              className="h-full rounded-full bg-[var(--primary)] transition-all"
              style={{ width: `${Math.min(100, Math.round((progress.done / progress.total) * 100))}%` }}
            />
          </div>
        </div>
      ) : null}

      {previewItems.length > 0 ? (
        <div className="space-y-2.5 border-t border-[var(--border)] pt-3">
          <div className="flex items-center justify-between gap-2">
            <div className="text-xs font-bold text-[var(--foreground)]">
              Preview ({selectedReady.length} ready · {cheerCount} Cheer, {parkingCount} Parking)
            </div>
            <button
              type="button"
              onClick={() => setPreviewItems([])}
              className="text-xs font-semibold text-[var(--muted)] hover:text-[var(--foreground)]"
            >
              Clear
            </button>
          </div>

          <div className="max-h-[38vh] space-y-2 overflow-y-auto pr-0.5">
            {previewItems.map((item, idx) => {
              const resolved = item.latitude !== null && item.longitude !== null;
              const isParking = item.spotType === 'PARKING';
              return (
                <div
                  key={item.id}
                  className={`rounded-2xl border p-3 text-xs transition ${
                    !resolved
                      ? 'border-[var(--destructive)]/50 bg-[var(--destructive-container)]/40'
                      : isParking
                        ? 'border-[var(--parking)]/45 bg-[var(--parking-container)]/35'
                        : 'border-[var(--border)] bg-[var(--background)]'
                  }`}
                >
                  <div className="flex items-start gap-2.5">
                    <input
                      type="checkbox"
                      checked={item.selected}
                      disabled={!resolved}
                      onChange={(e) =>
                        setPreviewItems((prev) =>
                          prev.map((row) =>
                            row.id === item.id ? { ...row, selected: e.target.checked } : row,
                          ),
                        )
                      }
                      className="mt-0.5 h-4 w-4 accent-[var(--primary)]"
                    />
                    <div className="min-w-0 flex-1">
                      <div className="flex items-start justify-between gap-2">
                        <div className="min-w-0 truncate font-bold text-[var(--foreground)]">
                          <span className="font-mono-num mr-1 text-[var(--muted)]">#{idx + 1}</span>
                          {item.name}
                        </div>
                        {previewItems.length > 1 ? (
                          <div className="flex shrink-0 items-center gap-1">
                            <button
                              type="button"
                              aria-label={`Move ${item.name} up`}
                              disabled={idx === 0}
                              onClick={() => movePreviewRow(idx, -1)}
                              className="flex h-7 w-7 items-center justify-center rounded-lg border border-[var(--border)] bg-[var(--surface)] text-[var(--foreground)] hover:border-[var(--primary)] disabled:opacity-35"
                            >
                              <ArrowUp className="h-3.5 w-3.5" />
                            </button>
                            <button
                              type="button"
                              aria-label={`Move ${item.name} down`}
                              disabled={idx === previewItems.length - 1}
                              onClick={() => movePreviewRow(idx, 1)}
                              className="flex h-7 w-7 items-center justify-center rounded-lg border border-[var(--border)] bg-[var(--surface)] text-[var(--foreground)] hover:border-[var(--primary)] disabled:opacity-35"
                            >
                              <ArrowDown className="h-3.5 w-3.5" />
                            </button>
                          </div>
                        ) : null}
                      </div>
                      {resolved && item.snappedDistanceKm !== null ? (
                        <div
                          className={`font-mono-num mt-0.5 text-[11px] font-semibold ${
                            isParking ? 'text-[var(--parking)]' : 'text-[var(--primary)]'
                          }`}
                        >
                          Near {formatDistance(item.snappedDistanceKm, plan.useMiles)}
                          {item.isOffCourse && item.offCourseMeters !== null
                            ? ` · ~${formatDistanceValue(item.offCourseMeters / 1000, plan.useMiles)} walk to course`
                            : ' · On course'}
                        </div>
                      ) : null}

                      {resolved ? (
                        <div className="mt-2 flex gap-1.5">
                          <button
                            type="button"
                            onClick={() =>
                              setPreviewItems((prev) =>
                                prev.map((row) =>
                                  row.id === item.id ? { ...row, spotType: 'CHEER' } : row,
                                ),
                              )
                            }
                            className={`inline-flex min-h-[30px] items-center gap-1 rounded-lg border px-2.5 text-[11px] font-semibold transition ${
                              !isParking
                                ? 'border-[var(--primary)] bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                                : 'border-[var(--border)] bg-[var(--surface)] text-[var(--muted)]'
                            }`}
                          >
                            <Flag className="h-3 w-3" />
                            Cheer
                          </button>
                          <button
                            type="button"
                            onClick={() =>
                              setPreviewItems((prev) =>
                                prev.map((row) =>
                                  row.id === item.id ? { ...row, spotType: 'PARKING' } : row,
                                ),
                              )
                            }
                            className={`inline-flex min-h-[30px] items-center gap-1 rounded-lg border px-2.5 text-[11px] font-semibold transition ${
                              isParking
                                ? 'border-[var(--parking)] bg-[var(--parking-container)] text-[var(--on-parking-container)]'
                                : 'border-[var(--border)] bg-[var(--surface)] text-[var(--muted)]'
                            }`}
                          >
                            <Car className="h-3 w-3" />
                            Parking
                          </button>
                        </div>
                      ) : null}

                      {item.note ? (
                        <p className="mt-1.5 text-[11px] text-[var(--muted)]">{item.note}</p>
                      ) : null}

                      {item.errorMessage ? (
                        <div className="mt-2 space-y-1.5">
                          <p className="text-[11px] font-medium text-[var(--destructive)]">
                            {item.errorMessage}
                          </p>
                          <div className="flex gap-1.5">
                            <input
                              type="text"
                              value={retryDrafts[item.id] ?? item.queryAddress}
                              onChange={(e) =>
                                setRetryDrafts((prev) => ({ ...prev, [item.id]: e.target.value }))
                              }
                              placeholder="Edit address + city, state"
                              className="min-w-0 flex-1 rounded-lg border border-[var(--border)] bg-[var(--surface)] px-2.5 py-1.5 text-xs text-[var(--foreground)]"
                            />
                            <button
                              type="button"
                              onClick={() => void handleRetryRow(item)}
                              disabled={retryingId === item.id}
                              aria-label="Retry address lookup"
                              className="inline-flex min-h-[34px] items-center justify-center rounded-lg border border-[var(--border)] bg-[var(--surface)] px-2.5 text-xs font-semibold text-[var(--foreground)] hover:border-[var(--primary)]"
                            >
                              <RefreshCw
                                className={`h-3.5 w-3.5 ${retryingId === item.id ? 'animate-spin' : ''}`}
                              />
                            </button>
                          </div>
                        </div>
                      ) : null}
                    </div>
                  </div>
                </div>
              );
            })}
          </div>

          {existingNonBreakCount > 0 ? (
            <div className="flex gap-2">
              <button
                type="button"
                onClick={() => setReplaceExisting(false)}
                className={`min-h-[36px] flex-1 rounded-xl border px-3 text-xs font-semibold transition ${
                  !replaceExisting
                    ? 'border-[var(--primary)] bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                    : 'border-[var(--border)] bg-[var(--background)] text-[var(--muted)]'
                }`}
              >
                Add to Plan
              </button>
              <button
                type="button"
                onClick={() => setReplaceExisting(true)}
                className={`min-h-[36px] flex-1 rounded-xl border px-3 text-xs font-semibold transition ${
                  replaceExisting
                    ? 'border-[var(--primary)] bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                    : 'border-[var(--border)] bg-[var(--background)] text-[var(--muted)]'
                }`}
              >
                Replace Current Stops
              </button>
            </div>
          ) : null}

          {error ? (
            <p className="rounded-xl bg-[var(--destructive-container)] px-3 py-2 text-xs text-[var(--on-destructive-container)]">
              {error}
            </p>
          ) : null}

          {exceedsCapacity ? (
            <p role="alert" className="text-xs text-[var(--destructive)]">
              This plan has room for {availableSlots} more stops. Reduce your selection to import.
            </p>
          ) : null}

          <div className="flex gap-2.5 pt-1">
            <button
              type="button"
              onClick={onCancel}
              className="min-h-[46px] flex-1 rounded-2xl border border-[var(--border)] px-4 text-sm font-semibold text-[var(--muted)]"
            >
              Cancel
            </button>
            <button
              type="button"
              disabled={busy || isLocating || selectedReady.length === 0 || exceedsCapacity}
              onClick={() => void handleConfirmImport()}
              className="min-h-[46px] flex-1 rounded-2xl bg-[var(--primary)] px-4 text-sm font-semibold text-white hover:bg-[var(--primary-dark)] disabled:opacity-50"
            >
              {busy
                ? 'Importing…'
                : `Import ${selectedReady.length} Stop${selectedReady.length === 1 ? '' : 's'}`}
            </button>
          </div>
        </div>
      ) : null}
    </div>
  );
};
