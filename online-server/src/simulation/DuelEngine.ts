import type { DuelMatchStatus, DuelWinReason, PilotSlot } from "../network/Protocol";
import {
  applySequentialDamage,
  clamp,
  computeSpawnYCoordinates,
  createSimPilotState,
  DEFAULT_DUEL_ENGINE_CONFIG,
  DEFAULT_FLIGHT_ALTITUDE_Z,
  DUEL_MOVEMENT_TUNING,
  effectiveDurabilityRatio,
  EMPTY_SIM_INPUT,
  resolveAiMinSeparationDistance,
  type DuelEngineConfig,
  type DuelOutcome,
  type DuelPilotLoadoutInput,
  type ProjectileKind,
  type SimInputState,
  type SimPilotState,
  type SimProjectile,
} from "./DuelModels";

const DEG_TO_RAD = Math.PI / 180;
const TWO_PI = Math.PI * 2;

/**
 * Deterministic, allocation-light 60 Hz TypeScript port of Android Kotlin DuelEngine.kt.
 *
 * Parity notes vs Kotlin DuelEngine.kt:
 * - Identical fixed timestep (1/60s), movement smoothing, midpoint integration, Option B fixed facing.
 * - Identical AI-only 72f standoff (enforceAiStandoff = true) vs Human-vs-Human 14f floor only.
 * - Identical weapon cooldowns, ammo recharge, dual autocannon, single-fire alternating-pylon missiles,
 *   4-rocket salvo, mutual homing with retreat speed catch-up, flares, target lock, 1.5s shield regen delay,
 *   XY segment hit test with Z tolerance, 1-life/no-respawn, match timer, and victory/draw evaluation.
 * - Uses flat numeric fields & in-place array compaction (no Vector3D or visual particle allocations on server).
 * - Note: JavaScript numbers are IEEE-754 float64 while Kotlin uses float32; parity tests allow <= 1e-3 drift.
 */
export class DuelEngineSim {
  static readonly FIXED_DT = 1 / 60;
  static readonly FIXED_DT_EPSILON = 0.00001;
  static readonly MAX_FRAME_DELTA_SEC = 0.1;
  static readonly MAX_SUBSTEPS_PER_UPDATE = 6;
  static readonly MIN_DUEL_SEPARATION = 14;

  static readonly AUTOCANNON_SPEED = 110.0;
  static readonly MAX_HOMING_SPEED = 128.0;
  static readonly OVERDRIVE_PLASMA_SPEED = 112.0;
  static readonly Z_HIT_TOLERANCE = 7.0;
  static readonly ENGAGE_HEIGHT_LEVEL_RANGE = 220.0;
  static readonly MIN_DUEL_LOCK_RANGE = 180.0;
  static readonly ENDLESS_PROJECTILE_CULL_DIST = 1200.0;
  static readonly FLARE_ACTIVE_DURATION_SEC = 1.0;
  static readonly FLARE_INITIAL_INTERCEPT_RADIUS = 24.0;
  static readonly FLARE_ACTIVE_AURA_RADIUS = 14.0;
  static readonly FLARE_ROCKET_INTERCEPT_RADIUS = 12.0;
  static readonly OVERDRIVE_PASSIVE_CHARGE_PER_SEC = 3.5;
  static readonly MAX_PROJECTILES = 160;

  readonly config: DuelEngineConfig;
  player1!: SimPilotState;
  player2!: SimPilotState;
  readonly projectiles: SimProjectile[] = [];

  status: DuelMatchStatus = "COUNTDOWN";
  countdownRemainingSec = 0;
  matchTimeRemainingSec = 180;
  elapsedMatchSec = 0;
  outcome: DuelOutcome = { type: "NONE" };
  fixedStepCount = 0;

  private nextProjectileSeq = 0;
  private stepAccumulatorSec = 0;
  private readonly p1Loadout: DuelPilotLoadoutInput;
  private readonly p2Loadout: DuelPilotLoadoutInput;

  constructor(
    config: Partial<DuelEngineConfig> = {},
    p1Loadout: DuelPilotLoadoutInput = { pilotId: "P1", callsign: "PLAYER 1", heloClass: "SCOUT" },
    p2Loadout: DuelPilotLoadoutInput = { pilotId: "P2", callsign: "PLAYER 2", heloClass: "SCOUT" }
  ) {
    this.config = { ...DEFAULT_DUEL_ENGINE_CONFIG, ...config };
    this.p1Loadout = p1Loadout;
    this.p2Loadout = p2Loadout;
    this.initMatchState();
  }

  private initMatchState(): void {
    const [p1SpawnY, p2SpawnY] = computeSpawnYCoordinates(this.config);
    this.player1 = createSimPilotState(this.p1Loadout, "PLAYER_1", p1SpawnY, this.config.statBalanceMode);
    this.player2 = createSimPilotState(this.p2Loadout, "PLAYER_2", p2SpawnY, this.config.statBalanceMode);
    const sharedMaxHealth = Math.max(this.player1.maxHealth, this.player2.maxHealth);
    const sharedMaxArmor = Math.max(this.player1.maxArmor, this.player2.maxArmor);
    const sharedMaxShield = Math.max(this.player1.maxShield, this.player2.maxShield);
    this.player1.health = sharedMaxHealth;
    this.player1.maxHealth = sharedMaxHealth;
    this.player1.armor = sharedMaxArmor;
    this.player1.maxArmor = sharedMaxArmor;
    this.player1.shield = sharedMaxShield;
    this.player1.maxShield = sharedMaxShield;
    this.player2.health = sharedMaxHealth;
    this.player2.maxHealth = sharedMaxHealth;
    this.player2.armor = sharedMaxArmor;
    this.player2.maxArmor = sharedMaxArmor;
    this.player2.shield = sharedMaxShield;
    this.player2.maxShield = sharedMaxShield;
    this.projectiles.length = 0;

    this.countdownRemainingSec = Math.max(0, this.config.countdownSec);
    this.status = this.countdownRemainingSec > 0 ? "COUNTDOWN" : "ACTIVE";
    this.matchTimeRemainingSec = Math.max(1, this.config.matchDurationSec);
    this.elapsedMatchSec = 0;
    this.outcome = { type: "NONE" };
    this.fixedStepCount = 0;
    this.nextProjectileSeq = 0;
    this.stepAccumulatorSec = 0;
  }

