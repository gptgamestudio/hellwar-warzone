"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.DuelAiControllerSim = exports.AI_DIFFICULTY_PROFILES = void 0;
const DuelEngine_1 = require("./DuelEngine");
const DuelModels_1 = require("./DuelModels");
/** Exact difficulty profiles mirrored from Kotlin DuelAiController.kt. */
exports.AI_DIFFICULTY_PROFILES = Object.freeze({
    ROOKIE: Object.freeze({
        decisionIntervalSec: 0.24,
        aimToleranceX: 6.2,
        leadPredictionFactor: 0.35,
        evasionWeight: 0.32,
        flareReactionRadius: 18,
        flareMinEtaSec: 0.25,
        rocketWindowX: 9.5,
        minMissileLockProgress: 0.95,
    }),
    TACTICAL: Object.freeze({
        decisionIntervalSec: 0.14,
        aimToleranceX: 7.4,
        leadPredictionFactor: 0.68,
        evasionWeight: 0.48,
        flareReactionRadius: 19,
        flareMinEtaSec: 0.32,
        rocketWindowX: 11.5,
        minMissileLockProgress: 0.85,
    }),
    VETERAN: Object.freeze({
        decisionIntervalSec: 0.08,
        aimToleranceX: 8.4,
        leadPredictionFactor: 0.9,
        evasionWeight: 0.65,
        flareReactionRadius: 20,
        flareMinEtaSec: 0.38,
        rocketWindowX: 13.0,
        minMissileLockProgress: 0.72,
    }),
    ACE: Object.freeze({
        decisionIntervalSec: 0.03,
        aimToleranceX: 9.2,
        leadPredictionFactor: 1.0,
        evasionWeight: 0.82,
        flareReactionRadius: 21,
        flareMinEtaSec: 0.42,
        rocketWindowX: 14.5,
        minMissileLockProgress: 0.62,
    }),
});
const TWO_PI = Math.PI * 2;
const PREFERRED_RANGE_CLEARANCE = 6;
const SEPARATION_SOFT_BUFFER_UNITS = 6;
const BRAKING_LEAD_SEC = 0.25;
const MAX_BRAKING_LEAD_UNITS = 14;
const WALL_ESCAPE_MARGIN = 22;
function preferredRangeForClass(heloClass) {
    switch (heloClass) {
        case "SCOUT":
            return 40;
        case "HEAVY_GUNSHIP":
            return 32;
        case "STEALTH":
            return 56;
        case "ULTIMATE_WAR":
            return 44;
    }
}
function strafeFlipIntervalForClass(heloClass) {
    switch (heloClass) {
        case "SCOUT":
            return 1.15;
        case "STEALTH":
            return 1.45;
        case "ULTIMATE_WAR":
            return 1.35;
        case "HEAVY_GUNSHIP":
            return 1.75;
    }
}
/**
 * TypeScript port of Android Kotlin DuelAiController.kt for AI_FALLBACK matches ONLY.
 * Never used for real Human-vs-Human opponents.
 */
