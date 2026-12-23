import type { FirebaseApp } from 'firebase/app';
import {
  Firestore,
  initializeFirestore,
  memoryLocalCache,
  persistentLocalCache,
  persistentMultipleTabManager,
} from 'firebase/firestore';
import { getFunctions } from 'firebase/functions';

export const FIRESTORE_DATABASE_ID =
  'ai-studio-android-milepost-f3a84594-71cd-43b4-95f3-092634c2afd8';

export function initDataServices(app: FirebaseApp) {
  let db: Firestore;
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
    db = initializeFirestore(
      app,
      {
        localCache: memoryLocalCache(),
      },
      FIRESTORE_DATABASE_ID,
    );
  }

  const functions = getFunctions(app);
  return { db, functions };
}
