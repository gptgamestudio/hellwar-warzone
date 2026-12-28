import type {
  AuthoritativePilotSnapshot,
  DuelAiDifficulty,
  DuelMatchStatus,
  DuelWinReason,
  PilotLoadout,
  PilotSlot,
  PlayerInputPayload,
  ProjectileSnapshot,
} from "../network/Protocol";

/**
 * Exact reference constants mirrored from the existing Kotlin DuelEngine / DuelModels.
 * DO NOT alter balance values here without updating the reference Kotlin implementation.
 */
export const DUEL_REFERENCE_CONSTANTS = Object.freeze({
  BASELINE_STARTING_DISTANCE: 84,
  DEFAULT_STARTING_DISTANCE: 108, // Match fixed combat standoff distance during 5-4-3-2-1 countdown
  MIN_DUEL_SEPARATION: 14, // Physical collision floor for ALL matches (including PvP)
  DEFAULT_AI_MIN_SEPARATION_DISTANCE: 108, // +50% fixed combat spacing (symmetric in PvP, P2 standoff in AI)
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

export interface SimulationRoomConfig {
  matchId: string;
  endlessArena: boolean;
  /** Strictly FALSE for Human-vs-Human matches; TRUE only for AI fallback matches. */
  enforceAiStandoff: boolean;
  aiMinSeparationDistance: number;
  countdownSec: number;
  matchDurationSec: number;
  player1Loadout: PilotLoadout;
  player2Loadout: PilotLoadout;
  player1Uid: string;
  player2Uid: string | null;
  player1DisplayName: string;
  player2DisplayName: string;
  isAiOpponent: boolean;
  aiDifficulty?: DuelAiDifficulty;
}

export interface SimulationSnapshot {
  tick: number;
  status: DuelMatchStatus;
  remainingTimeSec: number;
  simulationAuthoritative: boolean;
  player1: AuthoritativePilotSnapshot;
  player2: AuthoritativePilotSnapshot;
  projectiles: ProjectileSnapshot[];
  outcome:
    | { decided: false }
    | {
        decided: true;
        winnerSlot: PilotSlot | null;
        isDraw: boolean;
        reason: DuelWinReason;
      };
}

export interface ICombatSimulation {
  readonly isAuthoritativeCombatImplemented: boolean;
  startMatchNow(): void;
  applyPlayerInput(slot: PilotSlot, sequence: number, input: PlayerInputPayload): void;
  step(dtSec: number): void;
  getSnapshot(): SimulationSnapshot;
  forceOutcome(winnerSlot: PilotSlot | null, reason: DuelWinReason): void;
}
