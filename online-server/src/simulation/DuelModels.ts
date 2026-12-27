import type {
  DuelMatchStatus,
  DuelStatBalanceMode,
  DuelWinReason,
  EmpireType,
  HelicopterClass,
  PilotSlot,
} from "../network/Protocol";

/**
 * Exact reference stats mirrored from Android app/src/main/java/com/example/game/model/Models.kt
 * and app/src/main/java/com/example/game/duel/model/DuelModels.kt.
 * DO NOT alter balance values here without owner approval and matching Kotlin changes.
 */

export interface HelicopterClassStats {
  readonly id: string;
  readonly baseHealth: number;
  readonly baseArmor: number;
  readonly baseSpeed: number;
  readonly baseMgDamage: number;
  readonly baseMissileDamage: number;
  readonly baseRocketCapacity: number;
  readonly baseMissileCapacity: number;
  readonly baseShield: number;
  readonly nativeMgFireRate: number;
  readonly nativeBaseRocketDamage: number;
  readonly classRadarRangeBonus: number;
  readonly classLockSpeedBonus: number;
}

export const HELICOPTER_CLASS_STATS: Readonly<Record<HelicopterClass, HelicopterClassStats>> =
  Object.freeze({
    SCOUT: Object.freeze({
      id: "helo_scout",
      baseHealth: 75,
      baseArmor: 35,
      baseSpeed: 35,
      baseMgDamage: 10,
      baseMissileDamage: 65,
      baseRocketCapacity: 12,
      baseMissileCapacity: 6,
      baseShield: 40,
      nativeMgFireRate: 0.1,
      nativeBaseRocketDamage: 45,
      classRadarRangeBonus: 10,
      classLockSpeedBonus: 0.5,
    }),
    HEAVY_GUNSHIP: Object.freeze({
      id: "helo_heavy",
      baseHealth: 150,
      baseArmor: 100,
      baseSpeed: 23,
      baseMgDamage: 18,
      baseMissileDamage: 110,
      baseRocketCapacity: 24,
      baseMissileCapacity: 12,
      baseShield: 80,
      nativeMgFireRate: 0.09,
      nativeBaseRocketDamage: 68,
      classRadarRangeBonus: 0,
      classLockSpeedBonus: 0,
    }),
    STEALTH: Object.freeze({
      id: "helo_stealth",
      baseHealth: 90,
      baseArmor: 50,
      baseSpeed: 30,
      baseMgDamage: 14,
      baseMissileDamage: 95,
      baseRocketCapacity: 16,
      baseMissileCapacity: 8,
      baseShield: 60,
      nativeMgFireRate: 0.095,
      nativeBaseRocketDamage: 56,
      classRadarRangeBonus: 15,
      classLockSpeedBonus: 1.0,
    }),
    ULTIMATE_WAR: Object.freeze({
      id: "helo_ultimate",
      baseHealth: 130,
      baseArmor: 85,
      baseSpeed: 33,
      baseMgDamage: 22,
      baseMissileDamage: 130,
      baseRocketCapacity: 20,
      baseMissileCapacity: 10,
      baseShield: 120,
      nativeMgFireRate: 0.08,
      nativeBaseRocketDamage: 75,
      classRadarRangeBonus: 5,
      classLockSpeedBonus: 0.25,
    }),
  });

export interface ClassMovementTuning {
  readonly speedMultiplier: number;
  readonly backwardSpeedScale: number;
  readonly normalAccelRate: number;
  readonly backwardAccelRate: number;
  readonly reverseAccelRate: number;
  readonly decelRate: number;
  readonly turnRateRadPerSec: number;
  readonly bankSmoothRate: number;
  readonly pitchSmoothRate: number;
  readonly maxBankDegrees: number;
  readonly maxPitchDegrees: number;
}

