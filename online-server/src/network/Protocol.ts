import type { CompactStateSnapshotMessage } from "./SnapshotCodec";

export const PROTOCOL_VERSION = 1 as const;
export const SNAPSHOT_ENCODING_VERSION = 2 as const;

export type HelicopterClass = "SCOUT" | "HEAVY_GUNSHIP" | "STEALTH" | "ULTIMATE_WAR";
export type EmpireType = "DRAGON" | "ALIEN" | "ORC" | "HUMAN";
export type DuelStatBalanceMode = "STANDARDIZED" | "POWER_BRACKET" | "HANGAR_SCALED";
export type DuelAiDifficulty = "ROOKIE" | "TACTICAL" | "VETERAN" | "ACE";
export type PilotSlot = "PLAYER_1" | "PLAYER_2";
export type MatchOpponentType = "HUMAN" | "AI_FALLBACK";
export type DuelMatchStatus = "WAITING" | "COUNTDOWN" | "ACTIVE" | "FINISHED";
export type DuelWinReason =
  | "OPPONENT_DESTROYED"
  | "TIME_EXPIRED_HIGHER_HP"
  | "TIE_DRAW"
  | "FORFEIT";

export const HELICOPTER_CLASSES: readonly HelicopterClass[] = [
  "SCOUT",
  "HEAVY_GUNSHIP",
  "STEALTH",
  "ULTIMATE_WAR",
];

export const EMPIRE_TYPES: readonly EmpireType[] = ["DRAGON", "ALIEN", "ORC", "HUMAN"];

export const BALANCE_MODES: readonly DuelStatBalanceMode[] = [
  "STANDARDIZED",
  "POWER_BRACKET",
  "HANGAR_SCALED",
];

export const AI_DIFFICULTIES: readonly DuelAiDifficulty[] = [
  "ROOKIE",
  "TACTICAL",
  "VETERAN",
  "ACE",
];

export type ErrorCode =
  | "INVALID_JSON"
  | "MESSAGE_TOO_LARGE"
  | "PROTOCOL_MISMATCH"
  | "UNKNOWN_MESSAGE_TYPE"
  | "INVALID_PAYLOAD"
  | "UNAUTHORIZED"
  | "AUTH_FAILED"
  | "RATE_LIMITED"
  | "ALREADY_IN_QUEUE"
  | "ALREADY_IN_MATCH"
  | "NOT_IN_QUEUE"
  | "MATCH_NOT_FOUND"
  | "NOT_MATCH_PARTICIPANT"
  | "INVALID_MATCH_STATE"
  | "SESSION_CONFLICT"
  | "SERVER_FULL"
  | "SERVER_SHUTTING_DOWN"
  | "INTERNAL_ERROR";

export interface PilotLoadout {
  helicopterClass: HelicopterClass;
  empire: EmpireType;
  balanceMode: DuelStatBalanceMode;
}

export interface PlayerInputPayload {
  moveX: number;
  moveY: number;
  firePrimary: boolean;
  fireRocket: boolean;
  fireMissile: boolean;
  deployFlare: boolean;
  clientTick: number;
}

export interface BaseMessage {
  protocolVersion: typeof PROTOCOL_VERSION;
  type: string;
  messageId: string;
  serverTimeMs?: number;
}

// ---------- Client -> Server Messages ----------

export interface AuthMessage extends BaseMessage {
  type: "AUTH";
  idToken: string;
  reconnectMatchId?: string;
}

export interface QueueJoinMessage extends BaseMessage {
  type: "QUEUE_JOIN";
  loadout: PilotLoadout;
}

export interface QueueCancelMessage extends BaseMessage {
  type: "QUEUE_CANCEL";
}

export interface PlayerReadyMessage extends BaseMessage {
  type: "PLAYER_READY";
  matchId: string;
  ready: boolean;
}

export interface PlayerInputMessage extends BaseMessage {
  type: "PLAYER_INPUT";
  matchId: string;
  sequence: number;
  input: PlayerInputPayload;
}

export interface PingMessage extends BaseMessage {
  type: "PING";
  clientTimeMs: number;
}

export type ClientMessage =
  | AuthMessage
  | QueueJoinMessage
  | QueueCancelMessage
  | PlayerReadyMessage
  | PlayerInputMessage
  | PingMessage;

// ---------- Server -> Client Messages ----------

export interface OpponentSummary {
  displayName: string;
  isAiOpponent: boolean;
  opponentType: MatchOpponentType;
  aiDifficulty?: DuelAiDifficulty;
  loadout: PilotLoadout;
}

export interface AuthSuccessMessage extends BaseMessage {
  type: "AUTH_SUCCESS";
  uid: string;
  displayName: string;
  reconnectedMatchId: string | null;
  serverTimeMs: number;
}

export interface AuthFailedMessage extends BaseMessage {
  type: "AUTH_FAILED";
  code: string;
  reason: string;
  serverTimeMs: number;
}

