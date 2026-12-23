# Milepost

Android and web clients share race plans, split sightings and spectator itineraries. Both clients calculate ETAs locally and subscribe to the same named Firestore database. [The web guide](web/README.md) covers Firebase setup, Hosting and the iPhone checklist.

## Development and verification

Run commands from the repository root. The lockfiles at the root, in `web` and in `functions` install separate test tools.

| Component | Local checks | Workflow |
| --- | --- | --- |
| Web, Node 24 | `npm --prefix web ci`, then `npm --prefix web run lint`, `npm --prefix web test` and `npm --prefix web run build` | [Web](.github/workflows/web-unit-tests.yml) |
| Cloud Functions, Node 22 | `npm --prefix functions ci` and `npm --prefix functions test` | [Functions](.github/workflows/cloud-functions-tests.yml) |
| Firestore rules, Node 24 and Java 25 | `npm ci` and `npm run test:firestore-rules` against a local demo emulator on port 8085 | [Rules](.github/workflows/firestore-rules-tests.yml) |
| Android, Java 21 and SDK 37.2 | `./gradlew :app:testDebugUnitTest :app:assembleDebug` and `./gradlew :app:lintDebug` | [Android](.github/workflows/android-unit-tests.yml) |

For browser checks, run `npx playwright install chromium` inside `web` or set `BROWSER_PATH` to an installed Chromium browser. After building, run `npm --prefix web run test:browser`. Use a clean checkout without Firebase build-time overrides for the simulated first-use scenario. The suite uses loopback and synthetic user data. It covers service-worker reloads, a simulated signed-in session, keyboard controls, map rendering and queue recovery. Use an actual test project for device-to-device checks.

For Android tests without Google Services, follow the debug resource and key generation steps in the Android workflow. Use an isolated checkout and preserve any existing signing key. The test-only client ID cannot sign in. For a working Android client, supply the matching Firebase project configuration and debug signing setup. Keep local credentials out of version control.

## Data and synchronization

```text
Android (Compose)              Web (React and Workbox)
     |                                   |
local queue and ETA engine     local queue and ETA engine
     |                                   |
     +-------- authenticated calls ------+
                        |
              Firebase Functions
                        |
              Firestore transactions
                        |
          plan, crew, spot and split listeners
```

- `createCheerPlan` accepts the race details, up to 100 route points and up to 12 initial stops. The server assigns the plan ID and join code. `joinCheerPlan` accepts a six-character code and checks capacity, removals and rate limits. Both return a plan ID.
- Organizers can call `rotateCrewCode`, `removeCrewMember` or `deleteCheerPlan`. See [handlers](functions/milepost.js) for the request shapes, [rules](firestore.rules) for direct client access and [configuration](firebase.json) for the named database. Compare schema changes against `firebase-blueprint.json`, the client models and the emulator tests.
- `logSplitCheckIn` takes a plan ID, stable split ID, distance from 0.1 to 100 km, elapsed time from 1 to 43,200 seconds and a note of up to 160 characters. Offline clients include the observation time and expected author. A transaction checks membership and writes a split and a receipt. The first sighting can set the race start. The receipt prevents a delayed replay from restoring a deleted split.
- The web queue stores observations by user and plan. Waiting sightings update local projections. Reconnecting, returning to the tab and periodic foreground retries send waiting records. Acknowledged records stay queued until a matching snapshot arrives. Rejected splits display the server error. If storage fails, keep the tab open, free space and use **Retry storage**. Avoid clearing site data while any check-in is pending.
- On the web, open the plan online before race day. The service worker saves application files, Firebase uses IndexedDB for cached data where available, and the app remembers public Hosting options for the current origin and expected project. A new origin needs its own online visit. If a plan subscription fails, use **Retry** and verify membership before assuming the plan was deleted.

## Performance and release checks

After installing the root and Functions dependencies, run `npm run benchmark:firestore` against a disposable local emulator. It measures 50 new splits and 50 duplicate requests after five warmups, then deletes one expired plan. The profile is synthetic. Compare p50 and p95 separately for new and replayed requests. Batching reduces one sequential read on new sightings and adds one receipt read on active duplicates.

Inspect `Milepost timing` logs for transaction attempts, outcomes, duration, completed and failed purges and the age of timestamped pending markers. The daily cleanup retries incomplete purges. If repeated failures or a growing backlog approach the 540-second timeout, check the error codes and retry behavior before increasing concurrency. Preserve retired IDs and alias update-time checks.

1. Run the affected checks above. Shared fixtures cover ETA projection, the finished clock and Riverfront GPX ranking. On phones, test precise split entry, rotation, large text, TalkBack and offline recovery. Record the time from **Just Passed** to local feedback and to visibility on the other device after reconnecting.
2. Coordinate compatible Functions and rules changes before releasing clients that need them. Hosting alone updates the web app. Verify the project and database before deployment. Test Google sign-in, role changes and receipt replay with test accounts.
3. If a release fails, restore the last compatible Hosting build and redeploy the matching Functions or rules from a known-good revision as needed. Check logs, alert routing and restoration of disposable test data before race day. Avoid deleting queued splits or retirement markers during recovery.