export const DUEL_MOVEMENT_TUNING: Readonly<Record<HelicopterClass, ClassMovementTuning>> =
  Object.freeze({
    SCOUT: Object.freeze({
      speedMultiplier: 1.48,
      backwardSpeedScale: 0.96,
      normalAccelRate: 22.0,
      backwardAccelRate: 23.0,
      reverseAccelRate: 30.0,
      decelRate: 19.0,
      turnRateRadPerSec: 7.4,
      bankSmoothRate: 15.0,
      pitchSmoothRate: 13.0,
      maxBankDegrees: 26,
      maxPitchDegrees: 12,
    }),
    STEALTH: Object.freeze({
      speedMultiplier: 1.42,
      backwardSpeedScale: 0.95,
      normalAccelRate: 20.0,
      backwardAccelRate: 21.0,
      reverseAccelRate: 27.5,
      decelRate: 17.5,
      turnRateRadPerSec: 6.6,
      bankSmoothRate: 14.0,
      pitchSmoothRate: 12.0,
      maxBankDegrees: 24,
      maxPitchDegrees: 11,
    }),
    ULTIMATE_WAR: Object.freeze({
      speedMultiplier: 1.38,
      backwardSpeedScale: 0.94,
      normalAccelRate: 18.5,
      backwardAccelRate: 19.5,
      reverseAccelRate: 25.5,
      decelRate: 16.0,
      turnRateRadPerSec: 5.8,
      bankSmoothRate: 13.0,
      pitchSmoothRate: 11.0,
      maxBankDegrees: 22,
      maxPitchDegrees: 10.5,
    }),
    HEAVY_GUNSHIP: Object.freeze({
      speedMultiplier: 1.30,
      backwardSpeedScale: 0.92,
      normalAccelRate: 15.5,
      backwardAccelRate: 16.5,
      reverseAccelRate: 22.0,
      decelRate: 14.0,
      turnRateRadPerSec: 4.6,
      bankSmoothRate: 11.0,
      pitchSmoothRate: 10.0,
      maxBankDegrees: 19,
      maxPitchDegrees: 9,
    }),
  });

export interface HelicopterUpgrades {
  engineLevel: number;
  armorLevel: number;
  weaponLevel: number;
  defenseLevel: number;
  radarLevel: number;
}

export const DEFAULT_UPGRADES: Readonly<HelicopterUpgrades> = Object.freeze({
  engineLevel: 1,
  armorLevel: 1,
  weaponLevel: 1,
  defenseLevel: 1,
  radarLevel: 1,
});

export interface DuelPilotLoadoutInput {
  pilotId: string;
  callsign: string;
  heloClass: HelicopterClass;
  upgrades?: HelicopterUpgrades;
}

export interface DuelEngineConfig {
  minX: number;
  maxX: number;
  minY: number;
  maxY: number;
  edgeMarginY: number;
  minStartingDistance: number;
  startingDistance: number;
  aiMinSeparationDistance: number;
  endlessArena: boolean;
  enforceAiStandoff: boolean;
  enforceSymmetricSpacing?: boolean;
  matchDurationSec: number;
  countdownSec: number;
  statBalanceMode: DuelStatBalanceMode;
  empire: EmpireType;
}

export const DEFAULT_DUEL_ENGINE_CONFIG: DuelEngineConfig = Object.freeze({
  minX: -220,
  maxX: 220,
  minY: -560,
  maxY: 560,
  edgeMarginY: 12,
  minStartingDistance: 24,
  startingDistance: 840, // 84 * 10
  aiMinSeparationDistance: 108,
  endlessArena: true,
  enforceAiStandoff: true,
  enforceSymmetricSpacing: false,
  matchDurationSec: 180,
  countdownSec: 5,
  statBalanceMode: "STANDARDIZED",
  empire: "DRAGON",
});

export const MIN_AI_SEPARATION_FLOOR = 14;
export const DEFAULT_FLIGHT_ALTITUDE_Z = 9.5;
export const SHIELD_REGEN_DELAY_SEC = 1.5;

