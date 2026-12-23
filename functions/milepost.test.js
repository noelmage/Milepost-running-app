const assert = require("node:assert/strict");
const { test } = require("node:test");
const { createMilepostHandlers } = require("./milepost");

function setup() {
  const documents = new Map();
  let id = 0;
  let now = 0;
  let failPurge = false;
  let retry = false;
  let profileCalls = 0;
  const metrics = [];
  const guessingWarnings = [];

  function collection(path) {
    const ref = {
      doc(key = `auto-${++id}`) {
        return {
          id: key,
          path: `${path}/${key}`,
          collection: (name) => collection(`${path}/${key}/${name}`),
          set: async (data) => documents.set(`${path}/${key}`, data),
        };
      },
      orderBy(field) {
        return { limit: count => ({ get: async () => {
          const docs = [...documents.entries()]
            .filter(([key, data]) => key.startsWith(path + "/") && field in data)
            .map(([, data]) => ({ data: () => data }))
            .sort((a, b) => a.data()[field] - b.data()[field]).slice(0, count);
          return { docs, size: docs.length };
        } }) };
      },
      where(field, operator, value) {
        function query(after) {
          return {
            startAfter: (doc) => query(doc.ref.path),
            limit: (limit) => ({
              async get() {
                const docs = [...documents.entries()]
                  .filter(([key, data]) => key.startsWith(`${path}/`) &&
                    !key.slice(path.length + 1).includes("/") &&
                    (!after || key > after) &&
                    (operator === "==" ? data[field] === value :
                      operator === ">" ? data[field] > value : data[field] <= value))
                  .sort(([a], [b]) => a.localeCompare(b))
                  .slice(0, limit)
                  .map(([key, data]) => ({ ref: ref.doc(key.slice(path.length + 1)), data: () => data }));
                return { docs, empty: docs.length === 0, size: docs.length };
              },
            }),
          };
        }
        return query();
      },
    };
    return ref;
  }

  const db = {
    collection,
    batch() {
      const deleted = [];
      return {
        delete: (ref) => deleted.push(ref.path),
        commit: async () => deleted.forEach((path) => documents.delete(path)),
      };
    },
    async recursiveDelete(ref) {
      if (failPurge) {
        failPurge = false;
        throw Error("Simulated cleanup failure");
      }
      for (const path of documents.keys()) {
        if (path === ref.path || path.startsWith(`${ref.path}/`)) documents.delete(path);
      }
    },
    async runTransaction(callback) {
      const pending = new Map();
      const result = await callback({
        getAll(...refs) { return Promise.all(refs.map(ref => this.get(ref))); },
        get: async (ref) => ref.get ? ref.get() : ({
          exists: documents.has(ref.path),
          data: () => documents.get(ref.path),
        }),
        set: (ref, data, options) => pending.set(ref.path,
          options?.merge ? { ...documents.get(ref.path), ...data } : data),
        delete: (ref) => pending.set(ref.path, undefined),
        create: (ref, data) => {
          assert.equal(documents.has(ref.path), false);
          pending.set(ref.path, data);
        },
        update: (ref, data) => {
          assert.equal(documents.has(ref.path), true);
          pending.set(ref.path, { ...documents.get(ref.path), ...data });
        },
      });
      if (retry) {
        retry = false;
        return db.runTransaction(callback);
      }
      for (const [path, data] of pending) {
        if (data === undefined) documents.delete(path);
        else documents.set(path, data);
      }
      return result;
    },
  };
  class TestError extends Error {
    constructor(code, message) {
      super(message);
      this.code = code;
    }
  }
  const handlers = createMilepostHandlers({
    db,
    clock: () => now,
    serverTimestamp: () => now,
    HttpsError: TestError,
    logCleanupFailure: () => {},
    logPerformance: summary => metrics.push(summary),
    logCrewCodeGuessing: (summary) => guessingWarnings.push(summary),
    getUser: async (uid) => {
      profileCalls++;
      return {
        displayName: "Editable Firebase display name",
        providerData: [{ providerId: "google.com", displayName: `Google name for ${uid}` }],
      };
    },
  });
  return {
    documents, handlers, guessingWarnings, metrics,
    retryNext: () => { retry = true; }, profileCalls: () => profileCalls,
    advance: (ms) => { now += ms; }, failNextPurge: () => { failPurge = true; },
  };
}

