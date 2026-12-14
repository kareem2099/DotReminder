const test = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const { splitSignedQuery, verifyWithKeys } = require("../ssv");

function makeSignedQuery(unsignedQuery, privateKey, keyId) {
  const decodedMessage = decodeURIComponent(unsignedQuery);
  const sig = crypto.sign("sha256", Buffer.from(decodedMessage, "utf8"), privateKey);
  return `${unsignedQuery}&signature=${sig.toString("base64url")}&key_id=${keyId}`;
}

test("verifies valid ECDSA-SHA256 AdMob SSV callback and rejects tampering", () => {
  const { publicKey, privateKey } = crypto.generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const pem = publicKey.export({ type: "spki", format: "pem" });
  const keys = new Map([["12345", pem]]);

  const unsigned = "ad_network=5450213213286189855&ad_unit=123&reward_amount=1&reward_item=pro&timestamp=1700000000&transaction_id=txn_abc&user_id=uid_1";
  const signed = makeSignedQuery(unsigned, privateKey, "12345");

  assert.equal(verifyWithKeys(signed, keys), true);

  // Tampered user_id must fail verification
  const tampered = signed.replace("user_id=uid_1", "user_id=uid_2");
  assert.equal(verifyWithKeys(tampered, keys), false);

  // Unknown key_id must fail verification
  const unknownKey = signed.replace("key_id=12345", "key_id=99999");
  assert.equal(verifyWithKeys(unknownKey, keys), false);
});

test("rejects malformed or unsigned query strings", () => {
  assert.equal(splitSignedQuery(""), null);
  assert.equal(splitSignedQuery("user_id=abc&transaction_id=123"), null);
  assert.equal(verifyWithKeys("user_id=abc&signature=bad", new Map()), false);
});
