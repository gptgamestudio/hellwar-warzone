"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.DUEL_REFERENCE_CONSTANTS = void 0;
/**
 * Exact reference constants mirrored from the existing Kotlin DuelEngine / DuelModels.
 * DO NOT alter balance values here without updating the reference Kotlin implementation.
 */
exports.DUEL_REFERENCE_CONSTANTS = Object.freeze({
    BASELINE_STARTING_DISTANCE: 84,
    DEFAULT_STARTING_DISTANCE: 840, // 10x baseline
    MIN_DUEL_SEPARATION: 14, // Physical collision floor for ALL matches (including PvP)
    DEFAULT_AI_MIN_SEPARATION_DISTANCE: 72, // AI fallback ONLY — never applied to PvP
    DEFAULT_FLIGHT_ALTITUDE_Z: 9.5,
    DEFAULT_MATCH_DURATION_SEC: 180,
    DEFAULT_COUNTDOWN_SEC: 5,
    SHIELD_REGEN_DELAY_SEC: 1.5,
    ROCKET_COOLDOWN_SEC: 2.6,
    ROCKET_RECHARGE_SEC: 1.5,
    MISSILE_COOLDOWN_SEC: 3.6,
    MISSILE_RECHARGE_SEC: 3.0,
    FLARE_COOLDOWN_SEC: 8.0,
    FIXED_OPPOSING_FACING_OPTION_B: true,
    ALLOW_RESPAWN: false,
    ENDLESS_ARENA: true,
});
