"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.AuthoritativeCombatSimulation = void 0;
exports.createAuthoritativeCombatSimulation = createAuthoritativeCombatSimulation;
const DuelAiController_1 = require("./DuelAiController");
const DuelEngine_1 = require("./DuelEngine");
function round2(n) {
    return Math.round(n * 100) / 100;
}
function round3(n) {
    return Math.round(n * 1000) / 1000;
}
function createLatch() {
    return {
        moveX: 0,
        moveY: 0,
        isFiringMg: false,
        fireRocketsQueued: false,
        fireMissileQueued: false,
        activateFlareQueued: false,
        lastAckSequence: -1,
    };
}
/**
 * Adapts the deterministic 60 Hz DuelEngineSim (+ optional DuelAiControllerSim for AI_FALLBACK)
 * to the WebSocketGateway's ICombatSimulation interface.
 *
 * Security invariants:
 * - One-shot weapon triggers (rocket, missile, flare) are consumed once per simulation step,
 *   preventing duplicate launches from repeated/replayed packets.
 * - Sequence numbers are monotonically checked; stale/duplicate sequences are ignored.
 * - Overdrive remains disabled in online/AI fallback parity matches.
 */
class AuthoritativeCombatSimulation {
    isAuthoritativeCombatImplemented = true;
    engine;
    aiController;
    p1Latch = createLatch();
    p2Latch = createLatch();
    stepAccumulatorSec = 0;
    constructor(config) {
        this.engine = new DuelEngine_1.DuelEngineSim({
            endlessArena: config.endlessArena,
            enforceAiStandoff: config.enforceAiStandoff,
            aiMinSeparationDistance: config.aiMinSeparationDistance,
            countdownSec: 0, // Room manager owns the synchronized pre-match countdown broadcast
            matchDurationSec: config.matchDurationSec,
            statBalanceMode: config.player1Loadout.balanceMode,
            empire: config.player1Loadout.empire,
        }, {
            pilotId: config.player1Uid,
            callsign: config.player1DisplayName,
            heloClass: config.player1Loadout.helicopterClass,
        }, {
            pilotId: config.player2Uid ?? "AI_OPPONENT",
            callsign: config.player2DisplayName,
            heloClass: config.player2Loadout.helicopterClass,
        });
        // Explicitly create AI controller ONLY for AI_FALLBACK matches.
        this.aiController = config.isAiOpponent
            ? new DuelAiController_1.DuelAiControllerSim(config.aiDifficulty ?? "VETERAN", "PLAYER_2", config.aiMinSeparationDistance)
            : null;
        // Wait in ACTIVE-ready paused state until room countdown finishes and startMatchNow() is called.
        this.engine.startMatchNow();
    }
    startMatchNow() {
        this.engine.startMatchNow();
    }
    applyPlayerInput(slot, sequence, input) {
        // Never accept human input packets targeting an AI-controlled slot.
        if (slot === "PLAYER_2" && this.aiController !== null)
            return;
        const latch = slot === "PLAYER_1" ? this.p1Latch : this.p2Latch;
        if (sequence <= latch.lastAckSequence)
            return;
        latch.lastAckSequence = sequence;
        latch.moveX = input.moveX;
        latch.moveY = input.moveY;
        latch.isFiringMg = input.firePrimary;
        if (input.fireRocket)
            latch.fireRocketsQueued = true;
        if (input.fireMissile)
            latch.fireMissileQueued = true;
        if (input.deployFlare)
            latch.activateFlareQueued = true;
    }
    step(dtSec) {
        if (!Number.isFinite(dtSec) || dtSec <= 0)
            return;
        if (this.engine.status === "FINISHED")
            return;
        this.stepAccumulatorSec += Math.min(dtSec, DuelEngine_1.DuelEngineSim.MAX_FRAME_DELTA_SEC);
        let substeps = 0;
        while (this.stepAccumulatorSec + DuelEngine_1.DuelEngineSim.FIXED_DT_EPSILON >= DuelEngine_1.DuelEngineSim.FIXED_DT &&
            substeps < DuelEngine_1.DuelEngineSim.MAX_SUBSTEPS_PER_UPDATE) {
            this.stepAccumulatorSec = Math.max(0, this.stepAccumulatorSec - DuelEngine_1.DuelEngineSim.FIXED_DT);
            const p1Input = {
                moveX: this.p1Latch.moveX,
                moveY: this.p1Latch.moveY,
                isFiringMg: this.p1Latch.isFiringMg,
                fireMgTap: false,
                fireRockets: this.p1Latch.fireRocketsQueued,
                fireMissile: this.p1Latch.fireMissileQueued,
                activateFlare: this.p1Latch.activateFlareQueued,
                activateOverdrive: false,
            };
            this.p1Latch.fireRocketsQueued = false;
            this.p1Latch.fireMissileQueued = false;
            this.p1Latch.activateFlareQueued = false;
            let p2Input;
            if (this.aiController) {
                p2Input = this.aiController.computeInput(this.engine, this.engine.config, DuelEngine_1.DuelEngineSim.FIXED_DT);
            }
            else {
                p2Input = {
                    moveX: this.p2Latch.moveX,
                    moveY: this.p2Latch.moveY,
                    isFiringMg: this.p2Latch.isFiringMg,
                    fireMgTap: false,
                    fireRockets: this.p2Latch.fireRocketsQueued,
                    fireMissile: this.p2Latch.fireMissileQueued,
                    activateFlare: this.p2Latch.activateFlareQueued,
                    activateOverdrive: false,
                };
                this.p2Latch.fireRocketsQueued = false;
                this.p2Latch.fireMissileQueued = false;
                this.p2Latch.activateFlareQueued = false;
            }
            this.engine.stepFixed(p1Input, p2Input);
            substeps += 1;
            if (this.engine.status !== "ACTIVE" && this.engine.status !== "COUNTDOWN") {
                break;
            }
        }
    }
    forceOutcome(winnerSlot, reason) {
        this.engine.forceOutcome(winnerSlot, reason);
    }
    getSnapshot() {
        const p1 = this.engine.player1;
        const p2 = this.engine.player2;
        const projectiles = new Array(this.engine.projectiles.length);
        for (let i = 0; i < this.engine.projectiles.length; i += 1) {
            const proj = this.engine.projectiles[i];
            let targetSlot = null;
            if (proj.targetId === p1.pilotId)
                targetSlot = "PLAYER_1";
            else if (proj.targetId === p2.pilotId)
                targetSlot = "PLAYER_2";
            projectiles[i] = {
                id: proj.id,
                ownerSlot: proj.ownerSlot,
                kind: proj.kind,
                x: round2(proj.x),
                y: round2(proj.y),
                z: round2(proj.z),
                vx: round2(proj.vx),
                vy: round2(proj.vy),
                vz: round2(proj.vz),
                targetSlot,
            };
        }
        const out = this.engine.outcome;
        const outcome = out.type === "NONE"
            ? { decided: false }
            : out.type === "DRAW"
                ? { decided: true, winnerSlot: null, isDraw: true, reason: out.reason }
                : { decided: true, winnerSlot: out.winnerSlot, isDraw: false, reason: out.reason };
        return {
            tick: this.engine.fixedStepCount,
            status: this.engine.status,
            remainingTimeSec: round2(this.engine.matchTimeRemainingSec),
            simulationAuthoritative: true,
            player1: this.toPilotSnapshot(p1, p2.pilotId, false, this.p1Latch.lastAckSequence),
            player2: this.toPilotSnapshot(p2, p1.pilotId, this.aiController !== null, this.p2Latch.lastAckSequence),
            projectiles,
            outcome,
        };
    }
    toPilotSnapshot(p, opponentId, isAi, lastAckSequence) {
        return {
            slot: p.slot,
            x: round2(p.x),
            y: round2(p.y),
            z: round2(p.z),
            vx: round2(p.vx),
            vy: round2(p.vy),
            headingAngle: round3(p.headingAngle),
            rollAngle: round3(p.rollAngle),
            pitchAngle: round3(p.pitchAngle),
            hp: round2(p.health),
            maxHp: round2(p.maxHealth),
            armor: round2(p.armor),
            maxArmor: round2(p.maxArmor),
            shield: round2(p.shield),
            maxShield: round2(p.maxShield),
            alive: p.isAlive,
            isAi,
            rocketAmmo: p.rocketAmmo,
            missileAmmo: p.missileAmmo,
            rocketCd: round2(p.rocketCooldown),
            missileCd: round2(p.missileCooldown),
            flareCd: round2(p.flareCooldown),
            flareActive: p.flareActiveTimer > 0,
            flareTimer: round2(p.flareActiveTimer),
            nextMissileLeft: p.nextMissilePodLeft,
            lockProgress: round2(p.lockProgress),
            lockedTargetSlot: p.lockedTargetId === opponentId ? (p.slot === "PLAYER_1" ? "PLAYER_2" : "PLAYER_1") : null,
            lastAckSequence,
        };
    }
}
exports.AuthoritativeCombatSimulation = AuthoritativeCombatSimulation;
function createAuthoritativeCombatSimulation(config) {
    return new AuthoritativeCombatSimulation(config);
}
