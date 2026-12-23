import { PreviewSharing, type ManagePreview } from './PreviewSharing';
import { Dialog } from './Dialog';
import React, { useState } from 'react';
import { Check, CheckCircle2, Copy, Route, Share2, Sparkles, Upload, X } from 'lucide-react';
import {
  CheerPlan,
  ComputedSpotSchedule,
  KM_PER_MILE,
  RoutePoint,
  TRAFFIC_LEVELS,
  TRAVEL_MODES,
  TrafficLevel,
  TravelMode,
} from '../domain/models';
import {
  buildShareableItineraryText,
  formatClockTime,
  formatDistance,
  formatDurationHms,
  formatPace,
} from '../domain/formatters';
import {
  computePaceFromStartAndFinish,
  interpolatePointAtKm,
  projectedFinishClockTime,
} from '../domain/paceEngine';
import { ParsedRouteCourse, parseRouteXml } from '../domain/routeParser';

interface ModalShellProps {
  title: string;
  subtitle?: string;
  onClose: () => void;
  children: React.ReactNode;
}

const ModalShell: React.FC<ModalShellProps> = ({ title, subtitle, onClose, children }) => (
  <Dialog label={title} onDismiss={onClose}>
    <div className="max-h-[90vh] w-full max-w-lg overflow-y-auto rounded-3xl border border-[var(--border)] bg-[var(--surface)] p-5 shadow-xl sm:p-6">
      <div className="flex items-start justify-between gap-3">
        <div>
          <h2 className="font-display text-xl font-bold text-[var(--foreground)]">{title}</h2>
          {subtitle ? <p className="mt-0.5 text-xs text-[var(--muted)]">{subtitle}</p> : null}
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
      <div className="mt-4">{children}</div>
    </div>
  </Dialog>
);

/* ── Log Split Modal ── */
interface LogSplitModalProps {
  plan: CheerPlan;
  clockKnown: boolean;
  defaultElapsedSeconds: number;
  defaultDistanceKm: number;
  onClose: () => void;
  onSubmit: (args: { distanceKm: number; elapsedSeconds: number; note: string }) => void;
}

