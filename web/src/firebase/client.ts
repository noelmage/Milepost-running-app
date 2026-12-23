import { FirebaseApp, FirebaseOptions, getApps, initializeApp } from 'firebase/app';
import { Auth, browserLocalPersistence, getAuth, setPersistence } from 'firebase/auth';

export interface MilepostFirebaseServices {
  app: FirebaseApp;
  auth: Auth;
  configSource: 'hosting-init' | 'vite-env' | 'cached-hosting';
}

let cachedPromise: Promise<MilepostFirebaseServices> | null = null;

function isLocalhost(): boolean {
  if (typeof window === 'undefined') return true;
  const host = window.location.hostname;
  return host === 'localhost' || host === '127.0.0.1' || host === '[::1]';
}

export const projectId = import.meta.env.VITE_FIREBASE_PROJECT_ID || 'def-con-34-badge-ops';
// localStorage is origin-scoped. Only reuse public options for this build's project.
const configKey = 'milepost_hosting_v1_' + projectId;

function publicOptions(value: unknown): FirebaseOptions | null {
  if (!value || typeof value !== 'object') return null;
  const { apiKey, projectId, appId, authDomain, storageBucket, messagingSenderId } =
    value as FirebaseOptions;
  if (typeof apiKey !== 'string' || !apiKey.trim() ||
      typeof projectId !== 'string' || !projectId.trim()) return null;
  if ([authDomain, appId, storageBucket, messagingSenderId].some(
    field => field !== undefined && typeof field !== 'string',
  )) return null;
  return {
    apiKey, projectId, appId, storageBucket, messagingSenderId,
    authDomain: window.location.protocol === 'https:' && !isLocalhost()
      ? window.location.hostname
      : authDomain || projectId + '.firebaseapp.com',
  };
}

async function resolveFirebaseConfig(): Promise<{
  options: FirebaseOptions;
  source: MilepostFirebaseServices['configSource'];
}> {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 6000);
  try {
    const response = await fetch('/__/firebase/init.json', {
      cache: 'no-store', signal: controller.signal,
    });
    if (response.ok) {
      const options = publicOptions(await response.json());
      if (options) return { options, source: 'hosting-init' };
    }
  } catch {
    // Hosting may be unreachable on race day.
  } finally {
    clearTimeout(timeout);
  }
  try {
    const cached = publicOptions(JSON.parse(window.localStorage.getItem(configKey) || 'null'));
    if (cached && cached.projectId === projectId) {
      return { options: cached, source: 'cached-hosting' };
    }
  } catch {
    // Local storage can be unavailable or corrupt.
  }

  const apiKey = import.meta.env.VITE_FIREBASE_API_KEY as string | undefined;
  const authDomain =
    (import.meta.env.VITE_FIREBASE_AUTH_DOMAIN as string | undefined) ||
    `${projectId}.firebaseapp.com`;
  const appId = import.meta.env.VITE_FIREBASE_APP_ID as string | undefined;
  const storageBucket = import.meta.env.VITE_FIREBASE_STORAGE_BUCKET as string | undefined;
  const messagingSenderId = import.meta.env.VITE_FIREBASE_MESSAGING_SENDER_ID as
    | string
    | undefined;

  if (!apiKey) {
    throw new Error(
      'Connect to the internet and retry to set up Milepost on this device. Allow site storage to reopen it offline.',
    );
  }

  return {
    options: {
      apiKey,
      authDomain,
      projectId,
      appId,
      storageBucket,
      messagingSenderId,
    },
    source: 'vite-env',
  };
}

export function initMilepostFirebase(): Promise<MilepostFirebaseServices> {
  if (cachedPromise) return cachedPromise;

  cachedPromise = (async () => {
    const { options, source } = await resolveFirebaseConfig();
    const app = getApps().length > 0 ? getApps()[0] : initializeApp(options);
    const auth = getAuth(app);
    try {
      await setPersistence(auth, browserLocalPersistence);
    } catch {
      // Safari Private Mode may restrict localStorage persistence; Firebase falls back cleanly
    }

    if (source === 'hosting-init' && options.projectId === projectId) {
      try {
        window.localStorage.setItem(configKey, JSON.stringify(options));
      } catch {
        // This session still works with the live configuration.
      }
    }
    return { app, auth, configSource: source };
  })();

  cachedPromise.catch(() => {
    cachedPromise = null;
  });

  return cachedPromise;
}
