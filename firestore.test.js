const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const assert = require("node:assert/strict");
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

test("Only the backend can create plans and invitations", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.doc("cheerPlans/plan_1").set(validPlanPayload(ALICE_UID)));
  await assertFails(aliceDb.doc("shareCodes/BOS42A").set({
    planId: "plan_1", ownerId: ALICE_UID, raceName: "Boston Marathon", createdAt: new Date(),
  }));

  await testEnv.withSecurityRulesDisabled(async (context) => {
    const adminDb = context.firestore();
    await adminDb.doc("cheerPlans/plan_1").set(validPlanPayload(ALICE_UID));
    await adminDb.doc("shareCodes/BOS42A").set({
      planId: "plan_1", ownerId: ALICE_UID, raceName: "Boston Marathon", createdAt: new Date(),
    });
  });
  await assertSucceeds(
    aliceDb.collection("cheerPlans").where("memberUids", "array-contains", ALICE_UID).get()
  );
  await assertFails(aliceDb.collection("cheerPlans").get());
  await assertFails(aliceDb.collection("shareCodes").get());
  await assertFails(aliceDb.doc("shareCodes/BOS42A").get());
  await assertSucceeds(aliceDb.doc("cheerPlans/plan_1/spots/spot_1").set(validSpotPayload()));
  await assertFails(aliceDb.doc("shareCodes/BOS42A").delete());
  await assertFails(aliceDb.doc("cheerPlans/plan_1").delete());
  await assertFails(aliceDb.doc("retiredPlanIds/plan_1").set({ pending: false }));
});

test("Only server-issued membership grants access and leaving removes just the caller", async () => {
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const plan = bobDb.doc("cheerPlans/plan_1");
  const spots = plan.collection("spots");
  const now = new Date(Date.now() - 5000);

  await testEnv.withSecurityRulesDisabled(async (context) => {
    const adminDb = context.firestore();
    await adminDb.doc(plan.path).set(validPlanPayload(ALICE_UID));
    await adminDb.doc("shareCodes/BOS42A").set({
      planId: plan.id, ownerId: ALICE_UID, raceName: "Boston Marathon", createdAt: now,
    });
    await adminDb.doc(`${spots.path}/spot_1`).set(validSpotPayload());
  });
  await assertFails(bobDb.doc("shareCodes/BOS42A").get());
  await assertFails(plan.get());
  await assertFails(spots.get());
  await assertFails(plan.update({ memberUids: [ALICE_UID, BOB_UID], updatedAt: now }));

  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc(plan.path).update({ memberUids: [ALICE_UID, BOB_UID, CHARLIE_UID] });
  });
  await assertSucceeds(plan.get());
  await assertSucceeds(spots.get());

  const crewRef = plan.collection("crew").doc(BOB_UID);
  const member = {
    displayName: "Bob", assignedSpotId: "spot_1", status: "EN_ROUTE",
    statusNote: "", createdAt: now, updatedAt: now,
  };
  await assertFails(crewRef.set({ ...member, role: "ORGANIZER" }));
  await assertSucceeds(crewRef.set({ ...member, role: "SUPPORTER" }));
  await assertSucceeds(crewRef.update({ status: "AT_SPOT", statusNote: "Ready at the viewing spot" }));
  await assertFails(crewRef.delete());
  const ownerDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const undoCheckIn = { status: "PLANNING", assignedSpotId: "", statusNote: "" };
  await assertFails(ownerDb.doc(crewRef.path).update(undoCheckIn));
  await assertSucceeds(crewRef.update(undoCheckIn));
  await assertFails(ownerDb.doc(crewRef.path).delete());
  await assertFails(bobDb.doc("cheerPlans/plan_1/removedCrew/" + BOB_UID).get());
  await assertFails(bobDb.doc("cheerPlans/plan_1/retiredInviteCodes/BOS42A").set({}));
  await assertFails(plan.update({ memberUids: [ALICE_UID, ALICE_UID], updatedAt: now }));
  const leave = bobDb.batch();
  leave.delete(crewRef);
  leave.update(plan, { memberUids: [ALICE_UID, CHARLIE_UID], updatedAt: now });
  await assertSucceeds(leave.commit());
  await assertFails(spots.get());
});

