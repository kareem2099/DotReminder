const test = require("node:test");
const assert = require("node:assert/strict");
const {
  grantProAdPass,
  HOUR,
  DAY,
  HOURS_PER_AD,
  MAX_ADS_PER_DAY,
  MAX_BANKED_HOURS,
} = require("../adPass");

test("first rewarded ad grants exactly 12 hours of Pro", () => {
  const now = 1_800_000_000_000;
  const res = grantProAdPass({}, now, "txn-1");
  assert.equal(res.granted, true);
  assert.equal(res.untilMillis, now + HOURS_PER_AD * HOUR);
  assert.deepEqual(res.adTimes, [now]);
  assert.deepEqual(res.transactions, ["txn-1"]);
});

test("second rewarded ad stacks to 24 hours and hits daily limit on third", () => {
  const t0 = 1_800_000_000_000;
  const first = grantProAdPass({}, t0, "txn-1");
  const second = grantProAdPass(first, t0 + 10_000, "txn-2");
  assert.equal(second.granted, true);
  assert.equal(second.untilMillis, t0 + 2 * HOURS_PER_AD * HOUR);
  assert.equal(second.adTimes.length, MAX_ADS_PER_DAY);

  const third = grantProAdPass(second, t0 + 20_000, "txn-3");
  assert.equal(third.granted, false);
  assert.equal(third.reason, "daily_limit");
});

test("rolling 24h window allows new ads once oldest expires and enforces 48h bank cap", () => {
  const t0 = 1_800_000_000_000;
  // Already banked 40h from prior ads outside the current rolling 24h window -> +12h would exceed 48h
  const nearFull = grantProAdPass(
    { untilMillis: t0 + (MAX_BANKED_HOURS - 8) * HOUR, adTimes: [t0 - DAY - 1000] },
    t0,
    "txn-cap",
  );
  assert.equal(nearFull.granted, false);
  assert.equal(nearFull.reason, "bank_full");

  // Exactly 36h remaining -> +12h fits cleanly at 48h cap
  const exactFit = grantProAdPass(
    { untilMillis: t0 + (MAX_BANKED_HOURS - HOURS_PER_AD) * HOUR, adTimes: [t0 - DAY - 1000] },
    t0,
    "txn-fit",
  );
  assert.equal(exactFit.granted, true);
  assert.equal(exactFit.untilMillis, t0 + MAX_BANKED_HOURS * HOUR);
});

test("duplicate transaction_id is rejected idempotently", () => {
  const now = 1_800_000_000_000;
  const first = grantProAdPass({}, now, "txn-dup");
  const retry = grantProAdPass(first, now + 5_000, "txn-dup");
  assert.equal(retry.granted, false);
  assert.equal(retry.reason, "duplicate");
});