class DuelAiControllerSim {
    difficulty;
    profile;
    aiSlot;
    minSeparationOverride;
    decisionTimerSec = 0;
    weavePhaseRad = 0.7;
    strafeDirection = 1;
    strafeFlipTimerSec = 0;
    dodgeDirection = 1;
    dodgeHoldTimerSec = 0;
    lastCachedInput = { ...DuelModels_1.EMPTY_SIM_INPUT };
    currentPosture = "SKIRMISH";
    constructor(difficulty = "VETERAN", aiSlot = "PLAYER_2", minSeparationOverride = null) {
        this.difficulty = difficulty;
        this.profile = exports.AI_DIFFICULTY_PROFILES[difficulty];
        this.aiSlot = aiSlot;
        this.minSeparationOverride = minSeparationOverride;
    }
    resolveMinSeparationDistance(config) {
        const raw = this.minSeparationOverride !== null && Number.isFinite(this.minSeparationOverride)
            ? this.minSeparationOverride
            : (0, DuelModels_1.resolveAiMinSeparationDistance)(config);
        if (config.endlessArena) {
            return Math.max(DuelEngine_1.DuelEngineSim.MIN_DUEL_SEPARATION, raw);
        }
        const minArenaSpan = Math.min(Math.max(0, config.maxX - config.minX), Math.max(0, config.maxY - config.minY));
        const maxSafeRadius = Math.max(DuelEngine_1.DuelEngineSim.MIN_DUEL_SEPARATION, minArenaSpan * 0.45);
        return (0, DuelModels_1.clamp)(raw, DuelEngine_1.DuelEngineSim.MIN_DUEL_SEPARATION, maxSafeRadius);
    }
    reset() {
        this.decisionTimerSec = 0;
        this.weavePhaseRad = 0.7;
        this.strafeDirection = 1;
        this.strafeFlipTimerSec = 0;
        this.dodgeDirection = 1;
        this.dodgeHoldTimerSec = 0;
        this.lastCachedInput = { ...DuelModels_1.EMPTY_SIM_INPUT };
        this.currentPosture = "SKIRMISH";
    }
    computeInput(state, config, dt = DuelEngine_1.DuelEngineSim.FIXED_DT) {
        if (state.status !== "ACTIVE") {
            this.lastCachedInput = { ...DuelModels_1.EMPTY_SIM_INPUT };
            return this.lastCachedInput;
        }
        const ai = this.aiSlot === "PLAYER_1" ? state.player1 : state.player2;
        const opponent = this.aiSlot === "PLAYER_1" ? state.player2 : state.player1;
        if (!ai.isAlive || !opponent.isAlive) {
            this.lastCachedInput = { ...DuelModels_1.EMPTY_SIM_INPUT };
            return this.lastCachedInput;
        }
        const safeDt = (0, DuelModels_1.clamp)(dt, 0.001, 0.1);
        this.weavePhaseRad = (this.weavePhaseRad + safeDt * (1.85 + this.profile.evasionWeight * 0.55)) % TWO_PI;
        this.strafeFlipTimerSec = Math.max(0, this.strafeFlipTimerSec - safeDt);
        this.dodgeHoldTimerSec = Math.max(0, this.dodgeHoldTimerSec - safeDt);
        this.decisionTimerSec -= safeDt;
        const minSep = this.resolveMinSeparationDistance(config);
        const threat = this.analyzeIncomingThreats(ai, state, config);
        if (this.decisionTimerSec > 0) {
            const [gmX, gmY] = this.applyMinimumSeparationGuard(this.lastCachedInput.moveX, this.lastCachedInput.moveY, ai, opponent, config, minSep);
            return {
                moveX: gmX,
                moveY: gmY,
                isFiringMg: this.lastCachedInput.isFiringMg,
                fireMgTap: false,
                fireRockets: this.lastCachedInput.fireRockets,
                fireMissile: this.lastCachedInput.fireMissile,
                activateFlare: threat.shouldTriggerFlare && ai.flareCooldown <= 0 && ai.flareActiveTimer <= 0,
                activateOverdrive: false,
            };
        }
        this.decisionTimerSec = this.profile.decisionIntervalSec;
        const dx = opponent.x - ai.x;
        const dy = opponent.y - ai.y;
        const dz = opponent.z - ai.z;
        const dist3D = Math.max(0.001, Math.sqrt(dx * dx + dy * dy + dz * dz));
        const distXY = Math.max(0.001, Math.sqrt(dx * dx + dy * dy));
        const aiFwdX = Math.sin(ai.headingAngle);
        const aiFwdY = Math.cos(ai.headingAngle);
        const aiRightX = Math.cos(ai.headingAngle);
        const aiRightY = -Math.sin(ai.headingAngle);
        const forwardDist = dx * aiFwdX + dy * aiFwdY;
        this.currentPosture = this.selectPosture(ai, opponent, forwardDist, dist3D);
        const baseRange = Math.max(preferredRangeForClass(ai.heloClass), minSep + PREFERRED_RANGE_CLEARANCE);
        let desiredCombatRange = baseRange;
        if (this.currentPosture === "PRESSURE") {
            desiredCombatRange = Math.max(minSep + 4, baseRange - 4);
        }
        else if (this.currentPosture === "RECOVER_SHIELDS") {
            desiredCombatRange = (0, DuelModels_1.clamp)(baseRange + 16, minSep + 14, Math.max(minSep + 14, ai.radarRange - 2));
        }
        else if (this.currentPosture === "ACQUIRE_LOCK") {
            desiredCombatRange = (0, DuelModels_1.clamp)(ai.radarRange * 0.78, minSep + 4, Math.max(minSep + 4, ai.radarRange - 4));
        }
        const gunFlightSec = (0, DuelModels_1.clamp)(Math.max(8, distXY) / DuelEngine_1.DuelEngineSim.AUTOCANNON_SPEED, 0.08, 2.0);
        const rawPredX = opponent.x + opponent.vx * gunFlightSec * this.profile.leadPredictionFactor;
        const rawPredY = opponent.y + opponent.vy * gunFlightSec * this.profile.leadPredictionFactor;
        const predOppX = config.endlessArena ? rawPredX : (0, DuelModels_1.clamp)(rawPredX, config.minX + 6, config.maxX - 6);
        const predOppY = config.endlessArena ? rawPredY : (0, DuelModels_1.clamp)(rawPredY, config.minY + 6, config.maxY - 6);
        const predDx = predOppX - ai.x;
        const predDy = predOppY - ai.y;
        const predDist = Math.max(0.001, Math.sqrt(predDx * predDx + predDy * predDy));
        const toPredX = predDx / predDist;
        const toOppX = dx / distXY;
        const toOppY = dy / distXY;
        const perpX = -toOppY;
        const perpY = toOppX;
        if (this.strafeFlipTimerSec <= 0) {
            if (!config.endlessArena) {
                const edgeX = Math.abs(ai.x) / Math.max(1, config.maxX);
                const edgeY = Math.abs(ai.y) / Math.max(1, config.maxY);
                if (edgeX > 0.65 || edgeY > 0.75) {
                    this.strafeDirection = -ai.x * perpX + -ai.y * perpY >= 0 ? 1 : -1;
                }
                else {
                    this.strafeDirection = Math.sin(this.weavePhaseRad) >= 0 ? 1 : -1;
                }
            }
            else {
                this.strafeDirection = Math.sin(this.weavePhaseRad) >= 0 ? 1 : -1;
            }
            this.strafeFlipTimerSec = strafeFlipIntervalForClass(ai.heloClass);
        }
        const lateralLeadX = (0, DuelModels_1.clamp)(predDx / 28, -1, 1);
        let strafeAmp = 0.42;
        if (distXY > Math.max(ai.radarRange, DuelEngine_1.DuelEngineSim.MIN_DUEL_LOCK_RANGE))
            strafeAmp = 0.12;
        else if (this.currentPosture === "RECOVER_SHIELDS")
            strafeAmp = 0.68;
        else if (this.currentPosture === "ACQUIRE_LOCK")
            strafeAmp = 0.22;
        else if (this.currentPosture === "PRESSURE")
            strafeAmp = 0.3;
        const weaveX = this.strafeDirection * strafeAmp + Math.sin(this.weavePhaseRad * 1.4) * (strafeAmp * 0.35);
        let desiredMoveX = lateralLeadX * 0.85 + weaveX;
        let desiredMoveY = 0;
        if (forwardDist < minSep) {
            desiredMoveY = -ai.facingSign * 1.0;
        }
        else if (forwardDist < minSep + SEPARATION_SOFT_BUFFER_UNITS) {
            const bufferT = (0, DuelModels_1.clamp)((forwardDist - minSep) / SEPARATION_SOFT_BUFFER_UNITS, 0, 1);
            desiredMoveY = -ai.facingSign * (1 - bufferT) * 0.85;
        }
        else if (this.currentPosture === "RECOVER_SHIELDS") {
            const kiteRange = desiredCombatRange + 14;
            if (forwardDist < kiteRange - 6)
                desiredMoveY = -ai.facingSign * 0.78;
            else if (forwardDist > kiteRange + 14)
                desiredMoveY = ai.facingSign * 0.72;
            else
                desiredMoveY = -ai.facingSign * 0.18;
        }
        else if (forwardDist > desiredCombatRange + 10) {
            desiredMoveY = ai.facingSign * 0.94;
        }
        else if (forwardDist > desiredCombatRange + 2) {
            desiredMoveY = ai.facingSign * (0, DuelModels_1.clamp)((forwardDist - desiredCombatRange) / 10, 0.28, 0.85);
        }
        if (Math.abs(predDx) > 0.5 && Math.abs(desiredMoveX) < 0.98) {
            desiredMoveX = (0, DuelModels_1.clamp)(desiredMoveX + toPredX * 0.15, -1.2, 1.2);
        }
        let finalX = desiredMoveX;
        let finalY = desiredMoveY;
        if (threat.evadeX !== 0 || threat.evadeY !== 0) {
            finalX = finalX * 0.3 + threat.evadeX * this.profile.evasionWeight;
            finalY = finalY * 0.3 + threat.evadeY * this.profile.evasionWeight;
        }
        if (!config.endlessArena) {
            const [wx, wy] = this.computeWallAvoidance(ai, config);
            finalX += wx;
            finalY += wy;
        }
        const [guardedX, guardedY] = this.applyMinimumSeparationGuard(finalX, finalY, ai, opponent, config, minSep);
        const mag = Math.sqrt(guardedX * guardedX + guardedY * guardedY);
        const moveX = mag > 1 ? (0, DuelModels_1.clamp)(guardedX / mag, -1, 1) : (0, DuelModels_1.clamp)(guardedX, -1, 1);
        const moveY = mag > 1 ? (0, DuelModels_1.clamp)(guardedY / mag, -1, 1) : (0, DuelModels_1.clamp)(guardedY, -1, 1);
        const oppFlaring = opponent.flareActiveTimer > 0;
        const aimForwardDist = predDx * aiFwdX + predDy * aiFwdY;
        const aimLateralError = Math.abs(predDx * aiRightX + predDy * aiRightY);
        const maxEngRange = Math.max(ai.radarRange, DuelEngine_1.DuelEngineSim.MIN_DUEL_LOCK_RANGE);
        const canEngageGun = aimForwardDist > 3 &&
            aimForwardDist <= 220 &&
            aimLateralError <= this.profile.aimToleranceX + 2.0;
        const rocketAlignLimit = ai.rocketAmmo <= 4 ? this.profile.rocketWindowX * 0.85 : this.profile.rocketWindowX * 1.4;
        const canFireRockets = ai.rocketCooldown <= 0 &&
            ai.rocketAmmo > 0 &&
            !oppFlaring &&
            aimForwardDist >= 12 &&
            aimForwardDist <= 210 &&
            aimLateralError <= rocketAlignLimit;
        const hasLock = ai.lockedTargetId === opponent.pilotId && ai.lockProgress >= this.profile.minMissileLockProgress;
        const canFireMissile = ai.missileCooldown <= 0 &&
            ai.missileAmmo >= 1 &&
            !oppFlaring &&
            hasLock &&
            aimForwardDist > 14 &&
            dist3D <= maxEngRange;
        const activateFlare = threat.shouldTriggerFlare && ai.flareCooldown <= 0 && ai.flareActiveTimer <= 0;
        this.lastCachedInput = {
            moveX,
            moveY,
            isFiringMg: canEngageGun,
            fireMgTap: false,
            fireRockets: canFireRockets,
            fireMissile: canFireMissile,
            activateFlare,
            activateOverdrive: false,
        };
        return this.lastCachedInput;
    }
    selectPosture(ai, opponent, forwardDist, dist3D) {
        const shieldRatio = ai.maxShield > 0 ? ai.shield / ai.maxShield : 0;
        const durability = (0, DuelModels_1.effectiveDurabilityRatio)(ai);
        const oppDurability = (0, DuelModels_1.effectiveDurabilityRatio)(opponent);
        if (ai.maxShield > 0 && shieldRatio < 0.22 && durability < 0.72 && oppDurability > durability - 0.12) {
            return "RECOVER_SHIELDS";
        }
        if ((opponent.shield <= 2 && ai.shield > ai.maxShield * 0.35) || durability > oppDurability + 0.18) {
            return "PRESSURE";
        }
        if (ai.missileCooldown <= 0.3 &&
            ai.missileAmmo >= 1 &&
            opponent.flareActiveTimer <= 0 &&
            (dist3D > ai.radarRange * 0.92 || forwardDist < 20 || (ai.lockProgress >= 0.2 && ai.lockProgress <= 0.95))) {
            return "ACQUIRE_LOCK";
        }
        return "SKIRMISH";
    }
    analyzeIncomingThreats(ai, state, config) {
        let evadeX = 0;
        let evadeY = 0;
        let triggerFlare = false;
        let highestUrgency = 0;
        for (const proj of state.projectiles) {
            if (proj.ownerId === ai.pilotId)
                continue;
            const relX = ai.x - proj.x;
            const relY = ai.y - proj.y;
            const speedSq = proj.vx * proj.vx + proj.vy * proj.vy;
            if (speedSq < 0.1)
                continue;
            const tClosest = (relX * proj.vx + relY * proj.vy) / speedSq;
            const maxLookahead = proj.kind === "GUIDED_MISSILE"
                ? 1.15
                : proj.kind === "MRL_ROCKET"
                    ? 0.55
                    : proj.kind === "AUTOCANNON"
                        ? 0.35
                        : 0.45;
            if (tClosest < -0.05 || tClosest > maxLookahead)
                continue;
            const futureProjX = proj.x + proj.vx * Math.max(0, tClosest);
            const futureProjY = proj.y + proj.vy * Math.max(0, tClosest);
            const missX = ai.x - futureProjX;
            const missY = ai.y - futureProjY;
            const missDist = Math.sqrt(missX * missX + missY * missY);
            const corridor = proj.kind === "GUIDED_MISSILE"
                ? 10.5
                : proj.kind === "MRL_ROCKET"
                    ? 5.0
                    : proj.kind === "AUTOCANNON"
                        ? 2.2
                        : 4.0;
            if (missDist <= corridor) {
                const weight = proj.kind === "GUIDED_MISSILE" ? 1.6 : proj.kind === "MRL_ROCKET" ? 1.3 : 0.9;
                const urgency = (1.3 - Math.max(0, tClosest)) * weight;
                if (urgency > highestUrgency) {
                    highestUrgency = urgency;
                    const vLen = Math.sqrt(speedSq);
                    const perpX = -proj.vy / vLen;
                    const perpY = proj.vx / vLen;
                    const missDotPerp = missX * perpX + missY * perpY;
                    let escapeSign;
                    if (Math.abs(missDotPerp) > 0.6) {
                        escapeSign = Math.sign(missDotPerp);
                    }
                    else {
                        if (this.dodgeHoldTimerSec <= 0) {
                            if (Math.abs(ai.x) > config.maxX - 24 || Math.abs(ai.y) > config.maxY - 24) {
                                this.dodgeDirection = -ai.x * perpX + -ai.y * perpY >= 0 ? 1 : -1;
                            }
                            else {
                                this.dodgeDirection = Math.sin(this.weavePhaseRad) >= 0 ? 1 : -1;
                            }
                            this.dodgeHoldTimerSec = 0.45;
                        }
                        escapeSign = this.dodgeDirection;
                    }
                    const evadeScale = Math.min(1.25, urgency);
                    evadeX = perpX * escapeSign * evadeScale;
                    evadeY = perpY * escapeSign * evadeScale;
                }
            }
            const dist = Math.sqrt(relX * relX + relY * relY);
            const isClosing = relX * proj.vx + relY * proj.vy > 0;
            const isGuidedThreat = proj.kind === "GUIDED_MISSILE" &&
                (proj.targetId === ai.pilotId || dist <= this.profile.flareReactionRadius);
            const isDesperateRocket = proj.kind === "MRL_ROCKET" &&
                (0, DuelModels_1.effectiveDurabilityRatio)(ai) < 0.35 &&
                dist <= 16 &&
                missDist <= 6.5;
            if (isClosing && (isGuidedThreat || isDesperateRocket)) {
                if (dist <= this.profile.flareReactionRadius || tClosest <= this.profile.flareMinEtaSec) {
                    triggerFlare = true;
                }
            }
        }
        return {
            evadeX: (0, DuelModels_1.clamp)(evadeX, -1.2, 1.2),
            evadeY: (0, DuelModels_1.clamp)(evadeY, -0.8, 0.8),
            shouldTriggerFlare: triggerFlare,
        };
    }
    computeWallAvoidance(ai, config) {
        const marginX = 14;
        const marginY = 12;
        let steerX = 0;
        if (ai.x < config.minX + marginX) {
            steerX = (0, DuelModels_1.clamp)((config.minX + marginX - ai.x) / marginX, 0, 1) * 1.4;
        }
        else if (ai.x > config.maxX - marginX) {
            steerX = -(0, DuelModels_1.clamp)((ai.x - (config.maxX - marginX)) / marginX, 0, 1) * 1.4;
        }
        let steerY = 0;
        if (ai.y < config.minY + marginY) {
            steerY = (0, DuelModels_1.clamp)((config.minY + marginY - ai.y) / marginY, 0, 1) * 1.4;
        }
        else if (ai.y > config.maxY - marginY) {
            steerY = -(0, DuelModels_1.clamp)((ai.y - (config.maxY - marginY)) / marginY, 0, 1) * 1.4;
        }
        return [steerX, steerY];
    }
    applyMinimumSeparationGuard(moveX, moveY, ai, opponent, config, minSep) {
        const dx = opponent.x - ai.x;
        const dy = opponent.y - ai.y;
        const distXY = Math.sqrt(dx * dx + dy * dy);
        const toOppX = distXY < 0.001 ? 0 : dx / distXY;
        const toOppY = distXY < 0.001 ? (ai.slot === "PLAYER_1" ? 1 : -1) : dy / distXY;
        const awayX = -toOppX;
        const awayY = -toOppY;
        const perpX = -toOppY;
        const perpY = toOppX;
        const velTowardOpp = ai.vx * toOppX + ai.vy * toOppY;
        const brakingLead = (0, DuelModels_1.clamp)(Math.max(0, velTowardOpp) * BRAKING_LEAD_SEC, 0, MAX_BRAKING_LEAD_UNITS);
        const effectiveDist = distXY - brakingLead;
        if (effectiveDist >= minSep + SEPARATION_SOFT_BUFFER_UNITS) {
            return [moveX, moveY];
        }
        const wallBlockedX = !config.endlessArena &&
            ((awayX < -0.2 && ai.x - config.minX < WALL_ESCAPE_MARGIN) ||
                (awayX > 0.2 && config.maxX - ai.x < WALL_ESCAPE_MARGIN));
        const wallBlockedY = !config.endlessArena &&
            ((awayY < -0.2 && ai.y - config.minY < WALL_ESCAPE_MARGIN) ||
                (awayY > 0.2 && config.maxY - ai.y < WALL_ESCAPE_MARGIN));
        const wallBlocked = wallBlockedX || wallBlockedY;
        const centerTangentSign = -ai.x * perpX + -ai.y * perpY >= 0 ? 1 : -1;
        const escapeSign = wallBlocked ? centerTangentSign : this.strafeDirection;
        if (effectiveDist < minSep) {
            const penRatio = (0, DuelModels_1.clamp)((minSep - effectiveDist) / Math.max(1, minSep * 0.35), 0, 1);
            const retreatW = wallBlocked ? 0.42 + penRatio * 0.2 : 0.78 + penRatio * 0.22;
            const tangentW = wallBlocked ? 0.98 : 0.56 * (1 - penRatio * 0.4);
            let steerX = awayX * retreatW + perpX * escapeSign * tangentW;
            let steerY = awayY * retreatW + perpY * escapeSign * tangentW;
            const existingInward = moveX * toOppX + moveY * toOppY;
            if (existingInward <= 0) {
                steerX = steerX * 0.72 + moveX * 0.28;
                steerY = steerY * 0.72 + moveY * 0.28;
            }
            const finalInward = steerX * toOppX + steerY * toOppY;
            if (finalInward > 0) {
                steerX -= toOppX * finalInward;
                steerY -= toOppY * finalInward;
            }
            const len = Math.sqrt(steerX * steerX + steerY * steerY);
            if (len > 0.001) {
                return [(0, DuelModels_1.clamp)(steerX / len, -1, 1), (0, DuelModels_1.clamp)(steerY / len, -1, 1)];
            }
            return [(0, DuelModels_1.clamp)(awayX, -1, 1), (0, DuelModels_1.clamp)(awayY, -1, 1)];
        }
        const bufferT = (0, DuelModels_1.clamp)((effectiveDist - minSep) / SEPARATION_SOFT_BUFFER_UNITS, 0, 1);
        const blendOut = 1 - bufferT;
        let steerX = moveX;
        let steerY = moveY;
        const inwardDot = steerX * toOppX + steerY * toOppY;
        if (inwardDot > 0) {
            const removeInward = inwardDot - inwardDot * bufferT * bufferT;
            steerX -= toOppX * removeInward;
            steerY -= toOppY * removeInward;
        }
        const outwardPush = blendOut * (wallBlocked ? 0.2 : 0.42);
        const tangentPush = blendOut * (wallBlocked ? 0.85 : 0.62);
        steerX += awayX * outwardPush + perpX * escapeSign * tangentPush;
        steerY += awayY * outwardPush + perpY * escapeSign * tangentPush;
        const len = Math.sqrt(steerX * steerX + steerY * steerY);
        if (len > 1) {
            return [(0, DuelModels_1.clamp)(steerX / len, -1, 1), (0, DuelModels_1.clamp)(steerY / len, -1, 1)];
        }
        return [(0, DuelModels_1.clamp)(steerX, -1, 1), (0, DuelModels_1.clamp)(steerY, -1, 1)];
    }
}
exports.DuelAiControllerSim = DuelAiControllerSim;