  resetMatch(): void {
    this.initMatchState();
  }

  startMatchNow(): void {
    if (this.status === "COUNTDOWN" || this.status === "WAITING") {
      this.countdownRemainingSec = 0;
      this.status = "ACTIVE";
    }
  }

  forceOutcome(winnerSlot: PilotSlot | null, reason: DuelWinReason): void {
    if (this.status === "FINISHED") return;
    this.status = "FINISHED";
    if (winnerSlot === "PLAYER_1") {
      this.outcome = {
        type: "VICTORY",
        winnerSlot: "PLAYER_1",
        winnerId: this.player1.pilotId,
        loserId: this.player2.pilotId,
        reason,
      };
    } else if (winnerSlot === "PLAYER_2") {
      this.outcome = {
        type: "VICTORY",
        winnerSlot: "PLAYER_2",
        winnerId: this.player2.pilotId,
        loserId: this.player1.pilotId,
        reason,
      };
    } else {
      this.outcome = { type: "DRAW", reason };
    }
  }

  update(
    deltaSec: number,
    p1Input: SimInputState = EMPTY_SIM_INPUT,
    p2Input: SimInputState = EMPTY_SIM_INPUT
  ): number {
    if (!Number.isFinite(deltaSec) || deltaSec <= 0) return 0;
    if (this.status === "FINISHED" || this.status === "WAITING") return 0;

    const clampedDelta = clamp(deltaSec, 0, DuelEngineSim.MAX_FRAME_DELTA_SEC);
    this.stepAccumulatorSec += clampedDelta;

    let stepP1 = p1Input;
    let stepP2 = p2Input;
    let consumedOneshot = false;
    let stepsExecuted = 0;

    while (
      this.stepAccumulatorSec + DuelEngineSim.FIXED_DT_EPSILON >= DuelEngineSim.FIXED_DT &&
      stepsExecuted < DuelEngineSim.MAX_SUBSTEPS_PER_UPDATE
    ) {
      const statusBeforeStep = this.status;
      this.stepAccumulatorSec = Math.max(0, this.stepAccumulatorSec - DuelEngineSim.FIXED_DT);
      this.runFixedStep(stepP1, stepP2);
      stepsExecuted += 1;
      if (this.status !== "COUNTDOWN" && this.status !== "ACTIVE") {
        break;
      }

      if (statusBeforeStep === "ACTIVE" && !consumedOneshot) {
        consumedOneshot = true;
        stepP1 = {
          moveX: p1Input.moveX,
          moveY: p1Input.moveY,
          isFiringMg: p1Input.isFiringMg,
          fireMgTap: false,
          fireRockets: false,
          fireMissile: false,
          activateFlare: false,
          activateOverdrive: false,
        };
        stepP2 = {
          moveX: p2Input.moveX,
          moveY: p2Input.moveY,
          isFiringMg: p2Input.isFiringMg,
          fireMgTap: false,
          fireRockets: false,
          fireMissile: false,
          activateFlare: false,
          activateOverdrive: false,
        };
      }
    }

    return stepsExecuted;
  }

  /** Executes exactly one deterministic 1/60s physics step. */
  stepFixed(
    p1Input: SimInputState = EMPTY_SIM_INPUT,
    p2Input: SimInputState = EMPTY_SIM_INPUT
  ): void {
    if (this.status === "FINISHED" || this.status === "WAITING") return;
    this.runFixedStep(p1Input, p2Input);
  }

  private runFixedStep(p1Input: SimInputState, p2Input: SimInputState): void {
    this.fixedStepCount += 1;
    const dt = DuelEngineSim.FIXED_DT;

    this.advancePilotRotorsAndTimers(this.player1, dt);
    this.advancePilotRotorsAndTimers(this.player2, dt);

    if (this.status === "COUNTDOWN") {
      this.countdownRemainingSec = Math.max(0, this.countdownRemainingSec - dt);
      if (this.countdownRemainingSec <= DuelEngineSim.FIXED_DT_EPSILON) {
        this.countdownRemainingSec = 0;
        this.status = "ACTIVE";
      }
      return;
    }

    if (this.status !== "ACTIVE") return;

    this.elapsedMatchSec += dt;
    const rem = this.matchTimeRemainingSec - dt;
    this.matchTimeRemainingSec = rem <= DuelEngineSim.FIXED_DT_EPSILON ? 0 : rem;

    // 1. Movement & Arena Bounds / Separation
    this.updatePilotMovement(this.player1, p1Input, dt);
    this.updatePilotMovement(this.player2, p2Input, dt);
    this.enforcePilotSeparation();

    // 2. Target Lock & Shield Regeneration
    this.updateTargetLock(this.player1, this.player2, dt);
    this.updateTargetLock(this.player2, this.player1, dt);
    this.regenerateShield(this.player1, dt);
    this.regenerateShield(this.player2, dt);

    // 3. Weapon Cooldowns, Ammo Recharge & Controls
    this.updateWeaponsAndProcessInputs(this.player1, this.player2, p1Input, dt);
    this.updateWeaponsAndProcessInputs(this.player2, this.player1, p2Input, dt);

    // 4. Projectile Flight & Homing Guidance
    this.updateProjectiles(dt);

    // 5. Flare Interception & Collision Detection
    this.processActiveFlareInterception(this.player1);
    this.processActiveFlareInterception(this.player2);
    this.checkProjectileCollisions();

    // 6. Match Outcome Evaluation
    this.evaluateMatchOutcome();
  }

