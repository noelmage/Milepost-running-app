import { useState } from 'react';
import { ChevronDown, Navigation, UsersRound } from 'lucide-react';
import { departure } from '../domain/departure';
import { buildMapsNavigationUrl, formatClockTime, formatDistance } from '../domain/formatters';
import type { CheerPlan, ComputedSpotSchedule, CrewMember, LiveRaceTelemetry, SplitCheckIn } from '../domain/models';
import { estimateTransfer } from '../domain/paceEngine';
import { resolveSpotNavigationAddress } from '../domain/presetCourses';

interface Props {
  demo?: boolean;
  plan: CheerPlan;
  schedule: ComputedSpotSchedule[];
  telemetry: LiveRaceTelemetry;
  now: number | null;
  member: CrewMember | null;
  confirmed: SplitCheckIn[];
  onCheckIn: (item: ComputedSpotSchedule) => void;
  onSkip: (item: ComputedSpotSchedule) => void;
}

function crewLine(item: ComputedSpotSchedule, uid?: string) {
  const { checkedInMembers, attendingMembers, skippingMembers } = item.crewCoverage;
  const others = checkedInMembers.filter(m => m.id !== uid);
  const assigned = attendingMembers.filter(m => m.id !== uid && m.assignedSpotId === item.spot.id &&
    m.status !== 'AT_SPOT' && m.status !== 'DONE');
  const names = (list: CrewMember[]) => list.slice(0, 2).map(m => m.displayName || 'Crew member').join(', ') +
    (list.length > 2 ? ' +' + (list.length - 2) : '');
  return [
    others.length ? names(others) + ' checked in' : 'No other check-ins',
    assigned.length ? names(assigned) + ' assigned' : '',
    skippingMembers.length ? skippingMembers.length + ' skipping' : '',
  ].filter(Boolean).join(' · ');
}

function evidence(split: SplitCheckIn, plan: CheerPlan, now: number | null) {
  const time = split.observedAtEpochMillis || plan.waveStartEpochMillis + split.elapsedSeconds * 1000;
  const age = now === null ? -1 : Math.floor((now - time) / 60000);
  return formatDistance(split.distanceKm, plan.useMiles) + ' at ' + formatClockTime(time) +
    (age < 0 ? '' : age === 0 ? ' · just now' : ' · ' + age + ' min ago');
}