export const STAT_CALC_CONSTANTS = Object.freeze({
  STANDARD_BASE_POOL: 600,
  STANDARD_SPEED_REF: 30,
  STANDARD_TANK_WEIGHT: 0.015,
  STANDARD_TWIN_MG_DPS: 100,
  STANDARD_ROCKET_BASE_DAMAGE: 16,
  STANDARD_MISSILE_BASE_DAMAGE: 18,
  STANDARD_SHIELD_RECHARGE_RATE: 12,
  STANDARD_RADAR_BASE_RANGE: 65,
  STANDARD_RADAR_BASE_LOCK_SPEED: 3.5,

  HANGAR_HEALTH_DUEL_SCALE: 2.5,
  HANGAR_ARMOR_DUEL_SCALE: 1.6,
  HANGAR_SHIELD_DUEL_SCALE: 1.4,
  HANGAR_MG_DUEL_SCALE: 0.32,
  HANGAR_ROCKET_DUEL_SCALE: 0.28,
  HANGAR_MISSILE_DUEL_SCALE: 0.22,

  ROCKET_COOLDOWN_SEC: 2.6,
  ROCKET_RECHARGE_SEC: 1.5,
  MISSILE_COOLDOWN_SEC: 3.6,
  MISSILE_RECHARGE_SEC: 3.0,
  FLARE_COOLDOWN_SEC: 8.0,
});

export interface DuelComputedStats {
  maxHealth: number;
  maxArmor: number;
  maxShield: number;
  shieldRechargeRate: number;
  flightSpeed: number;
  mgDamage: number;
  mgFireRate: number;
  rocketDamage: number;
  maxRocketAmmo: number;
  rocketCooldownMax: number;
  rocketRechargeInterval: number;
  missileDamage: number;
  maxMissileAmmo: number;
  missileCooldownMax: number;
  missileRechargeInterval: number;
  flareCooldownMax: number;
  radarRange: number;
  lockSpeed: number;
  powerRating: number;
}

export function clamp(v: number, min: number, max: number): number {
  return v < min ? min : v > max ? max : v;
}

function clampUpgradeLevel(level: number): number {
  return clamp(Math.trunc(Number.isFinite(level) ? level : 1), 1, 5);
}

export function computePowerRating(
  maxHealth: number,
  maxArmor: number,
  maxShield: number,
  mgDamage: number,
  mgFireRate: number,
  rocketDamage: number,
  missileDamage: number,
  flightSpeed: number,
  radarRange: number
): number {
  const effectivePool = maxHealth + maxArmor + maxShield;
  const twinMgDps = (2 * mgDamage) / Math.max(0.01, mgFireRate);
  const burstScore = rocketDamage * 4 + missileDamage * 2;
  const mobilitySensorScore = flightSpeed * 4 + radarRange * 1.5;
  return Math.round(effectivePool + twinMgDps * 0.75 + burstScore * 0.5 + mobilitySensorScore);
}

