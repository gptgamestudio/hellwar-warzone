"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.MatchmakingQueue = void 0;
const node_crypto_1 = require("node:crypto");
const DEFAULT_AI_LOADOUT = {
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
class MatchmakingQueue {
    config;
    queue = [];
    queuedUids = new Set();
    defaultAiDifficulty;
    constructor(config) {
        this.config = config;
        this.defaultAiDifficulty = config.defaultAiDifficulty ?? "VETERAN";
    }
    enqueue(participant, isAlreadyInMatch, nowMs = Date.now()) {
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
        const entry = {
            uid: participant.uid,
            displayName: participant.displayName,
            loadout: { ...participant.loadout },
            enqueuedAtMs: nowMs,
        };
        // FIFO human-versus-human pairing when another real authenticated player is waiting.
        if (this.queue.length > 0) {
            const opponent = this.queue.shift();
            this.queuedUids.delete(opponent.uid);
            const pairing = {
                matchId: `m-${(0, node_crypto_1.randomUUID)()}`,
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
    cancel(uid) {
        if (!this.queuedUids.has(uid))
            return false;
        const idx = this.queue.findIndex((item) => item.uid === uid);
        if (idx === -1) {
            this.queuedUids.delete(uid);
            return false;
        }
        this.queue.splice(idx, 1);
        this.queuedUids.delete(uid);
        return true;
    }
    has(uid) {
        return this.queuedUids.has(uid);
    }
    size() {
        return this.queue.length;
    }
    /**
     * Checks waiting entries against AI fallback and absolute matchmaking timeouts.
     * First pairs any two queued humans (defensive FIFO sweep), then transitions
     * eligible solo entries to explicit AI_FALLBACK matches.
     */
    processTimeouts(nowMs = Date.now()) {
        const pairings = [];
        const expired = [];
        // Pair any waiting human pairs first.
        while (this.queue.length >= 2) {
            const p1 = this.queue.shift();
            const p2 = this.queue.shift();
            this.queuedUids.delete(p1.uid);
            this.queuedUids.delete(p2.uid);
            pairings.push({
                matchId: `m-${(0, node_crypto_1.randomUUID)()}`,
                opponentType: "HUMAN",
                isAiOpponent: false,
                player1: p1,
                player2: p2,
                createdAtMs: nowMs,
            });
        }
        const remaining = [];
        for (const entry of this.queue) {
            const waitedMs = nowMs - entry.enqueuedAtMs;
            if (waitedMs >= this.config.aiFallbackTimeoutMs && this.config.aiFallbackTimeoutMs > 0) {
                this.queuedUids.delete(entry.uid);
                pairings.push({
                    matchId: `m-${(0, node_crypto_1.randomUUID)()}`,
                    opponentType: "AI_FALLBACK",
                    isAiOpponent: true,
                    player1: entry,
                    player2: null,
                    aiDifficulty: this.defaultAiDifficulty,
                    aiLoadout: {
                        ...DEFAULT_AI_LOADOUT,
                        empire: entry.loadout.empire,
                        balanceMode: entry.loadout.balanceMode,
                    },
                    createdAtMs: nowMs,
                });
            }
            else if (waitedMs >= this.config.matchmakingTimeoutMs) {
                this.queuedUids.delete(entry.uid);
                expired.push({ uid: entry.uid, waitedMs });
            }
            else {
                remaining.push(entry);
            }
        }
        this.queue.length = 0;
        this.queue.push(...remaining);
        return { pairings, expired };
    }
    clear() {
        const removed = Array.from(this.queuedUids);
        this.queue.length = 0;
        this.queuedUids.clear();
        return removed;
    }
}
exports.MatchmakingQueue = MatchmakingQueue;
