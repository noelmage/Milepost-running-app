import { Dialog } from './Dialog';
import React, { useEffect, useState } from 'react';
import {
  Calendar,
  ChevronRight,
  LogOut,
  Plus,
  Radio,
  Ticket,
  Trash2,
  UserMinus,
  Users,
  WifiOff,
  X,
} from 'lucide-react';
import { User } from 'firebase/auth';
import { CheerPlan, RACE_STATUS_LABELS } from '../domain/models';
import { formatDateTime, formatPace } from '../domain/formatters';

interface PlansHubScreenProps {
  user: User;
  plans: CheerPlan[];
  loading: boolean;
  loadFailed: boolean;
  onRetry: () => void;
  fromCache: boolean;
  isOnline: boolean;
  initialJoinCode: string | null;
  onClearInitialJoinCode: () => void;
  onOpenPlan: (planId: string) => void;
  onCreatePlan: () => void;
  onJoinByCode: (code: string) => Promise<string>;
  onDeleteOrLeavePlan: (plan: CheerPlan) => Promise<void>;
  onSignOut: () => void;
}

export const PlansHubScreen: React.FC<PlansHubScreenProps> = ({
  user,
  plans,
  loading,
  loadFailed,
  onRetry,
  fromCache,
  isOnline,
  initialJoinCode,
  onClearInitialJoinCode,
  onOpenPlan,
  onCreatePlan,
  onJoinByCode,
  onDeleteOrLeavePlan,
  onSignOut,
}) => {
  const [joinOpen, setJoinOpen] = useState(Boolean(initialJoinCode));
  const [codeInput, setCodeInput] = useState(initialJoinCode ?? '');
  const [joinBusy, setJoinBusy] = useState(false);
  const [joinError, setJoinError] = useState<string | null>(null);
  const [confirmPlan, setConfirmPlan] = useState<CheerPlan | null>(null);
  const [actionBusy, setActionBusy] = useState(false);
  const [hubError, setHubError] = useState<string | null>(null);

  useEffect(() => {
    if (initialJoinCode) {
      setCodeInput(initialJoinCode);
      setJoinOpen(true);
    }
  }, [initialJoinCode]);

  const handleJoinSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setJoinError(null);
    setJoinBusy(true);
    try {
      const planId = await onJoinByCode(codeInput);
      onClearInitialJoinCode();
      setJoinOpen(false);
      setCodeInput('');
      onOpenPlan(planId);
    } catch (err) {
      setJoinError((err as Error)?.message || 'Could not join crew plan. Check the 6-character code.');
    } finally {
      setJoinBusy(false);
    }
  };

  const handleConfirmDeleteOrLeave = async () => {
    if (!confirmPlan) return;
    setActionBusy(true);
    setHubError(null);
    try {
      await onDeleteOrLeavePlan(confirmPlan);
      setConfirmPlan(null);
    } catch (err) {
      setHubError((err as Error)?.message || 'Could not update plan membership.');
    } finally {
      setActionBusy(false);
    }
  };

  return (
    <div className="safe-top safe-bottom min-h-full">
      {/* Sticky Top Masthead */}
      <header className="sticky top-0 z-20 border-b border-[var(--border)] bg-[var(--background)]/92 backdrop-blur-md">
        <div className="mx-auto flex max-w-4xl items-center justify-between gap-3 px-4 py-3.5 sm:px-6">
          <div className="flex items-center gap-3">
            <img
              src="/icons/icon-192.png"
              alt="Milepost"
              className="h-9 w-9 rounded-xl border border-[var(--border)]"
            />
            <div>
              <h1 className="font-display text-xl leading-tight font-bold text-[var(--foreground)]">
                Milepost
              </h1>
              <p className="text-xs text-[var(--muted)]">
                {user.displayName || user.email || 'Signed in'}
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={onCreatePlan}
              className="flex min-h-[42px] items-center gap-1.5 rounded-xl bg-[var(--primary)] px-3.5 py-2 text-xs font-semibold text-white shadow-xs transition hover:bg-[var(--primary-dark)] sm:text-sm"
            >
              <Plus className="h-4 w-4" />
              <span>New Plan</span>
            </button>
            <button
              type="button"
              onClick={() => {
                setJoinError(null);
                setJoinOpen(true);
              }}
              className="flex min-h-[42px] items-center gap-1.5 rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3 py-2 text-xs font-semibold text-[var(--foreground)] transition hover:bg-[var(--surface-variant)] sm:text-sm"
            >
              <Ticket className="h-4 w-4 text-[var(--primary)]" />
              <span>
                Join<span className="hidden sm:inline"> Code</span>
              </span>
            </button>
            <button
              type="button"
              onClick={onSignOut}
              aria-label="Sign out"
              title="Sign out"
              className="flex h-[42px] w-[42px] items-center justify-center rounded-xl border border-[var(--border)] bg-[var(--surface)] text-[var(--muted)] hover:text-[var(--foreground)]"
            >
              <LogOut className="h-4 w-4" />
            </button>
          </div>
        </div>
      </header>

      <main className="mx-auto max-w-4xl space-y-5 px-4 py-6 sm:px-6">
        {!isOnline ? (
          <div className="flex items-center gap-2.5 rounded-2xl border border-[var(--accent)]/40 bg-[var(--accent-container)] px-4 py-3 text-xs font-medium text-[var(--on-accent-container)]">
            <WifiOff className="h-4 w-4 shrink-0" />
            <span>
              You are offline. Showing cached cheer plans — open any cached plan to track ETAs and
              log splits locally.
            </span>
          </div>
        ) : null}

        {loadFailed && (
          <div role="alert" className="rounded-2xl bg-[var(--destructive-container)] px-4 py-3 text-sm text-[var(--on-destructive-container)]">
            {plans.length ? 'Updates paused. These plans may be out of date.' : 'Could not load your plans.'}
            <button type="button" className="ml-3 min-h-11 underline" onClick={onRetry}>Retry</button>
          </div>
        )}

        {hubError ? (
          <div className="rounded-2xl border border-[var(--destructive)]/30 bg-[var(--destructive-container)] px-4 py-3 text-sm text-[var(--on-destructive-container)]">
            {hubError}
          </div>
        ) : null}

        <div className="flex flex-wrap items-end justify-between gap-3">
          <div>
            <p className="editorial-kicker text-[var(--primary)]">Your Cheer Plans</p>
            <h2 className="font-display text-2xl font-bold text-[var(--foreground)]">
              Race-Day Almanac
            </h2>
          </div>
          {!loadFailed && fromCache && isOnline ? (
            <span className="text-xs text-[var(--subtle)]">Syncing latest updates…</span>
          ) : null}
        </div>

        {loadFailed && !plans.length ? null : loading && !plans.length ? (
          <div className="grid gap-4 sm:grid-cols-2">
            {[0, 1].map((n) => (
              <div
                key={n}
                className="h-40 animate-pulse rounded-2xl border border-[var(--border)] bg-[var(--surface)] p-5"
              />
            ))}
          </div>
        ) : plans.length === 0 ? (
          <div className="rounded-3xl border border-dashed border-[var(--border)] bg-[var(--surface)] p-8 text-center">
            <div className="mx-auto mb-3 flex h-12 w-12 items-center justify-center rounded-2xl bg-[var(--primary-container)] text-[var(--primary)]">
              <Users className="h-6 w-6" />
            </div>
            <h3 className="font-display text-xl font-semibold text-[var(--foreground)]">
              Create a cheer plan or join your crew
            </h3>
            <p className="mx-auto mt-2 max-w-md text-sm text-[var(--muted)]">
              Build a marathon cheer schedule right here with preset courses or a GPX/KML track, or
              enter a 6-character crew code to join a friend&apos;s plan.
            </p>
            <div className="mt-5 flex flex-wrap items-center justify-center gap-2.5">
              <button
                type="button"
                onClick={onCreatePlan}
                className="inline-flex min-h-[48px] items-center gap-2 rounded-2xl bg-[var(--primary)] px-6 py-3 text-sm font-semibold text-white shadow-xs transition hover:bg-[var(--primary-dark)]"
              >
                <Plus className="h-4 w-4" />
                Create New Plan
              </button>
              <button
                type="button"
                onClick={() => setJoinOpen(true)}
                className="inline-flex min-h-[48px] items-center gap-2 rounded-2xl border border-[var(--border)] bg-[var(--background)] px-5 py-3 text-sm font-semibold text-[var(--foreground)] transition hover:bg-[var(--surface-variant)]"
              >
                <Ticket className="h-4 w-4 text-[var(--primary)]" />
                Enter Crew Code
              </button>
            </div>
          </div>
        ) : (
          <div className="grid gap-4 sm:grid-cols-2">
            {plans.map((plan) => {
              const isOrganizer = plan.ownerId === user.uid;
              const isLive = plan.raceStatus === 'LIVE';
              const isFinished = plan.raceStatus === 'FINISHED';
              return (
                <article
                  key={plan.id}
                  className="group relative flex flex-col justify-between rounded-2xl border border-[var(--border)] bg-[var(--surface)] p-5 shadow-xs transition hover:border-[var(--primary)]/50"
                >
                  <button
                    type="button"
                    onClick={() => onOpenPlan(plan.id)}
                    className="w-full text-left"
                  >
                    <div className="flex items-start justify-between gap-2">
                      <span
                        className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-[11px] font-bold tracking-wide uppercase ${
                          isLive
                            ? 'bg-[var(--primary-container)] text-[var(--on-primary-container)]'
                            : isFinished
                              ? 'bg-[var(--secondary-container)] text-[var(--on-secondary-container)]'
                              : 'bg-[var(--surface-variant)] text-[var(--muted)]'
                        }`}
                      >
                        {isLive ? <Radio className="h-3 w-3 animate-pulse" /> : null}
                        {RACE_STATUS_LABELS[plan.raceStatus]}
                      </span>

                      <span className="font-mono-num rounded-lg border border-[var(--border)] bg-[var(--background)] px-2 py-0.5 text-xs font-semibold text-[var(--muted)]">
                        {plan.shareCode}
                      </span>
                    </div>

                    <h3 className="font-display mt-3 text-xl font-bold text-[var(--foreground)] group-hover:text-[var(--primary)]">
                      {plan.raceName}
                    </h3>
                    <p className="mt-1 text-sm font-medium text-[var(--muted)]">
                      Runner: <strong className="text-[var(--foreground)]">{plan.runnerName}</strong>
                      {plan.runnerBib ? ` · Bib #${plan.runnerBib}` : ''}
                    </p>

                    <div className="mt-3 flex flex-wrap items-center gap-x-4 gap-y-1.5 text-xs text-[var(--muted)]">
                      <span className="inline-flex items-center gap-1">
                        <Calendar className="h-3.5 w-3.5 text-[var(--subtle)]" />
                        {formatDateTime(plan.waveStartEpochMillis)}
                      </span>
                      <span className="font-mono-num font-semibold text-[var(--foreground)]">
                        Goal {formatPace(plan.targetPaceSecPerKm, plan.useMiles)}
                      </span>
                      <span className="inline-flex items-center gap-1">
                        <Users className="h-3.5 w-3.5 text-[var(--subtle)]" />
                        {plan.memberUids.length} crew
                      </span>
                    </div>
                  </button>

                  <div className="mt-4 flex items-center justify-between border-t border-[var(--border)]/70 pt-3">
                    <button
                      type="button"
                      onClick={() => setConfirmPlan(plan)}
                      className="inline-flex min-h-[36px] items-center gap-1.5 rounded-lg px-2 py-1 text-xs font-medium text-[var(--muted)] hover:bg-[var(--destructive-container)] hover:text-[var(--on-destructive-container)]"
                    >
                      {isOrganizer ? (
                        <>
                          <Trash2 className="h-3.5 w-3.5" />
                          Delete Plan
                        </>
                      ) : (
                        <>
                          <UserMinus className="h-3.5 w-3.5" />
                          Leave Crew
                        </>
                      )}
                    </button>

                    <button
                      type="button"
                      onClick={() => onOpenPlan(plan.id)}
                      className="inline-flex min-h-[36px] items-center gap-1 rounded-lg px-2.5 py-1 text-xs font-semibold text-[var(--primary)] hover:bg-[var(--primary-container)]/50"
                    >
                      Open Command Center
                      <ChevronRight className="h-4 w-4" />
                    </button>
                  </div>
                </article>
              );
            })}
          </div>
        )}

      </main>

      {/* Join Crew Code Modal */}
      {joinOpen ? (
        <Dialog label="Join Crew Plan" onDismiss={() => {
          if (!joinBusy) {
            setJoinOpen(false);
            onClearInitialJoinCode();
          }
        }}>
          <div className="w-full max-w-md rounded-3xl border border-[var(--border)] bg-[var(--surface)] p-6 shadow-xl">
            <div className="flex items-center justify-between">
              <h2 className="font-display text-xl font-bold text-[var(--foreground)]">
                Join Crew Plan
              </h2>
              <button
                type="button"
                onClick={() => {
                  setJoinOpen(false);
                  onClearInitialJoinCode();
                }}
                aria-label="Close"
                className="flex h-9 w-9 items-center justify-center rounded-full text-[var(--muted)] hover:bg-[var(--surface-variant)]"
              >
                <X className="h-5 w-5" />
              </button>
            </div>
            <p className="mt-1.5 text-sm text-[var(--muted)]">
              Enter the 6-character crew code shared by your plan organizer.
            </p>
            <form onSubmit={handleJoinSubmit} className="mt-5 space-y-4">
              <input
                type="text"
                value={codeInput}
                onChange={(e) => setCodeInput(e.target.value.toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 6))}
                placeholder="e.g. K7M9P2"
                data-initial-focus
                aria-label="Crew code"
                autoCapitalize="characters"
                spellCheck={false}
                maxLength={6}
                className="font-mono-num w-full rounded-2xl border border-[var(--border)] bg-[var(--background)] px-4 py-3.5 text-center text-2xl font-bold tracking-[0.25em] text-[var(--foreground)] uppercase focus:border-[var(--primary)] focus:outline-none"
              />
              {joinError ? (
                <p className="rounded-xl bg-[var(--destructive-container)] px-3 py-2 text-xs text-[var(--on-destructive-container)]">
                  {joinError}
                </p>
              ) : null}
              <div className="flex gap-2.5">
                <button
                  type="button"
                  onClick={() => {
                    setJoinOpen(false);
                    onClearInitialJoinCode();
                  }}
                  className="min-h-[48px] flex-1 rounded-2xl border border-[var(--border)] px-4 text-sm font-semibold text-[var(--muted)] hover:bg-[var(--surface-variant)]"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={joinBusy || codeInput.trim().length !== 6}
                  className="min-h-[48px] flex-1 rounded-2xl bg-[var(--primary)] px-4 text-sm font-semibold text-white hover:bg-[var(--primary-dark)] disabled:opacity-50"
                >
                  {joinBusy ? 'Joining…' : 'Join Crew'}
                </button>
              </div>
            </form>
          </div>
        </Dialog>
      ) : null}

      {/* Confirm Delete / Leave Modal */}
      {confirmPlan ? (
        <Dialog label={confirmPlan.ownerId === user.uid ? 'Delete plan' : 'Leave crew'}
          onDismiss={() => { if (!actionBusy) setConfirmPlan(null); }}>
          <div className="w-full max-w-md rounded-3xl border border-[var(--border)] bg-[var(--surface)] p-6 shadow-xl">
            <h2 className="font-display text-xl font-bold text-[var(--foreground)]">
              {confirmPlan.ownerId === user.uid ? 'Delete this cheer plan?' : 'Leave this crew?'}
            </h2>
            <p className="mt-2 text-sm text-[var(--muted)]">
              {confirmPlan.ownerId === user.uid
                ? `This permanently deletes "${confirmPlan.raceName}" for you and all ${confirmPlan.memberUids.length} crew members.`
                : `You will be removed from "${confirmPlan.raceName}". You can rejoin later with the crew code.`}
            </p>
            <div className="mt-6 flex gap-2.5">
              <button
                type="button"
                onClick={() => setConfirmPlan(null)}
                disabled={actionBusy}
                className="min-h-[48px] flex-1 rounded-2xl border border-[var(--border)] px-4 text-sm font-semibold text-[var(--muted)] hover:bg-[var(--surface-variant)]"
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={handleConfirmDeleteOrLeave}
                disabled={actionBusy}
                className="min-h-[48px] flex-1 rounded-2xl bg-[var(--destructive)] px-4 text-sm font-semibold text-white hover:opacity-90 disabled:opacity-50"
              >
                {actionBusy
                  ? 'Working…'
                  : confirmPlan.ownerId === user.uid
                    ? 'Delete Plan'
                    : 'Leave Crew'}
              </button>
            </div>
          </div>
        </Dialog>
      ) : null}
    </div>
  );
};