export function computeDuelStats(
  heloClass: HelicopterClass,
  balanceMode: DuelStatBalanceMode,
  upgrades: HelicopterUpgrades = DEFAULT_UPGRADES
): DuelComputedStats {
  const s = HELICOPTER_CLASS_STATS[heloClass];

  if (balanceMode === "STANDARDIZED") {
    const rawPool = s.baseHealth + s.baseArmor + s.baseShield;
    const targetPool =
      STAT_CALC_CONSTANTS.STANDARD_BASE_POOL *
      (1 + (STAT_CALC_CONSTANTS.STANDARD_SPEED_REF - s.baseSpeed) * STAT_CALC_CONSTANTS.STANDARD_TANK_WEIGHT);

    const maxHealth = targetPool * (s.baseHealth / rawPool);
    const maxArmor = targetPool * (s.baseArmor / rawPool);
    const maxShield = targetPool * (s.baseShield / rawPool);
    const shieldRechargeRate = STAT_CALC_CONSTANTS.STANDARD_SHIELD_RECHARGE_RATE;

    // Equalized Lv3 engine speed: base * (1 + (3 - 1) * 0.08) = base * 1.16
    const flightSpeed = s.baseSpeed * (1.0 + 2 * 0.08);
    const mgFireRate = s.nativeMgFireRate;
    const mgDamage = (STAT_CALC_CONSTANTS.STANDARD_TWIN_MG_DPS * mgFireRate) / 2;
    const rocketDamage =
      STAT_CALC_CONSTANTS.STANDARD_ROCKET_BASE_DAMAGE * (0.85 + 0.15 * (s.nativeBaseRocketDamage / 45));
    const maxRocketAmmo = s.baseRocketCapacity;
    const missileDamage =
      STAT_CALC_CONSTANTS.STANDARD_MISSILE_BASE_DAMAGE * (0.85 + 0.15 * (s.baseMissileDamage / 65));
    const maxMissileAmmo = s.baseMissileCapacity;
    const radarRange = STAT_CALC_CONSTANTS.STANDARD_RADAR_BASE_RANGE + s.classRadarRangeBonus;
    const lockSpeed = STAT_CALC_CONSTANTS.STANDARD_RADAR_BASE_LOCK_SPEED + s.classLockSpeedBonus;

    return {
      maxHealth,
      maxArmor,
      maxShield,
      shieldRechargeRate,
      flightSpeed,
      mgDamage,
      mgFireRate,
      rocketDamage,
      maxRocketAmmo,
      rocketCooldownMax: STAT_CALC_CONSTANTS.ROCKET_COOLDOWN_SEC,
      rocketRechargeInterval: STAT_CALC_CONSTANTS.ROCKET_RECHARGE_SEC,
      missileDamage,
      maxMissileAmmo,
      missileCooldownMax: STAT_CALC_CONSTANTS.MISSILE_COOLDOWN_SEC,
      missileRechargeInterval: STAT_CALC_CONSTANTS.MISSILE_RECHARGE_SEC,
      flareCooldownMax: STAT_CALC_CONSTANTS.FLARE_COOLDOWN_SEC,
      radarRange,
      lockSpeed,
      powerRating: computePowerRating(
        maxHealth,
        maxArmor,
        maxShield,
        mgDamage,
        mgFireRate,
        rocketDamage,
        missileDamage,
        flightSpeed,
        radarRange
      ),
    };
  }

  // HANGAR_SCALED / POWER_BRACKET
  const engineLevel = clampUpgradeLevel(upgrades.engineLevel);
  const armorLevel = clampUpgradeLevel(upgrades.armorLevel);
  const weaponLevel = clampUpgradeLevel(upgrades.weaponLevel);
  const defenseLevel = clampUpgradeLevel(upgrades.defenseLevel);
  const radarLevel = clampUpgradeLevel(upgrades.radarLevel);

  const maxHealth =
    s.baseHealth * (1 + (armorLevel - 1) * 0.12) * STAT_CALC_CONSTANTS.HANGAR_HEALTH_DUEL_SCALE;
  const maxArmor =
    s.baseArmor * (1 + (armorLevel - 1) * 0.12) * STAT_CALC_CONSTANTS.HANGAR_ARMOR_DUEL_SCALE;
  const maxShield =
    s.baseShield * (1 + (defenseLevel - 1) * 0.15) * STAT_CALC_CONSTANTS.HANGAR_SHIELD_DUEL_SCALE;
  const shieldRechargeRate = 6 + defenseLevel * 2;
  const flightSpeed = s.baseSpeed * (1 + (engineLevel - 1) * 0.08);
  const mgFireRate = s.nativeMgFireRate;
  const mgDamage =
    s.baseMgDamage * (1 + (weaponLevel - 1) * 0.1) * STAT_CALC_CONSTANTS.HANGAR_MG_DUEL_SCALE;
  const rocketDamage =
    s.nativeBaseRocketDamage *
    (1 + (weaponLevel - 1) * 0.12) *
    STAT_CALC_CONSTANTS.HANGAR_ROCKET_DUEL_SCALE;
  const maxRocketAmmo = s.baseRocketCapacity + (weaponLevel - 1) * 4;
  const missileDamage =
    s.baseMissileDamage * (1 + (weaponLevel - 1) * 0.1) * STAT_CALC_CONSTANTS.HANGAR_MISSILE_DUEL_SCALE;
  const maxMissileAmmo = s.baseMissileCapacity + Math.trunc((weaponLevel - 1) / 2);
  const radarRange = 35 + radarLevel * 10 + s.classRadarRangeBonus;
  const lockSpeed = 2.0 + radarLevel * 0.5 + s.classLockSpeedBonus;

  return {
    maxHealth,
    maxArmor,
    maxShield,
    shieldRechargeRate,
    flightSpeed,
    mgDamage,
    mgFireRate,
    rocketDamage,
    maxRocketAmmo,
    rocketCooldownMax: STAT_CALC_CONSTANTS.ROCKET_COOLDOWN_SEC,
    rocketRechargeInterval: STAT_CALC_CONSTANTS.ROCKET_RECHARGE_SEC,
    missileDamage,
    maxMissileAmmo,
    missileCooldownMax: STAT_CALC_CONSTANTS.MISSILE_COOLDOWN_SEC,
    missileRechargeInterval: STAT_CALC_CONSTANTS.MISSILE_RECHARGE_SEC,
    flareCooldownMax: STAT_CALC_CONSTANTS.FLARE_COOLDOWN_SEC,
    radarRange,
    lockSpeed,
    powerRating: computePowerRating(
      maxHealth,
      maxArmor,
      maxShield,
      mgDamage,
      mgFireRate,
      rocketDamage,
      missileDamage,
      flightSpeed,
      radarRange
    ),
  };
}