  private advancePilotRotorsAndTimers(pilot: SimPilotState, dt: number): void {
    pilot.mainRotorAngle = (pilot.mainRotorAngle + dt * 38) % TWO_PI;
    pilot.tailRotorAngle = (pilot.tailRotorAngle + dt * 48) % TWO_PI;
    pilot.hitFlashTimer = Math.max(0, pilot.hitFlashTimer - dt);
    pilot.muzzleFlashTimer = Math.max(0, pilot.muzzleFlashTimer - dt);
    pilot.flareActiveTimer = Math.max(0, pilot.flareActiveTimer - dt);
    pilot.overdriveBeamTimer = Math.max(0, pilot.overdriveBeamTimer - dt);
    pilot.shieldRegenDelayTimer = Math.max(0, pilot.shieldRegenDelayTimer - dt);
  }

  private updatePilotMovement(pilot: SimPilotState, input: SimInputState, dt: number): void {
    if (!pilot.isAlive) return;

    const rawX = Number.isFinite(input.moveX) ? clamp(input.moveX, -1, 1) : 0;
    const rawY = Number.isFinite(input.moveY) ? clamp(input.moveY, -1, 1) : 0;
    const inputLen = Math.sqrt(rawX * rawX + rawY * rawY);

    let dirX = 0;
    let dirY = 0;
    if (inputLen > 1) {
      dirX = rawX / inputLen;
      dirY = rawY / inputLen;
    } else if (inputLen > 0.001) {
      dirX = rawX;
      dirY = rawY;
    }

    const tuning = DUEL_MOVEMENT_TUNING[pilot.heloClass];
    const speed = pilot.flightSpeed * tuning.speedMultiplier;
    const targetVelX = dirX * speed;
    const targetVelY = dirY * speed;

    const prevVelX = pilot.vx;
    const prevVelY = pilot.vy;
    const reversingX = dirX * prevVelX < -0.1;
    const reversingY = dirY * prevVelY < -0.1;

    const decelAlpha = 1 - Math.exp(-tuning.decelRate * dt);

    if (dirX !== 0) {
      const rateX = reversingX ? tuning.reverseAccelRate : tuning.normalAccelRate;
      const accelAlphaX = 1 - Math.exp(-rateX * dt);
      pilot.vx += (targetVelX - pilot.vx) * accelAlphaX;
    } else {
      pilot.vx *= 1 - decelAlpha;
      if (Math.abs(pilot.vx) < 0.12) pilot.vx = 0;
    }

    if (dirY !== 0) {
      const rateY = reversingY ? tuning.reverseAccelRate : tuning.normalAccelRate;
      const accelAlphaY = 1 - Math.exp(-rateY * dt);
      pilot.vy += (targetVelY - pilot.vy) * accelAlphaY;
    } else {
      pilot.vy *= 1 - decelAlpha;
      if (Math.abs(pilot.vy) < 0.12) pilot.vy = 0;
    }

    const stepVelX = reversingX ? pilot.vx : (prevVelX + pilot.vx) * 0.5;
    const stepVelY = reversingY ? pilot.vy : (prevVelY + pilot.vy) * 0.5;
    pilot.x += stepVelX * dt;
    pilot.y += stepVelY * dt;

    if (!this.config.endlessArena) {
      const clampedX = clamp(pilot.x, this.config.minX, this.config.maxX);
      if (clampedX !== pilot.x) {
        pilot.x = clampedX;
        pilot.vx = 0;
      }
      const clampedY = clamp(pilot.y, this.config.minY, this.config.maxY);
      if (clampedY !== pilot.y) {
        pilot.y = clampedY;
        pilot.vy = 0;
      }
    }

    // Option B fixed opposing facing (no 360-degree hull rotation): P1 faces +Y, P2 faces -Y
    pilot.headingAngle = pilot.facingSign >= 0 ? 0 : Math.PI;
    const fwdX = Math.sin(pilot.headingAngle);
    const fwdY = Math.cos(pilot.headingAngle);
    const rightX = Math.cos(pilot.headingAngle);
    const rightY = -Math.sin(pilot.headingAngle);

    const safeSpeed = Math.max(1, speed);
    const fwdSpeedRatio = clamp((pilot.vx * fwdX + pilot.vy * fwdY) / safeSpeed, -1, 1);
    const rightSpeedRatio = clamp((pilot.vx * rightX + pilot.vy * rightY) / safeSpeed, -1, 1);

    const fwdInput = dirX * fwdX + dirY * fwdY;
    const rightInput = dirX * rightX + dirY * rightY;
    const steerActive = inputLen > 0.001;

    const opponent = pilot.slot === "PLAYER_1" ? this.player2 : this.player1;
    const inEngagedWarzone =
      opponent.isAlive &&
      Math.abs(opponent.y - pilot.y) <= DuelEngineSim.ENGAGE_HEIGHT_LEVEL_RANGE;
    let targetZ: number;
    if (inEngagedWarzone) {
      targetZ = DEFAULT_FLIGHT_ALTITUDE_Z;
    } else {
      const hoverBob = !steerActive ? Math.sin(this.elapsedMatchSec * 2.0) * 0.1 : 0;
      const zDrive = steerActive ? fwdInput : fwdSpeedRatio;
      const lateralLift = steerActive ? Math.abs(rightInput) * 0.15 : Math.abs(rightSpeedRatio) * 0.15;
      targetZ = clamp(
        DEFAULT_FLIGHT_ALTITUDE_Z + (zDrive >= 0 ? zDrive * 1.65 : zDrive * 1.4) + lateralLift + hoverBob,
        7.8,
        11.2
      );
    }
    const zGain = inEngagedWarzone ? 9.5 : 3.2;
    const desiredVelZ = clamp((targetZ - pilot.z) * zGain, -8.0, 8.0);
    const velZSmooth = 1 - Math.exp(-(inEngagedWarzone ? 10.5 : 7.0) * dt);
    pilot.vz += (desiredVelZ - pilot.vz) * velZSmooth;
    pilot.z = clamp(pilot.z + pilot.vz * dt, 7.5, 11.4);

    const maxBankRad = tuning.maxBankDegrees * DEG_TO_RAD;
    const rollDrive = steerActive ? rightInput : rightSpeedRatio;
    const targetRoll = -rollDrive * maxBankRad;
    pilot.rollAngle += (targetRoll - pilot.rollAngle) * (1 - Math.exp(-tuning.bankSmoothRate * dt));

    const maxPitchRad = tuning.maxPitchDegrees * DEG_TO_RAD;
    const pitchDrive = steerActive ? fwdInput : fwdSpeedRatio;
    const targetPitch = pitchDrive * maxPitchRad;
    pilot.pitchAngle += (targetPitch - pilot.pitchAngle) * (1 - Math.exp(-tuning.pitchSmoothRate * dt));
  }

