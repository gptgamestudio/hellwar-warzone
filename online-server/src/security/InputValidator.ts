import {
  BALANCE_MODES,
  EMPIRE_TYPES,
  HELICOPTER_CLASSES,
  PROTOCOL_VERSION,
  type ClientMessage,
  type DuelStatBalanceMode,
  type EmpireType,
  type ErrorCode,
  type HelicopterClass,
  type PilotLoadout,
  type PlayerInputPayload,
} from "../network/Protocol";

export type ValidationResult<T> =
  | { ok: true; value: T }
  | { ok: false; code: ErrorCode; message: string };

const FORBIDDEN_KEYS = new Set(["__proto__", "constructor", "prototype"]);
const SAFE_ID_PATTERN = /^[A-Za-z0-9\-_]{1,128}$/;
const MAX_TOKEN_LENGTH = 4096;
const MAX_SEQ_NUMBER = 1_000_000_000;

function isPlainObject(value: unknown): value is Record<string, unknown> {
  if (typeof value !== "object" || value === null || Array.isArray(value)) return false;
  for (const key of Object.keys(value)) {
    if (FORBIDDEN_KEYS.has(key)) return false;
  }
  return true;
}

function isFiniteNumberInRange(value: unknown, min: number, max: number): value is number {
  return typeof value === "number" && Number.isFinite(value) && value >= min && value <= max;
}

function isNonNegativeInt(value: unknown, max: number): value is number {
  return typeof value === "number" && Number.isInteger(value) && value >= 0 && value <= max;
}

function isSafeString(value: unknown, minLen: number, maxLen: number): value is string {
  return typeof value === "string" && value.length >= minLen && value.length <= maxLen;
}

function validateLoadout(raw: unknown): PilotLoadout | null {
  if (!isPlainObject(raw)) return null;
  const helicopterClass = raw.helicopterClass;
  const empire = raw.empire;
  const balanceMode = raw.balanceMode ?? "STANDARDIZED";

  if (!HELICOPTER_CLASSES.includes(helicopterClass as HelicopterClass)) return null;
  if (!EMPIRE_TYPES.includes(empire as EmpireType)) return null;
  if (!BALANCE_MODES.includes(balanceMode as DuelStatBalanceMode)) return null;

  return {
    helicopterClass: helicopterClass as HelicopterClass,
    empire: empire as EmpireType,
    balanceMode: balanceMode as DuelStatBalanceMode,
  };
}

// Authoritative fields that clients are strictly forbidden from supplying.
const FORBIDDEN_CLIENT_INPUT_FIELDS = [
  "hp",
  "health",
  "armor",
  "shield",
  "damage",
  "kills",
  "winner",
  "result",
  "x",
  "y",
  "z",
  "vx",
  "vy",
  "vz",
  "velocity",
  "position",
  "hitConfirm",
  "lockedTarget",
  "flareActive",
  "cooldown",
  "uid",
];

function validatePlayerInput(raw: unknown): PlayerInputPayload | null {
  if (!isPlainObject(raw)) return null;

  for (const forbidden of FORBIDDEN_CLIENT_INPUT_FIELDS) {
    if (forbidden in raw) return null;
  }

  if (!isFiniteNumberInRange(raw.moveX, -1, 1)) return null;
  if (!isFiniteNumberInRange(raw.moveY, -1, 1)) return null;
  if (typeof raw.firePrimary !== "boolean") return null;
  if (typeof raw.fireRocket !== "boolean") return null;
  if (typeof raw.fireMissile !== "boolean") return null;
  if (typeof raw.deployFlare !== "boolean") return null;
  if (!isNonNegativeInt(raw.clientTick, MAX_SEQ_NUMBER)) return null;

  return {
    moveX: raw.moveX,
    moveY: raw.moveY,
    firePrimary: raw.firePrimary,
    fireRocket: raw.fireRocket,
    fireMissile: raw.fireMissile,
    deployFlare: raw.deployFlare,
    clientTick: raw.clientTick,
  };
}