export function resolveClampedStartingDistance(config: DuelEngineConfig): number {
  const arenaYSpan = Math.max(0, config.maxY - config.minY);
  const maxSafeDistance = Math.max(0, arenaYSpan - 2 * Math.max(0, config.edgeMarginY));
  const minSafeDistance = Math.min(Math.max(0, config.minStartingDistance), maxSafeDistance);
  return clamp(config.startingDistance, minSafeDistance, maxSafeDistance);
}

export function resolveAiMinSeparationDistance(config: DuelEngineConfig): number {
  if (config.endlessArena) {
    return Number.isFinite(config.aiMinSeparationDistance)
      ? Math.max(MIN_AI_SEPARATION_FLOOR, config.aiMinSeparationDistance)
      : 108;
  }
  const minArenaSpan = Math.min(Math.max(0, config.maxX - config.minX), Math.max(0, config.maxY - config.minY));
  const maxSafeRadius = Math.max(MIN_AI_SEPARATION_FLOOR, minArenaSpan * 0.45);
  return Number.isFinite(config.aiMinSeparationDistance)
    ? clamp(config.aiMinSeparationDistance, MIN_AI_SEPARATION_FLOOR, maxSafeRadius)
    : clamp(108, MIN_AI_SEPARATION_FLOOR, maxSafeRadius);
}

export function computeSpawnYCoordinates(config: DuelEngineConfig): [number, number] {
  const clampedDistance = resolveClampedStartingDistance(config);
  const centerY = (config.minY + config.maxY) * 0.5;
  const halfDistance = clampedDistance * 0.5;
  return [centerY - halfDistance, centerY + halfDistance];
}

export type ProjectileKind =
  | "AUTOCANNON"
  | "PLASMA_OVERDRIVE"
  | "MRL_ROCKET"
  | "GUIDED_MISSILE";

export interface SimInputState {
  moveX: number;
  moveY: number;
  isFiringMg: boolean;
  fireMgTap: boolean;
  fireRockets: boolean;
  fireMissile: boolean;
  activateFlare: boolean;
  activateOverdrive: boolean;
}

export const EMPTY_SIM_INPUT: Readonly<SimInputState> = Object.freeze({
  moveX: 0,
  moveY: 0,
  isFiringMg: false,
  fireMgTap: false,
  fireRockets: false,
  fireMissile: false,
  activateFlare: false,
  activateOverdrive: false,
});

