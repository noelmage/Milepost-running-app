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

## Public pages and link privacy

- Signed-out visitors see the landing page at the site root. Existing members still open their plan hub. The [Harbor Half demo](https://milepost.web.app/#demo) uses an in-memory sample race. It never opens crew subscriptions, queues observations or starts navigation. After the service worker has cached the app, the demo also works offline.
- The organizer can create or revoke a guest link from Share itinerary on the web or Crew & Splits on Android. Review the race and viewing spot names first. Anyone who receives a forwarded link can read those names, the start, distances and scheduled arrivals in their device time zone. Use a private invitation for live updates. The existing six-character code still requires sign-in.
- Publishing creates a seven-day snapshot using the target pace. Replacing it invalidates the previous link. Revocation, crew-code rotation and plan deletion stop future reads. An already opened or copied snapshot cannot be recalled. The snapshot omits runner identity fields, bib, addresses, coordinates, crew information, private notes, observed splits, parking and breaks. A custom stop name can itself contain private details.
- The random key stays in the URL fragment and is sent in the body of a noncached POST to the read-only getPlanPreview callable. The key does not grant membership. The owner-only managePlanPreview callable stores the snapshot on the server-only invitation record. Keep direct Firestore access restricted. Expired snapshots cannot be read and are removed with the invitation or on replacement or revocation.
- The guest page needs connectivity. Deploy both preview Functions before deploying the new Hosting bundle. Browser regressions use a simulated crew and a stubbed preview response.