export function validateIncomingRawMessage(
  rawBytes: Buffer | string,
  maxBytes: number
): ValidationResult<ClientMessage> {
  const byteLength = typeof rawBytes === "string" ? Buffer.byteLength(rawBytes, "utf8") : rawBytes.byteLength;
  if (byteLength > maxBytes) {
    return {
      ok: false,
      code: "MESSAGE_TOO_LARGE",
      message: `Message exceeds ${maxBytes} byte limit.`,
    };
  }

  let parsed: unknown;
  try {
    const text = typeof rawBytes === "string" ? rawBytes : rawBytes.toString("utf8");
    parsed = JSON.parse(text);
  } catch {
    return {
      ok: false,
      code: "INVALID_JSON",
      message: "Message must be valid JSON.",
    };
  }

  if (!isPlainObject(parsed)) {
    return {
      ok: false,
      code: "INVALID_PAYLOAD",
      message: "Message body must be a JSON object.",
    };
  }

  if (parsed.protocolVersion !== PROTOCOL_VERSION) {
    return {
      ok: false,
      code: "PROTOCOL_MISMATCH",
      message: `Unsupported protocolVersion. Expected ${PROTOCOL_VERSION}.`,
    };
  }

  if (!isSafeString(parsed.messageId, 1, 96) || !SAFE_ID_PATTERN.test(parsed.messageId)) {
    return {
      ok: false,
      code: "INVALID_PAYLOAD",
      message: "Missing or invalid messageId.",
    };
  }

  const type = parsed.type;
  if (typeof type !== "string") {
    return {
      ok: false,
      code: "UNKNOWN_MESSAGE_TYPE",
      message: "Missing message type.",
    };
  }

  switch (type) {
    case "AUTH": {
      // Strictly reject any client-supplied uid or displayName fields.
      if ("uid" in parsed || "displayName" in parsed || "role" in parsed) {
        return {
          ok: false,
          code: "INVALID_PAYLOAD",
          message: "Client must not supply identity fields in AUTH.",
        };
      }
      if (!isSafeString(parsed.idToken, 1, MAX_TOKEN_LENGTH)) {
        return {
          ok: false,
          code: "INVALID_PAYLOAD",
          message: "AUTH requires a valid idToken string.",
        };
      }
      let reconnectMatchId: string | undefined;
      if (parsed.reconnectMatchId !== undefined) {
        if (!isSafeString(parsed.reconnectMatchId, 1, 128) || !SAFE_ID_PATTERN.test(parsed.reconnectMatchId)) {
          return {
            ok: false,
            code: "INVALID_PAYLOAD",
            message: "Invalid reconnectMatchId format.",
          };
        }
        reconnectMatchId = parsed.reconnectMatchId;
      }
      return {
        ok: true,
        value: {
          protocolVersion: PROTOCOL_VERSION,
          type: "AUTH",
          messageId: parsed.messageId,
          idToken: parsed.idToken,
          reconnectMatchId,
        },
      };
    }

    case "QUEUE_JOIN": {
      const loadout = validateLoadout(parsed.loadout);
      if (!loadout) {
        return {
          ok: false,
          code: "INVALID_PAYLOAD",
          message: "QUEUE_JOIN requires a valid aircraft, empire, and balanceMode loadout.",
        };
      }
      return {
        ok: true,
        value: {
          protocolVersion: PROTOCOL_VERSION,
          type: "QUEUE_JOIN",
          messageId: parsed.messageId,
          loadout,
        },
      };
    }

    case "QUEUE_CANCEL": {
      return {
        ok: true,
        value: {
          protocolVersion: PROTOCOL_VERSION,
          type: "QUEUE_CANCEL",
          messageId: parsed.messageId,
        },
      };
    }

    case "PLAYER_READY": {
      if (!isSafeString(parsed.matchId, 1, 128) || !SAFE_ID_PATTERN.test(parsed.matchId)) {
        return {
          ok: false,
          code: "INVALID_PAYLOAD",
          message: "PLAYER_READY requires a valid matchId.",
        };
      }
      if (typeof parsed.ready !== "boolean") {
        return {
          ok: false,
          code: "INVALID_PAYLOAD",
          message: "PLAYER_READY requires a boolean ready flag.",
        };
      }
      return {
        ok: true,
        value: {
          protocolVersion: PROTOCOL_VERSION,
          type: "PLAYER_READY",
          messageId: parsed.messageId,
          matchId: parsed.matchId,
          ready: parsed.ready,
        },
      };
    }

    case "PLAYER_INPUT": {
      if (!isSafeString(parsed.matchId, 1, 128) || !SAFE_ID_PATTERN.test(parsed.matchId)) {
        return {
          ok: false,
          code: "INVALID_PAYLOAD",
          message: "PLAYER_INPUT requires a valid matchId.",
        };
      }
      if (!isNonNegativeInt(parsed.sequence, MAX_SEQ_NUMBER)) {
        return {
          ok: false,
          code: "INVALID_PAYLOAD",
          message: "PLAYER_INPUT requires a valid non-negative integer sequence.",
        };
      }
      const input = validatePlayerInput(parsed.input);
      if (!input) {
        return {
          ok: false,
          code: "INVALID_PAYLOAD",
          message: "PLAYER_INPUT contains invalid or forbidden fields.",
        };
      }
      return {
        ok: true,
        value: {
          protocolVersion: PROTOCOL_VERSION,
          type: "PLAYER_INPUT",
          messageId: parsed.messageId,
          matchId: parsed.matchId,
          sequence: parsed.sequence,
          input,
        },
      };
    }

    case "PING": {
      if (!isFiniteNumberInRange(parsed.clientTimeMs, 0, Number.MAX_SAFE_INTEGER)) {
        return {
          ok: false,
          code: "INVALID_PAYLOAD",
          message: "PING requires a valid clientTimeMs number.",
        };
      }
      return {
        ok: true,
        value: {
          protocolVersion: PROTOCOL_VERSION,
          type: "PING",
          messageId: parsed.messageId,
          clientTimeMs: parsed.clientTimeMs,
        },
      };
    }

    default: {
      return {
        ok: false,
        code: "UNKNOWN_MESSAGE_TYPE",
        message: "Unknown or disallowed client message type.",
      };
    }
  }
}
