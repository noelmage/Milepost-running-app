const { randomBytes, randomInt } = require("node:crypto");
const { createPlanDeletion } = require("./planDeletion");

const CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
const CODE_PATTERN = /^[A-Z0-9]{6}$/;
const ID_PATTERN = /^[A-Za-z0-9_-]{1,128}$/;
const JOIN_WINDOW_MS = 10 * 60 * 1000;
const JOIN_ATTEMPTS_PER_WINDOW = 10;
const MAX_CREW_SIZE = 25;
const GUESS_MONITOR_MAX_ACCOUNTS = 1000;
const GUESS_MONITOR_MIN_ATTEMPTS = 50;
const GUESS_MONITOR_MIN_ACCOUNTS = 10;

function isText(value, min, max) {
  return typeof value === "string" && value.length >= min && value.length <= max;
}

function inRange(value, min, max) {
  return typeof value === "number" && value >= min && value <= max;
}

function generateCode() {
  return Array.from({ length: 6 }, () => CODE_ALPHABET[randomInt(CODE_ALPHABET.length)]).join("");
}

function createMilepostHandlers({
  db, getUser, serverTimestamp, HttpsError, clock = Date.now, logCleanupFailure, logCrewCodeGuessing,
  logPerformance = () => {},
}) {
  const planDeletion = createPlanDeletion({ db, HttpsError, clock, logCleanupFailure, logPerformance });
  function requireUser(request) {
    const uid = request.auth?.uid;
    if (typeof uid !== "string" || !ID_PATTERN.test(uid)) {
      throw new HttpsError("unauthenticated", "Please sign in with Google first.");
    }
    return uid;
  }

  function requireValid(condition, message) {
    if (!condition) throw new HttpsError("invalid-argument", message);
  }

  function planDocument(planId) {
    requireValid(typeof planId === "string" && ID_PATTERN.test(planId), "Invalid plan ID.");
    return db.collection("cheerPlans").doc(planId);
  }

  async function organizerPlan(transaction, planRef, uid) {
    const plan = (await transaction.get(planRef)).data();
    if (plan?.ownerId !== uid) {
      throw new HttpsError("not-found", "This cheer plan is no longer available.");
    }
    return plan;
  }

  async function googleDisplayName(uid) {
    const user = await getUser(uid);
    const googleProfile = user.providerData.find((provider) => provider.providerId === "google.com");
    return googleProfile?.displayName?.trim().slice(0, 60).trimEnd() || "Crew member";
  }

  async function createCheerPlan(request) {
    const uid = requireUser(request);
    const {
      raceName, courseSource, presetCourseId, totalDistanceKm, runnerName, runnerBib,
      waveStartEpochMillis, targetPaceSecPerKm, travelMode, trafficLevel,
      arrivalBufferMinutes, useMiles, routePoints, initialSpots,
    } = request.data ?? {};

    requireValid(
      isText(raceName, 1, 100) && isText(runnerName, 1, 60) && isText(runnerBib, 0, 20) &&
      ["PRESET", "GPX"].includes(courseSource) && isText(presetCourseId, 0, 64) &&
      inRange(totalDistanceKm, 0, 100) && totalDistanceKm > 0 &&
      Number.isSafeInteger(waveStartEpochMillis) && waveStartEpochMillis > 0 &&
      Number.isInteger(targetPaceSecPerKm) && inRange(targetPaceSecPerKm, 150, 900) &&
      ["WALK", "TRANSIT_WALK", "BIKE_WALK"].includes(travelMode) &&
      ["LIGHT", "MODERATE", "HEAVY", "MAJOR_CRUSH"].includes(trafficLevel) &&
      Number.isInteger(arrivalBufferMinutes) && inRange(arrivalBufferMinutes, 0, 60) &&
      typeof useMiles === "boolean",
      "Check the race details and try again."
    );
    if (routePoints !== undefined) {
      requireValid(
        courseSource === "GPX" && Array.isArray(routePoints) && routePoints.length <= 100 &&
        routePoints.every((point) => point && inRange(point.lat, -90, 90) &&
          inRange(point.lng, -180, 180) && inRange(point.km, 0, 100)),
        "Check the imported route and try again."
      );
    }
    requireValid(
      Array.isArray(initialSpots) && initialSpots.length <= 12 &&
      initialSpots.every((spot) => spot &&
        isText(spot.name, 1, 80) && inRange(spot.distanceKm, 0, 100) &&
        inRange(spot.latitude, -90, 90) && inRange(spot.longitude, -180, 180) &&
        isText(spot.crowdNote, 0, 200) && isText(spot.transitTip, 0, 200) &&
        typeof spot.locked === "boolean" && Number.isInteger(spot.transitMinutes) &&
        inRange(spot.transitMinutes, 0, 180) && Number.isInteger(spot.congestionMinutes) &&
        inRange(spot.congestionMinutes, 0, 120)),
      "Check the viewing spots and try again."
    );

    const displayName = await googleDisplayName(uid);
    for (let attempt = 0; attempt < 5; attempt++) {
      const planRef = db.collection("cheerPlans").doc();
      const shareCode = generateCode();
      const invitationRef = db.collection("shareCodes").doc(shareCode);
      const created = await db.runTransaction(async (transaction) => {
        const snapshots = await Promise.all([
          transaction.get(planRef),
          transaction.get(db.collection("retiredPlanIds").doc(planRef.id)),
          transaction.get(invitationRef),
        ]);
        if (snapshots.some((snapshot) => snapshot.exists)) return false;

        const plan = {
          ownerId: uid, memberUids: [uid], shareCode, raceName, courseSource, presetCourseId,
          totalDistanceKm, runnerName, runnerBib, waveStartEpochMillis, targetPaceSecPerKm,
          raceDateEpochMillis: waveStartEpochMillis,
          travelMode, trafficLevel, arrivalBufferMinutes, useMiles, raceStatus: "PLANNED",
          createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
        };
        if (routePoints?.length) {
          plan.routePoints = routePoints.map(({ lat, lng, km }) => ({ lat, lng, km }));
        }
        transaction.create(planRef, plan);
        transaction.create(invitationRef, {
          planId: planRef.id, ownerId: uid, raceName, createdAt: serverTimestamp(),
        });
        const spotRefs = initialSpots.map(() => planRef.collection("spots").doc());
        initialSpots.forEach((spot, orderIndex) => {
          const { name, distanceKm, latitude, longitude, crowdNote, transitTip,
            locked, transitMinutes, congestionMinutes } = spot;
          transaction.create(spotRefs[orderIndex], {
            orderIndex, name, distanceKm, latitude, longitude, crowdNote, transitTip,
            locked, transitMinutes, congestionMinutes,
            createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
          });
        });
        transaction.create(planRef.collection("crew").doc(uid), {
          displayName, role: "ORGANIZER", assignedSpotId: spotRefs[0]?.id ?? "",
          status: "PLANNING", statusNote: "Created cheer plan",
          createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
        });
        return true;
      });
      if (created) return { planId: planRef.id };
    }
    throw new HttpsError("unavailable", "Could not issue a crew code. Try again.");
  }

  // The server-only invitation is retired atomically with its plan or crew code.
  // Freeze a separate, opt-in snapshot. Future edits must never appear on an old link.
  async function managePlanPreview(request) {
    const uid = requireUser(request);
    const { planId, action } = request.data ?? {};
    const planRef = planDocument(planId);
    requireValid(action === "publish" || action === "revoke", "Choose a preview action.");
    return db.runTransaction(async transaction => {
      const plan = await organizerPlan(transaction, planRef, uid);
      const inviteRef = db.collection("shareCodes").doc(plan.shareCode);
      const invite = (await transaction.get(inviteRef)).data();
      if (invite?.planId !== planId || invite.ownerId !== uid) {
        throw new HttpsError("failed-precondition", "Replace the crew code before sharing a preview.");
      }
      if (action === "revoke") {
        transaction.update(inviteRef, { previewKey: null, preview: null });
        return {};
      }
      if (plan.raceStatus === "FINISHED") {
        throw new HttpsError("failed-precondition", "This race has finished.");
      }
      const rows = await transaction.get(planRef.collection("spots").orderBy("orderIndex").limit(52));
      const stops = rows.docs.map(doc => doc.data())
        .filter(spot => spot.spotType === undefined || spot.spotType === "CHEER")
        .map(({ name, distanceKm }) => ({
          name, distanceKm,
          eta: plan.waveStartEpochMillis + Math.round(distanceKm * plan.targetPaceSecPerKm) * 1000,
        }));
      if (!stops.length || rows.size > 51) {
        throw new HttpsError("failed-precondition", "Use a plan with a viewing stop and at most 51 stops.");
      }
      const created = clock();
      const expires = created + 7 * 24 * 60 * 60 * 1000;
      const previewKey = randomBytes(24).toString("hex");
      const preview = {
        raceName: plan.raceName, start: plan.waveStartEpochMillis, useMiles: plan.useMiles,
        created, expires, stops,
      };
      transaction.update(inviteRef, { previewKey, preview });
      return { token: previewKey, expires };
    });
  }

  async function getPlanPreview(request) {
    const token = request.data?.token;
    const unavailable = new HttpsError("not-found", "This preview is unavailable.");
    if (typeof token !== "string" || !/^[a-f0-9]{48}$/.test(token)) throw unavailable;
    const matches = await db.collection("shareCodes").where("previewKey", "==", token).limit(1).get();
    const preview = matches.docs[0]?.data().preview;
    if (!preview || !(preview.expires > clock())) throw unavailable;
    // Never return the invite, document IDs, coordinates, notes, crew or runner fields.
    const { raceName, start, useMiles, created, expires, stops } = preview;
    return { raceName, start, useMiles, created, expires,
      stops: stops.map(({ name, distanceKm, eta }) => ({ name, distanceKm, eta })) };
  }

  async function joinCheerPlan(request) {
    const uid = requireUser(request);
    const code = request.data?.code;
    requireValid(typeof code === "string" && CODE_PATTERN.test(code), "Enter a valid 6-character crew code.");

    const attemptRef = db.collection("crewJoinLimits").doc(uid);
    const invitationRef = db.collection("shareCodes").doc(code);
    let profile;
    const result = await db.runTransaction(async (transaction) => {
      const previous = (await transaction.get(attemptRef)).data();
      const now = clock();
      const sameWindow = previous && now < previous.windowStart + JOIN_WINDOW_MS;
      const attempts = sameWindow ? previous.attempts : 0;
      if (attempts >= JOIN_ATTEMPTS_PER_WINDOW) {
        throw new HttpsError("resource-exhausted", "Too many join attempts. Try again in a few minutes.");
      }

      function rejectJoin(status, message, unknownCode = false) {
        const counter = {
          windowStart: sameWindow ? previous.windowStart : now,
          attempts: attempts + 1,
        };
        if (unknownCode) {
          counter.lastUnknownCodeAt = now;
          counter.unknownCodeAttempts = (previous?.unknownCodeAttempts ?? [])
            .filter((timestamp) => timestamp > now - JOIN_WINDOW_MS).concat(now);
        }
        transaction.set(attemptRef, counter, { merge: true });
        return { error: new HttpsError(status, message) };
      }

      const invitation = (await transaction.get(invitationRef)).data();
      if (typeof invitation?.planId !== "string" || !ID_PATTERN.test(invitation.planId)) {
        return rejectJoin("not-found", "No cheer plan found for that code.", true);
      }
      const planRef = db.collection("cheerPlans").doc(invitation.planId);
      const plan = (await transaction.get(planRef)).data();
      if (!plan || plan.shareCode !== code || plan.ownerId !== invitation.ownerId) {
        return rejectJoin("not-found", "No cheer plan found for that code.", true);
      }

      const alreadyMember = plan.memberUids.includes(uid);
      if (!alreadyMember && (await transaction.get(planRef.collection("removedCrew").doc(uid))).exists) {
        return rejectJoin("permission-denied", "You no longer have access to this cheer plan.");
      }
      if (!alreadyMember && (plan.raceStatus === "FINISHED" || plan.memberUids.length >= MAX_CREW_SIZE)) {
        return rejectJoin("failed-precondition", "This plan is no longer accepting new crew members.");
      }
      const crewRef = planRef.collection("crew").doc(uid);
      const crew = await transaction.get(crewRef);
      const displayName = crew.exists ? null : await (profile ??= googleDisplayName(uid));

      if (!alreadyMember) {
        transaction.update(planRef, {
          memberUids: [...plan.memberUids, uid],
          updatedAt: serverTimestamp(),
        });
      }
      if (!crew.exists) {
        transaction.create(crewRef, {
          displayName,
          role: uid === plan.ownerId ? "ORGANIZER" : "SUPPORTER",
          assignedSpotId: "",
          status: "PLANNING",
          statusNote: uid === plan.ownerId ? "Created cheer plan" : "Joined the cheer crew!",
          createdAt: serverTimestamp(),
          updatedAt: serverTimestamp(),
        });
      }
      return { planId: planRef.id };
    });
    // Surface denials after committing the failed-attempt counter.
    if (result.error) throw result.error;
    return result;
  }

  // Keep split-anchored starts locked to direct client writes. Corrections
  // change the clock only, preserving the original observations and race date.
  async function correctInferredStart(request) {
    const uid = requireUser(request);
    const { planId, expectedStart, correctedStart } = request.data ?? {};
    const planRef = planDocument(planId);
    const now = clock();
    requireValid(Number.isSafeInteger(expectedStart) && Number.isSafeInteger(correctedStart) &&
      inRange(correctedStart, Math.max(1, now - 43_200_000), now),
    "Choose a start within the last 12 hours.");
    return db.runTransaction(async transaction => {
      const plan = await organizerPlan(transaction, planRef, uid);
      if (plan.raceStatus !== "LIVE" || plan.startTimeSetBySplit !== true ||
          plan.waveStartEpochMillis !== expectedStart) {
        throw new HttpsError("failed-precondition", "The race clock changed. Reopen the plan and check the start.");
      }
      transaction.update(planRef, {
        waveStartEpochMillis: correctedStart, startTimeCorrected: true, updatedAt: serverTimestamp(),
      });
      return { correctedStart };
    });
  }

  async function rotateCrewCode(request) {
    const uid = requireUser(request);
    const planRef = planDocument(request.data?.planId);
    const invites = db.collection("shareCodes");
    const retiredCodes = planRef.collection("retiredInviteCodes");
    for (let attempt = 0; attempt < 5; attempt++) {
      const newCode = generateCode();
      const newInvite = invites.doc(newCode);
      const rotated = await db.runTransaction(async (transaction) => {
        const plan = await organizerPlan(transaction, planRef, uid);
        if (plan.raceStatus === "FINISHED") {
          throw new HttpsError("failed-precondition", "This race is finished.");
        }
        if (newCode === plan.shareCode || (await transaction.get(newInvite)).exists ||
            (await transaction.get(retiredCodes.doc(newCode))).exists) return false;

        const oldInvite = CODE_PATTERN.test(plan.shareCode ?? "") ? invites.doc(plan.shareCode) : null;
        const previous = oldInvite && (await transaction.get(oldInvite)).data();
        if (oldInvite) {
          if (previous?.planId === planRef.id) transaction.delete(oldInvite);
          transaction.set(retiredCodes.doc(oldInvite.id), {});
        }
        transaction.create(newInvite, {
          planId: planRef.id, ownerId: uid, raceName: plan.raceName, createdAt: serverTimestamp(),
        });
        transaction.update(planRef, { shareCode: newCode, updatedAt: serverTimestamp() });
        return true;
      });
      if (rotated) return {};
    }
    throw new HttpsError("unavailable", "Could not issue a new crew code. Try again.");
  }

  async function removeCrewMember(request) {
    const uid = requireUser(request);
    const planRef = planDocument(request.data?.planId);
    const memberUid = request.data?.memberUid;
    requireValid(typeof memberUid === "string" && ID_PATTERN.test(memberUid) && memberUid !== uid,
      "Choose a crew member to remove.");

    return db.runTransaction(async (transaction) => {
      const plan = await organizerPlan(transaction, planRef, uid);
      const removal = planRef.collection("removedCrew").doc(memberUid);
      if (!plan.memberUids.includes(memberUid)) {
        if ((await transaction.get(removal)).exists) return {};
        throw new HttpsError("failed-precondition", "This account is no longer a crew member.");
      }
      transaction.set(removal, { removedAt: serverTimestamp() });
      transaction.delete(planRef.collection("crew").doc(memberUid));
      transaction.update(planRef, {
        memberUids: plan.memberUids.filter((member) => member !== memberUid),
        updatedAt: serverTimestamp(),
      });
      return {};
    });
  }

  async function monitorCrewCodeGuessing() {
    const cutoff = clock() - JOIN_WINDOW_MS;
    const snapshot = await db.collection("crewJoinLimits").where("lastUnknownCodeAt", ">", cutoff)
      .limit(GUESS_MONITOR_MAX_ACCOUNTS).get();
    const accounts = snapshot.size;
    const failedAttempts = snapshot.docs.reduce((count, doc) =>
      count + doc.data().unknownCodeAttempts.filter((timestamp) => timestamp > cutoff).length, 0);
    if (accounts >= GUESS_MONITOR_MIN_ACCOUNTS && failedAttempts >= GUESS_MONITOR_MIN_ATTEMPTS) {
      logCrewCodeGuessing({
        accounts, failedAttempts, windowMinutes: JOIN_WINDOW_MS / 60000,
        sampleCapped: accounts === GUESS_MONITOR_MAX_ACCOUNTS,
      });
    }
  }

  async function logSplitCheckIn(request) {
    const uid = requireUser(request);
    const { planId, splitId, distanceKm, elapsedSeconds, note, observedAtEpochMillis, expectedAuthorUid } = request.data ?? {};
    if (expectedAuthorUid !== undefined && expectedAuthorUid !== uid) {
      throw new HttpsError("unauthenticated", "Sign in with the account that recorded this split.");
    }
    const receivedAt = Math.max(1, clock());
    requireValid(
      typeof planId === "string" && ID_PATTERN.test(planId) &&
      typeof splitId === "string" && ID_PATTERN.test(splitId) &&
      inRange(distanceKm, 0.1, 100) && Number.isInteger(elapsedSeconds) &&
      inRange(elapsedSeconds, 1, 43200) && isText(note, 0, 160) &&
      (observedAtEpochMillis === undefined ||
        (Number.isSafeInteger(observedAtEpochMillis) && inRange(observedAtEpochMillis, 1, receivedAt + 300_000))),
      "Check the split details and try again."
    );

    const planRef = db.collection("cheerPlans").doc(planId);
    const splitRef = planRef.collection("splits").doc(splitId);
    const receiptRef = planRef.collection("splitReceipts").doc(splitId);
    const observationTime = Math.min(observedAtEpochMillis ?? receivedAt, receivedAt);
    const estimatedStartMillis = Math.max(1, observationTime - elapsedSeconds * 1000);
    let profile;
    let attempts = 0;
    let outcome;
    const started = performance.now();
    try {
      const result = await db.runTransaction(async (transaction) => {
        attempts++;
        outcome = "created";
        const plan = (await transaction.get(planRef)).data();
        if (!plan?.memberUids.includes(uid)) {
          throw new HttpsError("permission-denied", "Only crew members can log splits.");
        }
        const [split, receiptDoc] = await transaction.getAll(splitRef, receiptRef);
        const previousSplit = split.data();
        if (previousSplit?.recordedByUid === uid) {
          outcome = "replay";
          return { startedRace: previousSplit.startedRace === true };
        }
        if (previousSplit) {
          throw new HttpsError("already-exists", "This split could not be saved. Try again.");
        }
        const receipt = receiptDoc.data();
        if (receipt) {
          if (receipt.recordedByUid === uid) {
            outcome = "removed";
            return { removed: true };
          }
          throw new HttpsError("already-exists", "This split could not be saved. Try again.");
        }
        if (plan.raceStatus === "FINISHED") {
          throw new HttpsError("failed-precondition", "This race is finished.");
        }

        const verifiedAuthorName = await (profile ??= googleDisplayName(uid));
        const startedRace = plan.raceStatus === "PLANNED";
        transaction.create(splitRef, {
          distanceKm, elapsedSeconds, note, recordedByUid: uid,
          ...(observedAtEpochMillis === undefined ? {} : { observedAtEpochMillis: observationTime }),
          recordedByName: verifiedAuthorName, verifiedAuthorName, startedRace, createdAt: serverTimestamp(),
        });
        // Keep retries from recreating a split after a crew member has removed it.
        transaction.create(receiptRef, { recordedByUid: uid });
        if (startedRace) {
          transaction.update(planRef, {
            raceStatus: "LIVE",
            waveStartEpochMillis: estimatedStartMillis,
            startTimeSetBySplit: true,
            updatedAt: serverTimestamp(),
          });
        }
        return { startedRace };
      });
      return result;
    } catch (error) {
      outcome = "failed";
      throw error;
    } finally {
      logPerformance({
        operation: "split", attempts, outcome, durationMs: Math.round(performance.now() - started),
      });
    }
  }

  async function deleteCheerPlan(request) {
    const uid = requireUser(request);
    const planId = request.data?.planId;
    requireValid(typeof planId === "string" && ID_PATTERN.test(planId), "Invalid plan ID.");
    return planDeletion.deletePlan(planId, uid);
  }

  return {
    managePlanPreview, getPlanPreview,
    createCheerPlan, joinCheerPlan, correctInferredStart, rotateCrewCode, removeCrewMember, monitorCrewCodeGuessing,
    logSplitCheckIn, deleteCheerPlan, cleanUpPlans: planDeletion.cleanUpPlans,
  };
}

module.exports = { createMilepostHandlers };
