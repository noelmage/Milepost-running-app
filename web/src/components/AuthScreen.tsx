import React, { useState } from 'react';
import { Compass, Share, Smartphone, Ticket, X } from 'lucide-react';
import { isIosDevice, isStandalonePwa } from '../firebase/auth';

interface AuthScreenProps {
  pendingJoinCode: string | null;
  error: string | null;
  busy: boolean;
  onSignIn: () => void;
}

export const AuthScreen: React.FC<AuthScreenProps> = ({
  pendingJoinCode,
  error,
  busy,
  onSignIn,
}) => {
  const [showIosTip, setShowIosTip] = useState(() => isIosDevice() && !isStandalonePwa());

  return (
    <div className="safe-top safe-bottom flex min-h-full flex-col items-center justify-center px-5 py-10">
      <div className="w-full max-w-md space-y-6">
        {/* Editorial Masthead Card */}
        <div className="rounded-3xl border border-[var(--border)] bg-[var(--surface)] p-7 shadow-sm">
          <div className="mb-5 flex items-center gap-3.5">
            <img
              src="/icons/icon-192.png"
              alt="Milepost icon"
              className="h-14 w-14 rounded-2xl border border-[var(--border)] shadow-xs"
            />
            <div>
              <p className="editorial-kicker text-[var(--primary)]">Race-Day Companion</p>
              <h1 className="font-display text-3xl font-bold tracking-tight text-[var(--foreground)]">
                Milepost
              </h1>
            </div>
          </div>

          <p className="text-sm leading-relaxed text-[var(--muted)]">
            Coordinate marathon cheer spots, watch live pace projections recalculate after every
            split, and keep your whole crew synchronized across Android, iPhone, and desktop.
          </p>

          {pendingJoinCode ? (
            <div className="mt-5 flex items-center gap-2.5 rounded-2xl border border-[var(--secondary)]/30 bg-[var(--secondary-container)] px-4 py-3 text-sm text-[var(--on-secondary-container)]">
              <Ticket className="h-4 w-4 shrink-0" />
              <span>
                Crew invite code <strong className="font-mono-num">{pendingJoinCode}</strong> ready
                — sign in to join right away.
              </span>
            </div>
          ) : null}

          {error ? (
            <div
              role="alert"
              className="mt-5 rounded-2xl border border-[var(--destructive)]/30 bg-[var(--destructive-container)] px-4 py-3 text-sm text-[var(--on-destructive-container)]"
            >
              {error}
            </div>
          ) : null}

          <button
            type="button"
            onClick={onSignIn}
            disabled={busy}
            className="mt-6 flex min-h-[48px] w-full items-center justify-center gap-3 rounded-2xl bg-[var(--primary)] px-5 py-3.5 text-sm font-semibold text-white shadow-sm transition hover:bg-[var(--primary-dark)] active:scale-[0.99] disabled:opacity-60"
          >
            <Compass className="h-5 w-5" />
            {busy ? 'Opening Google Sign-In…' : 'Sign in with Google'}
          </button>

          <p className="mt-4 text-center text-xs text-[var(--subtle)]">
            Companion access for joining &amp; coordinating existing crew plans.
          </p>
        </div>

        {/* Dismissible iPhone Home Screen Install Guidance */}
        {showIosTip ? (
          <div className="relative rounded-2xl border border-[var(--border)] bg-[var(--surface-variant)]/70 p-4 pr-10 text-xs leading-relaxed text-[var(--muted)]">
            <button
              type="button"
              onClick={() => setShowIosTip(false)}
              aria-label="Dismiss install tip"
              className="absolute top-2.5 right-2.5 flex h-7 w-7 items-center justify-center rounded-full text-[var(--subtle)] hover:bg-[var(--surface)]"
            >
              <X className="h-4 w-4" />
            </button>
            <div className="mb-1 flex items-center gap-1.5 font-semibold text-[var(--foreground)]">
              <Smartphone className="h-3.5 w-3.5 text-[var(--primary)]" />
              Install Milepost on your iPhone
            </div>
            In Safari, tap <Share className="mx-0.5 inline h-3.5 w-3.5 align-text-bottom" />{' '}
            <strong>Share</strong> and choose <strong>Add to Home Screen</strong> for full-screen
            race-day access and offline schedule caching.
          </div>
        ) : null}
      </div>
    </div>
  );
};