test("Split creation is server-only and the author and organizer retain undo access", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const splitPath = "cheerPlans/plan_1/splits/split_1";
  const secondPath = "cheerPlans/plan_1/splits/split_2";
  const split = {
    distanceKm: 10.0, elapsedSeconds: 3045, recordedByUid: BOB_UID,
    recordedByName: "Bob", note: "", createdAt: new Date(Date.now() - 5000),
  };
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const adminDb = context.firestore();
    await adminDb.doc("cheerPlans/plan_1").set(validPlanPayload(ALICE_UID, "BOS42A", {
      memberUids: [ALICE_UID, BOB_UID, CHARLIE_UID],
    }));
  });
  await assertFails(bobDb.doc(splitPath).set(split));
  await assertFails(bobDb.doc(splitPath).set({ ...split, verifiedAuthorName: "Bob" }));
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const adminDb = context.firestore();
    await adminDb.doc(splitPath).set({ ...split, verifiedAuthorName: "Bob" });
    await adminDb.doc(secondPath).set({ ...split, verifiedAuthorName: "Bob" });
  });
  await assertSucceeds(bobDb.doc(splitPath).get());
  await assertFails(bobDb.doc(splitPath).update({ verifiedAuthorName: "Other name" }));
  await assertFails(charlieDb.doc(splitPath).delete());
  await assertSucceeds(bobDb.doc(splitPath).delete());
  await assertSucceeds(aliceDb.doc(secondPath).delete());
});

test("Finished plans block edits until explicitly reopened to LIVE by a member", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const plan = aliceDb.doc("cheerPlans/plan_done");
  const now = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc(plan.path).set(
      validPlanPayload(ALICE_UID, "LDN88M", {
        raceStatus: "LIVE",
        memberUids: [ALICE_UID, BOB_UID],
      })
    );
  });
  await assertFails(plan.update({ trafficLevel: "GRIDLOCK", updatedAt: now }));
  await assertFails(plan.update({ extraField: "Shadow field", updatedAt: now }));
  await assertFails(plan.update({ raceDateEpochMillis: Date.now(), updatedAt: now }));
  await assertFails(plan.update({ updatedAt: new Date(Date.now() + 60000) }));

  // Finish the race
  await assertSucceeds(plan.update({ raceStatus: "FINISHED", updatedAt: now }));

  // While finished, spot creation, non-LIVE transitions, extra field mutations, and outsider reopens fail
  await assertFails(plan.collection("spots").doc("spot_1").set(validSpotPayload()));
  await assertFails(plan.update({ raceStatus: "PLANNED", updatedAt: now }));
  await assertFails(plan.update({ raceStatus: "LIVE", raceName: "Renamed", updatedAt: now }));
  await assertFails(plan.update({ trafficLevel: "LIGHT", updatedAt: now }));
  await assertFails(charlieDb.doc(plan.path).update({ raceStatus: "LIVE", updatedAt: now }));

  // A crew member or organizer can explicitly reopen FINISHED -> LIVE
  await assertSucceeds(bobDb.doc(plan.path).update({ raceStatus: "LIVE", updatedAt: now }));

  // Once reopened to LIVE, normal race-day mutations work again
  await assertSucceeds(plan.collection("spots").doc("spot_1").set(validSpotPayload()));
  await assertSucceeds(plan.update({ raceStatus: "FINISHED", updatedAt: now }));
  await assertSucceeds(plan.update({ raceStatus: "LIVE", updatedAt: now }));
});