  private enforcePilotSeparation(): void {
    const p1 = this.player1;
    const p2 = this.player2;
    if (!p1.isAlive || !p2.isAlive) return;

    // AI standoff applies strictly when enforceAiStandoff == true (AI fallback matches only).
    if (this.config.enforceAiStandoff) {
      const minStandoff = resolveAiMinSeparationDistance(this.config);
      const desiredMinP2Y = p1.y + minStandoff;
      if (p2.y < desiredMinP2Y) {
        p2.y = desiredMinP2Y;
        if (p2.vy < p1.vy) {
          p2.vy = Math.max(0, p1.vy);
        }
      }
      const dxS = p2.x - p1.x;
      const dyS = p2.y - p1.y;
      const distSqS = dxS * dxS + dyS * dyS;
      if (distSqS < minStandoff * minStandoff && distSqS > 0.0004) {
        const distS = Math.sqrt(distSqS);
        const overlap = minStandoff - distS;
        p2.x += (dxS / distS) * overlap;
        p2.y += (dyS / distS) * overlap;
      }
      if (!this.config.endlessArena) {
        p2.x = clamp(p2.x, this.config.minX, this.config.maxX);
        p2.y = clamp(p2.y, this.config.minY, this.config.maxY);
      }
    }

    // Symmetric fixed combat separation for PvP in endless airspace so both pilots stay
    // clearly spaced at the configured distance without unfair one-sided pushing.
    const useSymmetricSpacing = Boolean(this.config.enforceSymmetricSpacing) && !this.config.enforceAiStandoff && this.config.endlessArena;
    const effectiveMinSep = useSymmetricSpacing
      ? Math.max(DuelEngineSim.MIN_DUEL_SEPARATION, resolveAiMinSeparationDistance(this.config))
      : DuelEngineSim.MIN_DUEL_SEPARATION;

    if (useSymmetricSpacing && effectiveMinSep > DuelEngineSim.MIN_DUEL_SEPARATION) {
      const yGap = p2.y - p1.y;
      if (yGap < effectiveMinSep) {
        const halfPushY = (effectiveMinSep - yGap) * 0.5;
        p1.y -= halfPushY;
        p2.y += halfPushY;
        const avgVy = (p1.vy + p2.vy) * 0.5;
        if (p1.vy > avgVy) p1.vy = avgVy;
        if (p2.vy < avgVy) p2.vy = avgVy;
      }
      return;
    }

    // Physical collision floor for bounded/legacy matches.
    const dx = p2.x - p1.x;
    const dy = p2.y - p1.y;
    const distSq = dx * dx + dy * dy;
    const minSepSq = effectiveMinSep * effectiveMinSep;
    if (distSq >= minSepSq) return;

    let pushX = 0;
    let pushY = effectiveMinSep * 0.5;
    if (distSq >= 0.0004) {
      const dist = Math.sqrt(distSq);
      const halfOverlap = (effectiveMinSep - dist) * 0.5;
      pushX = (dx / dist) * halfOverlap;
      pushY = (dy / dist) * halfOverlap;
    }

    if (this.config.endlessArena) {
      p1.x -= pushX;
      p1.y -= pushY;
      p2.x += pushX;
      p2.y += pushY;
    } else {
      p1.x = clamp(p1.x - pushX, this.config.minX, this.config.maxX);
      p1.y = clamp(p1.y - pushY, this.config.minY, this.config.maxY);
      p2.x = clamp(p2.x + pushX, this.config.minX, this.config.maxX);
      p2.y = clamp(p2.y + pushY, this.config.minY, this.config.maxY);
    }
  }

