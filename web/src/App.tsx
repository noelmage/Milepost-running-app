import React, { useCallback, useEffect, useRef, useState } from 'react';
import { User, onAuthStateChanged } from 'firebase/auth';
import { AuthScreen } from './components/AuthScreen';
import {
  PendingSplit,
  PendingSplitQueue,
  createPendingSplitId,
} from './data/pendingSplitQueue';
import { CheerPlan } from './domain/models';
import {
  captureJoinCodeFromUrl,
  clearPendingJoinCode,
  completeRedirectSignIn,
  signInWithGoogle,
  signOutUser,
} from './firebase/auth';
import { MilepostFirebaseServices, initMilepostFirebase } from './firebase/client';
import type { MilepostRepository } from './firebase/repository';

const PlansHubScreen = React.lazy(() =>
  import('./components/PlansHubScreen').then(m => ({ default: m.PlansHubScreen })),
);
const CreatePlanScreen = React.lazy(() =>
  import('./components/CreatePlanScreen').then(m => ({ default: m.CreatePlanScreen })),
);
const RaceDayScreen = React.lazy(() =>
  import('./components/RaceDayScreen').then(m => ({ default: m.RaceDayScreen })),
);

const Demo = React.lazy(() => import('./components/Demo'));
const PlanPreview = React.lazy(() => import('./components/PlanPreview'));

export const App: React.FC = () => {
  const [hash, setHash] = useState(() => window.location.hash);
  useEffect(() => {
    function navigate() {
      setHash(window.location.hash);
      window.scrollTo(0, 0);
    }
    window.addEventListener('hashchange', navigate);
    return () => window.removeEventListener('hashchange', navigate);
  }, []);
  // Public pages never mount the live repository, split queue or crew subscriptions.
  return (
    <React.Suspense fallback={<p role="status" className="safe-top p-6 text-center">Opening Milepost…</p>}>
      {hash === '#demo' ? <Demo /> : hash.startsWith('#preview=')
        ? <PlanPreview key={hash} token={hash.slice('#preview='.length)} /> : <Milepost />}
    </React.Suspense>
  );
};

