import { AI_DIFFICULTIES, type DuelAiDifficulty } from "../network/Protocol";
import type { LogLevel } from "../utils/Logger";

export interface ServerConfig {
  nodeEnv: string;
  host: string;
  port: number;
  firebaseProjectId: string;
  firebaseServiceAccountJson: string | null;
  googleApplicationCredentials: string | null;
  allowedOrigins: string[];
  matchmakingTimeoutMs: number;
  aiFallbackTimeoutMs: number;
  readyCheckTimeoutMs: number;
  countdownSec: number;
  matchDurationSec: number;
  reconnectGraceMs: number;
  defaultAiDifficulty: DuelAiDifficulty;
  maxConnections: number;
  maxMessageBytes: number;
  authTimeoutMs: number;
  idleSessionTimeoutMs: number;
  heartbeatIntervalMs: number;
  shutdownGraceMs: number;
  rateLimitMaxMessagesPerSec: number;
  rateLimitMaxInputsPerSec: number;
  rateLimitMaxAuthAttemptsPerMin: number;
  rateLimitMaxQueueOpsPerMin: number;
  simTickHz: number;
  stateBroadcastHz: number;
  logLevel: LogLevel;
}

function parseIntInRange(
  raw: string | undefined,
  fallback: number,
  min: number,
  max: number
): number {
  if (raw === undefined || raw.trim() === "") return fallback;
  const parsed = Number.parseInt(raw, 10);
  if (!Number.isFinite(parsed)) return fallback;
  return Math.min(max, Math.max(min, parsed));
}

function parseLogLevel(raw: string | undefined): LogLevel {
  switch ((raw ?? "").trim().toLowerCase()) {
    case "debug":
      return "debug";
    case "warn":
      return "warn";
    case "error":
      return "error";
    default:
      return "info";
  }
}

function parseOrigins(raw: string | undefined): string[] {
  if (!raw || raw.trim() === "") return [];
  return raw
    .split(",")
    .map((entry) => entry.trim().toLowerCase())
    .filter((entry) => entry.length > 0 && entry !== "*");
}

function parseAiDifficulty(raw: string | undefined): DuelAiDifficulty {
  const normalized = (raw ?? "").trim().toUpperCase();
  if ((AI_DIFFICULTIES as readonly string[]).includes(normalized)) {
    return normalized as DuelAiDifficulty;
  }
  return "VETERAN";
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): ServerConfig {
  const aiFallbackTimeoutSec = parseIntInRange(env.AI_FALLBACK_TIMEOUT_SEC, 25, 5, 300);
  const matchmakingTimeoutSec = Math.max(
    aiFallbackTimeoutSec,
    parseIntInRange(env.MATCHMAKING_TIMEOUT_SEC, 60, 10, 600)
  );
  const readyCheckTimeoutSec = parseIntInRange(env.READY_CHECK_TIMEOUT_SEC, 15, 5, 60);
  const reconnectGraceSec = parseIntInRange(env.RECONNECT_GRACE_SEC, 20, 5, 120);

  return {
    nodeEnv: (env.NODE_ENV ?? "development").trim(),
    host: (env.HOST ?? "0.0.0.0").trim(),
    port: parseIntInRange(env.PORT, 8080, 0, 65535),
    firebaseProjectId: (env.FIREBASE_PROJECT_ID ?? "hellwar-warzone").trim(),
    firebaseServiceAccountJson: env.FIREBASE_SERVICE_ACCOUNT_JSON?.trim() || null,
    googleApplicationCredentials: env.GOOGLE_APPLICATION_CREDENTIALS?.trim() || null,
    allowedOrigins: parseOrigins(env.ALLOWED_ORIGINS),
    matchmakingTimeoutMs: matchmakingTimeoutSec * 1000,
    aiFallbackTimeoutMs: aiFallbackTimeoutSec * 1000,
    readyCheckTimeoutMs: readyCheckTimeoutSec * 1000,
    countdownSec: parseIntInRange(env.COUNTDOWN_SEC, 5, 3, 15),
    matchDurationSec: parseIntInRange(env.MATCH_DURATION_SEC, 180, 30, 600),
    reconnectGraceMs: reconnectGraceSec * 1000,
    defaultAiDifficulty: parseAiDifficulty(env.DEFAULT_AI_DIFFICULTY),
    maxConnections: parseIntInRange(env.MAX_CONNECTIONS, 200, 2, 10000),
    maxMessageBytes: parseIntInRange(env.MAX_MESSAGE_BYTES, 4096, 512, 65536),
    authTimeoutMs: parseIntInRange(env.AUTH_TIMEOUT_MS, 10_000, 2_000, 60_000),
    idleSessionTimeoutMs: parseIntInRange(env.IDLE_SESSION_TIMEOUT_MS, 60_000, 5_000, 600_000),
    heartbeatIntervalMs: parseIntInRange(env.HEARTBEAT_INTERVAL_MS, 25_000, 5_000, 120_000),
    shutdownGraceMs: parseIntInRange(env.SHUTDOWN_GRACE_MS, 10_000, 1_000, 30_000),
    rateLimitMaxMessagesPerSec: parseIntInRange(env.RATE_LIMIT_MAX_MESSAGES_PER_SEC, 40, 5, 200),
    rateLimitMaxInputsPerSec: parseIntInRange(env.RATE_LIMIT_MAX_INPUTS_PER_SEC, 35, 5, 120),
    rateLimitMaxAuthAttemptsPerMin: parseIntInRange(env.RATE_LIMIT_MAX_AUTH_ATTEMPTS_PER_MIN, 6, 1, 60),
    rateLimitMaxQueueOpsPerMin: parseIntInRange(env.RATE_LIMIT_MAX_QUEUE_OPS_PER_MIN, 20, 2, 120),
    simTickHz: parseIntInRange(env.SIM_TICK_HZ, 60, 20, 120),
    stateBroadcastHz: parseIntInRange(env.STATE_BROADCAST_HZ, 20, 5, 60),
    logLevel: parseLogLevel(env.LOG_LEVEL),
  };
}