const call = (uid, data) => ({ auth: uid ? { uid } : null, data });
const planInput = {
  raceName: "Boston Marathon", courseSource: "PRESET", presetCourseId: "boston",
  totalDistanceKm: 42.195, runnerName: "Runner", runnerBib: "", waveStartEpochMillis: 1800000000000,
  targetPaceSecPerKm: 300, travelMode: "WALK", trafficLevel: "LIGHT",
  arrivalBufferMinutes: 15, useMiles: true,
  initialSpots: [{
    name: "Viewing spot", distanceKm: 10, latitude: 42, longitude: -71,
    crowdNote: "", transitTip: "", locked: false, transitMinutes: 0, congestionMinutes: 0,
  }],
};

test("only the owner publishes a time-limited snapshot with a separate read-only key", async () => {
  const { documents, handlers, advance } = setup();
  const { planId } = await handlers.createCheerPlan(call("owner", planInput));
  const plan = documents.get("cheerPlans/" + planId);
  const manage = (uid, action) => handlers.managePlanPreview(call(uid, { planId, action }));
  const read = token => handlers.getPlanPreview({ data: { token } });
  const unavailable = token => assert.rejects(read(token), { code: "not-found" });
  await unavailable(plan.shareCode);
  await unavailable("0".repeat(48));
  await assert.rejects(manage(null, "publish"), { code: "unauthenticated" });
  await assert.rejects(manage("other", "publish"), { code: "not-found" });
  await assert.rejects(manage("owner", "bad"), { code: "invalid-argument" });
  const spots = "cheerPlans/" + planId + "/spots/";
  documents.set(spots + "parking", { spotType: "PARKING", orderIndex: 2, name: "Private lot" });
  documents.set(spots + "break", { spotType: "BREAK", orderIndex: 3, name: "Private home" });
  documents.set(spots + "early", { spotType: "CHEER", orderIndex: -1, name: "Park", distanceKm: 5,
    crowdNote: "Private", address: "Private", latitude: 42, longitude: -71 });
  const { token, expires } = await manage("owner", "publish");
  assert.match(token, /^[0-9a-f]{48}$/);
  assert.equal(expires, 604800000);
  const before = structuredClone(documents);
  const preview = await read(token);
  assert.deepEqual(documents, before);
  assert.deepEqual(preview, {
    raceName: plan.raceName, start: plan.waveStartEpochMillis, created: 0, expires, useMiles: true,
    stops: [
      { name: "Park", distanceKm: 5, eta: plan.waveStartEpochMillis + 1500000 },
      { name: "Viewing spot", distanceKm: 10, eta: plan.waveStartEpochMillis + 3000000 },
    ],
  });
  documents.get(spots + "early").name = "Changed";
  assert.deepEqual(await read(token), preview);
  await assert.rejects(handlers.joinCheerPlan(call("other", { code: token })), { code: "invalid-argument" });
  await assert.rejects(manage("other", "revoke"), { code: "not-found" });
  const replacement = await manage("owner", "publish");
  await unavailable(token);
  assert.equal((await read(replacement.token)).stops[0].name, "Changed");
  advance(expires);
  await unavailable(replacement.token);
  const third = await manage("owner", "publish");
  await manage("owner", "revoke");
  await unavailable(third.token);
  const fourth = await manage("owner", "publish");
  await handlers.rotateCrewCode(call("owner", { planId }));
  await unavailable(fourth.token);
  const fifth = await manage("owner", "publish");
  await handlers.deleteCheerPlan(call("owner", { planId }));
  await unavailable(fifth.token);
});