export const LogSplitModal: React.FC<LogSplitModalProps> = ({
  plan,
  clockKnown,
  defaultElapsedSeconds,
  defaultDistanceKm,
  onClose,
  onSubmit,
}) => {
  const initialDist = plan.useMiles
    ? (defaultDistanceKm / KM_PER_MILE).toFixed(1)
    : defaultDistanceKm.toFixed(1);
  const [atFinish, setAtFinish] = useState(false);
  const [distInput, setDistInput] = useState(initialDist);
  const [hours, setHours] = useState(String(Math.floor(defaultElapsedSeconds / 3600)));
  const [minutes, setMinutes] = useState(
    String(Math.floor((defaultElapsedSeconds % 3600) / 60)).padStart(2, '0'),
  );
  const [seconds, setSeconds] = useState(String(defaultElapsedSeconds % 60).padStart(2, '0'));
  const [note, setNote] = useState('');
  const [error, setError] = useState<string | null>(null);

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    const rawDist = parseFloat(distInput);
    if (!Number.isFinite(rawDist) || rawDist <= 0) {
      setError('Enter a valid positive distance.');
      return;
    }
    const distanceKm = atFinish ? plan.totalDistanceKm : plan.useMiles ? rawDist * KM_PER_MILE : rawDist;
    if (distanceKm > plan.totalDistanceKm + 2) {
      setError('Distance exceeds race length.');
      return;
    }
    const h = Math.max(0, parseInt(hours || '0', 10) || 0);
    const m = Math.max(0, Math.min(59, parseInt(minutes || '0', 10) || 0));
    const s = Math.max(0, Math.min(59, parseInt(seconds || '0', 10) || 0));
    const elapsedSeconds = h * 3600 + m * 60 + s;
    if (elapsedSeconds <= 0 || elapsedSeconds > 43200) {
      setError('Enter an elapsed time from 0:00:01 to 12:00:00.');
      return;
    }
    onSubmit({ distanceKm, elapsedSeconds, note: note.trim() });
    onClose();
  };

  return (
    <ModalShell
      title="Log Runner Split"
      subtitle="Updates projected pace & downstream spot ETAs immediately (works offline too)."
      onClose={onClose}
    >
      <form onSubmit={handleSubmit} className="space-y-4">
        <div>
          <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
            Course Distance ({plan.useMiles ? 'Miles' : 'Kilometers'})
          </label>
          <input
            type="number"
            aria-label="Course distance"
            data-initial-focus
            step="0.1"
            min="0.1"
            value={distInput}
            onChange={(e) => { setAtFinish(false); setDistInput(e.target.value); }}
            className="font-mono-num w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-base font-semibold text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
          />
          <button type="button" aria-pressed={atFinish}
            className="mt-1 min-h-[40px] text-sm font-semibold text-[var(--primary)]"
            onClick={() => {
              setAtFinish(true);
              setDistInput((plan.totalDistanceKm / (plan.useMiles ? KM_PER_MILE : 1)).toFixed(1));
            }}>
            {atFinish ? 'Finish line selected' : 'Use finish line'}
          </button>
        </div>

        <div>
          <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
            Elapsed Race Time (H : MM : SS)
          </label>
          <div className="grid grid-cols-3 gap-2">
            <input
              type="number"
              min="0"
              max="12"
              value={hours}
              onChange={(e) => setHours(e.target.value)}
              aria-label="Hours"
              placeholder="H"
              className="font-mono-num rounded-xl border border-[var(--border)] bg-[var(--background)] px-3 py-2.5 text-center text-base font-semibold text-[var(--foreground)]"
            />
            <input
              type="number"
              min="0"
              max="59"
              value={minutes}
              onChange={(e) => setMinutes(e.target.value)}
              aria-label="Minutes"
              placeholder="MM"
              className="font-mono-num rounded-xl border border-[var(--border)] bg-[var(--background)] px-3 py-2.5 text-center text-base font-semibold text-[var(--foreground)]"
            />
            <input
              type="number"
              min="0"
              max="59"
              value={seconds}
              onChange={(e) => setSeconds(e.target.value)}
              aria-label="Seconds"
              placeholder="SS"
              className="font-mono-num rounded-xl border border-[var(--border)] bg-[var(--background)] px-3 py-2.5 text-center text-base font-semibold text-[var(--foreground)]"
            />
          </div>
          <p className="mt-1 text-[11px] text-[var(--subtle)]">
            {clockKnown
              ? <>Enter elapsed time at the sighting. The clock read {formatDurationHms(defaultElapsedSeconds)} when you opened this form. Later times use the save time.</>
              : 'Saving records a sighting now and infers the start from the elapsed time.'}
          </p>
        </div>

        <div>
          <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
            Note (optional)
          </label>
          <input
            type="text"
            value={note}
            maxLength={140}
            onChange={(e) => setNote(e.target.value)}
            placeholder="e.g. Looking strong, smiling on the right curb"
            className="w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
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
            className="min-h-[46px] flex-1 rounded-2xl bg-[var(--primary)] px-4 text-sm font-semibold text-white hover:bg-[var(--primary-dark)]"
          >
            Save Split
          </button>
        </div>
      </form>
    </ModalShell>
  );
};

/* ── Add Custom Spot Modal ── */
interface AddSpotModalProps {
  plan: CheerPlan;
  routePoints: RoutePoint[];
  pinnedPoint: RoutePoint | null;
  onClose: () => void;
  onSubmit: (spot: {
    name: string;
    distanceKm: number;
    latitude: number;
    longitude: number;
    crowdNote: string;
    transitTip: string;
  }) => Promise<void>;
}

