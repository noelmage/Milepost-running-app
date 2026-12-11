import {
  Auth,
  GoogleAuthProvider,
  User,
  getRedirectResult,
  signInWithPopup,
  signInWithRedirect,
  signOut,
} from 'firebase/auth';

const PENDING_CODE_STORAGE_KEY = 'milepost_pending_join_code';

export function captureJoinCodeFromUrl(): string | null {
  if (typeof window === 'undefined') return null;
  const params = new URLSearchParams(window.location.search);
  const raw = params.get('code')?.trim().toUpperCase();
  if (raw && /^[A-Z0-9]{4,12}$/.test(raw)) {
    try {
      window.sessionStorage.setItem(PENDING_CODE_STORAGE_KEY, raw);
    } catch {
      // Ignore storage errors in strict private contexts
    }
    return raw;
  }
  try {
    return window.sessionStorage.getItem(PENDING_CODE_STORAGE_KEY);
  } catch {
    return null;
  }
}

export function clearPendingJoinCode(): void {
  if (typeof window === 'undefined') return;
  try {
    window.sessionStorage.removeItem(PENDING_CODE_STORAGE_KEY);
  } catch {
    // Ignore
  }
  const url = new URL(window.location.href);
  if (url.searchParams.has('code')) {
    url.searchParams.delete('code');
    window.history.replaceState({}, '', url.pathname + url.search + url.hash);
  }
}

export function isIosDevice(): boolean {
  if (typeof navigator === 'undefined') return false;
  const ua = navigator.userAgent;
  return (
    /iPhone|iPad|iPod/i.test(ua) ||
    (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1)
  );
}

export function isStandalonePwa(): boolean {
  if (typeof window === 'undefined') return false;
  const nav = window.navigator as Navigator & { standalone?: boolean };
  return (
    nav.standalone === true ||
    window.matchMedia?.('(display-mode: standalone)').matches === true
  );
}

export async function completeRedirectSignIn(auth: Auth): Promise<{
  user: User | null;
  error: string | null;
}> {
  try {
    const result = await getRedirectResult(auth);
    return { user: result?.user ?? null, error: null };
  } catch (err) {
    const code = (err as { code?: string })?.code ?? '';
    if (
      code === 'auth/missing-initial-state' ||
      code === 'auth/web-storage-unsupported'
    ) {
      return {
        user: null,
        error:
          'Safari could not complete redirect sign-in (often caused by Private Browsing or blocked storage). Try signing in from a standard Safari tab or tap Sign in with Google again.',
      };
    }
    return {
      user: null,
      error: (err as Error)?.message || 'Sign-in could not be completed. Please try again.',
    };
  }
}

export async function signInWithGoogle(auth: Auth): Promise<void> {
  const provider = new GoogleAuthProvider();
  provider.setCustomParameters({ prompt: 'select_account' });

  // On iOS Safari and installed PWAs, same-origin /__/auth redirect is the most reliable flow.
  if (isIosDevice() || isStandalonePwa()) {
    await signInWithRedirect(auth, provider);
    return;
  }

  try {
    await signInWithPopup(auth, provider);
  } catch (err) {
    const code = (err as { code?: string })?.code ?? '';
    if (
      code === 'auth/popup-blocked' ||
      code === 'auth/operation-not-supported-in-this-environment'
    ) {
      await signInWithRedirect(auth, provider);
      return;
    }
    if (code === 'auth/popup-closed-by-user' || code === 'auth/cancelled-popup-request') {
      return;
    }
    throw err;
  }
}

export async function signOutUser(auth: Auth): Promise<void> {
  await signOut(auth);
}