test("creation assigns an opaque plan ID and a server-issued crew code", async () => {
  const { documents, handlers } = setup();
  const { planId } = await handlers.createCheerPlan(call("organizer", planInput));
  const plan = documents.get(`cheerPlans/${planId}`);
  const crew = documents.get(`cheerPlans/${planId}/crew/organizer`);
  assert.match(plan.shareCode, /^[A-HJ-NP-Z2-9]{6}$/);
  assert.equal(documents.get(`shareCodes/${plan.shareCode}`).planId, planId);
  assert.deepEqual(plan.memberUids, ["organizer"]);
  assert.equal(crew.role, "ORGANIZER");
  assert.equal(documents.get(`cheerPlans/${planId}/spots/${crew.assignedSpotId}`).orderIndex, 0);
  await assert.rejects(handlers.createCheerPlan(call("organizer", { ...planInput, initialSpots: null })),
    { code: "invalid-argument" });
});

test("a canonical existing code joins once and creates the supporter entry", async () => {
  const { documents, handlers } = setup();
  documents.set("cheerPlans/plan-one", {
    ownerId: "organizer", shareCode: "RACE26", memberUids: ["organizer"], raceStatus: "PLANNED",
  });
  documents.set("shareCodes/RACE26", { planId: "plan-one", ownerId: "organizer" });

  await assert.rejects(handlers.joinCheerPlan(call(null, { code: "RACE26" })), { code: "unauthenticated" });
  const first = await handlers.joinCheerPlan(call("supporter", { code: "RACE26" }));
  assert.deepEqual(first, { planId: "plan-one" });
  for (let i = 0; i < 11; i++) {
    assert.deepEqual(await handlers.joinCheerPlan(call("supporter", { code: "RACE26" })), first);
  }
  assert.deepEqual(documents.get("cheerPlans/plan-one").memberUids, ["organizer", "supporter"]);
  assert.equal(documents.get("cheerPlans/plan-one/crew/supporter").role, "SUPPORTER");
});

test("unknown and noncanonical invitations have the same result and are rate-limited", async () => {
  const { advance, documents, handlers } = setup();
  documents.set("cheerPlans/plan-one", {
    ownerId: "organizer", shareCode: "RACE26", memberUids: ["organizer"], raceStatus: "PLANNED",
  });
  documents.set("shareCodes/ALIAS2", { planId: "plan-one", ownerId: "organizer" });

  for (let i = 0; i < 10; i++) {
    await assert.rejects(handlers.joinCheerPlan(call("supporter", { code: i % 2 ? "ALIAS2" : "MISS26" })),
      { code: "not-found", message: "No cheer plan found for that code." });
  }
  await assert.rejects(handlers.joinCheerPlan(call("supporter", { code: "MISS26" })), { code: "resource-exhausted" });
  await assert.rejects(handlers.joinCheerPlan(call("other", { code: "MISS26" })), { code: "not-found" });
  advance(10 * 60 * 1000);
  await assert.rejects(handlers.joinCheerPlan(call("supporter", { code: "MISS26" })), { code: "not-found" });
  assert.deepEqual(documents.get("cheerPlans/plan-one").memberUids, ["organizer"]);
});

test("closed or full plans do not grant new memberships", async () => {
  const { documents, handlers } = setup();
  const plan = { ownerId: "organizer", shareCode: "RACE26", memberUids: ["organizer"], raceStatus: "FINISHED" };
  documents.set("cheerPlans/plan-one", plan);
  documents.set("shareCodes/RACE26", { planId: "plan-one", ownerId: "organizer" });
  await assert.rejects(handlers.joinCheerPlan(call("supporter", { code: "RACE26" })), { code: "failed-precondition" });
  documents.set("cheerPlans/plan-one", {
    ...plan, raceStatus: "LIVE", memberUids: ["organizer", ...Array.from({ length: 24 }, (_, i) => `crew-${i}`)],
  });
  await assert.rejects(handlers.joinCheerPlan(call("supporter", { code: "RACE26" })), { code: "failed-precondition" });
  assert.equal(documents.has("cheerPlans/plan-one/crew/supporter"), false);
});

