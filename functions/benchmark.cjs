// Run via the root benchmark script. All data is disposable and local.
const { Firestore, FieldValue } = require('@google-cloud/firestore');
const { createMilepostHandlers } = require('./milepost');
const assert = require('node:assert/strict');

if (!/^127\.0\.0\.1:\d+$/.test(process.env.FIRESTORE_EMULATOR_HOST || '')) {
  throw Error('This benchmark requires the local Firestore emulator.');
}
// Isolate the cleanup sweep even when another demo database is populated.
const db = new Firestore({ projectId: 'demo-no-project', databaseId: 'timing-' + Date.now() });
const handlers = createMilepostHandlers({
  db, getUser: async () => ({ providerData: [{ providerId: 'google.com', displayName: 'Test' }] }),
  serverTimestamp: () => FieldValue.serverTimestamp(), HttpsError: Error,
  logCleanupFailure: error => { throw error; }, logCrewCodeGuessing: () => {},
});
const plan = db.collection('cheerPlans').doc();
const count = 50;

function summarize(values) {
  values.sort((a, b) => a - b);
  const percentile = fraction => Math.round(values[Math.ceil(count * fraction) - 1] * 100) / 100;
  return { n: values.length, p50ms: percentile(0.5), p95ms: percentile(0.95) };
}

async function run() {
  await plan.set({ memberUids: ['test'], raceStatus: 'LIVE' });
  const times = { fresh: [], replay: [] };
  for (let index = 0; index < count + 5; index++) {
    const request = { auth: { uid: 'test' }, data: {
      planId: plan.id, splitId: 's' + index, distanceKm: 5, elapsedSeconds: 1500, note: '',
    } };
    for (const group of Object.keys(times)) {
      const start = performance.now();
      const result = await handlers.logSplitCheckIn(request);
      if (index >= 5) times[group].push(performance.now() - start);
      assert.deepEqual(result, { startedRace: false });
    }
  }
  assert.equal((await plan.collection('splits').get()).size, count + 5);
  console.log({ fresh: summarize(times.fresh), replay: summarize(times.replay) });
  await plan.update({ raceDateEpochMillis: 1 });
  const start = performance.now();
  await handlers.cleanUpPlans();
  console.log('Cleanup of 1 plan, 55 splits and 55 receipts (ms)', Math.round(performance.now() - start));
  assert.equal((await plan.get()).exists, false);
}

run().finally(() => db.terminate());