test("A deleted pin leaves the old route and surviving pin intact when course replacement fails", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const plan = aliceDb.doc("cheerPlans/plan_route");
  const survivingPin = plan.collection("spots").doc("surviving_pin");
  const deletedPin = plan.collection("spots").doc("deleted_pin");
  const server = { source: "server" };

  await testEnv.withSecurityRulesDisabled(async (context) => {
    const adminDb = context.firestore();
    await adminDb.doc(plan.path).set(validPlanPayload(ALICE_UID, "BOS42A", {
      memberUids: [ALICE_UID, BOB_UID],
      courseSource: "GPX",
      presetCourseId: "",
      routePoints: [{ lat: 42.23, lng: -71.52, km: 0 }, { lat: 42.35, lng: -71.08, km: 42.195 }],
    }));
    await adminDb.doc(survivingPin.path).set(validSpotPayload());
    await adminDb.doc(deletedPin.path).set(validSpotPayload({ orderIndex: 1, distanceKm: 25 }));
  });

  const oldPlan = (await plan.get(server)).data();
  const oldPin = (await survivingPin.get(server)).data();
  await assertSucceeds(bobDb.doc(deletedPin.path).delete());

  const updatedAt = new Date();
  const routeUpdate = {
    courseSource: "GPX",
    presetCourseId: "",
    totalDistanceKm: 41.4,
    routePoints: [{ lat: 42.24, lng: -71.51, km: 0 }, { lat: 42.36, lng: -71.07, km: 41.4 }],
    updatedAt,
  };
  const pinUpdate = { latitude: 42.3, longitude: -71.31, distanceKm: 20.4, address: "", updatedAt };

  const staleBatch = aliceDb.batch();
  staleBatch.update(plan, routeUpdate);
  staleBatch.update(survivingPin, pinUpdate);
  staleBatch.update(deletedPin, { ...pinUpdate, distanceKm: 25.4 });
  await assertFails(staleBatch.commit());

  assert.deepEqual((await plan.get(server)).data(), oldPlan);
  assert.deepEqual((await survivingPin.get(server)).data(), oldPin);
  assert.equal((await deletedPin.get(server)).exists, false);

  const retryBatch = aliceDb.batch();
  retryBatch.update(plan, routeUpdate);
  retryBatch.update(survivingPin, pinUpdate);
  await assertSucceeds(retryBatch.commit());

  const savedPlan = (await plan.get(server)).data();
  assert.deepEqual(savedPlan.routePoints, routeUpdate.routePoints);
  assert.equal(savedPlan.totalDistanceKm, routeUpdate.totalDistanceKm);
  assert.equal((await survivingPin.get(server)).data().distanceKm, pinUpdate.distanceKm);
});

test("A split-started race preserves its start time in client updates", async () => {
  const now = new Date(Date.now() - 5000);
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore().doc("cheerPlans/plan_clock");
  const bob = testEnv.authenticatedContext(BOB_UID).firestore().doc(alice.path);
  const originalStart = now.getTime() - 3_600_000;
  const plan = validPlanPayload(ALICE_UID, "LDN88M", {
    memberUids: [ALICE_UID, BOB_UID],
    waveStartEpochMillis: originalStart,
  });
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc(alice.path).set(plan);
  });
  await assertFails(bob.update({ startTimeSetBySplit: true, updatedAt: now }));
  await assertSucceeds(bob.update({ waveStartEpochMillis: originalStart + 1000, updatedAt: now }));
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc(alice.path).set({ ...plan, raceStatus: "LIVE", startTimeSetBySplit: true });
  });
  await assertFails(bob.update({ raceStatus: "LIVE", waveStartEpochMillis: originalStart + 3000, updatedAt: now }));
  await assertFails(alice.update({ waveStartEpochMillis: originalStart + 3000, updatedAt: now }));
  await assertFails(bob.update({ raceStatus: "PLANNED", updatedAt: now }));
  await assertFails(alice.update({ startTimeSetBySplit: false, updatedAt: now }));
  await assertSucceeds(alice.update({ runnerName: "New runner name", updatedAt: now }));
  await assertSucceeds(bob.update({ raceStatus: "FINISHED", updatedAt: now }));
  await assertFails(bob.update({ raceStatus: "LIVE", waveStartEpochMillis: originalStart + 3000, updatedAt: now }));
  await assertSucceeds(bob.update({ raceStatus: "LIVE", updatedAt: now }));
});