export interface QueueJoinedMessage extends BaseMessage {
  type: "QUEUE_JOINED";
  queuePosition: number;
  aiFallbackAfterSec: number;
  matchmakingTimeoutSec: number;
  serverTimeMs: number;
}

export interface MatchFoundMessage extends BaseMessage {
  type: "MATCH_FOUND";
  matchId: string;
  opponentType: MatchOpponentType;
  isAiOpponent: boolean;
  readyTimeoutSec: number;
  opponent: OpponentSummary;
  serverTimeMs: number;
}

export interface MatchAssignedMessage extends BaseMessage {
  type: "MATCH_ASSIGNED";
  matchId: string;
  localSlot: PilotSlot;
  opponentType: MatchOpponentType;
  isAiOpponent: boolean;
  enforceAiStandoff: boolean;
  aiMinSeparationDistance: number;
  endlessArena: boolean;
  countdownSec: number;
  matchDurationSec: number;
  simulationReady: boolean;
  serverTimeMs: number;
}

export interface CountdownMessage extends BaseMessage {
  type: "COUNTDOWN";
  matchId: string;
  secondsRemaining: number;
  serverTimeMs: number;
}

export interface MatchStartMessage extends BaseMessage {
  type: "MATCH_START";
  matchId: string;
  matchDurationSec: number;
  simulationReady: boolean;
  serverTimeMs: number;
}

export interface ProjectileSnapshot {
  id: number;
  ownerSlot: PilotSlot;
  kind: "AUTOCANNON" | "PLASMA_OVERDRIVE" | "MRL_ROCKET" | "GUIDED_MISSILE";
  x: number;
  y: number;
  z: number;
  vx: number;
  vy: number;
  vz: number;
  targetSlot: PilotSlot | null;
}

export interface AuthoritativePilotSnapshot {
  slot: PilotSlot;
  x: number;
  y: number;
  z: number;
  vx: number;
  vy: number;
  headingAngle: number;
  rollAngle: number;
  pitchAngle: number;
  hp: number;
  maxHp: number;
  armor: number;
  maxArmor: number;
  shield: number;
  maxShield: number;
  alive: boolean;
  isAi: boolean;
  rocketAmmo: number;
  missileAmmo: number;
  rocketCd: number;
  missileCd: number;
  flareCd: number;
  flareActive: boolean;
  flareTimer: number;
  nextMissileLeft: boolean;
  lockProgress: number;
  lockedTargetSlot: PilotSlot | null;
  lastAckSequence: number;
}

export interface SnapshotOutcomeSummary {
  winnerSlot: PilotSlot | null;
  isDraw: boolean;
  reason: DuelWinReason;
}

export interface StateSnapshotMessage extends BaseMessage {
  type: "STATE_SNAPSHOT";
  matchId: string;
  tick: number;
  status: DuelMatchStatus;
  remainingTimeSec: number;
  simulationAuthoritative: boolean;
  player1: AuthoritativePilotSnapshot;
  player2: AuthoritativePilotSnapshot;
  projectiles: ProjectileSnapshot[];
  outcome: SnapshotOutcomeSummary | null;
  serverTimeMs: number;
}

export interface OpponentDisconnectedMessage extends BaseMessage {
  type: "OPPONENT_DISCONNECTED";
  matchId: string;
  gracePeriodSec: number;
  expiresAtServerMs: number;
  serverTimeMs: number;
}

export interface OpponentReconnectingMessage extends BaseMessage {
  type: "OPPONENT_RECONNECTING";
  matchId: string;
  remainingGraceSec: number;
  serverTimeMs: number;
}

export interface OpponentReconnectedMessage extends BaseMessage {
  type: "OPPONENT_RECONNECTED";
  matchId: string;
  serverTimeMs: number;
}

export interface MatchResultMessage extends BaseMessage {
  type: "MATCH_RESULT";
  matchId: string;
  winnerUid: string | null;
  loserUid: string | null;
  winnerSlot: PilotSlot | null;
  isDraw: boolean;
  isAiOpponent: boolean;
  reason: DuelWinReason;
  serverTimeMs: number;
}

export interface PongMessage extends BaseMessage {
  type: "PONG";
  clientTimeMs: number;
  serverTimeMs: number;
}

export interface ErrorMessage extends BaseMessage {
  type: "ERROR";
  code: ErrorCode;
  message: string;
  matchId?: string;
  serverTimeMs: number;
}

export type ServerMessage =
  | AuthSuccessMessage
  | AuthFailedMessage
  | QueueJoinedMessage
  | MatchFoundMessage
  | MatchAssignedMessage
  | CountdownMessage
  | MatchStartMessage
  | StateSnapshotMessage
  | CompactStateSnapshotMessage
  | OpponentDisconnectedMessage
  | OpponentReconnectingMessage
  | OpponentReconnectedMessage
  | MatchResultMessage
  | PongMessage
  | ErrorMessage;

let messageCounter = 0;

export function createMessageId(prefix = "srv"): string {
  messageCounter = (messageCounter + 1) >>> 0;
  return `${prefix}-${Date.now().toString(36)}-${messageCounter.toString(36)}`;
}