const Milepost: React.FC = () => {
  const [services, setServices] = useState<MilepostFirebaseServices | null>(null);
  const [bootError, setBootError] = useState<string | null>(null);
  const [user, setUser] = useState<User | null>(null);
  const [authReady, setAuthReady] = useState(false);
  const [authError, setAuthError] = useState<string | null>(null);
  const [signingIn, setSigningIn] = useState(false);

  const [pendingJoinCode, setPendingJoinCode] = useState<string | null>(() =>
    captureJoinCodeFromUrl(),
  );
  const [plans, setPlans] = useState<CheerPlan[]>([]);
  const [planRetry, setPlanRetry] = useState(0);
  const [plansError, setPlansError] = useState(false);
  const [plansLoading, setPlansLoading] = useState(true);
  const [plansFromCache, setPlansFromCache] = useState(false);
  const [selectedPlanId, setSelectedPlanId] = useState<string | null>(null);
  const [creatingPlan, setCreatingPlan] = useState(false);
  const [isOnline, setIsOnline] = useState(
    () => (typeof navigator !== 'undefined' ? navigator.onLine : true),
  );

  const queueRef = useRef<PendingSplitQueue | null>(null);
  if (!queueRef.current) {
    queueRef.current = new PendingSplitQueue();
  }
  const [pendingSplits, setPendingSplits] = useState<PendingSplit[]>(() =>
    queueRef.current!.getAll(),
  );

  const userRef = useRef<User | null>(null);
  userRef.current = user;

  // Subscribe to online/offline status
  useEffect(() => {
    const onOnline = () => setIsOnline(true);
    const onOffline = () => setIsOnline(false);
    window.addEventListener('online', onOnline);
    window.addEventListener('offline', onOffline);
    return () => {
      window.removeEventListener('online', onOnline);
      window.removeEventListener('offline', onOffline);
    };
  }, []);

  // Subscribe to PendingSplitQueue updates
  useEffect(() => {
    const queue = queueRef.current!;
    const warnBeforeClose = (event: BeforeUnloadEvent) => {
      event.preventDefault();
      event.returnValue = true;
    };
    const unsubscribe = queue.subscribe(items => {
      setPendingSplits(items);
      if (queue.storageFailed) window.addEventListener('beforeunload', warnBeforeClose);
      else window.removeEventListener('beforeunload', warnBeforeClose);
    });
    return () => {
      unsubscribe();
      window.removeEventListener('beforeunload', warnBeforeClose);
    };
  }, []);

  // Boot Firebase + Auth redirect handling
  useEffect(() => {
    let active = true;
    let unsubAuth: (() => void) | null = null;

    initMilepostFirebase()
      .then(async (svc) => {
        if (!active) return;
        setServices(svc);

        const redirectResult = await completeRedirectSignIn(svc.auth);
        if (!active) return;
        if (redirectResult.error) {
          setAuthError(redirectResult.error);
        }

        unsubAuth = onAuthStateChanged(svc.auth, (nextUser) => {
          if (!active) return;
          setUser(nextUser);
          setAuthReady(true);
          if (nextUser?.uid !== userRef.current?.uid) {
            setPlansError(false);
            setSelectedPlanId(null);
            setCreatingPlan(false);
            setPlans([]);
          }
        });
      })
      .catch((err) => {
        if (!active) return;
        setBootError((err as Error)?.message || 'Failed to initialize Firebase.');
      });

    return () => {
      active = false;
      unsubAuth?.();
    };
  }, []);

  // The sign-in screen only needs Auth. The service worker precaches both data
  // chunks so a returning spectator can also open a plan offline.
  const [repo, setRepo] = useState<MilepostRepository | null>(null);
  useEffect(() => {
    if (!services || !user || repo) return;
    let active = true;
    Promise.all([import('./firebase/dataServices'), import('./firebase/repository')])
      .then(([{ initDataServices }, { MilepostRepository }]) => {
        if (!active) return;
        const { db, functions } = initDataServices(services.app);
        setRepo(new MilepostRepository(db, functions, () => userRef.current));
      })
      .catch(() => {
        if (active) setBootError('Unable to load race data. Check your connection and retry.');
      });
    return () => { active = false; };
  }, [services, user, repo]);

  // Subscribe to user's plans
  useEffect(() => {
    if (!repo || !user) {
      setPlansLoading(false);
      return;
    }
    setPlansError(false);
    setPlansLoading(true);
    return repo.subscribeMyPlans(
      user.uid,
      (nextPlans, fromCache) => {
        setPlans(nextPlans);
        setPlansFromCache(fromCache);
        setPlansLoading(false);
      },
      () => {
        setPlansError(true);
        setPlansLoading(false);
      },
    );
  }, [repo, user, planRetry]);

  // Foreground / reopen / online flush for PendingSplitQueue (iOS Safari compatible)
  const flushPendingSplits = useCallback(async () => {
    if (!repo || !userRef.current) return;
    await queueRef.current!.sendWaiting(
      userRef.current.uid,
      () => (typeof navigator !== 'undefined' ? navigator.onLine : true),
      (split) => repo.syncSplit(split),
    );
  }, [repo]);

  useEffect(() => {
    if (!repo || !user) return;
    void flushPendingSplits();

    const onOnline = () => {
      void flushPendingSplits();
    };
    const onVisibility = () => {
      if (document.visibilityState === 'visible') {
        void flushPendingSplits();
      }
    };
    const timer = window.setInterval(() => {
      if (document.visibilityState === 'visible') {
        void flushPendingSplits();
      }
    }, 30_000);

    window.addEventListener('online', onOnline);
    document.addEventListener('visibilitychange', onVisibility);
    return () => {
      window.removeEventListener('online', onOnline);
      document.removeEventListener('visibilitychange', onVisibility);
      window.clearInterval(timer);
    };
  }, [flushPendingSplits, repo, user]);

  const handleQueueSplit = useCallback(
    async (args: {
      planId: string;
      distanceKm: number;
      elapsedSeconds: number;
      note: string;
      observedAtEpochMillis: number;
    }) => {
      if (!userRef.current) return false;
      await queueRef.current!.add({
        id: createPendingSplitId(),
        userId: userRef.current.uid,
        planId: args.planId,
        distanceKm: args.distanceKm,
        elapsedSeconds: args.elapsedSeconds,
        note: args.note,
        observedAtEpochMillis: args.observedAtEpochMillis,
      });
      void flushPendingSplits();
      return !queueRef.current!.storageFailed;
    },
    [flushPendingSplits],
  );

  const handleRemovePendingSplit = useCallback((splitId: string) => {
    queueRef.current!.remove([splitId]);
  }, []);

  const handleReconcileSplits = useCallback((planId: string, confirmedIds: Set<string>) => {
    if (userRef.current) void queueRef.current!.reconcileWithServer(userRef.current.uid, planId, confirmedIds);
  }, []);

  const handleSignIn = async () => {
    if (!services) return;
    setAuthError(null);
    setSigningIn(true);
    try {
      await signInWithGoogle(services.auth);
    } catch (err) {
      setAuthError((err as Error)?.message || 'Sign-in failed. Please try again.');
    } finally {
      setSigningIn(false);
    }
  };

  if (bootError) {
    return <AuthScreen pendingJoinCode={pendingJoinCode} setupFailed busy={false}
      error={bootError} onSignIn={() => window.location.reload()} />;
  }

  if (!authReady || !services || (user && !repo)) {
    return (
      <div className="safe-top safe-bottom flex min-h-full items-center justify-center p-6">
        <div className="text-center">
          <img
            src="/icons/icon-192.png"
            alt="Milepost"
            className="mx-auto h-14 w-14 rounded-2xl border border-[var(--border)] shadow-xs"
          />
          <p className="mt-3 text-sm font-medium text-[var(--muted)]">Opening Milepost…</p>
        </div>
      </div>
    );
  }

  if (!user || !repo) {
    return (
      <AuthScreen
        pendingJoinCode={pendingJoinCode}
        error={authError}
        busy={signingIn}
        onSignIn={handleSignIn}
      />
    );
  }

  if (selectedPlanId) {
    return (
      <RaceDayScreen
        key={JSON.stringify([user.uid, selectedPlanId])}
        user={user}
        planId={selectedPlanId}
        repo={repo}
        isOnline={isOnline}
        pendingSplits={pendingSplits}
        storageFailed={queueRef.current.storageFailed}
        onRetryStorage={async () => {
          if (await queueRef.current!.retryStorage()) void flushPendingSplits();
        }}
        onQueueSplit={handleQueueSplit}
        onRemovePendingSplit={handleRemovePendingSplit}
        onReconcileSplits={handleReconcileSplits}
        onSyncNow={flushPendingSplits}
        onBack={() => setSelectedPlanId(null)}
      />
    );
  }

  if (creatingPlan) {
    return (
      <CreatePlanScreen
        repo={repo}
        isOnline={isOnline}
        onCancel={() => setCreatingPlan(false)}
        onCreated={(planId) => {
          setCreatingPlan(false);
          setSelectedPlanId(planId);
        }}
      />
    );
  }

  return (
    <PlansHubScreen
      user={user}
      plans={plans}
      loading={plansLoading}
      loadFailed={plansError}
      onRetry={() => setPlanRetry(value => value + 1)}
      fromCache={plansFromCache}
      isOnline={isOnline}
      initialJoinCode={pendingJoinCode}
      onClearInitialJoinCode={() => {
        clearPendingJoinCode();
        setPendingJoinCode(null);
      }}
      onOpenPlan={setSelectedPlanId}
      onCreatePlan={() => setCreatingPlan(true)}
      onJoinByCode={(code) => repo.joinPlanByCode(code)}
      onDeleteOrLeavePlan={(plan) => repo.deleteOrLeavePlan(plan)}
      onSignOut={() => void signOutUser(services.auth)}
    />
  );
};
