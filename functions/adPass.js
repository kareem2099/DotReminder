/**
 * Pro Pass hours granted from AdMob rewarded ads.
 * Mirrors the app's limits; the Cloud Function is the sole writer using server time.
 * Pure JS (no Firebase imports) so it can be unit tested directly with `node --test`.
 */
const HOUR = 60 * 60 * 1000;
const DAY = 24 * HOUR;
const HOURS_PER_AD = 12;
const MAX_ADS_PER_DAY = 2; // Rolling 24-hour window so device clock/timezone changes cannot reset it
const MAX_BANKED_HOURS = 48; // Max 2 days banked at once
const KEEP_TRANSACTIONS = 30;

/**
 * @param {{untilMillis?: number, adTimes?: number[], transactions?: string[]}} state current entitlement doc values
 * @param {number} now server time in ms
 * @param {string} transactionId AdMob SSV transaction_id for idempotency on retried callbacks
 */
function grantProAdPass(state, now, transactionId) {
  const txn = typeof transactionId === "string" ? transactionId.trim() : "";
  if (!txn) return { granted: false, reason: "missing_transaction" };

  const transactions = Array.isArray(state.transactions) ? state.transactions : [];
  if (transactions.includes(txn)) return { granted: false, reason: "duplicate" };

  const recent = (Array.isArray(state.adTimes) ? state.adTimes : []).filter(
    (t) => typeof t === "number" && now - t >= 0 && now - t < DAY,
  );
  if (recent.length >= MAX_ADS_PER_DAY) {
    return { granted: false, reason: "daily_limit" };
  }

  const until = typeof state.untilMillis === "number" ? state.untilMillis : 0;
  const remaining = Math.max(0, until - now);
  const grantMillis = HOURS_PER_AD * HOUR;
  const maxBankMillis = MAX_BANKED_HOURS * HOUR;
  if (remaining + grantMillis > maxBankMillis) {
    return { granted: false, reason: "bank_full" };
  }

  const nextUntil = Math.min(Math.max(now, until) + grantMillis, now + maxBankMillis);
  return {
    granted: true,
    reason: "granted",
    untilMillis: nextUntil,
    adTimes: [...recent, now],
    transactions: [...transactions, txn].slice(-KEEP_TRANSACTIONS),
  };
}

module.exports = {
  grantProAdPass,
  HOUR,
  DAY,
  HOURS_PER_AD,
  MAX_ADS_PER_DAY,
  MAX_BANKED_HOURS,
  KEEP_TRANSACTIONS,
};
