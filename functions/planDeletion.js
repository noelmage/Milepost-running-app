const RETENTION_MS = 30 * 24 * 60 * 60 * 1000;
const PAGE_SIZE = 50;

function createPlanDeletion({ db, HttpsError, clock, logCleanupFailure, logPerformance }) {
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
      transaction.set(retiredIds.doc(planRef.id), { pending: true, pendingSince: clock() });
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

  async function sweep(query, stats, action) {
    let page = await query.limit(PAGE_SIZE).get();
    while (!page.empty) {
      for (const doc of page.docs) {
        try {
          if (await action(doc)) stats.completed++;
        } catch (error) {
          stats.failed++;
          logCleanupFailure(error);
        }
      }
      if (page.size < PAGE_SIZE) break;
      page = await query.startAfter(page.docs[page.size - 1]).limit(PAGE_SIZE).get();
    }
  }

  async function cleanUpPlans() {
    const started = performance.now();
    const now = clock();
    const cutoff = now - RETENTION_MS;
    const stats = { operation: "cleanup", completed: 0, failed: 0, oldestPendingMs: 0 };
    try {
      await sweep(retiredIds.where("pending", "==", true), stats, async (marker) => {
        const since = marker.data().pendingSince;
        if (Number.isSafeInteger(since)) {
          stats.oldestPendingMs = Math.max(stats.oldestPendingMs, now - since);
        }
        await purgePlan(plans.doc(marker.ref.id));
        return true;
      });
      await sweep(plans.where("raceDateEpochMillis", "<=", cutoff), stats, async ({ ref }) => {
        if (!await retirePlan(ref, { cutoff })) return false;
        await purgePlan(ref);
        return true;
      });
      if (stats.failed > 0) throw new Error("Some plan deletions are still pending.");
    } finally {
      logPerformance({ ...stats, durationMs: Math.round(performance.now() - started) });
    }
  }

  return { deletePlan, cleanUpPlans };
}

module.exports = { createPlanDeletion };