export function NextStopCard({ demo = false, plan, schedule, telemetry, now, member, confirmed, onCheckIn, onSkip }: Props) {
  const [choice, setChoice] = useState('');
  const target = telemetry.nextSpot;
  if (!target || target.isBreakStop || target.isParkingStop) {
    return <p className="mb-4 text-sm text-[var(--muted)]">No upcoming viewing stops on your route.</p>;
  }

  const { spot } = target;
  const index = schedule.indexOf(target);
  const preview = telemetry.previewModeActive;
  const checkIn = schedule.find(s => member?.status === 'AT_SPOT' && member.assignedSpotId === s.spot.id);
  const here = checkIn === target;
  const previous = schedule.slice(0, index).reverse().find(s => !s.isSkippedByMe);
  const automatic = checkIn ?? previous;
  const origin = choice === 'elsewhere' ? undefined :
    schedule.find(s => choice === s.spot.id) ?? automatic;
  const buffer = plan.arrivalBufferMinutes;
  const mode = origin?.isParkingStop ? 'WALK' : plan.travelMode;
  const windowFor = (stop: ComputedSpotSchedule) => {
    const travel = !origin ? null : origin === stop ? 0 : estimateTransfer(
      origin.spot.latitude, origin.spot.longitude, stop.spot.latitude, stop.spot.longitude,
      mode, plan.trafficLevel,
    ).totalMinutes;
    return { travel, ...departure(stop.runnerEtaEpochMillis, travel, buffer, now) };
  };
  const { action, leave, spare, travel } = windowFor(target);
  const risk = action === 'TIGHT' || action === 'SKIP';
  const alternative = risk ? schedule.slice(index + 1).find(s =>
    !s.isSkippedByMe && !s.isParkingStop && !s.isBreakStop && !s.passedByRunner &&
    s.runnerEtaEpochMillis > target.runnerEtaEpochMillis &&
    (s === origin || (windowFor(s).spare ?? -1) >= 0)) : undefined;
  const alternativeLeave = alternative && windowFor(alternative).leave;
  const guidance = {
    UNKNOWN: 'Check travel time', STAY: 'Stay here', PLAN: 'Plan your departure',
    WAIT: 'Leave in ' + spare + ' min', GO: spare ? 'Leave now · ' + spare + ' min to spare' : 'Leave now', TIGHT: 'Leave now · buffer at risk',
    SKIP: 'Likely late · consider skipping',
  }[action];
  const last = confirmed.reduce<SplitCheckIn | null>((latest, split) =>
    !latest || split.elapsedSeconds > latest.elapsedSeconds ? split : latest, null);
  const local = telemetry.latestSplit && !confirmed.some(s => s.id === telemetry.latestSplit?.id)
    ? telemetry.latestSplit : null;
  const actionStyle = 'inline-flex min-h-[44px] items-center justify-center rounded-xl px-3 text-sm font-semibold';
  return (
    <section aria-label="Next viewing stop" className="mb-4 min-w-0 space-y-3 border-b border-[var(--border)] pb-4 [overflow-wrap:anywhere]">
      <div className="flex items-start justify-between gap-3">
        <div>
          <p className="text-[11px] font-bold uppercase tracking-widest text-[var(--muted)]">
            {preview ? 'Rehearsal' : 'Next stop'} · {formatDistance(spot.distanceKm, plan.useMiles)}
          </p>
          <h2 className="font-display mt-1 text-xl font-bold leading-tight">{spot.name}</h2>
        </div>
        <div className="shrink-0 text-right">
          <p className="text-xs text-[var(--muted)]">Runner ETA</p>
          <strong className="font-mono-num text-lg">{formatClockTime(target.runnerEtaEpochMillis)}</strong>
        </div>
      </div>
      <div className={'rounded-2xl p-3 ' + (risk
        ? 'bg-[var(--accent-container)] text-[var(--on-accent-container)]'
        : 'bg-[var(--primary-container)] text-[var(--on-primary-container)]')}>
        <p className="text-lg font-bold leading-tight" aria-live="polite">{guidance}</p>
        {leave !== null && <p className="mt-1 text-sm">
          Leave by <b>{formatClockTime(leave)}</b> · {travel} min travel + {buffer} min buffer
          {spare !== null && spare < 0 ? ' · ' + -spare + ' min past deadline' : ''}
        </p>}
        {action === 'UNKNOWN' && <p className="mt-1 text-sm">Where are you starting? Choose a stop or check directions.</p>}
        {alternative && <p className="mt-1 text-sm font-semibold">
          Direct option · {alternative.spot.name} · ETA {formatClockTime(alternative.runnerEtaEpochMillis)}
          {alternativeLeave ? ' · leave by ' + formatClockTime(alternativeLeave) : ' · stay here'}
        </p>}
        <label className="relative mt-1 flex min-h-[44px] items-center gap-1 text-sm font-semibold">
          <span>{choice ? 'From' : checkIn ? 'Check-in' : 'Planned from'}</span>
          <select aria-label="Starting point" value={choice} onChange={e => setChoice(e.target.value)}
            className="min-h-[44px] min-w-0 flex-1 appearance-none truncate bg-transparent pl-1 pr-6 underline underline-offset-4">
            <option value="">{automatic?.spot.name ?? 'Choose a stop'}</option>
            {schedule.filter(s => s !== automatic).map(s =>
              <option key={s.spot.id} value={s.spot.id}>{s.spot.name}</option>)}
            {automatic && <option value="elsewhere">Somewhere else</option>}
          </select>
          <ChevronDown className="pointer-events-none absolute right-0 h-4 w-4" />
        </label>
      </div>
      <div className="space-y-1 text-sm">
        {preview ? <p>Simulated clock · read-only</p> : <>
          {local && <p className="font-semibold">Awaiting confirmation · {evidence(local, plan, now)}</p>}
          {last ? <p>Last confirmed · {evidence(last, plan, now)}</p> :
            !local && <p>ETA based on target pace · no sightings yet</p>}
          <p className="flex items-start gap-2"><UsersRound className="mt-0.5 h-4 w-4 shrink-0" />
            <span>{here ? 'You checked in · ' : ''}{crewLine(target, member?.id)}</span>
          </p>
        </>}
      </div>
      {!preview && <div className="flex flex-wrap gap-1.5">
        {!demo && <a href={buildMapsNavigationUrl(spot.latitude, spot.longitude, spot.name,
          mode === 'WALK' ? 'walking' : mode === 'BIKE_WALK' ? 'bicycling' : 'transit',
          resolveSpotNavigationAddress(plan, spot))}
          target="_blank" rel="noopener noreferrer"
          className={actionStyle + ' gap-1.5 bg-[var(--primary)] text-white dark:text-[#351008]'}>
          <Navigation className="h-4 w-4" />Directions
        </a>}
        <button type="button" className={actionStyle + ' border border-[var(--border)]'}
          onClick={() => onCheckIn(target)}>{here ? 'Undo check-in' : "I'm here"}</button>
        <button type="button" className={actionStyle + ' text-[var(--muted)]'}
          onClick={() => onSkip(target)}>Skip for me</button>
      </div>}
    </section>
  );
}
