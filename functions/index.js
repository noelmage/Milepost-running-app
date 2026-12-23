const { Firestore, FieldValue } = require("@google-cloud/firestore");
const { initializeApp } = require("firebase-admin/app");
const { getAuth } = require("firebase-admin/auth");
const logger = require("firebase-functions/logger");
const { onCall, HttpsError } = require("firebase-functions/v2/https");
const { onSchedule } = require("firebase-functions/v2/scheduler");
const { createMilepostHandlers } = require("./milepost");

initializeApp();
const db = new Firestore({
  databaseId: "ai-studio-android-milepost-f3a84594-71cd-43b4-95f3-092634c2afd8",
});
const handlers = createMilepostHandlers({
  db,
  getUser: (uid) => getAuth().getUser(uid),
  serverTimestamp: () => FieldValue.serverTimestamp(),
  HttpsError,
  logPerformance: (metrics) => logger.info("Milepost timing", metrics),
  logCrewCodeGuessing: (summary) => logger.warn("Possible distributed crew code guessing", summary),
  logCleanupFailure: (error) => logger.error("Milepost plan cleanup will retry", {
    code: Number.isInteger(error?.code) ? error.code : "UNKNOWN",
  }),
});

function milepostCallable(handler, options = {}) {
  return onCall(options, async (request) => {
    try {
      return await handler(request);
    } catch (error) {
      if (error instanceof HttpsError) throw error;

      const code = error?.code;
      logger.error("Milepost operation failed", {
        operation: handler.name,
        code: Number.isInteger(code) ? code : "UNKNOWN",
      });
      throw new HttpsError("internal", "Milepost could not complete the request. Try again.");
    }
  });
}

exports.createCheerPlan = milepostCallable(handlers.createCheerPlan);
exports.managePlanPreview = milepostCallable(handlers.managePlanPreview);
exports.getPlanPreview = milepostCallable(handlers.getPlanPreview, { maxInstances: 5 });
exports.joinCheerPlan = milepostCallable(handlers.joinCheerPlan);
exports.correctInferredStart = milepostCallable(handlers.correctInferredStart);
exports.rotateCrewCode = milepostCallable(handlers.rotateCrewCode);
exports.removeCrewMember = milepostCallable(handlers.removeCrewMember);
exports.logSplitCheckIn = milepostCallable(handlers.logSplitCheckIn);
exports.deleteCheerPlan = milepostCallable(handlers.deleteCheerPlan);
exports.cleanUpPlans = onSchedule({
  schedule: "every day 03:00",
  timeZone: "Etc/UTC",
  timeoutSeconds: 540,
  retryCount: 3,
}, handlers.cleanUpPlans);
exports.monitorCrewCodeGuessing = onSchedule({
  schedule: "*/5 * * * *",
  timeZone: "Etc/UTC",
}, handlers.monitorCrewCodeGuessing);