test("split identity comes from Auth, and the request ID prevents duplicate writes", async () => {
  const { documents, handlers } = setup();
  const plan = { memberUids: ["organizer", "supporter"], raceStatus: "LIVE" };
  documents.set("cheerPlans/plan-one", plan);
  const input = { planId: "plan-one", splitId: "split-one", distanceKm: 10, elapsedSeconds: 3600, note: "" };
  await assert.rejects(handlers.logSplitCheckIn(call("outsider", input)), { code: "permission-denied" });
  await handlers.logSplitCheckIn(call("supporter", input));
  await handlers.logSplitCheckIn(call("supporter", { ...input, elapsedSeconds: 4000 }));
  const split = documents.get("cheerPlans/plan-one/splits/split-one");
  assert.equal(split.recordedByUid, "supporter");
  assert.equal(split.verifiedAuthorName, "Google name for supporter");
  assert.equal(split.elapsedSeconds, 3600);
  documents.set("cheerPlans/plan-one", { ...plan, raceStatus: "FINISHED" });
  await assert.rejects(handlers.logSplitCheckIn(call("supporter", { ...input, splitId: "split-two" })),
    { code: "failed-precondition" });
});

test("only the organizer can correct a live inferred clock without overwriting concurrent changes", async () => {
  const { documents, handlers, advance } = setup();
  const path = "cheerPlans/plan-one";
  const now = 1_800_000_000_000;
  advance(now);
  const data = { planId: "plan-one", expectedStart: now - 3600000, correctedStart: now - 3700000 };
  const plan = { ownerId: "organizer", raceStatus: "LIVE", waveStartEpochMillis: data.expectedStart,
    raceDateEpochMillis: now - 7200000, startTimeSetBySplit: true };
  const correct = (uid, overrides) => handlers.correctInferredStart(call(uid, { ...data, ...overrides }));
  for (const overrides of [{ raceStatus: "FINISHED" }, { startTimeSetBySplit: false }]) {
    documents.set(path, { ...plan, ...overrides });
    await assert.rejects(correct("organizer"), { code: "failed-precondition" });
  }
  documents.set(path, plan);
  await assert.rejects(correct(null), { code: "unauthenticated" });
  await assert.rejects(correct("supporter"), { code: "not-found" });
  await assert.rejects(correct("organizer", { correctedStart: now + 1 }), { code: "invalid-argument" });
  await correct("organizer");
  await assert.rejects(correct("organizer"), { code: "failed-precondition" });
  assert.deepEqual(documents.get(path), { ...plan, waveStartEpochMillis: data.correctedStart,
    startTimeCorrected: true, updatedAt: now });
});

test("the first split starts a planned race and subsequent splits preserve its start", async () => {
  const { documents, handlers, advance } = setup();
  const planPath = "cheerPlans/plan-one";
  const now = 1_800_000_000_000;
  advance(now);
  documents.set(planPath, {
    memberUids: ["organizer", "supporter"],
    raceStatus: "PLANNED",
    raceDateEpochMillis: now - 60_000,
    waveStartEpochMillis: now - 60_000,
  });

  const first = { planId: "plan-one", splitId: "first-split", distanceKm: 10, elapsedSeconds: 3600, note: "" };
  const second = { ...first, splitId: "second-split", distanceKm: 11, elapsedSeconds: 4000 };
  await assert.rejects(handlers.logSplitCheckIn(call("outsider", first)), { code: "permission-denied" });
  assert.equal(documents.get(planPath).raceStatus, "PLANNED");
  assert.deepEqual(await handlers.logSplitCheckIn(call("supporter", first)), { startedRace: true });
  const startedPlan = documents.get(planPath);
  assert.equal(startedPlan.raceStatus, "LIVE");
  assert.equal(startedPlan.waveStartEpochMillis, now - 3_600_000);
  assert.equal(startedPlan.raceDateEpochMillis, now - 60_000);
  assert.equal(startedPlan.startTimeSetBySplit, true);

  advance(5000);
  assert.deepEqual(await handlers.logSplitCheckIn(call("organizer", second)), { startedRace: false });
  assert.deepEqual(await handlers.logSplitCheckIn(call("supporter", first)), { startedRace: true });
  assert.equal(documents.get(planPath), startedPlan);
  assert.equal(documents.get(planPath + "/splits/second-split").recordedByUid, "organizer");
});