  private updateTargetLock(pilot: SimPilotState, opponent: SimPilotState, dt: number): void {
    if (!pilot.isAlive || !opponent.isAlive || opponent.flareActiveTimer > 0) {
      pilot.lockProgress = Math.max(0, pilot.lockProgress - 3.0 * dt);
      if (pilot.lockProgress <= 0) pilot.lockedTargetId = null;
      return;
    }

    const dx = opponent.x - pilot.x;
    const dy = opponent.y - pilot.y;
    const dz = opponent.z - pilot.z;
    const dist = Math.sqrt(dx * dx + dy * dy + dz * dz);

    const fwdX = Math.sin(pilot.headingAngle);
    const fwdY = Math.cos(pilot.headingAngle);
    const dyForward = dx * fwdX + dy * fwdY;
    const maxLockRange = Math.max(pilot.radarRange, DuelEngineSim.MIN_DUEL_LOCK_RANGE);

    if (dist <= maxLockRange && dyForward > 4) {
      pilot.lockedTargetId = opponent.pilotId;
      pilot.lockProgress = Math.min(1.0, pilot.lockProgress + pilot.lockSpeed * dt);
    } else {
      pilot.lockProgress = Math.max(0, pilot.lockProgress - 2.5 * dt);
      if (pilot.lockProgress <= 0) pilot.lockedTargetId = null;
    }
  }

  private regenerateShield(pilot: SimPilotState, dt: number): void {
    if (!pilot.isAlive || pilot.shield >= pilot.maxShield || pilot.shieldRegenDelayTimer > 0) {
      return;
    }
    pilot.shield = Math.min(pilot.maxShield, pilot.shield + pilot.shieldRechargeRate * dt);
  }

  private updateWeaponsAndProcessInputs(
    pilot: SimPilotState,
    opponent: SimPilotState,
    input: SimInputState,
    dt: number
  ): void {
    if (!pilot.isAlive) return;

    pilot.mgCooldown = Math.max(0, pilot.mgCooldown - dt);
    pilot.rocketCooldown = Math.max(0, pilot.rocketCooldown - dt);
    pilot.missileCooldown = Math.max(0, pilot.missileCooldown - dt);
    pilot.flareCooldown = Math.max(0, pilot.flareCooldown - dt);

    if (pilot.rocketAmmo < pilot.maxRocketAmmo) {
      pilot.rocketRechargeTimer += dt;
      if (pilot.rocketRechargeTimer >= pilot.rocketRechargeInterval) {
        pilot.rocketRechargeTimer -= pilot.rocketRechargeInterval;
        pilot.rocketAmmo = Math.min(pilot.maxRocketAmmo, pilot.rocketAmmo + 1);
      }
    } else {
      pilot.rocketRechargeTimer = 0;
    }

    if (pilot.missileAmmo < pilot.maxMissileAmmo) {
      pilot.missileRechargeTimer += dt;
      if (pilot.missileRechargeTimer >= pilot.missileRechargeInterval) {
        pilot.missileRechargeTimer -= pilot.missileRechargeInterval;
        pilot.missileAmmo = Math.min(pilot.maxMissileAmmo, pilot.missileAmmo + 1);
      }
    } else {
      pilot.missileRechargeTimer = 0;
    }

    if (pilot.overdriveCharge < 100) {
      pilot.overdriveCharge = Math.min(
        100,
        pilot.overdriveCharge + DuelEngineSim.OVERDRIVE_PASSIVE_CHARGE_PER_SEC * dt
      );
    }

    if (input.activateFlare && pilot.flareCooldown <= 0) {
      this.triggerFlares(pilot);
    }
    if (input.activateOverdrive && pilot.overdriveCharge >= 100) {
      this.triggerOverdrive(pilot);
    }
    if ((input.isFiringMg || input.fireMgTap) && pilot.mgCooldown <= 0) {
      this.fireAutocannon(pilot, opponent);
    }
    if (input.fireRockets && pilot.rocketCooldown <= 0 && pilot.rocketAmmo > 0) {
      this.fireRocketSalvo(pilot, opponent);
    }
    if (input.fireMissile && pilot.missileCooldown <= 0 && pilot.missileAmmo >= 1) {
      this.fireGuidedMissile(pilot, opponent);
    }
  }

  private fireAutocannon(pilot: SimPilotState, opponent: SimPilotState): void {
    pilot.mgCooldown = pilot.mgFireRate;
    pilot.muzzleFlashTimer = 0.06;

    const fwdX = Math.sin(pilot.headingAngle);
    const fwdY = Math.cos(pilot.headingAngle);
    const rightX = Math.cos(pilot.headingAngle);
    const rightY = -Math.sin(pilot.headingAngle);

    const baseX = pilot.x + fwdX * 4.0;
    const baseY = pilot.y + fwdY * 4.0;
    const baseZ = pilot.z - 0.1;

    const forwardCarry = Math.max(0, pilot.vx * fwdX + pilot.vy * fwdY);
    const shotSpeed = DuelEngineSim.AUTOCANNON_SPEED + forwardCarry;

    const toOppX = opponent.x - pilot.x;
    const toOppY = opponent.y - pilot.y;
    const dyForward = toOppX * fwdX + toOppY * fwdY;
    let elevationVz = 0;
    if (opponent.isAlive && dyForward > 2) {
      const travelSec = Math.max(8, dyForward) / shotSpeed;
      elevationVz = clamp((opponent.z - pilot.z) / travelSec, -16, 16);
    }

    const vx = fwdX * shotSpeed;
    const vy = fwdY * shotSpeed;

    this.addProjectile({
      id: ++this.nextProjectileSeq,
      ownerSlot: pilot.slot,
      ownerId: pilot.pilotId,
      targetId: null,
      kind: "AUTOCANNON",
      x: baseX - rightX * 2.2,
      y: baseY - rightY * 2.2,
      z: baseZ,
      vx,
      vy,
      vz: elevationVz,
      damage: pilot.mgDamage,
      splashRadius: 0,
      life: 10.0,
      homingTurnRate: 0,
      maxSpeed: 0,
    });
    this.addProjectile({
      id: ++this.nextProjectileSeq,
      ownerSlot: pilot.slot,
      ownerId: pilot.pilotId,
      targetId: null,
      kind: "AUTOCANNON",
      x: baseX + rightX * 2.2,
      y: baseY + rightY * 2.2,
      z: baseZ,
      vx,
      vy,
      vz: elevationVz,
      damage: pilot.mgDamage,
      splashRadius: 0,
      life: 10.0,
      homingTurnRate: 0,
      maxSpeed: 0,
    });
  }

