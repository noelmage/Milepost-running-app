import { FirebaseApp, FirebaseOptions, getApps, initializeApp } from 'firebase/app';
import { Auth, browserLocalPersistence, getAuth, setPersistence } from 'firebase/auth';
import {
  Firestore,
  initializeFirestore,
  memoryLocalCache,
  persistentLocalCache,
  persistentMultipleTabManager,
} from 'firebase/firestore';
import { Functions, getFunctions } from 'firebase/functions';

export const FIRESTORE_DATABASE_ID =
  'ai-studio-android-milepost-f3a84594-71cd-43b4-95f3-092634c2afd8';

export interface MilepostFirebaseServices {
  app: FirebaseApp;
  auth: Auth;
  db: Firestore;
  functions: Functions;
  configSource: 'hosting-init' | 'vite-env';
  persistenceMode: 'indexeddb' | 'memory';
}

let cachedPromise: Promise<MilepostFirebaseServices> | null = null;

function isLocalhost(): boolean {
  if (typeof window === 'undefined') return true;
  const host = window.location.hostname;
  return host === 'localhost' || host === '127.0.0.1' || host === '[::1]';
}

async function resolveFirebaseConfig(): Promise<{
  options: FirebaseOptions;
  source: 'hosting-init' | 'vite-env';
}> {
  // 1. Primary path: Firebase Hosting reserved /__/firebase/init.json (works on .web.app & custom domains)
  if (typeof window !== 'undefined' && typeof fetch === 'function') {
    try {
      const response = await fetch('/__/firebase/init.json', { cache: 'no-store' });
      if (response.ok) {
        const json = (await response.json()) as Partial<FirebaseOptions>;
        if (json.apiKey && json.projectId) {
          const useSameOriginAuth =
            window.location.protocol === 'https:' && !isLocalhost();
          return {
            options: {
              ...json,
              // Use current HTTPS host so Firebase Hosting serves /__/auth/* same-origin (iOS Safari ITP-safe)
              authDomain: useSameOriginAuth
                ? window.location.hostname
                : (json.authDomain ?? `${json.projectId}.firebaseapp.com`),
            },
            source: 'hosting-init',
          };
        }
      }
    } catch {
      // Expected when running local Vite dev server outside Firebase Hosting
    }
  }

  // 2. Fallback for local Vite dev (.env.local)
  const apiKey = import.meta.env.VITE_FIREBASE_API_KEY as string | undefined;
  const projectId =
    (import.meta.env.VITE_FIREBASE_PROJECT_ID as string | undefined) ||
    'def-con-34-badge-ops';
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
      'Firebase web configuration is not available. Deploy to Firebase Hosting (which serves /__/firebase/init.json automatically) or set VITE_FIREBASE_API_KEY in web/.env.local for local development.',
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

    let db: Firestore;
    let persistenceMode: 'indexeddb' | 'memory' = 'indexeddb';
    try {
      db = initializeFirestore(
        app,
        {
          localCache: persistentLocalCache({
            tabManager: persistentMultipleTabManager(),
          }),
        },
        FIRESTORE_DATABASE_ID,
      );
    } catch {
      persistenceMode = 'memory';
      db = initializeFirestore(
        app,
        {
          localCache: memoryLocalCache(),
        },
        FIRESTORE_DATABASE_ID,
      );
    }

    const functions = getFunctions(app);
    return { app, auth, db, functions, configSource: source, persistenceMode };
  })();

  cachedPromise.catch(() => {
    cachedPromise = null;
  });

  return cachedPromise;
}
