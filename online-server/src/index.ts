export { loadConfig, type ServerConfig } from "./config/Environment";
export {
  FirebaseAuthVerifier,
  type AuthenticatedIdentity,
  type AuthVerificationResult,
  type TokenVerifier,
} from "./auth/AuthVerifier";
export {
  AI_DIFFICULTIES,
  PROTOCOL_VERSION,
  SNAPSHOT_ENCODING_VERSION,
  createMessageId,
  type ClientMessage,
  type ServerMessage,
  type PilotLoadout,
  type PlayerInputPayload,
  type StateSnapshotMessage,
} from "./network/Protocol";
export {
  COMPACT_SNAPSHOT_ENCODING,
  PROJECTILE_KINDS,
  MATCH_STATUSES,
  WIN_REASONS,
  encodeCompactStateSnapshot,
  decodeCompactStateSnapshot,
  encodePilotTuple,
  encodeProjectileTuple,
  encodeOutcomeTuple,
  type CompactPilotTuple,
  type CompactProjectileTuple,
  type CompactOutcomeTuple,
  type CompactStateSnapshotMessage,
} from "./network/SnapshotCodec";
export { WebSocketGateway } from "./network/WebSocketGateway";
export { SessionRegistry } from "./sessions/SessionRegistry";
export { MatchmakingQueue } from "./matchmaking/MatchmakingQueue";
export { DuelRoomManager } from "./rooms/DuelRoomManager";
export {
  DUEL_REFERENCE_CONSTANTS,
  type ICombatSimulation,
  type SimulationRoomConfig,
  type SimulationSnapshot,
} from "./rooms/CombatSimulationInterface";
export { ReconnectManager } from "./reconnect/ReconnectManager";
export { HealthController } from "./health/HealthController";
export { validateIncomingRawMessage } from "./security/InputValidator";
export { RateLimiter } from "./security/RateLimiter";
export { Logger } from "./utils/Logger";
export { startServer, type ServerInstance } from "./ServerMain";
export {
  HELICOPTER_CLASS_STATS,
  DUEL_MOVEMENT_TUNING,
  computeDuelStats,
  applySequentialDamage,
  effectiveDurabilityRatio,
  EMPTY_SIM_INPUT,
  type DuelEngineConfig,
  type SimInputState,
  type SimPilotState,
  type SimProjectile,
} from "./simulation/DuelModels";
export { DuelEngineSim } from "./simulation/DuelEngine";
export {
  DuelAiControllerSim,
  AI_DIFFICULTY_PROFILES,
} from "./simulation/DuelAiController";
export {
  AuthoritativeCombatSimulation,
  createAuthoritativeCombatSimulation,
} from "./simulation/AuthoritativeCombatSimulation";