  private fireRocketSalvo(pilot: SimPilotState, opponent: SimPilotState): void {
    const countToFire = Math.min(4, pilot.rocketAmmo);
    if (countToFire <= 0) return;

    pilot.rocketAmmo -= countToFire;
    pilot.rocketCooldown = pilot.rocketCooldownMax;

    const fwdX = Math.sin(pilot.headingAngle);
    const fwdY = Math.cos(pilot.headingAngle);
    const rightX = Math.cos(pilot.headingAngle);
    const rightY = -Math.sin(pilot.headingAngle);

    const targetId = opponent.isAlive && opponent.flareActiveTimer <= 0 ? opponent.pilotId : null;
    const forwardCarry = Math.max(0, pilot.vx * fwdX + pilot.vy * fwdY);
    const launchSpeed = 38.0 + forwardCarry;
    const maxSpeed = Math.min(DuelEngineSim.MAX_HOMING_SPEED, 68.0 + forwardCarry);
    const spreads = [-3.0, -1.0, 1.0, 3.0];

    for (let i = 0; i < countToFire; i += 1) {
      const spread = spreads[i];
      this.addProjectile({
        id: ++this.nextProjectileSeq,
        ownerSlot: pilot.slot,
        ownerId: pilot.pilotId,
        targetId,
        kind: "MRL_ROCKET",
        x: pilot.x + fwdX * 2.8 + rightX * (spread * 0.9),
        y: pilot.y + fwdY * 2.8 + rightY * (spread * 0.9),
        z: pilot.z - 0.2,
        vx: fwdX * launchSpeed + rightX * (spread * 1.5),
        vy: fwdY * launchSpeed + rightY * (spread * 1.5),
        vz: 0,
        damage: pilot.rocketDamage,
        splashRadius: 5.2,
        life: 7.0,
        homingTurnRate: 7.4,
        maxSpeed,
      });
    }
  }

  private fireGuidedMissile(pilot: SimPilotState, opponent: SimPilotState): void {
    if (pilot.missileAmmo < 1) return;
    pilot.missileAmmo -= 1;
    pilot.missileCooldown = pilot.missileCooldownMax;

    const targetId = opponent.isAlive && opponent.flareActiveTimer <= 0 ? opponent.pilotId : null;
    const fwdX = Math.sin(pilot.headingAngle);
    const fwdY = Math.cos(pilot.headingAngle);
    const rightX = Math.cos(pilot.headingAngle);
    const rightY = -Math.sin(pilot.headingAngle);

    const isLeftPylon = pilot.nextMissilePodLeft;
    const lateralSign = isLeftPylon ? -1 : 1;
    pilot.nextMissilePodLeft = !isLeftPylon;

    const forwardCarry = Math.max(0, pilot.vx * fwdX + pilot.vy * fwdY);
    const launchSpeed = 38.0 + forwardCarry;
    const maxSpeed = Math.min(DuelEngineSim.MAX_HOMING_SPEED, 78.0 + forwardCarry);

    this.addProjectile({
      id: ++this.nextProjectileSeq,
      ownerSlot: pilot.slot,
      ownerId: pilot.pilotId,
      targetId,
      kind: "GUIDED_MISSILE",
      x: pilot.x + fwdX * 2.4 + rightX * (lateralSign * 4.2),
      y: pilot.y + fwdY * 2.4 + rightY * (lateralSign * 4.2),
      z: pilot.z - 0.3,
      vx: fwdX * launchSpeed + rightX * (lateralSign * 1.8),
      vy: fwdY * launchSpeed + rightY * (lateralSign * 1.8),
      vz: 0,
      damage: pilot.missileDamage,
      splashRadius: 5.4,
      life: 16.0,
      homingTurnRate: 8.4,
      maxSpeed,
    });
  }

  private triggerFlares(pilot: SimPilotState): void {
    pilot.flareCooldown = pilot.flareCooldownMax;
    pilot.flareActiveTimer = DuelEngineSim.FLARE_ACTIVE_DURATION_SEC;
    const attacker = this.opponentOf(pilot.pilotId);
    if (attacker && attacker.lockedTargetId === pilot.pilotId) {
      attacker.lockedTargetId = null;
      attacker.lockProgress = 0;
    }
    this.interceptIncomingOrdnance(pilot, DuelEngineSim.FLARE_INITIAL_INTERCEPT_RADIUS);
  }

  private processActiveFlareInterception(pilot: SimPilotState): void {
    if (!pilot.isAlive || pilot.flareActiveTimer <= 0) return;
    this.interceptIncomingOrdnance(pilot, DuelEngineSim.FLARE_ACTIVE_AURA_RADIUS);
  }

