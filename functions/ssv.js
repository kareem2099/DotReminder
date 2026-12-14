/**
 * AdMob Server-Side Verification (SSV):
 * AdMob calls our HTTPS endpoint after a rewarded ad completes, signing the query string
 * with an ECDSA key published by Google.
 * https://developers.google.com/admob/android/ssv
 */
const crypto = require("node:crypto");

const KEYS_URL = "https://www.gstatic.com/admob/reward/verifier-keys.json";
const KEY_CACHE_MS = 24 * 60 * 60 * 1000;

let cachedKeys = null;
let cachedAt = 0;

async function fetchKeys(force = false) {
  if (!force && cachedKeys && Date.now() - cachedAt < KEY_CACHE_MS) return cachedKeys;
  const res = await fetch(KEYS_URL);
  if (!res.ok) throw new Error(`AdMob verifier keys HTTP ${res.status}`);
  const body = await res.json();
  cachedKeys = new Map(body.keys.map((k) => [String(k.keyId), k.pem]));
  cachedAt = Date.now();
  return cachedKeys;
}

/**
 * Splits raw query string into the signed message and signature parameters.
 * Signed content is everything before "&signature=", percent-decoded (keeping "+" intact
 * just like Java URI.getQuery()).
 */
function splitSignedQuery(rawQuery) {
  if (typeof rawQuery !== "string" || !rawQuery) return null;
  const marker = rawQuery.indexOf("&signature=");
  if (marker < 0) return null;
  let message;
  try {
    message = decodeURIComponent(rawQuery.slice(0, marker));
  } catch {
    return null;
  }
  const params = new URLSearchParams(rawQuery.slice(marker + 1));
  const signature = params.get("signature");
  const keyId = params.get("key_id");
  if (!signature || !keyId) return null;
  return { message, signature, keyId };
}

/** True when `rawQuery` carries a valid ECDSA-SHA256 signature from `keys` (Map<keyId, pem>). */
function verifyWithKeys(rawQuery, keys) {
  const parts = splitSignedQuery(rawQuery);
  if (!parts) return false;
  const pem = keys.get(parts.keyId);
  if (!pem) return false;
  try {
    return crypto.verify(
      "sha256",
      Buffer.from(parts.message, "utf8"),
      pem,
      Buffer.from(parts.signature, "base64url"),
    );
  } catch {
    return false;
  }
}

async function verifyCallback(rawQuery) {
  const parts = splitSignedQuery(rawQuery);
  if (!parts) return false;
  let keys = await fetchKeys();
  // Google rotates keys periodically; refetch once on an unrecognized key_id.
  if (!keys.has(parts.keyId)) keys = await fetchKeys(true);
  return verifyWithKeys(rawQuery, keys);
}

module.exports = { verifyCallback, verifyWithKeys, splitSignedQuery };
