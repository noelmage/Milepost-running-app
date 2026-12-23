import { useEffect, useState } from 'react';
import { formatDistance } from '../domain/formatters';
import { projectId } from '../firebase/client';
import { PublicHeader } from './PublicHeader';

interface Snapshot {
  raceName: string;
  useMiles: boolean;
  start: number;
  created: number;
  expires: number;
  stops: { name: string; distanceKm: number; eta: number }[];
}

const date = (time: number) => new Date(time).toLocaleString([], {
  month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit', timeZoneName: 'short',
});

export default function PlanPreview({ token }: { token: string }) {
  const [snapshot, setSnapshot] = useState<Snapshot | null>(null);
  const [error, setError] = useState('');
  const [retry, setRetry] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    const timeout = window.setTimeout(() => controller.abort(), 15000);
    const unavailable = 'This link has expired, was replaced or is no longer available. Ask the organizer for a fresh preview.';
    let active = true;
    async function load() {
      if (!/^[a-f0-9]{48}$/.test(token)) {
        setError(unavailable);
        return;
      }
      // Callable wire format. No credentials, Firestore session or persistent cache.
      const response = await fetch('https://us-central1-' + projectId + '.cloudfunctions.net/getPlanPreview', {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, credentials: 'omit',
        cache: 'no-store', referrerPolicy: 'no-referrer', signal: controller.signal,
        body: JSON.stringify({ data: { token } }),
      });
      if (response.status === 404) {
        if (active) setError(unavailable);
        return;
      }
      if (!response.ok) throw Error();
      const { result } = await response.json();
      if (!result || !Array.isArray(result.stops)) throw Error();
      if (active) setSnapshot(result);
    }
    load().catch(() => {
      if (active) setError('Could not load the preview. Check your connection and try again.');
    }).finally(() => clearTimeout(timeout));
    return () => { active = false; controller.abort(); clearTimeout(timeout); };
  }, [token, retry]);
  return <div className="mp-public safe-top safe-bottom">
    <PublicHeader />
    <main className="mp-paper">
      <p className="mp-kicker">Shared plan · Read only</p>
      {!snapshot ? <>
        <h1>Race-day preview</h1>
        {error ? <><p role="alert">{error}</p>
          <button className="mp-outline mt-4" onClick={() => { setError(''); setRetry(n => n + 1); }}>Try again</button></> :
          <p role="status">Loading viewing stops…</p>}
      </> : <>
        <h1>{snapshot.raceName}</h1>
        <p>Start · {date(snapshot.start)}</p>
        <p className="mt-3 text-sm text-[var(--muted)]">Snapshot from {date(snapshot.created)}. Estimates use the target pace. Times are local to your device.</p>
        <ol className="my-5 divide-y divide-[var(--border)]">
          {snapshot.stops.map((stop, index) => <li key={index} className="flex flex-wrap items-center justify-between gap-2 py-4">
            <div><b>{stop.name}</b><p className="text-sm">{formatDistance(stop.distanceKm, snapshot.useMiles)}</p></div>
            <span className="text-sm font-bold text-[var(--secondary)]">{date(stop.eta)}</span>
          </li>)}
        </ol>
        <p className="text-xs text-[var(--muted)]">Link expires {date(snapshot.expires)}. For live updates, ask the organizer for a private crew invite.</p>
      </>}
      <a href="#demo" className="mp-primary mt-6">Try the race-day demo</a>
    </main>
  </div>;
}
