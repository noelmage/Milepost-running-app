const RETENTION_MS = 30 * 24 * 60 * 60 * 1000;
const PAGE_SIZE = 50;

function createPlanDeletion({ db, HttpsError, clock, logCleanupFailure }) {
  const plans = db.collection("cheerPlans");
  const retiredIds = db.collection("retiredPlanIds");
  const invites = db.collection("shareCodes");

  async function retirePlan(planRef, { ownerId, cutoff }) {
    return db.runTransaction(async (transaction) => {
      const plan = (await transaction.get(planRef)).data();
      if (ownerId !== undefined && plan?.ownerId !== ownerId) {
        throw new HttpsError("not-found", "This cheer plan is no longer available.");
      }
      if (!plan) return false;
      if (cutoff !== undefined &&
          (!Number.isSafeInteger(plan.raceDateEpochMillis) ||
            plan.raceDateEpochMillis <= 0 || plan.raceDateEpochMillis > cutoff)) {
        return false;
      }

      const codeRef = /^[A-Z0-9]{6}$/.test(plan.shareCode ?? "") ? invites.doc(plan.shareCode) : null;
      const code = codeRef && (await transaction.get(codeRef)).data();
      if (code?.planId === planRef.id) transaction.delete(codeRef);
      transaction.set(retiredIds.doc(planRef.id), { pending: true });
      transaction.delete(planRef);
      return true;
    });
  }

  async function purgePlan(planRef) {
    await db.recursiveDelete(planRef);
    // Remove legacy invitation aliases without deleting codes that have since been reassigned.
    const aliases = invites.where("planId", "==", planRef.id).limit(PAGE_SIZE);
    while (true) {
      const page = await aliases.get();
      if (page.empty) break;
      const batch = db.batch();
      for (const doc of page.docs) {
        batch.delete(doc.ref, { lastUpdateTime: doc.updateTime });
      }
      await batch.commit();
    }
    await retiredIds.doc(planRef.id).set({ pending: false });
  }

  async function deletePlan(planId, ownerId) {
    const planRef = plans.doc(planId);
    if (!await retirePlan(planRef, { ownerId })) return {};
    try {
      await purgePlan(planRef);
    } catch (error) {
      logCleanupFailure(error);
      // The plan is inaccessible and the scheduled cleanup will retry.
    }
    return {};
  }

  async function sweep(query, action) {
    let failures = 0;
    let page = await query.limit(PAGE_SIZE).get();
    while (!page.empty) {
      for (const doc of page.docs) {
        try {
          await action(doc.ref);
        } catch (error) {
          failures++;
          logCleanupFailure(error);
        }
      }
      if (page.size < PAGE_SIZE) break;
      page = await query.startAfter(page.docs[page.size - 1]).limit(PAGE_SIZE).get();
    }
    return failures;
  }

  async function cleanUpPlans() {
    const cutoff = clock() - RETENTION_MS;
    const pendingFailures = await sweep(retiredIds.where("pending", "==", true),
      (marker) => purgePlan(plans.doc(marker.id)));
    const expiryFailures = await sweep(plans.where("raceDateEpochMillis", "<=", cutoff), async (planRef) => {
      if (await retirePlan(planRef, { cutoff })) await purgePlan(planRef);
    });
    if (pendingFailures + expiryFailures > 0) {
      throw new Error("Some plan deletions are still pending.");
    }
  }

  return { deletePlan, cleanUpPlans };
}

module.exports = { createPlanDeletion };
