const { onRequest } = require("firebase-functions/v2/https");
const logger = require("firebase-functions/logger");
const { initializeApp } = require("firebase-admin/app");
const { getFirestore, Timestamp } = require("firebase-admin/firestore");
const { verifyCallback } = require("./ssv");
const { grantProAdPass } = require("./adPass");

initializeApp();
const db = getFirestore();

/**
 * AdMob rewarded-ad SSV callback for DotReminder.
 *
 * Setup in AdMob Console (Rewarded Ad Unit -> Server-side verification):
 *   Callback URL: https://us-central1-remindme-56f27.cloudfunctions.net/admobReward
 *
 * The Android app attaches the signed-in Firebase UID via ServerSideVerificationOptions.setUserId(uid).
 * Only this Cloud Function (Admin SDK) can write `users/{uid}/entitlements/pro_ad_pass`;
 * Firestore security rules forbid all client writes.
 */
exports.admobReward = onRequest(
  { region: "us-central1", invoker: "public", maxInstances: 5 },
  async (req, res) => {
    const rawQuery = req.originalUrl.includes("?")
      ? req.originalUrl.slice(req.originalUrl.indexOf("?") + 1)
      : "";
    const uid = typeof req.query.user_id === "string" ? req.query.user_id.trim() : "";
    const transactionId =
      typeof req.query.transaction_id === "string" ? req.query.transaction_id.trim() : "";

    const verified = await verifyCallback(rawQuery).catch((err) => {
      logger.error("AdMob SSV key fetch failed", err);
      return null;
    });
    if (verified === null) {
      // Transient failure reaching Google's verifier keys: ask AdMob to retry.
      res.status(503).send("try again");
      return;
    }
    if (!verified) {
      logger.warn("AdMob SSV signature rejected", {
        keyId: req.query.key_id || null,
        params: Object.keys(req.query || {}),
      });
      res.status(rawQuery ? 403 : 400).send("invalid signature");
      return;
    }

    // AdMob's "Verify URL" test button sends a valid signed probe without user_id/transaction_id.
    if (!uid || !transactionId) {
      res.status(200).send("ok");
      return;
    }

    const userRef = db.collection("users").doc(uid);
    const entitlementRef = userRef.collection("entitlements").doc("pro_ad_pass");

    const result = await db.runTransaction(async (tx) => {
      const userSnap = await tx.get(userRef);
      if (!userSnap.exists) return { granted: false, reason: "no_user" };

      const entSnap = await tx.get(entitlementRef);
      const data = entSnap.exists ? entSnap.data() : {};
      const now = Date.now();
      const grant = grantProAdPass(
        {
          untilMillis: data.proUntil?.toMillis?.() ?? 0,
          adTimes: (data.proAdTimes || [])
            .map((t) => t?.toMillis?.())
            .filter((t) => typeof t === "number"),
          transactions: Array.isArray(data.proAdTxns) ? data.proAdTxns : [],
        },
        now,
        transactionId,
      );

      if (grant.granted) {
        tx.set(
          entitlementRef,
          {
            proUntil: Timestamp.fromMillis(grant.untilMillis),
            proAdTimes: grant.adTimes.map((t) => Timestamp.fromMillis(t)),
            proAdTxns: grant.transactions,
            updatedAt: Timestamp.fromMillis(now),
          },
          { merge: true },
        );
      }
      return grant;
    });

    logger.info("admob_reward_processed", {
      uid,
      transactionId,
      granted: result.granted,
      reason: result.reason,
    });
    // Return 200 for authentic callbacks so AdMob doesn't retry cap/duplicate rejections.
    res.status(200).send(result.granted ? "granted" : result.reason);
  },
);
