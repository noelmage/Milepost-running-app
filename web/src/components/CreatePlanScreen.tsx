import React, { useMemo, useRef, useState } from 'react';
import {
  ArrowLeft,
  Calendar,
  Check,
  Clock,
  Flag,
  MapPin,
  Plus,
  RotateCcw,
  Sparkles,
  Upload,
  WifiOff,
  X,
} from 'lucide-react';
import {
  SPOT_DIFFICULTY_LABELS,
  TRAFFIC_LEVELS,
  TRAVEL_MODES,
  TrafficLevel,
  TravelMode,
  ViewingSpot,
} from '../domain/models';
import {
  formatClockTime,
  formatDistance,
  formatDistanceValue,
  formatDurationHms,
  formatPace,
} from '../domain/formatters';
import {
  MAX_PACE_SEC_PER_KM,
  MIN_PACE_SEC_PER_KM,
  computePaceFromStartAndFinish,
  estimateTransfer,
  filterAndSnapCandidatesToRoute,
  optimizeSpots,
  projectedFinishClockTime,
} from '../domain/paceEngine';
import { PRESET_COURSES, findPresetCourseById } from '../domain/presetCourses';
import { ParsedRouteCourse, parseRouteXml } from '../domain/routeParser';
import { rankSuggestions } from '../domain/suggestedSpotRanker';
import { MilepostRepository } from '../firebase/repository';

interface CreatePlanScreenProps {
  repo: MilepostRepository;
  isOnline: boolean;
  onCancel: () => void;
  onCreated: (planId: string) => void;
}

