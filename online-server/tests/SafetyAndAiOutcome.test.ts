import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { DuelRoomManager } from "../src/rooms/DuelRoomManager";
import {
  applySequentialDamage,
  createSimPilotState,
  effectiveDurabilityRatio,
} from "../src/simulation/DuelModels";

describe("Online server safety and AI outcome resolution", () => {
  it("guards applySequentialDamage and effectiveDurabilityRatio against non-finite values", () => {
    const pilot = createSimPilotState(
      {
        pilotId: "p1",
        callsign: "Alpha",
        heloClass: "SCOUT",
      },
      "PLAYER_1",
      -100,
      "STANDARDIZED"
    );
    const startTotal = pilot.shield + pilot.armor + pilot.health;

    for (const bad of [Number.NaN, Number.POSITIVE_INFINITY, Number.NEGATIVE_INFINITY, -25]) {
      const res = applySequentialDamage(pilot, bad);
      assert.equal(res.shieldAbsorbed, 0);
      assert.equal(res.armorAbsorbed, 0);
      assert.equal(res.healthDamage, 0);
      assert.equal(pilot.isAlive, true);
      assert.equal(Number.isFinite(pilot.shield), true);
      assert.equal(Number.isFinite(pilot.armor), true);
      assert.equal(Number.isFinite(pilot.health), true);
    }
    assert.equal(pilot.shield + pilot.armor + pilot.health, startTotal);

    pilot.shield = Number.NaN;
    assert.equal(effectiveDurabilityRatio(pilot), 0);
    applySequentialDamage(pilot, 10);
    assert.equal(Number.isFinite(pilot.shield), true);
    assert.equal(Number.isFinite(pilot.armor), true);
    assert.equal(Number.isFinite(pilot.health), true);
  });

  it("finalizes AI fallback forfeit and combat loss as LOSS (isDraw=false) with winnerSlot=PLAYER_2", () => {
    const mgr = new DuelRoomManager({
      readyCheckTimeoutMs: 15_000,
      countdownSec: 5,
      matchDurationSec: 180,
    });

    const roomForfeit = mgr.createRoom({
      matchId: "ai-forfeit-1",
      opponentType: "AI_FALLBACK",
      isAiOpponent: true,
      aiDifficulty: "VETERAN",
      createdAtMs: 500,
      player1: {
        uid: "u-human-1",
        displayName: "Pilot1",
        enqueuedAtMs: 100,
        loadout: { helicopterClass: "SCOUT", empire: "DRAGON", balanceMode: "STANDARDIZED" },
      },
      player2: null,
    });
    const finalizedForfeit = mgr.finalizeMatch(roomForfeit.matchId, null, "FORFEIT", 1000);
    assert.ok(finalizedForfeit?.outcome);
    assert.equal(finalizedForfeit.outcome.isDraw, false);
    assert.equal(finalizedForfeit.outcome.winnerUid, null);
    assert.equal(finalizedForfeit.outcome.winnerSlot, "PLAYER_2");
    assert.equal(finalizedForfeit.outcome.loserUid, "u-human-1");

    const roomCombat = mgr.createRoom({
      matchId: "ai-combat-1",
      opponentType: "AI_FALLBACK",
      isAiOpponent: true,
      aiDifficulty: "VETERAN",
      createdAtMs: 1500,
      player1: {
        uid: "u-human-2",
        displayName: "Pilot2",
        enqueuedAtMs: 1100,
        loadout: { helicopterClass: "SCOUT", empire: "ORC", balanceMode: "STANDARDIZED" },
      },
      player2: null,
    });
    const finalizedCombat = mgr.finalizeMatch(
      roomCombat.matchId,
      null,
      "OPPONENT_DESTROYED",
      2000,
      "PLAYER_2"
    );
    assert.ok(finalizedCombat?.outcome);
    assert.equal(finalizedCombat.outcome.isDraw, false);
    assert.equal(finalizedCombat.outcome.winnerUid, null);
    assert.equal(finalizedCombat.outcome.winnerSlot, "PLAYER_2");
    assert.equal(finalizedCombat.outcome.loserUid, "u-human-2");

    const roomDraw = mgr.createRoom({
      matchId: "ai-draw-1",
      opponentType: "AI_FALLBACK",
      isAiOpponent: true,
      aiDifficulty: "VETERAN",
      createdAtMs: 2500,
      player1: {
        uid: "u-human-3",
        displayName: "Pilot3",
        enqueuedAtMs: 2100,
        loadout: { helicopterClass: "SCOUT", empire: "ALIEN", balanceMode: "STANDARDIZED" },
      },
      player2: null,
    });
    const finalizedDraw = mgr.finalizeMatch(roomDraw.matchId, null, "TIE_DRAW", 3000, null);
    assert.ok(finalizedDraw?.outcome);
    assert.equal(finalizedDraw.outcome.isDraw, true);
    assert.equal(finalizedDraw.outcome.winnerSlot, null);
  });

  it("applies equal durability, 108u close countdown spawn, +50% speed multipliers, and wide horizontal bounds", async () => {
    const { DuelEngineSim } = await import("../src/simulation/DuelEngine");
    const { DUEL_MOVEMENT_TUNING, DEFAULT_DUEL_ENGINE_CONFIG } = await import("../src/simulation/DuelModels");

    assert.equal(DEFAULT_DUEL_ENGINE_CONFIG.startingDistance, 108);
    assert.equal(DEFAULT_DUEL_ENGINE_CONFIG.minX, -360);
    assert.equal(DEFAULT_DUEL_ENGINE_CONFIG.maxX, 360);
    assert.equal(DUEL_MOVEMENT_TUNING.SCOUT.speedMultiplier, 2.22);
    assert.equal(DUEL_MOVEMENT_TUNING.STEALTH.speedMultiplier, 2.13);
    assert.equal(DUEL_MOVEMENT_TUNING.ULTIMATE_WAR.speedMultiplier, 2.07);
    assert.equal(DUEL_MOVEMENT_TUNING.HEAVY_GUNSHIP.speedMultiplier, 1.95);

    const engine = new DuelEngineSim(
      { statBalanceMode: "HANGAR_SCALED", countdownSec: 5 },
      { pilotId: "p1", callsign: "YOU", heloClass: "SCOUT" },
      { pilotId: "p2", callsign: "AI", heloClass: "ULTIMATE_WAR" }
    );
    assert.equal(engine.player1.y, -54);
    assert.equal(engine.player2.y, 54);
    assert.equal(engine.player1.maxHealth, engine.player2.maxHealth);
    assert.equal(engine.player1.maxArmor, engine.player2.maxArmor);
    assert.equal(engine.player1.maxShield, engine.player2.maxShield);
    assert.equal(engine.player1.maxHealth, 325);
    assert.equal(engine.player1.maxArmor, 136);
    assert.equal(engine.player1.maxShield, 168);
  });
});
