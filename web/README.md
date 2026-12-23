# Milepost Companion Web App (PWA)

Companion web application for **Milepost**, hosted on **Firebase Hosting** (`https://milepost.web.app`). Allows iPhone and desktop supporters to join existing Android-created cheer plans and coordinate live on race day.

## 1. Local Development & Tests

```bash
npm --prefix web ci
npm --prefix web run lint
npm --prefix web test     # Runs shared ETA parity suite + offline pending-split queue tests
npm --prefix web run build
# Install Chromium once from web/ with npx playwright install chromium.
npm --prefix web run test:browser
```

For local dev against Firebase (`npm --prefix web run dev`), copy `web/.env.example` to `web/.env.local` and fill in your Firebase Web App config from Firebase Console → Project Settings → Your apps (Web app). Firebase Hosting provides public web options through `/__/firebase/init.json`. After successful initialization, the app stores those options for offline startup. The expected project defaults to the project in this repository. Set `VITE_FIREBASE_PROJECT_ID` when building for another project. Visit each new origin online before relying on its cache.

## 2. Deploy to Firebase Hosting

First-time setup (if you haven't created a Web App in Firebase Console yet):
1. Open Firebase Console → Project `def-con-34-badge-ops` → **Project Settings** → **Add app** → **Web** (`Milepost Companion Web`).
2. Confirm Google Sign-In is enabled under **Authentication → Sign-in method**.
3. From the repository root, run:

```bash
npm --prefix web run build
firebase deploy --only hosting
```

Your companion app will be live at `https://milepost.web.app`.

## 3. Switching to a Custom Domain Later (Zero Code Changes)

1. Firebase Console → **Hosting → Add custom domain** (e.g., `milepost.yourdomain.com`) and complete DNS verification.
2. Firebase Console → **Authentication → Settings → Authorized domains** → add the custom domain.
3. Google Cloud Console → **APIs & Services → Credentials** → your project's Web OAuth 2.0 Client → add `https://<custom-domain>/__/auth/handler` to Authorized Redirect URIs.

Because the app dynamically sets `authDomain` to `window.location.hostname` on HTTPS and loads `/__/firebase/init.json` at runtime, **no rebuild or code change is required** after connecting a custom domain.

## 4. Mandatory Release Gates

### Gate A: Automated Shared ETA Parity Check (CI / Local)
Run both test suites against `shared/eta-parity-fixtures.json`:
```bash
npm --prefix web test
./gradlew :app:testDebugUnitTest
```
Both must pass before shipping.

### Gate B: Early iPhone Safari & PWA Sign-In Check
1. Open `https://milepost.web.app` in **iPhone Safari**.
2. Sign in with Google via the same-origin `/__/auth` redirect flow and confirm redirect lands back inside Milepost signed in.
3. Tap **Share → Add to Home Screen**, open the installed PWA icon, sign in again, and confirm session persistence across app restarts.

### Gate C: Live Side-by-Side ETA Parity Check
1. Open the same test plan on both **Android** and **iPhone/Desktop Web**.
2. Confirm every viewing spot ETA, projected pace, and feasibility badge matches **before** any split is logged.
3. Log a confirmed split on one device; confirm the updated pace, downstream spot ETAs, and feasibility badges match identically on both devices.
4. Enter 1:23:45 and 7:30:00 in the manual split dialog. Confirm identical seconds on both devices. Rotate the Android phone while editing and check the draft.
5. Open a plan on iPhone, enable Airplane Mode, close and relaunch the PWA, then tap **Just Passed**. Confirm local ETA feedback and a pending split. Record tap-to-feedback time. Disable Airplane Mode, reopen and record the delay until one copy appears on Android.
6. In a test browser, deny storage writes. Confirm **Retry storage** appears without a saved confirmation. Restore storage, retry, reload and verify one confirmed observation after reconnecting. If recovery fails, keep the tab open and check connectivity before trying again.