  private interceptIncomingOrdnance(pilot: SimPilotState, radius: number): void {
    let write = 0;
    for (let read = 0; read < this.projectiles.length; read += 1) {
      const proj = this.projectiles[read];
      let keep = true;
      if (proj.ownerId !== pilot.pilotId) {
        let effectiveRadius = 0;
        if (proj.kind === "GUIDED_MISSILE") {
          effectiveRadius = radius;
        } else if (proj.kind === "MRL_ROCKET") {
          effectiveRadius = Math.min(radius, DuelEngineSim.FLARE_ROCKET_INTERCEPT_RADIUS);
        }
        if (effectiveRadius > 0) {
          const dx = proj.x - pilot.x;
          const dy = proj.y - pilot.y;
          const dz = proj.z - pilot.z;
          if (dx * dx + dy * dy + dz * dz <= effectiveRadius * effectiveRadius) {
            keep = false;
          }
        }
      }
      if (keep) {
        if (write !== read) this.projectiles[write] = proj;
        write += 1;
      }
    }
    this.projectiles.length = write;
  }

  private triggerOverdrive(pilot: SimPilotState): void {
    pilot.overdriveCharge = 0;
    pilot.overdriveBeamTimer = 0.85;
    const fwdX = Math.sin(pilot.headingAngle);
    const fwdY = Math.cos(pilot.headingAngle);
    const rightX = Math.cos(pilot.headingAngle);
    const rightY = -Math.sin(pilot.headingAngle);
    const offsets = [-4.2, -2.1, 0, 2.1, 4.2];
    const plasmaDmg = pilot.mgDamage * 2.2;
    for (const xOff of offsets) {
      this.addProjectile({
        id: ++this.nextProjectileSeq,
        ownerSlot: pilot.slot,
        ownerId: pilot.pilotId,
        targetId: null,
        kind: "PLASMA_OVERDRIVE",
        x: pilot.x + fwdX * 4.2 + rightX * xOff,
        y: pilot.y + fwdY * 4.2 + rightY * xOff,
        z: pilot.z - 0.1,
        vx: fwdX * DuelEngineSim.OVERDRIVE_PLASMA_SPEED + rightX * (xOff * 1.4),
        vy: fwdY * DuelEngineSim.OVERDRIVE_PLASMA_SPEED + rightY * (xOff * 1.4),
        vz: 0,
        damage: plasmaDmg,
        splashRadius: 0,
        life: 2.0,
        homingTurnRate: 0,
        maxSpeed: 0,
      });
    }
  }

  private updateProjectiles(dt: number): void {
    const midX = (this.player1.x + this.player2.x) * 0.5;
    const midY = (this.player1.y + this.player2.y) * 0.5;
    const cullDist = Math.max(
      DuelEngineSim.ENDLESS_PROJECTILE_CULL_DIST,
      Math.abs(this.player2.y - this.player1.y) * 0.75 + 200
    );
    const cullDistSq = cullDist * cullDist;

    let write = 0;
    for (let read = 0; read < this.projectiles.length; read += 1) {
      const p = this.projectiles[read];
      p.life -= dt;
      if (p.life <= 0) continue;

      if (p.targetId !== null && p.homingTurnRate > 0 && p.maxSpeed > 0) {
        const target = this.pilotById(p.targetId);
        if (target && target.isAlive && target.flareActiveTimer <= 0) {
          const rx = target.x - p.x;
          const ry = target.y - p.y;
          const rz = target.z - p.z;
          const rLen = Math.sqrt(rx * rx + ry * ry + rz * rz);
          const toX = rLen > 0.0001 ? rx / rLen : 0;
          const toY = rLen > 0.0001 ? ry / rLen : 0;
          const toZ = rLen > 0.0001 ? rz / rLen : 0;

          const targetRetreatSpeed = Math.max(0, target.vx * toX + target.vy * toY);
          const effectiveMaxSpeed = Math.min(
            DuelEngineSim.MAX_HOMING_SPEED,
            Math.max(p.maxSpeed, targetRetreatSpeed + 42)
          );
          const curLen = Math.sqrt(p.vx * p.vx + p.vy * p.vy + p.vz * p.vz);
          const currentSpeed = Math.max(effectiveMaxSpeed * 0.65, curLen);
          const blend = clamp(p.homingTurnRate * dt, 0, 1);

          p.vx += (toX * effectiveMaxSpeed - p.vx) * blend;
          p.vy += (toY * effectiveMaxSpeed - p.vy) * blend;
          p.vz += (toZ * effectiveMaxSpeed - p.vz) * blend;

          const newSpeed = Math.sqrt(p.vx * p.vx + p.vy * p.vy + p.vz * p.vz);
          if (newSpeed > 0.001) {
            const targetMag = Math.min(effectiveMaxSpeed, Math.max(currentSpeed, newSpeed));
            const scale = targetMag / newSpeed;
            p.vx *= scale;
            p.vy *= scale;
            p.vz *= scale;
          }
        } else if (target && target.flareActiveTimer > 0) {
          p.targetId = null;
        }
      }

      p.x += p.vx * dt;
      p.y += p.vy * dt;
      p.z += p.vz * dt;

      let outOfBounds = false;
      if (this.config.endlessArena) {
        const dxM = p.x - midX;
        const dyM = p.y - midY;
        if (dxM * dxM + dyM * dyM > cullDistSq) outOfBounds = true;
      } else if (
        p.x < this.config.minX - 24 ||
        p.x > this.config.maxX + 24 ||
        p.y < this.config.minY - 24 ||
        p.y > this.config.maxY + 24
      ) {
        outOfBounds = true;
      }

      if (!outOfBounds) {
        if (write !== read) this.projectiles[write] = p;
        write += 1;
      }
    }
    this.projectiles.length = write;
  }