test("delayed sightings use their observation time and retries cannot recreate or reset a split", async () => {
  const { documents, handlers, advance } = setup();
  const planPath = "cheerPlans/plan-one";
  const observedAtEpochMillis = 1_800_000_000_000;
  advance(observedAtEpochMillis + 30 * 60 * 1000);
  documents.set(planPath, {
    memberUids: ["organizer", "supporter"], raceStatus: "PLANNED",
    waveStartEpochMillis: observedAtEpochMillis,
  });
  const first = {
    planId: "plan-one", splitId: "offline-first", distanceKm: 10, elapsedSeconds: 3600,
    note: "", observedAtEpochMillis, expectedAuthorUid: "supporter",
  };
  const path = planPath + "/splits/" + first.splitId;
  await assert.rejects(handlers.logSplitCheckIn(call("organizer", first)), { code: "unauthenticated" });
  assert.deepEqual(await handlers.logSplitCheckIn(call("supporter", first)), { startedRace: true });
  const locked = documents.get(planPath);
  assert.equal(locked.waveStartEpochMillis, observedAtEpochMillis - 3_600_000);
  const saved = documents.get(path);
  assert.equal(saved.observedAtEpochMillis, observedAtEpochMillis);
  assert.equal(saved.createdAt, observedAtEpochMillis + 30 * 60 * 1000);

  advance(60_000);
  const retry = { ...first, observedAtEpochMillis: observedAtEpochMillis + 1000, elapsedSeconds: 3500 };
  assert.deepEqual(await handlers.logSplitCheckIn(call("supporter", retry)), { startedRace: true });
  assert.equal(documents.get(path), saved);
  const laterUpload = {
    ...first, splitId: "offline-second", expectedAuthorUid: "organizer",
    observedAtEpochMillis: observedAtEpochMillis - 120_000,
  };
  assert.deepEqual(await handlers.logSplitCheckIn(call("organizer", laterUpload)), { startedRace: false });
  assert.equal(documents.get(planPath), locked);
  documents.delete(path);
  assert.deepEqual(await handlers.logSplitCheckIn(call("supporter", first)), { removed: true });
  assert.equal(documents.has(path), false);
  assert.equal(documents.get(planPath), locked);
});

test("organizer deletion immediately retires the plan and retries incomplete cleanup", async () => {
  const { documents, handlers, failNextPurge } = setup();
  const path = "cheerPlans/plan-one";
  documents.set(path, { ownerId: "organizer", shareCode: "RACE26" });
  documents.set("shareCodes/RACE26", { planId: "plan-one" });
  documents.set("shareCodes/ALIAS2", { planId: "plan-one" });
  for (const collection of ["crew", "spots", "splits"]) {
    documents.set(`${path}/${collection}/record`, {});
  }

  await assert.rejects(handlers.deleteCheerPlan(call("supporter", { planId: "plan-one" })),
    { code: "not-found" });
  assert.equal(documents.has(path), true);

  failNextPurge();
  await handlers.deleteCheerPlan(call("organizer", { planId: "plan-one" }));
  assert.equal(documents.has(path), false);
  assert.equal(documents.has("shareCodes/RACE26"), false);
  assert.deepEqual(documents.get("retiredPlanIds/plan-one"), { pending: true, pendingSince: 0 });
  assert.equal(documents.has(`${path}/crew/record`), true);

  await handlers.cleanUpPlans();
  assert.equal([...documents.keys()].some((key) => key.startsWith(`${path}/`)), false);
  assert.equal(documents.has("shareCodes/ALIAS2"), false);
  assert.deepEqual(documents.get("retiredPlanIds/plan-one"), { pending: false });
  await assert.rejects(handlers.deleteCheerPlan(call("organizer", { planId: "plan-one" })),
    { code: "not-found" });
});