function defaultRaceDateString(): string {
  const now = new Date();
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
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

function buildWaveStartEpochMillis(dateStr: string, timeStr: string): number | null {
  const parsedTime = parseTimeInput(timeStr);
  if (!parsedTime || !dateStr) return null;
  const dateParts = dateStr.split('-').map((p) => parseInt(p, 10));
  if (dateParts.length !== 3 || dateParts.some((n) => !Number.isFinite(n))) return null;
  const d = new Date(
    dateParts[0],
    dateParts[1] - 1,
    dateParts[2],
    parsedTime.hour,
    parsedTime.minute,
    0,
    0,
  );
  const ms = d.getTime();
  return Number.isFinite(ms) && ms > 0 ? ms : null;
}

function shiftTimeInput(timeStr: string, deltaMinutes: number): string {
  const parsed = parseTimeInput(timeStr) ?? { hour: 8, minute: 0 };
  const total = (parsed.hour * 60 + parsed.minute + deltaMinutes + 1440) % 1440;
  return toTimeInputValue(Math.floor(total / 60), total % 60);
}

const MARATHON_GOAL_PRESETS: { label: string; secPerKm: number }[] = [
  { label: '3:00', secPerKm: Math.round(10800 / 42.195) },
  { label: '3:30', secPerKm: Math.round(12600 / 42.195) },
  { label: '4:00', secPerKm: Math.round(14400 / 42.195) },
  { label: '4:30', secPerKm: Math.round(16200 / 42.195) },
  { label: '5:00', secPerKm: Math.round(18000 / 42.195) },
];

export const CreatePlanScreen: React.FC<CreatePlanScreenProps> = ({
  repo,
  isOnline,
  onCancel,
  onCreated,
}) => {
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const [courseSource, setCourseSource] = useState<'PRESET' | 'GPX'>('PRESET');
  const [selectedPresetId, setSelectedPresetId] = useState(PRESET_COURSES[0].id);
  const [parsedRoute, setParsedRoute] = useState<ParsedRouteCourse | null>(null);
  const [routeError, setRouteError] = useState<string | null>(null);

  const [raceName, setRaceName] = useState(PRESET_COURSES[0].name);
  const [runnerName, setRunnerName] = useState('');
  const [runnerBib, setRunnerBib] = useState('');
  const [useMiles, setUseMiles] = useState(true);

  const [raceDate, setRaceDate] = useState(defaultRaceDateString);
  const [waveTime, setWaveTime] = useState('08:00');

  const [useFinishTimeInput, setUseFinishTimeInput] = useState(false);
  const [targetPaceSecPerKm, setTargetPaceSecPerKm] = useState(310); // ~8:19/mi (3:38 marathon)
  const [expectedFinishTime, setExpectedFinishTime] = useState('11:38');

  const [travelMode, setTravelMode] = useState<TravelMode>('TRANSIT_WALK');
  const [trafficLevel, setTrafficLevel] = useState<TrafficLevel>('MODERATE');
  const [arrivalBufferMinutes, setArrivalBufferMinutes] = useState(15);

  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState<string | null>(null);

  const activePreset = useMemo(
    () => findPresetCourseById(selectedPresetId) ?? PRESET_COURSES[0],
    [selectedPresetId],
  );

  const activeTotalDistanceKm =
    courseSource === 'GPX' && parsedRoute ? parsedRoute.totalDistanceKm : activePreset.totalDistanceKm;
  const activeRoutePoints =
    courseSource === 'GPX' && parsedRoute ? parsedRoute.routePoints : activePreset.routePoints;
  const activeCandidates = useMemo(() => {
    const raw =
      courseSource === 'GPX' && parsedRoute ? parsedRoute.candidateSpots : activePreset.candidateSpots;
    return filterAndSnapCandidatesToRoute(raw, activeRoutePoints);
  }, [courseSource, parsedRoute, activePreset.candidateSpots, activeRoutePoints]);

  const waveStartEpochMillis = useMemo(
    () => buildWaveStartEpochMillis(raceDate, waveTime) ?? Date.now(),
    [raceDate, waveTime],
  );
  const parsedStart = parseTimeInput(waveTime) ?? { hour: 8, minute: 0 };
  const parsedFinish = parseTimeInput(expectedFinishTime);

  const finishCalc = useMemo(() => {
    if (!useFinishTimeInput) return null;
    if (!parsedFinish) {
      return { valid: false as const, message: 'Pick an expected finish time.' };
    }
    return computePaceFromStartAndFinish(
      waveStartEpochMillis,
      parsedStart.hour,
      parsedStart.minute,
      parsedFinish.hour,
      parsedFinish.minute,
      activeTotalDistanceKm,
    );
  }, [
    useFinishTimeInput,
    parsedFinish,
    waveStartEpochMillis,
    parsedStart.hour,
    parsedStart.minute,
    activeTotalDistanceKm,
  ]);

  const effectivePaceSecPerKm =
    useFinishTimeInput && finishCalc?.valid ? finishCalc.paceSecPerKm : targetPaceSecPerKm;

  const projectedDurationSeconds = Math.round(activeTotalDistanceKm * effectivePaceSecPerKm);

  const [customSelectedNames, setCustomSelectedNames] = useState<string[] | null>(null);
  const [showSpotPicker, setShowSpotPicker] = useState(false);

  const autoPreviewSpots: Omit<ViewingSpot, 'id' | 'createdAtMillis' | 'updatedAtMillis'>[] =
    useMemo(
      () =>
        optimizeSpots(
          activeCandidates,
          effectivePaceSecPerKm,
          travelMode,
          trafficLevel,
          arrivalBufferMinutes,
          5,
          activeRoutePoints,
        ),
      [
        activeCandidates,
        effectivePaceSecPerKm,
        travelMode,
        trafficLevel,
        arrivalBufferMinutes,
        activeRoutePoints,
      ],
    );

  const previewSpots: Omit<ViewingSpot, 'id' | 'createdAtMillis' | 'updatedAtMillis'>[] = useMemo(() => {
    if (customSelectedNames === null) return autoPreviewSpots;
    const chosen = activeCandidates
      .filter((c) => customSelectedNames.includes(c.name))
      .sort((a, b) => a.distanceKm - b.distanceKm)
      .slice(0, 12);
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
        breakCategory: null,
        plannedStayMinutes: 0,
        plannedStartEpochMillis: 0,
      };
    });
  }, [activeCandidates, autoPreviewSpots, customSelectedNames, trafficLevel, travelMode]);

  const rankedCandidateOptions = useMemo(
    () =>
      rankSuggestions({
        candidates: activeCandidates,
        existingSpots: previewSpots.map((s, i) => ({
          id: `preview-${i}`,
          name: s.name,
          distanceKm: s.distanceKm,
          latitude: s.latitude,
          longitude: s.longitude,
          spotType: 'CHEER',
        })),
        skippedSpotIds: new Set(),
        waveStartEpochMillis,
        projectedPaceSecPerKm: effectivePaceSecPerKm,
        travelMode,
        trafficLevel,
        arrivalBufferMinutes,
      }),
    [
      activeCandidates,
      arrivalBufferMinutes,
      effectivePaceSecPerKm,
      previewSpots,
      trafficLevel,
      travelMode,
      waveStartEpochMillis,
    ],
  );

  const toggleCandidateSelection = (candidateName: string) => {
    const baseNames =
      customSelectedNames !== null ? customSelectedNames : autoPreviewSpots.map((s) => s.name);
    if (baseNames.includes(candidateName)) {
      if (baseNames.length <= 1) return;
      setCustomSelectedNames(baseNames.filter((n) => n !== candidateName));
    } else {
      if (baseNames.length >= 12) return;
      setCustomSelectedNames([...baseNames, candidateName]);
    }
  };

  const handleSelectPreset = (presetId: string) => {
    const preset = findPresetCourseById(presetId);
    if (!preset) return;
    setCourseSource('PRESET');
    setSelectedPresetId(preset.id);
    setRaceName(preset.name);
    setCustomSelectedNames(null);
    setRouteError(null);
    setSaveError(null);
  };

  const handleFileUpload = async (file: File | null) => {
    if (!file) return;
    setRouteError(null);
    setSaveError(null);
    try {
      const text = await file.text();
      const fallbackName = file.name.replace(/\.(gpx|kml)$/i, '') || 'Imported Route';
      const parsed = parseRouteXml(text, fallbackName);
      setParsedRoute(parsed);
      setCourseSource('GPX');
      setRaceName(parsed.name);
      setCustomSelectedNames(null);
    } catch (err) {
      setRouteError((err as Error)?.message || 'Could not parse route file (.gpx or .kml).');
    }
  };

  const handleSwitchGoalMode = (toFinishTime: boolean) => {
    setSaveError(null);
    if (toFinishTime === useFinishTimeInput) return;
    if (toFinishTime) {
      const projected = projectedFinishClockTime(
        parsedStart.hour,
        parsedStart.minute,
        Math.round(activeTotalDistanceKm * targetPaceSecPerKm),
      );
      setExpectedFinishTime(toTimeInputValue(projected.hour, projected.minute));
      setUseFinishTimeInput(true);
    } else {
      if (finishCalc?.valid) {
        setTargetPaceSecPerKm(finishCalc.paceSecPerKm);
      }
      setUseFinishTimeInput(false);
    }
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setSaveError(null);

    if (!isOnline) {
      setSaveError('You need an internet connection to create a new cheer plan and issue a crew code.');
      return;
    }
    if (courseSource === 'GPX' && !parsedRoute) {
      setSaveError('Upload a .gpx or .kml route file, or switch to a preset marathon course.');
      return;
    }
    if (!raceName.trim()) {
      setSaveError('Please enter a race or route name.');
      return;
    }
    if (!runnerName.trim()) {
      setSaveError("Please enter your runner's name.");
      return;
    }
    const waveMs = buildWaveStartEpochMillis(raceDate, waveTime);
    if (!waveMs) {
      setSaveError('Please choose a valid race date and wave start time.');
      return;
    }
    if (useFinishTimeInput && (!finishCalc || !finishCalc.valid)) {
      setSaveError(finishCalc?.message || 'Enter a valid expected finish time.');
      return;
    }

    setSaving(true);
    try {
      const planId = await repo.createCheerPlan({
        raceName,
        courseSource,
        presetCourseId: courseSource === 'PRESET' ? selectedPresetId : '',
        totalDistanceKm: activeTotalDistanceKm,
        runnerName,
        runnerBib,
        waveStartEpochMillis: waveMs,
        targetPaceSecPerKm: effectivePaceSecPerKm,
        travelMode,
        trafficLevel,
        arrivalBufferMinutes,
        useMiles,
        customRoutePoints: courseSource === 'GPX' ? activeRoutePoints : [],
        initialSpots: previewSpots,
      });
      onCreated(planId);
    } catch (err) {
      setSaveError((err as Error)?.message || 'Unable to create cheer plan. Please try again.');
    } finally {
      setSaving(false);
    }
  };

  const paceSliderValue = Math.min(600, Math.max(180, effectivePaceSecPerKm));
  const canSubmit =
    !saving &&
    isOnline &&
    raceName.trim().length > 0 &&
    runnerName.trim().length > 0 &&
    (courseSource === 'PRESET' || parsedRoute !== null) &&
    (!useFinishTimeInput || Boolean(finishCalc?.valid));

  return (
    <div className="safe-top safe-bottom min-h-full pb-10">
      {/* Sticky Header */}
      <header className="sticky top-0 z-20 border-b border-[var(--border)] bg-[var(--background)]/92 backdrop-blur-md">
        <div className="mx-auto flex max-w-4xl items-center justify-between gap-3 px-4 py-3.5 sm:px-6">
          <div className="flex items-center gap-2.5">
            <button
              type="button"
              onClick={onCancel}
              aria-label="Back to plans"
              className="flex h-10 w-10 items-center justify-center rounded-xl border border-[var(--border)] bg-[var(--surface)] text-[var(--foreground)] hover:bg-[var(--surface-variant)]"
            >
              <ArrowLeft className="h-5 w-5" />
            </button>
            <div>
              <h1 className="font-display text-xl leading-tight font-bold text-[var(--foreground)]">
                New Cheer Plan
              </h1>
              <p className="text-xs text-[var(--muted)]">
                {formatDistanceValue(activeTotalDistanceKm, useMiles)} · {previewSpots.length} optimized spots
              </p>
            </div>
          </div>

          <div className="inline-flex rounded-xl border border-[var(--border)] bg-[var(--surface)] p-0.5">
            <button
              type="button"
              onClick={() => setUseMiles(true)}
              className={`rounded-lg px-2.5 py-1.5 text-xs font-semibold transition ${
                useMiles ? 'bg-[var(--primary)] text-white' : 'text-[var(--muted)]'
              }`}
            >
              Miles
            </button>
            <button
              type="button"
              onClick={() => setUseMiles(false)}
              className={`rounded-lg px-2.5 py-1.5 text-xs font-semibold transition ${
                !useMiles ? 'bg-[var(--primary)] text-white' : 'text-[var(--muted)]'
              }`}
            >
              KM
            </button>
          </div>
        </div>
      </header>

      <form onSubmit={handleSubmit} className="mx-auto max-w-4xl space-y-5 px-4 py-6 sm:px-6">
        {!isOnline ? (
          <div className="flex items-center gap-2.5 rounded-2xl border border-[var(--accent)]/40 bg-[var(--accent-container)] px-4 py-3 text-xs font-medium text-[var(--on-accent-container)]">
            <WifiOff className="h-4 w-4 shrink-0" />
            <span>
              You are offline. Reconnect to create a new cheer plan and generate a shareable crew code.
            </span>
          </div>
        ) : null}

        {/* Section 1: Course Selection */}
        <section className="space-y-4 rounded-3xl border border-[var(--border)] bg-[var(--surface)] p-5 shadow-xs sm:p-6">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <p className="editorial-kicker text-[var(--primary)]">Step 1 · Course</p>
              <h2 className="font-display text-xl font-bold text-[var(--foreground)]">
                Choose Marathon Course
              </h2>
            </div>

            <div className="inline-flex rounded-xl border border-[var(--border)] bg-[var(--background)] p-0.5">
              <button
                type="button"
                onClick={() => setCourseSource('PRESET')}
                className={`rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
                  courseSource === 'PRESET' ? 'bg-[var(--primary)] text-white' : 'text-[var(--muted)]'
                }`}
              >
                Preset Courses
              </button>
              <button
                type="button"
                onClick={() => setCourseSource('GPX')}
                className={`rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
                  courseSource === 'GPX' ? 'bg-[var(--primary)] text-white' : 'text-[var(--muted)]'
                }`}
              >
                Import GPX / KML
              </button>
            </div>
          </div>

          {courseSource === 'PRESET' ? (
            <div className="grid gap-2.5 sm:grid-cols-2 lg:grid-cols-3">
              {PRESET_COURSES.map((course) => {
                const selected = selectedPresetId === course.id;
                return (
                  <button
                    key={course.id}
                    type="button"
                    onClick={() => handleSelectPreset(course.id)}
                    className={`rounded-2xl border p-3.5 text-left transition ${
                      selected
                        ? 'border-[var(--primary)] bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                        : 'border-[var(--border)] bg-[var(--background)] text-[var(--foreground)] hover:border-[var(--primary)]/50'
                    }`}
                  >
                    <div className="flex items-start justify-between gap-2">
                      <span className="font-display text-sm font-bold">{course.name}</span>
                      {selected ? <Check className="h-4 w-4 shrink-0 text-[var(--primary)]" /> : null}
                    </div>
                    <p className="mt-0.5 text-xs opacity-80">{course.city}</p>
                    <p className="mt-1.5 text-[11px] opacity-75">
                      {formatDistanceValue(course.totalDistanceKm, useMiles)} · {course.candidateSpots.length} cheer zones
                    </p>
                  </button>
                );
              })}
            </div>
          ) : (
            <div className="space-y-3">
              <input
                ref={fileInputRef}
                type="file"
                accept=".gpx,.kml,application/gpx+xml,application/vnd.google-earth.kml+xml,text/xml"
                onChange={(e) => {
                  const file = e.target.files?.[0] ?? null;
                  void handleFileUpload(file);
                  e.target.value = '';
                }}
                className="hidden"
              />
              <button
                type="button"
                onClick={() => fileInputRef.current?.click()}
                className="flex w-full flex-col items-center justify-center gap-2 rounded-2xl border border-dashed border-[var(--primary)]/50 bg-[var(--background)] px-4 py-6 text-center transition hover:bg-[var(--primary-container)]/35"
              >
                <div className="flex h-11 w-11 items-center justify-center rounded-2xl bg-[var(--primary-container)] text-[var(--primary)]">
                  <Upload className="h-5 w-5" />
                </div>
                <div className="text-sm font-semibold text-[var(--foreground)]">
                  {parsedRoute ? 'Replace GPX / KML Course File' : 'Upload a .GPX or .KML Route File'}
                </div>
                <p className="max-w-md text-xs text-[var(--muted)]">
                  Export a course track from Strava, Garmin, PlotARoute, or Google My Maps (.kml) and
                  Milepost will map the route and generate viewing checkpoints.
                </p>
              </button>

              {parsedRoute ? (
                <div className="flex items-center justify-between rounded-2xl border border-[var(--secondary)]/30 bg-[var(--secondary-container)] px-4 py-3 text-xs text-[var(--on-secondary-container)]">
                  <div>
                    <div className="font-bold">{parsedRoute.name}</div>
                    <div className="opacity-85">
                      {formatDistanceValue(parsedRoute.totalDistanceKm, useMiles)} · {parsedRoute.routePoints.length} track points
                    </div>
                  </div>
                  <Check className="h-5 w-5 shrink-0" />
                </div>
              ) : null}

              {routeError ? (
                <p className="rounded-xl bg-[var(--destructive-container)] px-3 py-2 text-xs text-[var(--on-destructive-container)]">
                  {routeError}
                </p>
              ) : null}
            </div>
          )}

          <div>
            <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
              Race / Plan Title
            </label>
            <input
              type="text"
              value={raceName}
              maxLength={100}
              onChange={(e) => setRaceName(e.target.value)}
              placeholder="e.g. Rocket City Marathon"
              className="w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm font-medium text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
            />
          </div>
        </section>

        {/* Section 2: Runner, Wave Start & Target Goal */}
        <section className="space-y-4 rounded-3xl border border-[var(--border)] bg-[var(--surface)] p-5 shadow-xs sm:p-6">
          <div>
            <p className="editorial-kicker text-[var(--primary)]">Step 2 · Runner &amp; Timing</p>
            <h2 className="font-display text-xl font-bold text-[var(--foreground)]">
              Runner Profile &amp; Target Goal
            </h2>
          </div>

          <div className="grid gap-3 sm:grid-cols-3">
            <div className="sm:col-span-2">
              <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                Runner Name *
              </label>
              <input
                type="text"
                value={runnerName}
                maxLength={60}
                onChange={(e) => setRunnerName(e.target.value)}
                placeholder="e.g. Alex Rivera"
                className="w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
              />
            </div>
            <div>
              <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                Bib # (optional)
              </label>
              <input
                type="text"
                value={runnerBib}
                maxLength={20}
                onChange={(e) => setRunnerBib(e.target.value)}
                placeholder="e.g. 4219"
                className="font-mono-num w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
              />
            </div>
          </div>

          <div className="grid gap-3 sm:grid-cols-2">
            <div>
              <label className="mb-1 flex items-center gap-1.5 text-xs font-semibold text-[var(--muted)]">
                <Calendar className="h-3.5 w-3.5" />
                Race Date
              </label>
              <input
                type="date"
                value={raceDate}
                onChange={(e) => setRaceDate(e.target.value)}
                className="font-mono-num w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm font-semibold text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
              />
            </div>
            <div>
              <label className="mb-1 flex items-center gap-1.5 text-xs font-semibold text-[var(--muted)]">
                <Clock className="h-3.5 w-3.5" />
                Wave Gun Time
              </label>
              <input
                type="time"
                value={waveTime}
                onChange={(e) => setWaveTime(e.target.value)}
                className="font-mono-num w-full rounded-xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-2.5 text-sm font-semibold text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
              />
              <div className="mt-1.5 grid grid-cols-4 gap-1.5">
                {[-15, -5, 5, 15].map((delta) => (
                  <button
                    key={delta}
                    type="button"
                    onClick={() => setWaveTime((prev) => shiftTimeInput(prev, delta))}
                    className="font-mono-num rounded-lg border border-[var(--border)] bg-[var(--background)] py-1 text-[11px] font-semibold text-[var(--muted)] hover:border-[var(--primary)] hover:text-[var(--foreground)]"
                  >
                    {delta > 0 ? `+${delta}m` : `${delta}m`}
                  </button>
                ))}
              </div>
            </div>
          </div>

          {/* By Pace / By Finish Time Panel */}
          <div className="space-y-3.5 rounded-2xl border border-[var(--border)] bg-[var(--background)] p-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <div className="text-xs font-semibold text-[var(--muted)]">Goal Pace Method</div>
                <div className="font-mono-num text-lg font-bold text-[var(--foreground)]">
                  {formatPace(effectivePaceSecPerKm, useMiles)}{' '}
                  <span className="text-xs font-normal text-[var(--muted)]">
                    · Finish ~{formatClockTime(waveStartEpochMillis + projectedDurationSeconds * 1000)} (
                    {formatDurationHms(projectedDurationSeconds)})
                  </span>
                </div>
              </div>

              <div className="inline-flex rounded-xl border border-[var(--border)] bg-[var(--surface)] p-0.5">
                <button
                  type="button"
                  onClick={() => handleSwitchGoalMode(false)}
                  className={`rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
                    !useFinishTimeInput
                      ? 'bg-[var(--primary)] text-white'
                      : 'text-[var(--muted)] hover:text-[var(--foreground)]'
                  }`}
                >
                  By Pace
                </button>
                <button
                  type="button"
                  onClick={() => handleSwitchGoalMode(true)}
                  className={`rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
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
              <div className="space-y-3">
                <input
                  type="range"
                  min={180}
                  max={600}
                  step={1}
                  value={paceSliderValue}
                  onChange={(e) => setTargetPaceSecPerKm(parseInt(e.target.value, 10))}
                  aria-label="Goal pace slider"
                  className="w-full accent-[var(--primary)]"
                />
                <div className="flex flex-wrap gap-1.5">
                  {MARATHON_GOAL_PRESETS.map((preset) => {
                    const paceLabel = formatPace(preset.secPerKm, useMiles);
                    const isActive = Math.abs(targetPaceSecPerKm - preset.secPerKm) <= 2;
                    return (
                      <button
                        key={preset.label}
                        type="button"
                        onClick={() =>
                          setTargetPaceSecPerKm(
                            Math.min(MAX_PACE_SEC_PER_KM, Math.max(MIN_PACE_SEC_PER_KM, preset.secPerKm)),
                          )
                        }
                        className={`font-mono-num rounded-xl border px-2.5 py-1.5 text-xs font-semibold transition ${
                          isActive
                            ? 'border-[var(--primary)] bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                            : 'border-[var(--border)] bg-[var(--surface)] text-[var(--muted)] hover:text-[var(--foreground)]'
                        }`}
                      >
                        {preset.label} ({paceLabel.replace(/\/(mi|km)$/, '')})
                      </button>
                    );
                  })}
                </div>
              </div>
            ) : (
              <div className="space-y-3">
                <div className="grid gap-3 sm:grid-cols-2 sm:items-end">
                  <div>
                    <label className="mb-1 block text-xs font-semibold text-[var(--muted)]">
                      Expected Finish Clock Time
                    </label>
                    <input
                      type="time"
                      value={expectedFinishTime}
                      onChange={(e) => setExpectedFinishTime(e.target.value)}
                      aria-label="Expected finish clock time"
                      className="font-mono-num w-full rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3.5 py-2.5 text-base font-bold text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
                    />
                  </div>
                  <div className="grid grid-cols-4 gap-1.5">
                    {[-15, -5, 5, 15].map((delta) => (
                      <button
                        key={delta}
                        type="button"
                        onClick={() =>
                          setExpectedFinishTime((prev) => shiftTimeInput(prev, delta))
                        }
                        className="font-mono-num min-h-[42px] rounded-xl border border-[var(--border)] bg-[var(--surface)] text-xs font-semibold text-[var(--muted)] hover:border-[var(--primary)] hover:text-[var(--foreground)]"
                      >
                        {delta > 0 ? `+${delta}m` : `${delta}m`}
                      </button>
                    ))}
                  </div>
                </div>

                {finishCalc?.valid ? (
                  <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl bg-[var(--primary-container)] px-3.5 py-2.5 text-xs text-[var(--on-primary-container)]">
                    <div>
                      <span className="opacity-80">Calculated Target Pace</span>
                      <div className="font-mono-num text-sm font-bold">
                        {formatPace(finishCalc.paceSecPerKm, useMiles)}
                        {' · '}
                        {formatPace(finishCalc.paceSecPerKm, !useMiles)}
                      </div>
                    </div>
                    <div className="text-right">
                      <span className="opacity-80">
                        Start {formatClockTime(waveStartEpochMillis)} → Finish
                      </span>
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
        </section>

        {/* Section 3: Spectator Logistics */}
        <section className="space-y-4 rounded-3xl border border-[var(--border)] bg-[var(--surface)] p-5 shadow-xs sm:p-6">
          <div>
            <p className="editorial-kicker text-[var(--primary)]">Step 3 · Crew Logistics</p>
            <h2 className="font-display text-xl font-bold text-[var(--foreground)]">
              Spectator Mobility &amp; Crowd Buffer
            </h2>
          </div>

          <div className="grid gap-4 sm:grid-cols-2">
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
                    className={`min-h-[44px] rounded-xl border px-2 py-2 text-xs font-semibold transition ${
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
              <div className="mb-1.5 flex items-center justify-between text-xs font-semibold text-[var(--muted)]">
                <span>Arrival Buffer Before Runner</span>
                <span className="font-mono-num text-[var(--foreground)]">
                  {arrivalBufferMinutes} min
                </span>
              </div>
              <input
                type="range"
                min={5}
                max={35}
                step={1}
                value={arrivalBufferMinutes}
                onChange={(e) => setArrivalBufferMinutes(parseInt(e.target.value, 10))}
                className="w-full accent-[var(--primary)]"
              />
              <p className="mt-1 text-[11px] text-[var(--subtle)]">
                Target margin to reach each barricade before your runner passes.
              </p>
            </div>
          </div>

          <div>
            <label className="mb-1.5 block text-xs font-semibold text-[var(--muted)]">
              Race-Day Crowd &amp; Traffic Congestion
            </label>
            <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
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
        </section>

        {/* Section 4: Optimized Viewing Itinerary Preview & Spot Customizer */}
        <section className="space-y-3 rounded-3xl border border-[var(--border)] bg-[var(--surface)] p-5 shadow-xs sm:p-6">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <p className="editorial-kicker text-[var(--primary)]">Live Preview</p>
              <h2 className="font-display text-xl font-bold text-[var(--foreground)]">
                Viewing Stations ({previewSpots.length})
              </h2>
            </div>
            <div className="flex flex-wrap items-center gap-1.5">
              {customSelectedNames !== null ? (
                <button
                  type="button"
                  onClick={() => setCustomSelectedNames(null)}
                  className="inline-flex min-h-[34px] items-center gap-1 rounded-full border border-[var(--border)] bg-[var(--background)] px-2.5 text-[11px] font-semibold text-[var(--muted)] hover:text-[var(--foreground)]"
                >
                  <RotateCcw className="h-3 w-3" />
                  Reset Auto-Routed
                </button>
              ) : (
                <span className="inline-flex items-center gap-1 rounded-full bg-[var(--secondary-container)] px-2.5 py-1 text-[11px] font-bold text-[var(--on-secondary-container)]">
                  <Sparkles className="h-3.5 w-3.5" />
                  Auto-routed
                </span>
              )}
              {activeCandidates.length > 1 ? (
                <button
                  type="button"
                  onClick={() => setShowSpotPicker((v) => !v)}
                  className="inline-flex min-h-[34px] items-center gap-1 rounded-full border border-[var(--primary)]/40 bg-[var(--primary-container)] px-3 text-[11px] font-bold text-[var(--on-primary-container)]"
                >
                  {showSpotPicker ? 'Done Picking' : 'Customize Spots'}
                </button>
              ) : null}
            </div>
          </div>

          <div className="space-y-2">
            {previewSpots.map((spot, idx) => {
              const etaMs =
                waveStartEpochMillis + Math.round(spot.distanceKm * effectivePaceSecPerKm) * 1000;
              return (
                <div
                  key={`${spot.name}-${idx}`}
                  className="flex items-center justify-between gap-3 rounded-2xl border border-[var(--border)] bg-[var(--background)] px-3.5 py-3"
                >
                  <div className="flex min-w-0 items-start gap-2.5">
                    <span className="font-mono-num mt-0.5 flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-[var(--primary-container)] text-xs font-bold text-[var(--on-primary-container)]">
                      {idx + 1}
                    </span>
                    <div className="min-w-0">
                      <div className="truncate text-sm font-bold text-[var(--foreground)]">
                        {spot.name}
                      </div>
                      <div className="mt-0.5 flex flex-wrap items-center gap-x-2 text-xs text-[var(--muted)]">
                        <span className="inline-flex items-center gap-1">
                          <MapPin className="h-3 w-3" />
                          {formatDistance(spot.distanceKm, useMiles)}
                        </span>
                        {idx > 0 && spot.transitMinutes > 0 ? (
                          <span>
                            · ~{spot.transitMinutes + spot.congestionMinutes}m transfer
                          </span>
                        ) : null}
                      </div>
                    </div>
                  </div>
                  <div className="flex shrink-0 items-center gap-2">
                    <div className="text-right">
                      <div className="text-[11px] text-[var(--subtle)]">Runner ETA</div>
                      <div className="font-mono-num text-sm font-bold text-[var(--foreground)]">
                        {formatClockTime(etaMs)}
                      </div>
                    </div>
                    {previewSpots.length > 1 ? (
                      <button
                        type="button"
                        aria-label={`Remove ${spot.name}`}
                        onClick={() => toggleCandidateSelection(spot.name)}
                        className="flex h-8 w-8 items-center justify-center rounded-xl text-[var(--muted)] hover:bg-[var(--destructive-container)] hover:text-[var(--on-destructive-container)]"
                      >
                        <X className="h-3.5 w-3.5" />
                      </button>
                    ) : null}
                  </div>
                </div>
              );
            })}
          </div>

          {/* Difficulty-Ranked Suggested Cheering Points Picker */}
          {showSpotPicker ? (
            <div className="space-y-2 rounded-2xl border border-[var(--border)] bg-[var(--background)] p-3.5">
              <div className="flex items-center justify-between gap-2">
                <span className="text-xs font-bold text-[var(--foreground)]">
                  Suggested Cheering Points ({activeCandidates.length})
                </span>
                <span className="text-[11px] text-[var(--muted)]">Ranked by reachability</span>
              </div>
              <div className="max-h-72 space-y-1.5 overflow-y-auto pr-0.5">
                {rankedCandidateOptions.map((opt) => {
                  const isSelected = previewSpots.some((s) => s.name === opt.candidate.name);
                  const diffClass =
                    opt.difficulty === 'EASY'
                      ? 'bg-[var(--secondary-container)] text-[var(--on-secondary-container)]'
                      : opt.difficulty === 'TIGHT'
                        ? 'bg-[var(--accent-container)] text-[var(--on-accent-container)]'
                        : 'bg-[var(--destructive-container)] text-[var(--on-destructive-container)]';
                  return (
                    <button
                      key={`${opt.candidate.name}-${opt.candidate.distanceKm}`}
                      type="button"
                      onClick={() => toggleCandidateSelection(opt.candidate.name)}
                      className={`flex w-full items-center justify-between gap-2.5 rounded-xl border px-3 py-2 text-left transition ${
                        isSelected
                          ? 'border-[var(--primary)] bg-[var(--primary-container)]/50'
                          : 'border-[var(--border)] bg-[var(--surface)] hover:border-[var(--primary)]/50'
                      }`}
                    >
                      <div className="min-w-0">
                        <div className="flex flex-wrap items-center gap-1.5">
                          <span className="text-xs font-bold text-[var(--foreground)]">
                            {opt.candidate.name}
                          </span>
                          <span className={`rounded-full px-2 py-0.5 text-[10px] font-bold ${diffClass}`}>
                            {SPOT_DIFFICULTY_LABELS[opt.difficulty]}
                          </span>
                        </div>
                        <div className="font-mono-num text-[11px] text-[var(--muted)]">
                          {formatDistance(opt.candidate.distanceKm, useMiles)} · ETA{' '}
                          {formatClockTime(opt.runnerEtaEpochMillis)}
                        </div>
                        <div className="text-[11px] text-[var(--muted)]">{opt.reasonText}</div>
                      </div>
                      <span
                        className={`flex h-7 w-7 shrink-0 items-center justify-center rounded-full ${
                          isSelected
                            ? 'bg-[var(--primary)] text-white'
                            : 'border border-[var(--border)] text-[var(--muted)]'
                        }`}
                      >
                        {isSelected ? <Check className="h-3.5 w-3.5" /> : <Plus className="h-3.5 w-3.5" />}
                      </span>
                    </button>
                  );
                })}
              </div>
            </div>
          ) : null}

          <p className="text-xs text-[var(--muted)]">
            You can also add coffee/food breaks, skip individual spots, or pin custom locations on
            the map anytime after creating your plan.
          </p>
        </section>

        {saveError ? (
          <div className="rounded-2xl border border-[var(--destructive)]/30 bg-[var(--destructive-container)] px-4 py-3 text-sm text-[var(--on-destructive-container)]">
            {saveError}
          </div>
        ) : null}

        <div className="flex flex-col-reverse gap-2.5 sm:flex-row">
          <button
            type="button"
            onClick={onCancel}
            className="min-h-[48px] flex-1 rounded-2xl border border-[var(--border)] bg-[var(--surface)] px-5 text-sm font-semibold text-[var(--muted)] hover:bg-[var(--surface-variant)]"
          >
            Cancel
          </button>
          <button
            type="submit"
            disabled={!canSubmit}
            className="inline-flex min-h-[48px] flex-[2] items-center justify-center gap-2 rounded-2xl bg-[var(--primary)] px-6 text-sm font-semibold text-white shadow-xs transition hover:bg-[var(--primary-dark)] disabled:opacity-50"
          >
            <Flag className="h-4 w-4" />
            {saving ? 'Creating Cheer Plan…' : 'Create Cheer Plan'}
          </button>
        </div>
      </form>
    </div>
  );
};
