const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_organizer_123";
const BOB_UID = "bob_supporter_456";
const CHARLIE_UID = "charlie_outsider_789";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validPlanPayload(ownerUid, shareCode = "BOS42A", overrides = {}) {
  const now = new Date(Date.now() - 5000);
  return {
    ownerId: ownerUid,
    memberUids: [ownerUid],
    shareCode,
    raceName: "Boston Marathon",
    courseSource: "PRESET",
    presetCourseId: "boston",
    totalDistanceKm: 42.195,
    runnerName: "Maya Lin",
    runnerBib: "4182",
    waveStartEpochMillis: Date.now() + 3600000,
    targetPaceSecPerKm: 300,
    travelMode: "TRANSIT_WALK",
    trafficLevel: "HEAVY",
    arrivalBufferMinutes: 15,
    useMiles: true,
    raceStatus: "PLANNED",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function validSpotPayload(overrides = {}) {
  const now = new Date(Date.now() - 3000);
  return {
    orderIndex: 0,
    name: "Wellesley Scream Tunnel",
    distanceKm: 20.1,
    latitude: 42.2968,
    longitude: -71.3059,
    crowdNote: "Stand on the right side near the college gate",
    transitTip: "Commuter Rail to Wellesley Square",
    locked: false,
    transitMinutes: 24,
    congestionMinutes: 12,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write any Milepost collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("cheerPlans").get());
  await assertFails(unauthDb.collection("shareCodes").doc("BOS42A").get());
  await assertFails(
    unauthDb.collection("cheerPlans").doc("plan_1").set(validPlanPayload(ALICE_UID))
  );
});

test("Organizer creates plan + shareCode atomically, lists own plans, and adds spots + organizer crew", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const planRef = aliceDb.collection("cheerPlans").doc("plan_1");
  const codeRef = aliceDb.collection("shareCodes").doc("BOS42A");
  const now = new Date(Date.now() - 5000);

  const batch = aliceDb.batch();
  batch.set(planRef, validPlanPayload(ALICE_UID, "BOS42A"));
  batch.set(codeRef, {
    planId: "plan_1",
    ownerId: ALICE_UID,
    raceName: "Boston Marathon",
    createdAt: now,
  });
  await assertSucceeds(batch.commit());

  // Filtered memberUids query matches Kotlin repository
  await assertSucceeds(
    aliceDb.collection("cheerPlans").where("memberUids", "array-contains", ALICE_UID).get()
  );

  // Unfiltered queries must be rejected
  await assertFails(aliceDb.collection("cheerPlans").get());
  await assertFails(aliceDb.collection("shareCodes").get());

  // Organizer creates a spot and organizer crew profile
  await assertSucceeds(planRef.collection("spots").doc("spot_1").set(validSpotPayload()));
  await assertSucceeds(
    planRef.collection("crew").doc(ALICE_UID).set({
      displayName: "Alice",
      role: "ORGANIZER",
      assignedSpotId: "spot_1",
      status: "AT_SPOT",
      statusNote: "Holding signs near mile 12",
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Rejects shadow fields, @DocumentId id key, future timestamps, and invalid enums", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  // Reject extra @DocumentId `id` field
  await assertFails(
    aliceDb
      .collection("cheerPlans")
      .doc("plan_bad_id")
      .set(validPlanPayload(ALICE_UID, "NYC26B", { id: "plan_bad_id" }))
  );

  // Reject future timestamp
  await assertFails(
    aliceDb
      .collection("cheerPlans")
      .doc("plan_future")
      .set(validPlanPayload(ALICE_UID, "NYC26C", { createdAt: new Date(Date.now() + 60000) }))
  );

  // Reject invalid trafficLevel enum
  await assertFails(
    aliceDb
      .collection("cheerPlans")
      .doc("plan_bad_enum")
      .set(validPlanPayload(ALICE_UID, "NYC26D", { trafficLevel: "GRIDLOCK" }))
  );
});

test("Friend joins via share code, logs split check-in, cannot escalate role, and loses access after leaving", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 5000);

  // Alice sets up plan + share code + spot
  const batch = aliceDb.batch();
  batch.set(aliceDb.collection("cheerPlans").doc("plan_1"), validPlanPayload(ALICE_UID, "CHI99K"));
  batch.set(aliceDb.collection("shareCodes").doc("CHI99K"), {
    planId: "plan_1",
    ownerId: ALICE_UID,
    raceName: "Chicago Marathon",
    createdAt: now,
  });
  await assertSucceeds(batch.commit());
  await assertSucceeds(
    aliceDb.collection("cheerPlans").doc("plan_1").collection("spots").doc("spot_1").set(validSpotPayload())
  );

  // Before joining, Bob & Charlie cannot read plan or spots
  await assertFails(bobDb.collection("cheerPlans").doc("plan_1").get());
  await assertFails(bobDb.collection("cheerPlans").doc("plan_1").collection("spots").get());
  await assertFails(charlieDb.collection("cheerPlans").doc("plan_1").get());

  // Bob looks up exact share code
  await assertSucceeds(bobDb.collection("shareCodes").doc("CHI99K").get());

  // Bob joins plan by appending only himself to memberUids
  await assertSucceeds(
    bobDb.collection("cheerPlans").doc("plan_1").update({
      memberUids: [ALICE_UID, BOB_UID],
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Now Bob can read plan and list spots
  await assertSucceeds(bobDb.collection("cheerPlans").doc("plan_1").get());
  await assertSucceeds(bobDb.collection("cheerPlans").doc("plan_1").collection("spots").get());

  // Bob CANNOT self-assign ORGANIZER role
  await assertFails(
    bobDb.collection("cheerPlans").doc("plan_1").collection("crew").doc(BOB_UID).set({
      displayName: "Bob",
      role: "ORGANIZER",
      assignedSpotId: "spot_1",
      status: "EN_ROUTE",
      statusNote: "",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Bob CAN create SUPPORTER crew doc and log a split check-in
  await assertSucceeds(
    bobDb.collection("cheerPlans").doc("plan_1").collection("crew").doc(BOB_UID).set({
      displayName: "Bob",
      role: "SUPPORTER",
      assignedSpotId: "spot_1",
      status: "EN_ROUTE",
      statusNote: "On the Red Line now",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    bobDb.collection("cheerPlans").doc("plan_1").collection("splits").doc("split_1").set({
      distanceKm: 10.0,
      elapsedSeconds: 3045,
      recordedByUid: BOB_UID,
      recordedByName: "Bob",
      note: "Looking fresh at 10K!",
      createdAt: new Date(Date.now() - 500),
    })
  );

  // Bob leaves the plan and immediately loses read access
  await assertSucceeds(
    bobDb.collection("cheerPlans").doc("plan_1").update({
      memberUids: [ALICE_UID],
      updatedAt: new Date(Date.now() - 200),
    })
  );
  await assertFails(bobDb.collection("cheerPlans").doc("plan_1").collection("spots").get());
});

test("Terminal state locking prevents edits once raceStatus is FINISHED", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const planRef = aliceDb.collection("cheerPlans").doc("plan_done");
  const now = new Date(Date.now() - 5000);

  await assertSucceeds(planRef.set(validPlanPayload(ALICE_UID, "LDN88M", { raceStatus: "LIVE" })));

  // Transition to FINISHED succeeds
  await assertSucceeds(
    planRef.update({
      raceStatus: "FINISHED",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Subsequent edits to FINISHED plan or adding spots/splits fail
  await assertFails(
    planRef.update({
      raceStatus: "LIVE",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    planRef.collection("splits").doc("late_split").set({
      distanceKm: 42.195,
      elapsedSeconds: 12600,
      recordedByUid: ALICE_UID,
      recordedByName: "Alice",
      note: "Late split",
      createdAt: now,
    })
  );
});