export interface SimProjectile {
  id: number;
  ownerSlot: PilotSlot;
  ownerId: string;
  targetId: string | null;
  kind: ProjectileKind;
  x: number;
  y: number;
  z: number;
  vx: number;
  vy: number;
  vz: number;
  damage: number;
  splashRadius: number;
  life: number;
  homingTurnRate: number;
  maxSpeed: number;
}

export interface DamageBreakdown {
  incomingDamage: number;
  shieldAbsorbed: number;
  armorAbsorbed: number;
  healthDamage: number;
  defeated: boolean;
}

export interface SimPilotState {
  pilotId: string;
  slot: PilotSlot;
  callsign: string;
  heloClass: HelicopterClass;
  x: number;
  y: number;
  z: number;
  vx: number;
  vy: number;
  vz: number;
  facingSign: number;
  headingAngle: number;
  rollAngle: number;
  pitchAngle: number;
  mainRotorAngle: number;
  tailRotorAngle: number;

  health: number;
  maxHealth: number;
  armor: number;
  maxArmor: number;
  shield: number;
  maxShield: number;
  shieldRechargeRate: number;
  shieldRegenDelayTimer: number;
  flightSpeed: number;

  mgDamage: number;
  mgFireRate: number;
  mgCooldown: number;
  muzzleFlashTimer: number;

  rocketDamage: number;
  rocketAmmo: number;
  maxRocketAmmo: number;
  rocketCooldown: number;
  rocketCooldownMax: number;
  rocketRechargeTimer: number;
  rocketRechargeInterval: number;

  missileDamage: number;
  missileAmmo: number;
  maxMissileAmmo: number;
  missileCooldown: number;
  missileCooldownMax: number;
  missileRechargeTimer: number;
  missileRechargeInterval: number;
  nextMissilePodLeft: boolean;

  flareCooldown: number;
  flareCooldownMax: number;
  flareActiveTimer: number;

  overdriveCharge: number;
  overdriveBeamTimer: number;

  lockedTargetId: string | null;
  lockProgress: number;
  radarRange: number;
  lockSpeed: number;

  hitFlashTimer: number;
  isAlive: boolean;
  powerRating: number;
}

export function createSimPilotState(
  loadout: DuelPilotLoadoutInput,
  slot: PilotSlot,
  spawnY: number,
  balanceMode: DuelStatBalanceMode
): SimPilotState {
  const stats = computeDuelStats(loadout.heloClass, balanceMode, loadout.upgrades ?? DEFAULT_UPGRADES);
  const facingSign = slot === "PLAYER_1" ? 1 : -1;
  const headingAngle = slot === "PLAYER_1" ? 0 : Math.PI;
  return {
    pilotId: loadout.pilotId,
    slot,
    callsign: loadout.callsign,
    heloClass: loadout.heloClass,
    x: 0,
    y: spawnY,
    z: DEFAULT_FLIGHT_ALTITUDE_Z,
    vx: 0,
    vy: 0,
    vz: 0,
    facingSign,
    headingAngle,
    rollAngle: 0,
    pitchAngle: 0,
    mainRotorAngle: 0,
    tailRotorAngle: 0,

    health: stats.maxHealth,
    maxHealth: stats.maxHealth,
    armor: stats.maxArmor,
    maxArmor: stats.maxArmor,
    shield: stats.maxShield,
    maxShield: stats.maxShield,
    shieldRechargeRate: stats.shieldRechargeRate,
    shieldRegenDelayTimer: 0,
    flightSpeed: stats.flightSpeed,

    mgDamage: stats.mgDamage,
    mgFireRate: stats.mgFireRate,
    mgCooldown: 0,
    muzzleFlashTimer: 0,

    rocketDamage: stats.rocketDamage,
    rocketAmmo: stats.maxRocketAmmo,
    maxRocketAmmo: stats.maxRocketAmmo,
    rocketCooldown: 0,
    rocketCooldownMax: stats.rocketCooldownMax,
    rocketRechargeTimer: 0,
    rocketRechargeInterval: stats.rocketRechargeInterval,

    missileDamage: stats.missileDamage,
    missileAmmo: stats.maxMissileAmmo,
    maxMissileAmmo: stats.maxMissileAmmo,
    missileCooldown: 0,
    missileCooldownMax: stats.missileCooldownMax,
    missileRechargeTimer: 0,
    missileRechargeInterval: stats.missileRechargeInterval,
    nextMissilePodLeft: true,

    flareCooldown: 0,
    flareCooldownMax: stats.flareCooldownMax,
    flareActiveTimer: 0,

    overdriveCharge: 0,
    overdriveBeamTimer: 0,

    lockedTargetId: null,
    lockProgress: 0,
    radarRange: stats.radarRange,
    lockSpeed: stats.lockSpeed,

    hitFlashTimer: 0,
    isAlive: true,
    powerRating: stats.powerRating,
  };
}

