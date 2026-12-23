import { randomUUID } from "node:crypto";
import type {
  DuelAiDifficulty,
  MatchOpponentType,
  PilotLoadout,
} from "../network/Protocol";

export interface QueueParticipant {
  uid: string;
  displayName: string;
  loadout: PilotLoadout;
  enqueuedAtMs: number;
}

export interface MatchPairing {
  matchId: string;
  opponentType: MatchOpponentType;
  isAiOpponent: boolean;
  player1: QueueParticipant;
  player2: QueueParticipant | null;
  aiDifficulty?: DuelAiDifficulty;
  aiLoadout?: PilotLoadout;
  createdAtMs: number;
}

export interface QueueTimeoutEvent {
  uid: string;
  waitedMs: number;
}

export type EnqueueResult =
  | { ok: true; position: number; paired: MatchPairing | null }
  | { ok: false; code: "ALREADY_IN_QUEUE" | "ALREADY_IN_MATCH"; message: string };

export interface MatchmakingConfig {
  aiFallbackTimeoutMs: number;
  matchmakingTimeoutMs: number;
  defaultAiDifficulty?: DuelAiDifficulty;
}

const AI_CLASS_ROTATION: readonly PilotLoadout["helicopterClass"][] = [
  "SCOUT",
  "STEALTH",
  "HEAVY_GUNSHIP",
  "ULTIMATE_WAR",
];

const DEFAULT_AI_LOADOUT: PilotLoadout = {
  helicopterClass: "SCOUT",
  empire: "HUMAN",
  balanceMode: "STANDARDIZED",
};

/**
 * Single-instance FIFO matchmaking queue foundation.
 * Guarantees:
 * - No duplicate queue entries per UID
 * - No fake human players (AI fallback is explicitly marked opponentType: "AI_FALLBACK")
 * - Unique UUID match IDs
 *
 * Future multi-instance note:
 * Replace this in-memory FIFO array with a shared atomic matchmaking coordinator
 * (e.g., transactional queue/worker service) when running more than one server node.
 */
export class MatchmakingQueue {
  private readonly queue: QueueParticipant[] = [];
  private readonly queuedUids = new Set<string>();
  private readonly aiClassRotationByUid = new Map<string, number>();
  private readonly defaultAiDifficulty: DuelAiDifficulty;

  constructor(private readonly config: MatchmakingConfig) {
    this.defaultAiDifficulty = config.defaultAiDifficulty ?? "VETERAN";
  }

  enqueue(
    participant: Omit<QueueParticipant, "enqueuedAtMs">,
    isAlreadyInMatch: boolean,
    nowMs: number = Date.now()
  ): EnqueueResult {
    if (isAlreadyInMatch) {
      return {
        ok: false,
        code: "ALREADY_IN_MATCH",
        message: "Cannot join matchmaking while already assigned to an active match.",
      };
    }

    if (this.queuedUids.has(participant.uid)) {
      return {
        ok: false,
        code: "ALREADY_IN_QUEUE",
        message: "Player is already waiting in the matchmaking queue.",
      };
    }

    const entry: QueueParticipant = {
      uid: participant.uid,
      displayName: participant.displayName,
      loadout: { ...participant.loadout },
      enqueuedAtMs: nowMs,
    };

    // FIFO human-versus-human pairing when another real authenticated player is waiting.
    if (this.queue.length > 0) {
      const opponent = this.queue.shift()!;
      this.queuedUids.delete(opponent.uid);

      const pairing: MatchPairing = {
        matchId: `m-${randomUUID()}`,
        opponentType: "HUMAN",
        isAiOpponent: false,
        player1: opponent,
        player2: entry,
        createdAtMs: nowMs,
      };

      return { ok: true, position: 0, paired: pairing };
    }

    this.queue.push(entry);
    this.queuedUids.add(entry.uid);
    return { ok: true, position: this.queue.length, paired: null };
  }

  cancel(uid: string): boolean {
    if (!this.queuedUids.has(uid)) return false;
    const idx = this.queue.findIndex((item) => item.uid === uid);
    if (idx === -1) {
      this.queuedUids.delete(uid);
      return false;
    }
    this.queue.splice(idx, 1);
    this.queuedUids.delete(uid);
    return true;
  }

  has(uid: string): boolean {
    return this.queuedUids.has(uid);
  }

  size(): number {
    return this.queue.length;
  }

  /**
   * Checks waiting entries against AI fallback and absolute matchmaking timeouts.
   * First pairs any two queued humans (defensive FIFO sweep), then transitions
   * eligible solo entries to explicit AI_FALLBACK matches.
   */
  processTimeouts(nowMs: number = Date.now()): {
    pairings: MatchPairing[];
    expired: QueueTimeoutEvent[];
  } {
    const pairings: MatchPairing[] = [];
    const expired: QueueTimeoutEvent[] = [];

    // Pair any waiting human pairs first.
    while (this.queue.length >= 2) {
      const p1 = this.queue.shift()!;
      const p2 = this.queue.shift()!;
      this.queuedUids.delete(p1.uid);
      this.queuedUids.delete(p2.uid);

      pairings.push({
        matchId: `m-${randomUUID()}`,
        opponentType: "HUMAN",
        isAiOpponent: false,
        player1: p1,
        player2: p2,
        createdAtMs: nowMs,
      });
    }

    const remaining: QueueParticipant[] = [];
    for (const entry of this.queue) {
      const waitedMs = nowMs - entry.enqueuedAtMs;
      if (waitedMs >= this.config.aiFallbackTimeoutMs && this.config.aiFallbackTimeoutMs > 0) {
        this.queuedUids.delete(entry.uid);
        const rotIdx = this.aiClassRotationByUid.get(entry.uid) ?? 0;
        const nextAiClass = AI_CLASS_ROTATION[rotIdx % AI_CLASS_ROTATION.length];
        this.aiClassRotationByUid.set(entry.uid, (rotIdx + 1) % AI_CLASS_ROTATION.length);
        pairings.push({
          matchId: `m-${randomUUID()}`,
          opponentType: "AI_FALLBACK",
          isAiOpponent: true,
          player1: entry,
          player2: null,
          aiDifficulty: this.defaultAiDifficulty,
          aiLoadout: {
            ...DEFAULT_AI_LOADOUT,
            helicopterClass: nextAiClass,
            empire: entry.loadout.empire,
            balanceMode: entry.loadout.balanceMode,
          },
          createdAtMs: nowMs,
        });
      } else if (waitedMs >= this.config.matchmakingTimeoutMs) {
        this.queuedUids.delete(entry.uid);
        expired.push({ uid: entry.uid, waitedMs });
      } else {
        remaining.push(entry);
      }
    }

    this.queue.length = 0;
    this.queue.push(...remaining);

    return { pairings, expired };
  }

  clear(): string[] {
    const removed = Array.from(this.queuedUids);
    this.queue.length = 0;
    this.queuedUids.clear();
    return removed;
  }
}
