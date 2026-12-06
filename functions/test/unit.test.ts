import assert from "node:assert/strict";
import * as crypto from "node:crypto";
import { test } from "node:test";
import * as cloudFunctions from "../src/index";
import {
  AD_CONTINUE_WINDOW_MS,
  MAX_DAILY_REWARDED_CONTINUES,
  calculateEndlessWaveCredits,
  calculateEndlessWaveScore,
  parseValidEmpire,
} from "../src/catalog";
import { redactPii } from "../src/db";
import { buildDefaultHangarState, normalizeHangarDoc, resolveEffectiveQuota } from "../src/hangar";
import { evaluateLegacyHangarMigration } from "../src/migration";
import { extractAdMobSignedContentAndParams, verifyAdMobEcdsaSignature } from "../src/ssv";

test("index.ts exports all 15 Gen2 Cloud Functions in us-central1", () => {
  const expectedExports = [
    "getHangarState",
    "unlockHelicopter",
    "upgradeHelicopterComponent",
    "equipLoadout",
    "dryRunLegacyHangarMigration",
    "migrateLegacyHangar",
    "prepareRewardedSession",
    "claimRewardedOutcome",
    "admobSsvWebhook",
    "startSortieSession",
    "claimBarracksDestruction",
    "claimHeadquartersVictory",
    "updateCallsign",
    "startEndlessSession",
    "claimEndlessWaveCompletion",
  ] as const;

  for (const name of expectedExports) {
    const fn = (cloudFunctions as Record<string, { __endpoint?: { platform?: string; region?: string[]; httpsTrigger?: { invoker?: string[] } } }>)[name];
    assert.ok(fn, `Expected export ${name} to exist`);
    assert.equal(fn.__endpoint?.platform, "gcfv2", `${name} must use Gen 2 (gcfv2)`);
    assert.ok(fn.__endpoint?.region?.includes("us-central1"), `${name} must target us-central1`);
  }

  const webhook = (cloudFunctions.admobSsvWebhook as unknown as {
    __endpoint?: { httpsTrigger?: { invoker?: string[] } };
  }).__endpoint;
  assert.ok(webhook?.httpsTrigger?.invoker?.includes("public"), "admobSsvWebhook must allow public invoker");
});

test("AdMob SSV signed payload extraction and ECDSA SHA-256 verification", () => {
  const { publicKey, privateKey } = crypto.generateKeyPairSync("ec", { namedCurve: "P-256" });
  const publicPem = publicKey.export({ type: "spki", format: "pem" }).toString();

  const unsignedQuery =
    "ad_network=5450213213286189855&ad_unit=9371034967&custom_data=ssv_test_nonce_1234&reward_amount=1000&transaction_id=tx_unit_001&user_id=uid_1";
  const signer = crypto.createSign("SHA256");
  signer.update(unsignedQuery, "utf8");
  signer.end();
  const sig = signer.sign(privateKey).toString("base64url");

  const fullQuery = `?${unsignedQuery}&signature=${sig}&key_id=42`;
  const parsed = extractAdMobSignedContentAndParams(fullQuery);
  assert.ok(parsed, "Should parse signed query");
  assert.equal(parsed.signedContent, unsignedQuery);
  assert.equal(parsed.params.get("custom_data"), "ssv_test_nonce_1234");

  assert.equal(verifyAdMobEcdsaSignature(parsed.signedContent, sig, publicPem), true);
  assert.equal(verifyAdMobEcdsaSignature(`${parsed.signedContent}&tampered=1`, sig, publicPem), false);
  assert.equal(extractAdMobSignedContentAndParams("ad_unit=123&key_id=42"), null);
});

test("Hangar normalization and 24h rewarded continue quota reset", () => {
  const normalized = normalizeHangarDoc("pilot_1", {
    selectedHelicopterClass: "HEAVY_GUNSHIP",
    unlockedHelicopters: ["helo_scout"],
    adContinueUsedToday: 99,
  });
  // Locked airframe cannot remain selected
  assert.equal(normalized.selectedHelicopterClass, "SCOUT");
  assert.equal(normalized.adContinueUsedToday, MAX_DAILY_REWARDED_CONTINUES);

  const now = 1_700_000_000_000;
  const base = {
    ...buildDefaultHangarState("pilot_1"),
    adContinueWindowStartMs: now - (AD_CONTINUE_WINDOW_MS + 1000),
    adContinueUsedToday: MAX_DAILY_REWARDED_CONTINUES,
  };
  const resetQuota = resolveEffectiveQuota(base, now);
  assert.equal(resetQuota.usedToday, 0);
  assert.equal(resetQuota.remaining, MAX_DAILY_REWARDED_CONTINUES);
  assert.equal(resetQuota.windowStartMs, 0);
});

test("Legacy migration evaluation preserves owned inventory cleanly and flags conflicts", () => {
  const clean = evaluateLegacyHangarMigration("pilot_clean", 20000, null, {
    creditsSpent: 8000,
    selectedHelicopterClass: "HEAVY_GUNSHIP",
    unlockedHelicopters: ["helo_scout", "helo_heavy"],
  });
  assert.equal(clean.action, "CLEAN_MIGRATE");
  assert.equal(clean.conflictsDetected, false);
  assert.equal(clean.proposedAvailableCredits, 12000);

  const conflict = evaluateLegacyHangarMigration("pilot_conflict", 10000, null, {
    creditsSpent: 1000,
    selectedHelicopterClass: "ULTIMATE_WAR",
    unlockedHelicopters: ["helo_scout", "helo_ultimate"],
  });
  assert.equal(conflict.action, "QUARANTINED_PRESERVED");
  assert.equal(conflict.conflictsDetected, true);
  assert.ok(conflict.preservedUnlockedHelicopters.includes("helo_ultimate"));
});

test("Endless wave rewards, empire validation, and PII redaction", () => {
  assert.equal(parseValidEmpire(" dragon "), "DRAGON");
  assert.equal(parseValidEmpire("INVALID"), null);
  assert.ok(calculateEndlessWaveCredits(2) > calculateEndlessWaveCredits(1));
  assert.ok(calculateEndlessWaveScore(3, 10) > calculateEndlessWaveScore(2, 10));

  const redacted = redactPii("Error for pilot@example.com at users/uid_12345 token eyJhbGciOi.eyJzdWIiOi.sig123");
  assert.equal(redacted.includes("pilot@example.com"), false);
  assert.equal(redacted.includes("uid_12345"), false);
  assert.equal(redacted.includes("sig123"), false);
});