test("Crew members can sync personal skippedSpotIds and add validated BREAK stops", async () => {
  const now = new Date(Date.now() - 5000);
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const planPath = "cheerPlans/plan_breaks";

  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc(planPath).set(
      validPlanPayload(ALICE_UID, "BRK42A", {
        memberUids: [ALICE_UID, BOB_UID],
      })
    );
  });

  // Valid BREAK stop with category, planned stay, and explicit meetup time succeeds
  const meetupEpoch = Date.now() - 1_800_000;
  await assertSucceeds(
    bobDb.doc(`${planPath}/spots/break_1`).set(
      validSpotPayload({
        name: "Blue Bottle Coffee",
        distanceKm: 15.2,
        spotType: "BREAK",
        breakCategory: "COFFEE",
        plannedStayMinutes: 35,
        plannedStartEpochMillis: meetupEpoch,
      })
    )
  );
  await assertSucceeds(
    bobDb.doc(`${planPath}/spots/break_1`).update({
      plannedStartEpochMillis: meetupEpoch + 600_000,
      updatedAt: now,
    })
  );

  // Invalid spotType, breakCategory, out-of-range stay minutes, or negative start time fail
  await assertFails(
    bobDb.doc(`${planPath}/spots/break_bad_type`).set(
      validSpotPayload({ spotType: "PARTY" })
    )
  );
  await assertFails(
    bobDb.doc(`${planPath}/spots/break_bad_cat`).set(
      validSpotPayload({ spotType: "BREAK", breakCategory: "ARCADE" })
    )
  );
  await assertFails(
    bobDb.doc(`${planPath}/spots/break_bad_stay`).set(
      validSpotPayload({ spotType: "BREAK", breakCategory: "FOOD", plannedStayMinutes: 300 })
    )
  );
  await assertFails(
    bobDb.doc(`${planPath}/spots/break_bad_time`).set(
      validSpotPayload({ spotType: "BREAK", breakCategory: "COFFEE", plannedStartEpochMillis: -1 })
    )
  );
  await assertFails(
    bobDb.doc(`${planPath}/spots/break_1`).update({
      plannedStartEpochMillis: "08:00",
      updatedAt: now,
    })
  );

  // Crew member can create and update their own skippedSpotIds, not another member's
  const bobCrew = bobDb.doc(`${planPath}/crew/${BOB_UID}`);
  await assertSucceeds(
    bobCrew.set({
      displayName: "Bob",
      role: "SUPPORTER",
      assignedSpotId: "",
      status: "PLANNING",
      statusNote: "",
      skippedSpotIds: ["spot_1"],
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    bobCrew.update({ skippedSpotIds: ["spot_1", "break_1"], updatedAt: now })
  );
  await assertFails(
    aliceDb.doc(`${planPath}/crew/${BOB_UID}`).update({ skippedSpotIds: [], updatedAt: now })
  );
  await assertFails(
    bobCrew.update({
      skippedSpotIds: Array.from({ length: 51 }, (_, i) => `spot_${i}`),
      updatedAt: now,
    })
  );
});

test("Crew members can add and update validated PARKING stops with optional street address", async () => {
  const now = new Date(Date.now() - 5000);
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const planPath = "cheerPlans/plan_parking";

  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc(planPath).set(
      validPlanPayload(ALICE_UID, "PRK42A", {
        memberUids: [ALICE_UID, BOB_UID],
      })
    );
  });

  await assertSucceeds(
    bobDb.doc(`${planPath}/spots/park_1`).set(
      validSpotPayload({
        name: "682 St Clair Ave SW",
        distanceKm: 41.8,
        spotType: "PARKING",
        address: "682 St Clair Ave SW, Huntsville, AL",
        crowdNote: "Park here to walk to the finish line",
      })
    )
  );

  await assertSucceeds(
    bobDb.doc(`${planPath}/spots/park_1`).update({
      address: "682 St Clair Ave SW, Huntsville, AL 35801",
      updatedAt: now,
    })
  );

  await assertFails(
    bobDb.doc(`${planPath}/spots/park_bad_addr`).set(
      validSpotPayload({
        spotType: "PARKING",
        address: "A".repeat(161),
      })
    )
  );

  await assertFails(
    bobDb.doc(`${planPath}/spots/park_1`).update({
      address: 12345,
      updatedAt: now,
    })
  );
});