export function effectiveDurabilityRatio(pilot: SimPilotState): number {
  const maxPool = pilot.maxHealth + pilot.maxArmor + pilot.maxShield;
  if (!Number.isFinite(maxPool) || maxPool <= 0) return 0;
  const currentPool = pilot.health + pilot.armor + pilot.shield;
  if (!Number.isFinite(currentPool)) return 0;
  return clamp(currentPool / maxPool, 0, 1);
}

export function applySequentialDamage(pilot: SimPilotState, incomingDamage: number): DamageBreakdown {
  if (!pilot.isAlive || !Number.isFinite(incomingDamage) || incomingDamage <= 0) {
    return {
      incomingDamage: Number.isFinite(incomingDamage) ? Math.max(0, incomingDamage) : 0,
      shieldAbsorbed: 0,
      armorAbsorbed: 0,
      healthDamage: 0,
      defeated: !pilot.isAlive,
    };
  }

  const clampedIncoming = incomingDamage;
  const safeShield = Number.isFinite(pilot.shield) ? Math.max(0, pilot.shield) : 0;
  const safeArmor = Number.isFinite(pilot.armor) ? Math.max(0, pilot.armor) : 0;
  const safeHealth = Number.isFinite(pilot.health) ? Math.max(0, pilot.health) : 0;

  const shieldAbsorbed = Math.min(safeShield, clampedIncoming);
  pilot.shield = Math.max(0, safeShield - shieldAbsorbed);
  const afterShield = Math.max(0, clampedIncoming - shieldAbsorbed);

  const armorAbsorbed = Math.min(safeArmor, afterShield);
  pilot.armor = Math.max(0, safeArmor - armorAbsorbed);
  const afterArmor = Math.max(0, afterShield - armorAbsorbed);

  const healthDamage = Math.min(safeHealth, afterArmor);
  pilot.health = Math.max(0, safeHealth - healthDamage);
  pilot.hitFlashTimer = 0.16;
  pilot.shieldRegenDelayTimer = SHIELD_REGEN_DELAY_SEC;

  if (pilot.health <= 0) {
    pilot.health = 0;
    pilot.isAlive = false;
  }

  return {
    incomingDamage: clampedIncoming,
    shieldAbsorbed,
    armorAbsorbed,
    healthDamage,
    defeated: !pilot.isAlive,
  };
}

export type DuelOutcome =
  | { type: "NONE" }
  | { type: "VICTORY"; winnerSlot: PilotSlot; winnerId: string; loserId: string; reason: DuelWinReason }
  | { type: "DRAW"; reason: DuelWinReason };

export interface DuelEngineReadState {
  status: DuelMatchStatus;
  countdownRemainingSec: number;
  matchTimeRemainingSec: number;
  elapsedMatchSec: number;
  player1: SimPilotState;
  player2: SimPilotState;
  projectiles: readonly SimProjectile[];
  outcome: DuelOutcome;
  fixedStepCount: number;
}
