"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.EMPTY_SIM_INPUT = exports.STAT_CALC_CONSTANTS = exports.SHIELD_REGEN_DELAY_SEC = exports.DEFAULT_FLIGHT_ALTITUDE_Z = exports.MIN_AI_SEPARATION_FLOOR = exports.DEFAULT_DUEL_ENGINE_CONFIG = exports.DEFAULT_UPGRADES = exports.DUEL_MOVEMENT_TUNING = exports.HELICOPTER_CLASS_STATS = void 0;
exports.clamp = clamp;
exports.computePowerRating = computePowerRating;
exports.computeDuelStats = computeDuelStats;
exports.resolveClampedStartingDistance = resolveClampedStartingDistance;
exports.resolveAiMinSeparationDistance = resolveAiMinSeparationDistance;
exports.computeSpawnYCoordinates = computeSpawnYCoordinates;
exports.createSimPilotState = createSimPilotState;
exports.effectiveDurabilityRatio = effectiveDurabilityRatio;
exports.applySequentialDamage = applySequentialDamage;
exports.HELICOPTER_CLASS_STATS = Object.freeze({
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
exports.DUEL_MOVEMENT_TUNING = Object.freeze({
    SCOUT: Object.freeze({
        speedMultiplier: 1.04,
        backwardSpeedScale: 0.94,
        normalAccelRate: 13.8,
        backwardAccelRate: 15.0,
        reverseAccelRate: 18.5,
        decelRate: 12.6,
        turnRateRadPerSec: 7.4,
        bankSmoothRate: 12.5,
        pitchSmoothRate: 10.5,
        maxBankDegrees: 24,
        maxPitchDegrees: 11,
    }),
    STEALTH: Object.freeze({
        speedMultiplier: 1.02,
        backwardSpeedScale: 0.93,
        normalAccelRate: 12.6,
        backwardAccelRate: 13.6,
        reverseAccelRate: 16.8,
        decelRate: 11.4,
        turnRateRadPerSec: 6.6,
        bankSmoothRate: 11.2,
        pitchSmoothRate: 9.6,
        maxBankDegrees: 22,
        maxPitchDegrees: 10,
    }),
    ULTIMATE_WAR: Object.freeze({
        speedMultiplier: 0.98,
        backwardSpeedScale: 0.91,
        normalAccelRate: 10.4,
        backwardAccelRate: 11.2,
        reverseAccelRate: 14.2,
        decelRate: 9.8,
        turnRateRadPerSec: 5.8,
        bankSmoothRate: 9.4,
        pitchSmoothRate: 8.4,
        maxBankDegrees: 20,
        maxPitchDegrees: 9.5,
    }),
    HEAVY_GUNSHIP: Object.freeze({
        speedMultiplier: 0.92,
        backwardSpeedScale: 0.88,
        normalAccelRate: 7.6,
        backwardAccelRate: 8.2,
        reverseAccelRate: 10.6,
        decelRate: 7.8,
        turnRateRadPerSec: 4.6,
        bankSmoothRate: 7.0,
        pitchSmoothRate: 6.5,
        maxBankDegrees: 17,
        maxPitchDegrees: 8,
    }),
});
exports.DEFAULT_UPGRADES = Object.freeze({
    engineLevel: 1,
    armorLevel: 1,
    weaponLevel: 1,
    defenseLevel: 1,
    radarLevel: 1,
});
exports.DEFAULT_DUEL_ENGINE_CONFIG = Object.freeze({
    minX: -220,
    maxX: 220,
    minY: -560,
    maxY: 560,
    edgeMarginY: 12,
    minStartingDistance: 24,
    startingDistance: 840, // 84 * 10
    aiMinSeparationDistance: 72,
    endlessArena: true,
    enforceAiStandoff: true,
    matchDurationSec: 180,
    countdownSec: 5,
    statBalanceMode: "STANDARDIZED",
    empire: "DRAGON",
});
exports.MIN_AI_SEPARATION_FLOOR = 14;
exports.DEFAULT_FLIGHT_ALTITUDE_Z = 9.5;
exports.SHIELD_REGEN_DELAY_SEC = 1.5;
exports.STAT_CALC_CONSTANTS = Object.freeze({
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
function clamp(v, min, max) {
    return v < min ? min : v > max ? max : v;
}
function clampUpgradeLevel(level) {
    return clamp(Math.trunc(Number.isFinite(level) ? level : 1), 1, 5);
}
function computePowerRating(maxHealth, maxArmor, maxShield, mgDamage, mgFireRate, rocketDamage, missileDamage, flightSpeed, radarRange) {
    const effectivePool = maxHealth + maxArmor + maxShield;
    const twinMgDps = (2 * mgDamage) / Math.max(0.01, mgFireRate);
    const burstScore = rocketDamage * 4 + missileDamage * 2;
    const mobilitySensorScore = flightSpeed * 4 + radarRange * 1.5;
    return Math.round(effectivePool + twinMgDps * 0.75 + burstScore * 0.5 + mobilitySensorScore);
}
function computeDuelStats(heloClass, balanceMode, upgrades = exports.DEFAULT_UPGRADES) {
    const s = exports.HELICOPTER_CLASS_STATS[heloClass];
    if (balanceMode === "STANDARDIZED") {
        const rawPool = s.baseHealth + s.baseArmor + s.baseShield;
        const targetPool = exports.STAT_CALC_CONSTANTS.STANDARD_BASE_POOL *
            (1 + (exports.STAT_CALC_CONSTANTS.STANDARD_SPEED_REF - s.baseSpeed) * exports.STAT_CALC_CONSTANTS.STANDARD_TANK_WEIGHT);
        const maxHealth = targetPool * (s.baseHealth / rawPool);
        const maxArmor = targetPool * (s.baseArmor / rawPool);
        const maxShield = targetPool * (s.baseShield / rawPool);
        const shieldRechargeRate = exports.STAT_CALC_CONSTANTS.STANDARD_SHIELD_RECHARGE_RATE;
        // Equalized Lv3 engine speed: base * (1 + (3 - 1) * 0.08) = base * 1.16
        const flightSpeed = s.baseSpeed * (1.0 + 2 * 0.08);
        const mgFireRate = s.nativeMgFireRate;
        const mgDamage = (exports.STAT_CALC_CONSTANTS.STANDARD_TWIN_MG_DPS * mgFireRate) / 2;
        const rocketDamage = exports.STAT_CALC_CONSTANTS.STANDARD_ROCKET_BASE_DAMAGE * (0.85 + 0.15 * (s.nativeBaseRocketDamage / 45));
        const maxRocketAmmo = s.baseRocketCapacity;
        const missileDamage = exports.STAT_CALC_CONSTANTS.STANDARD_MISSILE_BASE_DAMAGE * (0.85 + 0.15 * (s.baseMissileDamage / 65));
        const maxMissileAmmo = s.baseMissileCapacity;
        const radarRange = exports.STAT_CALC_CONSTANTS.STANDARD_RADAR_BASE_RANGE + s.classRadarRangeBonus;
        const lockSpeed = exports.STAT_CALC_CONSTANTS.STANDARD_RADAR_BASE_LOCK_SPEED + s.classLockSpeedBonus;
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
            rocketCooldownMax: exports.STAT_CALC_CONSTANTS.ROCKET_COOLDOWN_SEC,
            rocketRechargeInterval: exports.STAT_CALC_CONSTANTS.ROCKET_RECHARGE_SEC,
            missileDamage,
            maxMissileAmmo,
            missileCooldownMax: exports.STAT_CALC_CONSTANTS.MISSILE_COOLDOWN_SEC,
            missileRechargeInterval: exports.STAT_CALC_CONSTANTS.MISSILE_RECHARGE_SEC,
            flareCooldownMax: exports.STAT_CALC_CONSTANTS.FLARE_COOLDOWN_SEC,
            radarRange,
            lockSpeed,
            powerRating: computePowerRating(maxHealth, maxArmor, maxShield, mgDamage, mgFireRate, rocketDamage, missileDamage, flightSpeed, radarRange),
        };
    }
    // HANGAR_SCALED / POWER_BRACKET
    const engineLevel = clampUpgradeLevel(upgrades.engineLevel);
    const armorLevel = clampUpgradeLevel(upgrades.armorLevel);
    const weaponLevel = clampUpgradeLevel(upgrades.weaponLevel);
    const defenseLevel = clampUpgradeLevel(upgrades.defenseLevel);
    const radarLevel = clampUpgradeLevel(upgrades.radarLevel);
    const maxHealth = s.baseHealth * (1 + (armorLevel - 1) * 0.12) * exports.STAT_CALC_CONSTANTS.HANGAR_HEALTH_DUEL_SCALE;
    const maxArmor = s.baseArmor * (1 + (armorLevel - 1) * 0.12) * exports.STAT_CALC_CONSTANTS.HANGAR_ARMOR_DUEL_SCALE;
    const maxShield = s.baseShield * (1 + (defenseLevel - 1) * 0.15) * exports.STAT_CALC_CONSTANTS.HANGAR_SHIELD_DUEL_SCALE;
    const shieldRechargeRate = 6 + defenseLevel * 2;
    const flightSpeed = s.baseSpeed * (1 + (engineLevel - 1) * 0.08);
    const mgFireRate = s.nativeMgFireRate;
    const mgDamage = s.baseMgDamage * (1 + (weaponLevel - 1) * 0.1) * exports.STAT_CALC_CONSTANTS.HANGAR_MG_DUEL_SCALE;
    const rocketDamage = s.nativeBaseRocketDamage *
        (1 + (weaponLevel - 1) * 0.12) *
        exports.STAT_CALC_CONSTANTS.HANGAR_ROCKET_DUEL_SCALE;
    const maxRocketAmmo = s.baseRocketCapacity + (weaponLevel - 1) * 4;
    const missileDamage = s.baseMissileDamage * (1 + (weaponLevel - 1) * 0.1) * exports.STAT_CALC_CONSTANTS.HANGAR_MISSILE_DUEL_SCALE;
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
        rocketCooldownMax: exports.STAT_CALC_CONSTANTS.ROCKET_COOLDOWN_SEC,
        rocketRechargeInterval: exports.STAT_CALC_CONSTANTS.ROCKET_RECHARGE_SEC,
        missileDamage,
        maxMissileAmmo,
        missileCooldownMax: exports.STAT_CALC_CONSTANTS.MISSILE_COOLDOWN_SEC,
        missileRechargeInterval: exports.STAT_CALC_CONSTANTS.MISSILE_RECHARGE_SEC,
        flareCooldownMax: exports.STAT_CALC_CONSTANTS.FLARE_COOLDOWN_SEC,
        radarRange,
        lockSpeed,
        powerRating: computePowerRating(maxHealth, maxArmor, maxShield, mgDamage, mgFireRate, rocketDamage, missileDamage, flightSpeed, radarRange),
    };
}
function resolveClampedStartingDistance(config) {
    const arenaYSpan = Math.max(0, config.maxY - config.minY);
    const maxSafeDistance = Math.max(0, arenaYSpan - 2 * Math.max(0, config.edgeMarginY));
    const minSafeDistance = Math.min(Math.max(0, config.minStartingDistance), maxSafeDistance);
    return clamp(config.startingDistance, minSafeDistance, maxSafeDistance);
}
function resolveAiMinSeparationDistance(config) {
    if (config.endlessArena) {
        return Number.isFinite(config.aiMinSeparationDistance)
            ? Math.max(exports.MIN_AI_SEPARATION_FLOOR, config.aiMinSeparationDistance)
            : 72;
    }
    const minArenaSpan = Math.min(Math.max(0, config.maxX - config.minX), Math.max(0, config.maxY - config.minY));
    const maxSafeRadius = Math.max(exports.MIN_AI_SEPARATION_FLOOR, minArenaSpan * 0.45);
    return Number.isFinite(config.aiMinSeparationDistance)
        ? clamp(config.aiMinSeparationDistance, exports.MIN_AI_SEPARATION_FLOOR, maxSafeRadius)
        : clamp(72, exports.MIN_AI_SEPARATION_FLOOR, maxSafeRadius);
}
function computeSpawnYCoordinates(config) {
    const clampedDistance = resolveClampedStartingDistance(config);
    const centerY = (config.minY + config.maxY) * 0.5;
    const halfDistance = clampedDistance * 0.5;
    return [centerY - halfDistance, centerY + halfDistance];
}
exports.EMPTY_SIM_INPUT = Object.freeze({
    moveX: 0,
    moveY: 0,
    isFiringMg: false,
    fireMgTap: false,
    fireRockets: false,
    fireMissile: false,
    activateFlare: false,
    activateOverdrive: false,
});
function createSimPilotState(loadout, slot, spawnY, balanceMode) {
    const stats = computeDuelStats(loadout.heloClass, balanceMode, loadout.upgrades ?? exports.DEFAULT_UPGRADES);
    const facingSign = slot === "PLAYER_1" ? 1 : -1;
    const headingAngle = slot === "PLAYER_1" ? 0 : Math.PI;
    return {
        pilotId: loadout.pilotId,
        slot,
        callsign: loadout.callsign,
        heloClass: loadout.heloClass,
        x: 0,
        y: spawnY,
        z: exports.DEFAULT_FLIGHT_ALTITUDE_Z,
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
function effectiveDurabilityRatio(pilot) {
    const maxPool = pilot.maxHealth + pilot.maxArmor + pilot.maxShield;
    if (maxPool <= 0)
        return 0;
    return clamp((pilot.health + pilot.armor + pilot.shield) / maxPool, 0, 1);
}
function applySequentialDamage(pilot, incomingDamage) {
    const clampedIncoming = Math.max(0, incomingDamage);
    if (!pilot.isAlive || clampedIncoming <= 0) {
        return {
            incomingDamage: clampedIncoming,
            shieldAbsorbed: 0,
            armorAbsorbed: 0,
            healthDamage: 0,
            defeated: !pilot.isAlive,
        };
    }
    const shieldAbsorbed = Math.min(Math.max(0, pilot.shield), clampedIncoming);
    pilot.shield = Math.max(0, pilot.shield - shieldAbsorbed);
    const afterShield = Math.max(0, clampedIncoming - shieldAbsorbed);
    const armorAbsorbed = Math.min(Math.max(0, pilot.armor), afterShield);
    pilot.armor = Math.max(0, pilot.armor - armorAbsorbed);
    const afterArmor = Math.max(0, afterShield - armorAbsorbed);
    const healthDamage = Math.min(Math.max(0, pilot.health), afterArmor);
    pilot.health = Math.max(0, pilot.health - healthDamage);
    pilot.hitFlashTimer = 0.16;
    pilot.shieldRegenDelayTimer = exports.SHIELD_REGEN_DELAY_SEC;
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