export const AddSpotModal: React.FC<AddSpotModalProps> = ({
  plan,
  routePoints,
  pinnedPoint,
  onClose,
  onSubmit,
}) => {
  const defaultKm = pinnedPoint ? pinnedPoint.km : Math.min(plan.totalDistanceKm / 2, 16.0);
  const [name, setName] = useState(
    pinnedPoint ? `Pin at ${formatDistance(pinnedPoint.km, plan.useMiles)}` : '',
  );
  const [distInput, setDistInput] = useState(
    plan.useMiles ? (defaultKm / KM_PER_MILE).toFixed(1) : defaultKm.toFixed(1),
  );
  const [crowdNote, setCrowdNote] = useState('');
  const [transitTip, setTransitTip] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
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
    const coord = pinnedPoint && Math.abs(pinnedPoint.km - km) < 0.2
      ? pinnedPoint
      : interpolatePointAtKm(routePoints, km);

    setBusy(true);
    setError(null);
    try {
      await onSubmit({
        name: cleanName,
        distanceKm: km,
        latitude: coord.lat,
        longitude: coord.lng,
        crowdNote: crowdNote.trim(),
        transitTip: transitTip.trim(),
      });
      onClose();
    } catch (err) {
      setError((err as Error)?.message || 'Could not add viewing spot.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <ModalShell
      title="Add Viewing Spot"
      subtitle={
        pinnedPoint
          ? `Pinned along the course at ${formatDistance(pinnedPoint.km, plan.useMiles)}`
          : 'Place a new cheer station along the marathon course.'
      }
      onClose={onClose}
    >
      <form onSubmit={handleSubmit} className="space-y-4">
        <div>
          <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">Spot Name</label>
          <input
            type="text"
            value={name}
            maxLength={80}
            onChange={(e) => setName(e.target.value)}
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
            value={distInput}
            onChange={(e) => setDistInput(e.target.value)}
            className="font-mono-num w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm font-semibold text-[var(--foreground)]"
          />
        </div>

        <div>
          <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
            Curb / Sightline Note (optional)
          </label>
          <input
            type="text"
            value={crowdNote}
            maxLength={200}
            onChange={(e) => setCrowdNote(e.target.value)}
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
            value={transitTip}
            maxLength={200}
            onChange={(e) => setTransitTip(e.target.value)}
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
    </ModalShell>
  );
};

/* ── Re-Optimize Travel & Traffic Modal ── */
interface ReoptimizeModalProps {
  plan: CheerPlan;
  hasPresetCandidates: boolean;
  onClose: () => void;
  onSaveSettings: (args: {
    travelMode: TravelMode;
    trafficLevel: TrafficLevel;
    arrivalBufferMinutes: number;
    regenerateSpots: boolean;
  }) => Promise<void>;
}

export const ReoptimizeModal: React.FC<ReoptimizeModalProps> = ({
  plan,
  hasPresetCandidates,
  onClose,
  onSaveSettings,
}) => {
  const [travelMode, setTravelMode] = useState<TravelMode>(plan.travelMode);
  const [trafficLevel, setTrafficLevel] = useState<TrafficLevel>(plan.trafficLevel);
  const [buffer, setBuffer] = useState(plan.arrivalBufferMinutes);
  const [regenerate, setRegenerate] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await onSaveSettings({
        travelMode,
        trafficLevel,
        arrivalBufferMinutes: buffer,
        regenerateSpots: regenerate && hasPresetCandidates,
      });
      onClose();
    } catch (err) {
      setError((err as Error)?.message || 'Could not update logistics settings.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <ModalShell
      title="Transit & Crowd Optimizer"
      subtitle="Tune spectator movement speed, race-day crowd friction, and arrival buffer."
      onClose={onClose}
    >
      <form onSubmit={handleSubmit} className="space-y-4">
        <div>
          <label className="mb-1.5 block text-xs font-semibold text-[var(--muted)]">
            Spectator Travel Mode
          </label>
          <div className="grid grid-cols-3 gap-2">
            {(Object.keys(TRAVEL_MODES) as TravelMode[]).map((mode) => (
              <button
                key={mode}
                type="button"
                onClick={() => setTravelMode(mode)}
                className={`min-h-[44px] rounded-xl border px-2.5 py-2 text-xs font-semibold transition ${
                  travelMode === mode
                    ? 'border-[var(--primary)] bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                    : 'border-[var(--border)] bg-[var(--background)] text-[var(--muted)]'
                }`}
              >
                {TRAVEL_MODES[mode].shortLabel}
              </button>
            ))}
          </div>
        </div>

        <div>
          <label className="mb-1.5 block text-xs font-semibold text-[var(--muted)]">
            Crowd &amp; Traffic Congestion
          </label>
          <div className="grid grid-cols-2 gap-2">
            {(Object.keys(TRAFFIC_LEVELS) as TrafficLevel[]).map((level) => (
              <button
                key={level}
                type="button"
                onClick={() => setTrafficLevel(level)}
                className={`rounded-xl border px-3 py-2 text-left transition ${
                  trafficLevel === level
                    ? 'border-[var(--primary)] bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                    : 'border-[var(--border)] bg-[var(--background)] text-[var(--foreground)]'
                }`}
              >
                <div className="text-xs font-bold">{TRAFFIC_LEVELS[level].label}</div>
                <div className="text-[11px] opacity-80">{TRAFFIC_LEVELS[level].subtitle}</div>
              </button>
            ))}
          </div>
        </div>

        <div>
          <div className="mb-1 flex items-center justify-between text-xs font-semibold text-[var(--muted)]">
            <span>Arrival Buffer Before Runner</span>
            <span className="font-mono-num text-[var(--foreground)]">{buffer} min</span>
          </div>
          <input
            type="range"
            min={5}
            max={35}
            step={1}
            value={buffer}
            onChange={(e) => setBuffer(parseInt(e.target.value, 10))}
            className="w-full accent-[var(--primary)]"
          />
        </div>

        {hasPresetCandidates ? (
          <label className="flex cursor-pointer items-start gap-2.5 rounded-2xl border border-[var(--border)] bg-[var(--background)] p-3 text-xs text-[var(--muted)]">
            <input
              type="checkbox"
              checked={regenerate}
              onChange={(e) => setRegenerate(e.target.checked)}
              className="mt-0.5 h-4 w-4 accent-[var(--primary)]"
            />
            <span>
              <strong className="text-[var(--foreground)]">
                Replace spots with optimized preset chain
              </strong>{' '}
              — recalculates the best feasible station sequence for these settings.
            </span>
          </label>
        ) : null}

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
            className="inline-flex min-h-[46px] flex-1 items-center justify-center gap-1.5 rounded-2xl bg-[var(--primary)] px-4 text-sm font-semibold text-white hover:bg-[var(--primary-dark)] disabled:opacity-50"
          >
            <Sparkles className="h-4 w-4" />
            {busy ? 'Updating…' : 'Apply'}
          </button>
        </div>
      </form>
    </ModalShell>
  );
};

/* ── Edit Plan Details Modal (strictly respects startTimeSetBySplit & organizer rules) ── */
interface EditPlanDetailsModalProps {
  plan: CheerPlan;
  isOrganizer: boolean;
  currentRoutePointCount?: number;
  onClose: () => void;
  onCorrectStart: (expected: number, corrected: number) => Promise<void>;
  onReplaceCourseRoute?: (course: ParsedRouteCourse) => Promise<void>;
  onSave: (args: {
    raceName: string;
    runnerName: string;
    runnerBib: string;
    waveStartEpochMillis: number | null;
    targetPaceSecPerKm: number;
    useMiles: boolean;
  }) => Promise<void>;
}

function toDatetimeLocalValue(epochMillis: number): string {
  const d = new Date(epochMillis);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function toTimeInputValue(hour: number, minute: number): string {
  return `${String(hour).padStart(2, '0')}:${String(minute).padStart(2, '0')}`;
}

function parseTimeInput(value: string): { hour: number; minute: number } | null {
  const parts = value.split(':');
  if (parts.length < 2) return null;
  const hour = parseInt(parts[0], 10);
  const minute = parseInt(parts[1], 10);
  if (!Number.isFinite(hour) || !Number.isFinite(minute)) return null;
  if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return null;
  return { hour, minute };
}

export const EditPlanDetailsModal: React.FC<EditPlanDetailsModalProps> = ({
  plan,
  isOrganizer,
  currentRoutePointCount = 0,
  onClose,
  onCorrectStart,
  onReplaceCourseRoute,
  onSave,
}) => {
  const [raceName, setRaceName] = useState(plan.raceName);
  const [runnerName, setRunnerName] = useState(plan.runnerName);
  const [runnerBib, setRunnerBib] = useState(plan.runnerBib);
  const [useMiles, setUseMiles] = useState(plan.useMiles);
  const initialUnitSec = plan.useMiles
    ? Math.round(plan.targetPaceSecPerKm * KM_PER_MILE)
    : plan.targetPaceSecPerKm;
  const [paceMin, setPaceMin] = useState(String(Math.floor(initialUnitSec / 60)));
  const [paceSec, setPaceSec] = useState(String(initialUnitSec % 60).padStart(2, '0'));
  const [expectedStart] = useState(plan.waveStartEpochMillis);
  const canCorrect = plan.startTimeSetBySplit && isOrganizer && plan.raceStatus === 'LIVE';
  const [waveLocal, setWaveLocal] = useState(toDatetimeLocalValue(plan.waveStartEpochMillis));
  const [useFinishTimeInput, setUseFinishTimeInput] = useState(false);

  const initialStart = new Date(plan.waveStartEpochMillis);
  const initialFinish = projectedFinishClockTime(
    initialStart.getHours(),
    initialStart.getMinutes(),
    Math.round(plan.totalDistanceKm * plan.targetPaceSecPerKm),
  );
  const [finishTimeValue, setFinishTimeValue] = useState(
    toTimeInputValue(initialFinish.hour, initialFinish.minute),
  );
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [parsedRoute, setParsedRoute] = useState<ParsedRouteCourse | null>(null);
  const [routeImportError, setRouteImportError] = useState<string | null>(null);
  const [applyingRoute, setApplyingRoute] = useState(false);

  const handleRouteFilePicked = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    setRouteImportError(null);
    setParsedRoute(null);
    try {
      const text = await file.text();
      const parsed = parseRouteXml(text, file.name.replace(/\.(gpx|kml|xml)$/i, ''), 240);
      setParsedRoute(parsed);
    } catch (err) {
      setRouteImportError((err as Error)?.message || 'Could not parse the selected GPX/KML file.');
    }
  };

  const handleApplyOfficialRoute = async () => {
    if (!parsedRoute || !onReplaceCourseRoute || applyingRoute) return;
    setApplyingRoute(true);
    setRouteImportError(null);
    try {
      await onReplaceCourseRoute(parsedRoute);
      onClose();
    } catch (err) {
      setRouteImportError((err as Error)?.message || 'Could not save imported course route.');
    } finally {
      setApplyingRoute(false);
    }
  };

  const correctionPending = canCorrect && waveLocal !== toDatetimeLocalValue(expectedStart);
  const parsedWaveMs = plan.startTimeSetBySplit && !correctionPending
    ? plan.waveStartEpochMillis
    : new Date(waveLocal).getTime();
  const activeStartMs =
    Number.isFinite(parsedWaveMs) && parsedWaveMs > 0 ? parsedWaveMs : plan.waveStartEpochMillis;
  const activeStartDate = new Date(activeStartMs);

  const currentManualSecPerKm = (() => {
    const m = Math.max(0, parseInt(paceMin || '0', 10) || 0);
    const s = Math.max(0, Math.min(59, parseInt(paceSec || '0', 10) || 0));
    const unitSec = m * 60 + s;
    return Math.round(useMiles ? unitSec / KM_PER_MILE : unitSec);
  })();

  const parsedFinish = parseTimeInput(finishTimeValue);
  const finishCalc = useFinishTimeInput
    ? parsedFinish
      ? computePaceFromStartAndFinish(
          activeStartMs,
          activeStartDate.getHours(),
          activeStartDate.getMinutes(),
          parsedFinish.hour,
          parsedFinish.minute,
          plan.totalDistanceKm,
        )
      : ({ valid: false, message: 'Pick an expected finish time.' } as const)
    : null;

  const setPaceInputsFromSecPerKm = (secPerKm: number, miles: boolean) => {
    const unitSec = miles ? Math.round(secPerKm * KM_PER_MILE) : Math.round(secPerKm);
    setPaceMin(String(Math.floor(unitSec / 60)));
    setPaceSec(String(unitSec % 60).padStart(2, '0'));
  };

  const handleToggleUnits = (nextUseMiles: boolean) => {
    if (nextUseMiles === useMiles) return;
    const baseSecPerKm =
      useFinishTimeInput && finishCalc?.valid ? finishCalc.paceSecPerKm : currentManualSecPerKm;
    setUseMiles(nextUseMiles);
    setPaceInputsFromSecPerKm(baseSecPerKm, nextUseMiles);
  };

  const handleSelectPaceMode = (finishMode: boolean) => {
    setError(null);
    if (finishMode === useFinishTimeInput) return;
    if (finishMode) {
      const clampedPace = Math.min(900, Math.max(150, currentManualSecPerKm || plan.targetPaceSecPerKm));
      const projected = projectedFinishClockTime(
        activeStartDate.getHours(),
        activeStartDate.getMinutes(),
        Math.round(plan.totalDistanceKm * clampedPace),
      );
      setFinishTimeValue(toTimeInputValue(projected.hour, projected.minute));
      setUseFinishTimeInput(true);
    } else {
      if (finishCalc?.valid) {
        setPaceInputsFromSecPerKm(finishCalc.paceSecPerKm, useMiles);
      }
      setUseFinishTimeInput(false);
    }
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    let secPerKm = currentManualSecPerKm;
    if (isOrganizer) {
      if (useFinishTimeInput) {
        if (!finishCalc || !finishCalc.valid) {
          setError(finishCalc?.message || 'Enter a valid expected finish time.');
          return;
        }
        secPerKm = finishCalc.paceSecPerKm;
      } else if (secPerKm < 150 || secPerKm > 900) {
        setError('Target pace must be between 2:30/km and 15:00/km.');
        return;
      }
    }

    if (correctionPending) return;
    let waveStartEpochMillis: number | null = null;
    if (!plan.startTimeSetBySplit) {
      const parsed = new Date(waveLocal).getTime();
      if (!Number.isFinite(parsed) || parsed <= 0) {
        setError('Please pick a valid wave start date & time.');
        return;
      }
      if (Math.abs(parsed - plan.waveStartEpochMillis) >= 1000) {
        waveStartEpochMillis = parsed;
      }
    }

    setBusy(true);
    setError(null);
    try {
      await onSave({
        raceName,
        runnerName,
        runnerBib,
        waveStartEpochMillis,
        targetPaceSecPerKm: secPerKm,
        useMiles,
      });
      onClose();
    } catch (err) {
      setError((err as Error)?.message || 'Could not save plan details.');
    } finally {
      setBusy(false);
    }
  };

  const manualProjectedDurationSec =
    currentManualSecPerKm >= 150 && currentManualSecPerKm <= 900
      ? Math.round(plan.totalDistanceKm * currentManualSecPerKm)
      : null;

  return (
    <ModalShell
      title="Edit Plan Details"
      subtitle={
        isOrganizer
          ? 'Organizer controls — updates sync live to your whole crew.'
          : 'Supporters can adjust the wave start time before a split anchors it.'
      }
      onClose={onClose}
    >
      <form onSubmit={handleSubmit} className="space-y-4">
        {isOrganizer ? (
          <>
            <div>
              <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                Race Name
              </label>
              <input
                type="text"
                value={raceName}
                maxLength={100}
                onChange={(e) => setRaceName(e.target.value)}
                className="w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm text-[var(--foreground)]"
              />
            </div>

            <div className="grid grid-cols-3 gap-2.5">
              <div className="col-span-2">
                <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                  Runner Name
                </label>
                <input
                  type="text"
                  value={runnerName}
                  maxLength={60}
                  onChange={(e) => setRunnerName(e.target.value)}
                  className="w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm text-[var(--foreground)]"
                />
              </div>
              <div>
                <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                  Bib #
                </label>
                <input
                  type="text"
                  value={runnerBib}
                  maxLength={20}
                  onChange={(e) => setRunnerBib(e.target.value)}
                  className="font-mono-num w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3 py-2.5 text-sm text-[var(--foreground)]"
                />
              </div>
            </div>
          </>
        ) : null}

        <div>
          <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
            Wave Start Date &amp; Time
          </label>
          <input
            type="datetime-local"
            value={waveLocal}
            disabled={plan.startTimeSetBySplit && !canCorrect}
            onChange={(e) => setWaveLocal(e.target.value)}
            className="font-mono-num w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm text-[var(--foreground)] disabled:opacity-55"
          />
          {plan.startTimeSetBySplit ? (
            <p className="mt-1 text-[11px] text-[var(--muted)]">
              {plan.startTimeCorrected ? 'Start corrected by organizer.' : 'Start inferred from first sighting.'}
              {canCorrect && ' Save clock corrections separately. Existing split records stay unchanged.'}
              {correctionPending && (
                <button type="button" disabled={busy || !Number.isFinite(parsedWaveMs)}
                  className="block py-3 text-sm font-bold text-[var(--primary)]"
                  onClick={async () => {
                    setBusy(true);
                    try {
                      await onCorrectStart(expectedStart, parsedWaveMs);
                      onClose();
                    } catch (err) {
                      setError((err as Error).message || 'Could not correct the race clock.');
                    } finally {
                      setBusy(false);
                    }
                  }}>Save clock only</button>
              )}
            </p>
          ) : null}
        </div>

        {isOrganizer ? (
          <>
            <div>
              <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                Distance Units
              </label>
              <div className="grid grid-cols-2 gap-1.5">
                <button
                  type="button"
                  onClick={() => handleToggleUnits(true)}
                  className={`min-h-[40px] rounded-xl border text-xs font-semibold ${
                    useMiles
                      ? 'border-[var(--primary)] bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                      : 'border-[var(--border)] bg-[var(--background)] text-[var(--muted)]'
                  }`}
                >
                  Miles
                </button>
                <button
                  type="button"
                  onClick={() => handleToggleUnits(false)}
                  className={`min-h-[40px] rounded-xl border text-xs font-semibold ${
                    !useMiles
                      ? 'border-[var(--primary)] bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                      : 'border-[var(--border)] bg-[var(--background)] text-[var(--muted)]'
                  }`}
                >
                  Kilometers
                </button>
              </div>
            </div>

            <div className="space-y-2.5 rounded-2xl border border-[var(--border)] bg-[var(--background)] p-3.5">
              <div className="flex items-center justify-between gap-2">
                <span className="text-xs font-semibold text-[var(--muted)]">Target Pace Setup</span>
                <div className="inline-flex rounded-xl border border-[var(--border)] bg-[var(--surface)] p-0.5">
                  <button
                    type="button"
                    onClick={() => handleSelectPaceMode(false)}
                    className={`rounded-lg px-2.5 py-1 text-xs font-semibold transition ${
                      !useFinishTimeInput
                        ? 'bg-[var(--primary)] text-white'
                        : 'text-[var(--muted)] hover:text-[var(--foreground)]'
                    }`}
                  >
                    By Pace
                  </button>
                  <button
                    type="button"
                    onClick={() => handleSelectPaceMode(true)}
                    className={`rounded-lg px-2.5 py-1 text-xs font-semibold transition ${
                      useFinishTimeInput
                        ? 'bg-[var(--primary)] text-white'
                        : 'text-[var(--muted)] hover:text-[var(--foreground)]'
                    }`}
                  >
                    By Finish Time
                  </button>
                </div>
              </div>

              {!useFinishTimeInput ? (
                <div>
                  <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                    Goal Pace ({useMiles ? 'min/mi' : 'min/km'})
                  </label>
                  <div className="flex items-center gap-1.5">
                    <input
                      type="number"
                      min="2"
                      max="24"
                      value={paceMin}
                      onChange={(e) => setPaceMin(e.target.value)}
                      aria-label="Pace minutes"
                      className="font-mono-num w-full rounded-xl border border-[var(--border)] bg-[var(--surface)] px-2.5 py-2 text-center text-sm font-semibold"
                    />
                    <span className="font-bold">:</span>
                    <input
                      type="number"
                      min="0"
                      max="59"
                      value={paceSec}
                      onChange={(e) => setPaceSec(e.target.value)}
                      aria-label="Pace seconds"
                      className="font-mono-num w-full rounded-xl border border-[var(--border)] bg-[var(--surface)] px-2.5 py-2 text-center text-sm font-semibold"
                    />
                  </div>
                  {manualProjectedDurationSec !== null ? (
                    <p className="mt-1.5 text-[11px] text-[var(--muted)]">
                      Projected finish:{' '}
                      <strong className="font-mono-num text-[var(--foreground)]">
                        {formatClockTime(activeStartMs + manualProjectedDurationSec * 1000)}
                      </strong>{' '}
                      ({formatDurationHms(manualProjectedDurationSec)})
                    </p>
                  ) : null}
                </div>
              ) : (
                <div className="space-y-2.5">
                  <div>
                    <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                      Expected Finish Time
                    </label>
                    <input
                      type="time"
                      value={finishTimeValue}
                      onChange={(e) => setFinishTimeValue(e.target.value)}
                      aria-label="Expected finish time"
                      className="font-mono-num w-full rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3.5 py-2.5 text-sm font-semibold text-[var(--foreground)]"
                    />
                    <p className="mt-1 text-[11px] text-[var(--subtle)]">
                      Calculated from start ({formatClockTime(activeStartMs)}) to expected finish.
                    </p>
                  </div>

                  {finishCalc?.valid ? (
                    <div className="flex items-center justify-between rounded-xl bg-[var(--primary-container)] px-3 py-2 text-xs text-[var(--on-primary-container)]">
                      <div>
                        <span className="opacity-80">Calculated Pace</span>
                        <div className="font-mono-num text-sm font-bold">
                          {formatPace(finishCalc.paceSecPerKm, useMiles)}
                        </div>
                      </div>
                      <div className="text-right">
                        <span className="opacity-80">Race Time</span>
                        <div className="font-mono-num text-sm font-bold">
                          {formatDurationHms(finishCalc.durationSeconds)}
                          {finishCalc.crossesMidnight ? ' (+1 day)' : ''}
                        </div>
                      </div>
                    </div>
                  ) : finishCalc ? (
                    <p className="rounded-xl bg-[var(--destructive-container)] px-3 py-2 text-xs text-[var(--on-destructive-container)]">
                      {finishCalc.message}
                    </p>
                  ) : null}
                </div>
              )}
            </div>

            {onReplaceCourseRoute ? (
              <div className="space-y-2.5 rounded-2xl border border-[var(--border)] bg-[var(--background)] p-3.5">
                <div className="flex items-start justify-between gap-2">
                  <div className="flex items-start gap-2">
                    <Route className="mt-0.5 h-4 w-4 shrink-0 text-[var(--primary)]" />
                    <div>
                      <div className="editorial-kicker text-[var(--primary)]">Official Course Route</div>
                      <div className="font-mono-num text-xs font-semibold text-[var(--foreground)]">
                        {plan.courseSource === 'GPX' ? 'Custom GPX/KML' : 'Built-in Preset'} ·{' '}
                        {formatDistance(plan.totalDistanceKm, useMiles)}
                        {currentRoutePointCount > 0 ? ` · ${currentRoutePointCount} pts` : ''}
                      </div>
                    </div>
                  </div>
                </div>
                <p className="text-[11px] leading-relaxed text-[var(--muted)]">
                  Import your race&apos;s official <code>.gpx</code> or <code>.kml</code> file for exact
                  certified street-level mile markers. Existing crew and stops auto re-sync.
                </p>
                <label className="flex min-h-[42px] cursor-pointer items-center justify-center gap-2 rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3 text-xs font-semibold text-[var(--foreground)] transition hover:border-[var(--primary)]">
                  <Upload className="h-4 w-4 text-[var(--primary)]" />
                  <span>Choose Official .GPX or .KML File</span>
                  <input
                    type="file"
                    accept=".gpx,.kml,.xml,application/gpx+xml,application/vnd.google-earth.kml+xml"
                    onChange={(e) => void handleRouteFilePicked(e)}
                    className="hidden"
                  />
                </label>

                {routeImportError ? (
                  <p className="rounded-xl bg-[var(--destructive-container)] px-3 py-2 text-xs text-[var(--on-destructive-container)]">
                    {routeImportError}
                  </p>
                ) : null}

                {parsedRoute ? (
                  <div className="space-y-2 rounded-xl border border-[var(--secondary)]/40 bg-[var(--secondary-container)] p-3 text-[var(--on-secondary-container)]">
                    <div className="flex items-center gap-2">
                      <CheckCircle2 className="h-4 w-4 shrink-0 text-[var(--secondary)]" />
                      <div className="min-w-0">
                        <div className="truncate text-xs font-bold">{parsedRoute.name}</div>
                        <div className="font-mono-num text-[11px] opacity-90">
                          {formatDistance(parsedRoute.totalDistanceKm, useMiles)} ·{' '}
                          {parsedRoute.routePoints.length} street points ready
                        </div>
                      </div>
                    </div>
                    <button
                      type="button"
                      disabled={applyingRoute}
                      onClick={() => void handleApplyOfficialRoute()}
                      className="min-h-[42px] w-full rounded-xl bg-[var(--primary)] px-3 text-xs font-semibold text-white disabled:opacity-50"
                    >
                      {applyingRoute ? 'Applying Official Route…' : 'Apply Official Route & Re-sync Pins'}
                    </button>
                  </div>
                ) : null}
              </div>
            ) : null}
          </>
        ) : null}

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
            disabled={
              busy ||
              correctionPending || (!isOrganizer && plan.startTimeSetBySplit) ||
              (isOrganizer && useFinishTimeInput && (!finishCalc || !finishCalc.valid))
            }
            className="min-h-[46px] flex-1 rounded-2xl bg-[var(--primary)] px-4 text-sm font-semibold text-white hover:bg-[var(--primary-dark)] disabled:opacity-50"
          >
            {busy ? 'Saving…' : 'Save Changes'}
          </button>
        </div>
      </form>
    </ModalShell>
  );
};

/* ── Share Cheering Card Modal ── */
interface ShareItineraryModalProps {
  managePreview?: ManagePreview;
  plan: CheerPlan;
  schedule: ComputedSpotSchedule[];
  onClose: () => void;
}

export const ShareItineraryModal: React.FC<ShareItineraryModalProps> = ({
  managePreview,
  plan,
  schedule,
  onClose,
}) => {
  const [copied, setCopied] = useState(false);
  const origin = typeof window !== 'undefined' ? window.location.origin : '';
  const text = buildShareableItineraryText(plan, schedule, origin);

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(text);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 2000);
    } catch {
      // Fallback
    }
  };

  const handleNativeShare = async () => {
    if (typeof navigator !== 'undefined' && typeof navigator.share === 'function') {
      try {
        await navigator.share({
          title: `Milepost — ${plan.raceName}`,
          text,
        });
        return;
      } catch {
        // Cancelled or unsupported
      }
    }
    await handleCopy();
  };

  return (
    <ModalShell
      title="Share Cheer Plan"
      subtitle={`Crew join code: ${plan.shareCode}`}
      onClose={onClose}
    >
      {managePreview && <PreviewSharing key={plan.shareCode} manage={managePreview} finished={plan.raceStatus === 'FINISHED'} />}
      <h3 className="mb-2 font-bold">Private crew invitation</h3>
      <p className="mb-2 text-xs">This includes the join code, runner details and notes. Share only with your crew.</p>
      <pre className="max-h-72 overflow-y-auto rounded-2xl border border-[var(--border)] bg-[var(--background)] p-3.5 text-xs leading-relaxed whitespace-pre-wrap text-[var(--foreground)]">
        {text}
      </pre>
      <div className="mt-4 flex gap-2.5">
        <button
          type="button"
          onClick={handleCopy}
          className="inline-flex min-h-[46px] flex-1 items-center justify-center gap-2 rounded-2xl border border-[var(--border)] px-4 text-sm font-semibold text-[var(--foreground)] hover:bg-[var(--surface-variant)]"
        >
          {copied ? <Check className="h-4 w-4 text-[var(--secondary)]" /> : <Copy className="h-4 w-4" />}
          {copied ? 'Copied!' : 'Copy Card'}
        </button>
        <button
          type="button"
          onClick={handleNativeShare}
          className="inline-flex min-h-[46px] flex-1 items-center justify-center gap-2 rounded-2xl bg-[var(--primary)] px-4 text-sm font-semibold text-white hover:bg-[var(--primary-dark)]"
        >
          <Share2 className="h-4 w-4" />
          Invite crew
        </button>
      </div>
    </ModalShell>
  );
};