test("daily cleanup uses the scheduled race date and preserves legacy or newer plans", async () => {
  const { documents, handlers, advance } = setup();
  const raceDate = 1800000000000;
  const retention = 30 * 24 * 60 * 60 * 1000;
  const plan = { ownerId: "organizer", waveStartEpochMillis: raceDate };
  documents.set("cheerPlans/expired", {
    ...plan, raceDateEpochMillis: raceDate, waveStartEpochMillis: raceDate + retention,
  });
  documents.set("cheerPlans/newer", { ...plan, raceDateEpochMillis: raceDate + 1 });
  documents.set("cheerPlans/legacy", plan);
  documents.set("cheerPlans/expired/splits/result", {});
  advance(raceDate + retention - 1);
  await handlers.cleanUpPlans();
  assert.equal(documents.has("cheerPlans/expired"), true);

  advance(1);
  await handlers.cleanUpPlans();
  assert.equal(documents.has("cheerPlans/expired"), false);
  assert.equal(documents.has("cheerPlans/expired/splits/result"), false);
  assert.equal(documents.has("cheerPlans/newer"), true);
  assert.equal(documents.has("cheerPlans/legacy"), true);
});

test("new plans skip both pending and completed retired IDs", async () => {
  const { documents, handlers } = setup();
  documents.set("retiredPlanIds/auto-1", { pending: true });
  documents.set("retiredPlanIds/auto-2", { pending: false });
  const { planId } = await handlers.createCheerPlan(call("organizer", planInput));
  assert.equal(planId, "auto-3");
});

test("only the organizer can replace the code and current members keep access", async () => {
  const { documents, handlers } = setup();
  const planPath = "cheerPlans/plan-one";
  documents.set(planPath, {
    ownerId: "organizer", shareCode: "RACE26", raceName: "Trial race",
    memberUids: ["organizer", "supporter"], raceStatus: "PLANNED",
  });
  documents.set("shareCodes/RACE26", { planId: "plan-one", ownerId: "organizer" });
  await assert.rejects(handlers.rotateCrewCode(call("supporter", { planId: "plan-one" })),
    { code: "not-found" });
  await handlers.rotateCrewCode(call("organizer", { planId: "plan-one" }));
  const plan = documents.get(planPath);
  assert.notEqual(plan.shareCode, "RACE26");
  assert.equal(documents.has("shareCodes/RACE26"), false);
  assert.equal(documents.has(planPath + "/retiredInviteCodes/RACE26"), true);
  assert.deepEqual(plan.memberUids, ["organizer", "supporter"]);
  await assert.rejects(handlers.joinCheerPlan(call("new-friend", { code: "RACE26" })),
    { code: "not-found" });
  assert.deepEqual(await handlers.joinCheerPlan(call("new-friend", { code: plan.shareCode })),
    { planId: "plan-one" });
});

test("kicking a member removes their access and blocks repeat joining while retaining splits", async () => {
  const { documents, handlers } = setup();
  const planPath = "cheerPlans/plan-one";
  documents.set(planPath, {
    ownerId: "organizer", shareCode: "RACE26", memberUids: ["organizer", "supporter", "another"],
    raceStatus: "PLANNED", raceName: "Trial race",
  });
  documents.set("shareCodes/RACE26", { planId: "plan-one", ownerId: "organizer" });
  documents.set(planPath + "/crew/supporter", {});
  documents.set(planPath + "/splits/previous", { recordedByUid: "supporter" });
  const target = { planId: "plan-one", memberUid: "supporter" };
  await assert.rejects(handlers.removeCrewMember(call("another", target)), { code: "not-found" });
  await assert.rejects(handlers.removeCrewMember(call("organizer", { ...target, memberUid: "organizer" })),
    { code: "invalid-argument" });
  await assert.rejects(handlers.removeCrewMember(call("organizer", { ...target, memberUid: "former" })),
    { code: "failed-precondition" });
  await handlers.removeCrewMember(call("organizer", target));
  await handlers.removeCrewMember(call("organizer", target));
  assert.deepEqual(documents.get(planPath).memberUids, ["organizer", "another"]);
  assert.equal(documents.has(planPath + "/crew/supporter"), false);
  assert.equal(documents.has(planPath + "/splits/previous"), true);
  assert.equal(documents.has(planPath + "/removedCrew/supporter"), true);
  await assert.rejects(handlers.joinCheerPlan(call("supporter", { code: "RACE26" })),
    { code: "permission-denied" });
  await handlers.rotateCrewCode(call("organizer", { planId: "plan-one" }));
  await assert.rejects(handlers.joinCheerPlan(call("supporter", { code: documents.get(planPath).shareCode })),
    { code: "permission-denied" });
});

