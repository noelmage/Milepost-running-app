import React, { useState } from 'react';
import { ArrowRight, Clock3, MapPin, UsersRound, Share, X } from 'lucide-react';
import { isIosDevice, isStandalonePwa } from '../firebase/auth';
import { PublicHeader } from './PublicHeader';
import { HarborMap } from './HarborMap';

interface AuthScreenProps {
  pendingJoinCode: string | null;
  error: string | null;
  busy: boolean;
  onSignIn: () => void;
  setupFailed?: boolean;
}

export const AuthScreen: React.FC<AuthScreenProps> = ({ pendingJoinCode, error, busy, onSignIn, setupFailed }) => {
  const [showIosTip, setShowIosTip] = useState(() => isIosDevice() && !isStandalonePwa());
  return <div className="mp-public safe-top safe-bottom">
    <PublicHeader home />
    <main>
      <div className="mp-hero">
        <section>
          <p className="mp-kicker">Race day for spectators</p>
          <h1>See your runner.<br /><em>Then see them again.</em></h1>
          <p className="mp-lead">Find your next cheering spot, know when to leave and see who’s already there. Milepost updates the plan as your crew spots your runner.</p>
          {pendingJoinCode && <p className="mp-invite">You’ve been invited to a crew. Sign in to join with <strong>{pendingJoinCode}</strong>.</p>}
          {setupFailed && <h2 className="mt-4 font-bold">Milepost Setup Needed</h2>}
          {error && <p className="my-3 text-[var(--destructive)]" role="alert">{error}</p>}
          <div className="mp-actions">
            <a href="#demo" className={pendingJoinCode ? 'mp-outline' : 'mp-primary'}>Try a sample race <ArrowRight size={18}/></a>
            <button type="button" className={pendingJoinCode ? 'mp-primary' : 'mp-outline'} onClick={onSignIn} disabled={busy}>
              {setupFailed ? 'Retry' : busy ? 'Opening Google Sign-In…' : 'Sign in with Google'}
            </button>
          </div>
          <p className="mp-caption">Try the demo without an account. Sign in to create or join a crew.</p>
        </section>
        <a className="mp-poster" href="#demo" aria-label="Explore the Harbor Half demo">
          <div className="mp-poster-head"><span>Harbor Half</span><small>Sample race</small></div>
          <HarborMap />
          <div className="mp-ticket">
            <div><p className="mp-kicker">Next stop · 15 km</p><h2>River Park</h2></div>
            <div className="text-right"><small>Runner ETA</small><p className="font-mono-num font-bold">9:15 AM</p></div>
            <p className="mp-strip"><Clock3 size={18}/>Leave by 8:58 AM <ArrowRight className="ml-auto" size={18}/></p>
          </div>
        </a>
      </div>
      <section className="mp-benefits" aria-label="How Milepost works">
        <div><MapPin/><h2>Pick your spots</h2><p>Start with a marathon course or import your own route. Add viewing stops, parking and breaks.</p></div>
        <div><Clock3/><h2>Make the next call</h2><p>Compare travel time with your runner’s expected arrival. Stay, move or skip a stop just for you.</p></div>
        <div><UsersRound/><h2>Keep the crew together</h2><p>Check in and share sightings. Open your plan online first, then log splits offline and sync when you reconnect.</p></div>
      </section>
      {showIosTip && <div className="mp-invite flex items-center gap-3">
        <Share size={20}/><p className="flex-1">In Safari, tap Share and Add to Home Screen for quick access on race day.</p>
        <button aria-label="Dismiss install tip" onClick={() => setShowIosTip(false)}><X size={20}/></button>
      </div>}
    </main>
    <footer>Android · iPhone web · Desktop <span>Estimates use pace and crew sightings. No runner GPS required.</span></footer>
  </div>;
};