  private checkProjectileCollisions(): void {
    const dt = DuelEngineSim.FIXED_DT;
    let write = 0;

    for (let read = 0; read < this.projectiles.length; read += 1) {
      const proj = this.projectiles[read];
      const target = this.opponentOf(proj.ownerId);
      let consumed = false;

      if (target && target.isAlive && proj.ownerId !== target.pilotId) {
        const prevX = proj.x - proj.vx * dt;
        const prevY = proj.y - proj.vy * dt;
        const prevZ = proj.z - proj.vz * dt;
        const hitRadius = hitRadiusForKind(proj.kind);

        if (isProjectileHittingPilot(target.x, target.y, target.z, prevX, prevY, prevZ, proj.x, proj.y, proj.z, hitRadius)) {
          applySequentialDamage(target, proj.damage);
          const attacker = this.pilotById(proj.ownerId);
          if (attacker && attacker.isAlive) {
            attacker.overdriveCharge = Math.min(100, attacker.overdriveCharge + hitOverdriveGain(proj.kind));
          }
          consumed = true;
        }
      }

      if (!consumed) {
        if (write !== read) this.projectiles[write] = proj;
        write += 1;
      }
    }
    this.projectiles.length = write;
  }

  private evaluateMatchOutcome(): void {
    const p1Alive = this.player1.isAlive;
    const p2Alive = this.player2.isAlive;

    if (!p1Alive && !p2Alive) {
      this.status = "FINISHED";
      this.outcome = { type: "DRAW", reason: "TIE_DRAW" };
      return;
    }
    if (!p2Alive) {
      this.status = "FINISHED";
      this.outcome = {
        type: "VICTORY",
        winnerSlot: "PLAYER_1",
        winnerId: this.player1.pilotId,
        loserId: this.player2.pilotId,
        reason: "OPPONENT_DESTROYED",
      };
      return;
    }
    if (!p1Alive) {
      this.status = "FINISHED";
      this.outcome = {
        type: "VICTORY",
        winnerSlot: "PLAYER_2",
        winnerId: this.player2.pilotId,
        loserId: this.player1.pilotId,
        reason: "OPPONENT_DESTROYED",
      };
      return;
    }

    if (this.matchTimeRemainingSec <= DuelEngineSim.FIXED_DT_EPSILON) {
      this.matchTimeRemainingSec = 0;
      this.status = "FINISHED";
      const ratio1 = effectiveDurabilityRatio(this.player1);
      const ratio2 = effectiveDurabilityRatio(this.player2);
      if (Math.abs(ratio1 - ratio2) < 0.0005) {
        this.outcome = { type: "DRAW", reason: "TIE_DRAW" };
      } else if (ratio1 > ratio2) {
        this.outcome = {
          type: "VICTORY",
          winnerSlot: "PLAYER_1",
          winnerId: this.player1.pilotId,
          loserId: this.player2.pilotId,
          reason: "TIME_EXPIRED_HIGHER_HP",
        };
      } else {
        this.outcome = {
          type: "VICTORY",
          winnerSlot: "PLAYER_2",
          winnerId: this.player2.pilotId,
          loserId: this.player1.pilotId,
          reason: "TIME_EXPIRED_HIGHER_HP",
        };
      }
    }
  }

  private addProjectile(proj: SimProjectile): void {
    if (this.projectiles.length >= DuelEngineSim.MAX_PROJECTILES) {
      this.projectiles.shift();
    }
    this.projectiles.push(proj);
  }

  private pilotById(pilotId: string): SimPilotState | null {
    if (pilotId === this.player1.pilotId) return this.player1;
    if (pilotId === this.player2.pilotId) return this.player2;
    return null;
  }

  private opponentOf(pilotId: string): SimPilotState | null {
    if (pilotId === this.player1.pilotId) return this.player2;
    if (pilotId === this.player2.pilotId) return this.player1;
    return null;
  }
}

function hitRadiusForKind(kind: ProjectileKind): number {
  switch (kind) {
    case "AUTOCANNON":
      return 5.4;
    case "PLASMA_OVERDRIVE":
      return 5.6;
    case "MRL_ROCKET":
      return 5.6;
    case "GUIDED_MISSILE":
      return 5.8;
  }
}

function hitOverdriveGain(kind: ProjectileKind): number {
  switch (kind) {
    case "AUTOCANNON":
      return 2.0;
    case "MRL_ROCKET":
      return 5.0;
    case "GUIDED_MISSILE":
      return 10.0;
    case "PLASMA_OVERDRIVE":
      return 0;
  }
}

function isProjectileHittingPilot(
  px: number,
  py: number,
  pz: number,
  ax: number,
  ay: number,
  az: number,
  bx: number,
  by: number,
  bz: number,
  hitRadiusXY: number
): boolean {
  const abx = bx - ax;
  const aby = by - ay;
  const abLenSq = abx * abx + aby * aby;
  const t = abLenSq <= 0.00001 ? 0 : clamp(((px - ax) * abx + (py - ay) * aby) / abLenSq, 0, 1);
  const closestX = ax + abx * t;
  const closestY = ay + aby * t;
  const closestZ = az + (bz - az) * t;
  const dx = px - closestX;
  const dy = py - closestY;
  return dx * dx + dy * dy <= hitRadiusXY * hitRadiusXY && Math.abs(pz - closestZ) <= DuelEngineSim.Z_HIT_TOLERANCE;
}
