import { useState } from 'react';
import { RotateCcw } from 'lucide-react';
import { computeSchedule, computeTelemetry } from '../domain/paceEngine';
import type { CheerPlan, CrewMember, ViewingSpot } from '../domain/models';
import { formatClockTime } from '../domain/formatters';
import { NextStopCard } from './NextStopCard';
import { PublicHeader } from './PublicHeader';
import { HarborMap } from './HarborMap';

// All times are on the same fictional morning in the visitor's local zone.
const start = new Date(2026, 4, 10, 8).getTime();
const plan: CheerPlan = {
  id: 'demo', ownerId: 'me', memberUids: ['me', 'sam'], shareCode: '',
  raceName: 'Harbor Half', courseSource: 'GPX', presetCourseId: '', totalDistanceKm: 21.0975,
  runnerName: 'Jamie', runnerBib: '', waveStartEpochMillis: start, startTimeSetBySplit: false,
  targetPaceSecPerKm: 300, travelMode: 'WALK', trafficLevel: 'LIGHT', arrivalBufferMinutes: 5,
  useMiles: false, raceStatus: 'LIVE', routePoints: [], createdAtMillis: 0, updatedAtMillis: 0,
};
const stops: ViewingSpot[] = ['Museum', 'River Park', 'Old Port'].map((name, i) => ({
  id: 'demo-' + i, name, distanceKm: 10 + i * 5, orderIndex: i, latitude: 42.35 + i * .0036, longitude: -71.08,
  crowdNote: '', transitTip: '', locked: false, transitMinutes: 0, congestionMinutes: 0, spotType: 'CHEER',
  breakCategory: null, plannedStayMinutes: 0, plannedStartEpochMillis: 0, createdAtMillis: 0, updatedAtMillis: 0,
}));
const route = stops.map(s => ({ km: s.distanceKm, lat: s.latitude, lng: s.longitude }));

export default function Demo() {
  const [minute, setMinute] = useState(51);
  const [early, setEarly] = useState(false);
  const [checked, setChecked] = useState('demo-0');
  const [skips, setSkips] = useState<string[]>([]);
  const [version, setVersion] = useState(0);
  const seen = early ? 46 : 50;
  const splits = [{
    id: 'sighting', distanceKm: 10, elapsedSeconds: seen * 60, observedAtEpochMillis: start + seen * 60000,
    recordedByUid: 'me', verifiedAuthorName: 'You', note: '', createdAtMillis: start + seen * 60000,
  }];
  const member: CrewMember = {
    id: 'me', displayName: 'You', role: 'ORGANIZER', assignedSpotId: checked, status: checked ? 'AT_SPOT' : 'PLANNING',
    statusNote: '', skippedSpotIds: skips, createdAtMillis: 0, updatedAtMillis: 0,
  };
  const crew: CrewMember[] = [member, { ...member, id: 'sam', role: 'SUPPORTER', displayName: 'Sam',
    assignedSpotId: 'demo-1', status: 'AT_SPOT', skippedSpotIds: [] }];
  const schedule = computeSchedule(plan, stops, splits, minute * 60, new Set(skips), crew);
  const telemetry = computeTelemetry(plan, schedule, splits, route, minute * 60, false);
  const target = telemetry.nextSpot;
  const now = start + minute * 60000;
  function reset() {
    setMinute(51);
    setEarly(false);
    setChecked('demo-0');
    setSkips([]);
    setVersion(v => v + 1);
  }
  return <div className="mp-public safe-top safe-bottom">
    <PublicHeader/>
    <main className="mp-demo">
      <section>
        <p className="mp-kicker">Interactive demo · Harbor Half</p>
        <h1>Can you make the next stop?</h1>
        <p>Jamie just passed the Museum. Sam is at River Park. Move the clock or change Jamie’s pace to see when you should leave.</p>
        <div className="mp-controls">
          <label htmlFor="demo-time" className="flex items-center justify-between font-bold">
            Sample clock <output className="font-mono-num">{formatClockTime(now)}</output>
          </label>
          <input id="demo-time" type="range" min="50" max="71" value={minute} aria-valuetext={formatClockTime(now)}
            onChange={e => setMinute(Number(e.target.value))} />
          <label className="flex min-h-11 items-center gap-3">
            <input type="checkbox" checked={early} onChange={e => setEarly(e.target.checked)} />
            Jamie reached 10 km four minutes early
          </label>
        </div>
        <div className="mp-actions">
          <button className="mp-outline" onClick={reset}><RotateCcw size={16}/> Reset demo</button>
          <a className="mp-primary" href="/">Open Milepost</a>
        </div>
        <p className="mp-caption">Fictional crew. Your changes stay in this demo and disappear on exit.</p>
      </section>
      <section className="mp-demo-card" aria-label="Sample race plan">
        <HarborMap active={target?.spot.orderIndex ?? -1} />
        <div className="p-4 sm:p-6">
          <NextStopCard key={[target?.spot.id, checked, version].join('/')} demo
            plan={plan} schedule={schedule} telemetry={telemetry} confirmed={splits} now={now} member={member}
            onCheckIn={s => setChecked(checked === s.spot.id ? '' : s.spot.id)}
            onSkip={s => setSkips(ids => [...ids, s.spot.id])}/>
          {skips.length > 0 && <button className="mp-outline" onClick={() => setSkips(ids => ids.slice(0,-1))}>Undo last skip</button>}
        </div>
      </section>
    </main>
  </div>;
}