test("monitoring warns only when many recent unknown-code failures span several accounts", async () => {
  const { documents, handlers, guessingWarnings, advance } = setup();
  documents.set("crewJoinLimits/one-account", { lastUnknownCodeAt: 0, unknownCodeAttempts: Array(50).fill(0) });
  await handlers.monitorCrewCodeGuessing();
  assert.deepEqual(guessingWarnings, []);
  documents.delete("crewJoinLimits/one-account");
  for (let account = 0; account < 10; account++) {
    for (let attempt = 0; attempt < 5; attempt++) {
      await assert.rejects(handlers.joinCheerPlan(call(`demo-${account}`, { code: "MISS26" })),
        { code: "not-found" });
    }
  }
  await handlers.monitorCrewCodeGuessing();
  assert.deepEqual(guessingWarnings, [{ accounts: 10, failedAttempts: 50, windowMinutes: 10, sampleCapped: false }]);
  advance(10 * 60 * 1000);
  await handlers.monitorCrewCodeGuessing();
  assert.equal(guessingWarnings.length, 1);
});

test("split retries reuse one profile and report aggregate timings only", async () => {
  const { documents, handlers, metrics, retryNext, profileCalls } = setup();
  documents.set("cheerPlans/demo", { memberUids: ["crew"], raceStatus: "LIVE" });
  const request = call("crew", { planId: "demo", splitId: "split", distanceKm: 5, elapsedSeconds: 1234, note: "private" });
  retryNext();
  await handlers.logSplitCheckIn(request);
  await handlers.logSplitCheckIn(request);
  assert.equal(profileCalls(), 1);
  assert.deepEqual(metrics.map(m => [m.attempts, m.outcome]), [[2, "created"], [1, "replay"]]);
  assert.deepEqual(Object.keys(metrics[0]).sort(), ["attempts", "durationMs", "operation", "outcome"]);
  assert.ok(metrics.every(m => m.durationMs >= 0));
});

test("a crew join retried by Firestore reuses the profile", async () => {
  const { documents, handlers, retryNext, profileCalls } = setup();
  documents.set("cheerPlans/demo", { memberUids: ["owner"], ownerId: "owner", shareCode: "ABC123" });
  documents.set("shareCodes/ABC123", { planId: "demo", ownerId: "owner" });
  retryNext();
  await handlers.joinCheerPlan(call("crew", { code: "ABC123" }));
  assert.equal(profileCalls(), 1);
});

test("cleanup spans pages and retries failures without deleting a reassigned code", async () => {
  const { documents, handlers, advance, metrics, failNextPurge } = setup();
  for (let n = 0; n < 53; n++) {
    documents.set("retiredPlanIds/p" + n, { pending: true, pendingSince: 100 });
    documents.set("cheerPlans/p" + n + "/splits/test", {});
  }
  documents.set("shareCodes/ABC123", { planId: "current" });
  advance(1000);
  failNextPurge();
  await assert.rejects(handlers.cleanUpPlans(), /still pending/);
  await handlers.cleanUpPlans();
  assert.deepEqual(metrics.map(m => [m.completed, m.failed, m.oldestPendingMs]), [[52, 1, 900], [1, 0, 900]]);
  assert.equal(documents.get("shareCodes/ABC123").planId, "current");
  assert.equal([...documents.keys()].filter(k => k.startsWith("cheerPlans/")).length, 0);
});
