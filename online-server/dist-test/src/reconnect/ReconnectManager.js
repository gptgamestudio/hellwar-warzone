"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.ReconnectManager = void 0;
/**
 * Tracks temporarily disconnected match participants during the configurable grace window.
 * Does NOT reset match state or allow any other UID to claim the disconnected slot.
 */
class ReconnectManager {
    gracePeriodMs;
    entries = new Map();
    constructor(gracePeriodMs) {
        this.gracePeriodMs = gracePeriodMs;
    }
    key(matchId, uid) {
        return `${matchId}::${uid}`;
    }
    getGracePeriodMs() {
        return this.gracePeriodMs;
    }
    markDisconnected(matchId, uid, nowMs = Date.now()) {
        const key = this.key(matchId, uid);
        const existing = this.entries.get(key);
        if (existing) {
            return { ...existing };
        }
        const entry = {
            matchId,
            uid,
            disconnectedAtMs: nowMs,
            expiresAtMs: nowMs + this.gracePeriodMs,
            lastReminderSentAtMs: nowMs,
        };
        this.entries.set(key, entry);
        return { ...entry };
    }
    /**
     * Verifies that the reconnecting authenticated UID matches the disconnected slot record.
     */
    completeReconnect(matchId, uid, nowMs = Date.now()) {
        const key = this.key(matchId, uid);
        const entry = this.entries.get(key);
        if (!entry) {
            return { ok: false, reason: "NOT_DISCONNECTED" };
        }
        if (nowMs >= entry.expiresAtMs) {
            this.entries.delete(key);
            return { ok: false, reason: "GRACE_EXPIRED" };
        }
        this.entries.delete(key);
        return { ok: true };
    }
    getEntry(matchId, uid) {
        const entry = this.entries.get(this.key(matchId, uid));
        return entry ? { ...entry } : null;
    }
    clearMatch(matchId) {
        for (const [key, entry] of this.entries.entries()) {
            if (entry.matchId === matchId) {
                this.entries.delete(key);
            }
        }
    }
    processExpirations(nowMs = Date.now()) {
        const expired = [];
        const reminders = [];
        for (const [key, entry] of this.entries.entries()) {
            if (nowMs >= entry.expiresAtMs) {
                this.entries.delete(key);
                expired.push({
                    matchId: entry.matchId,
                    uid: entry.uid,
                    disconnectedAtMs: entry.disconnectedAtMs,
                    expiresAtMs: entry.expiresAtMs,
                });
            }
            else if (nowMs - entry.lastReminderSentAtMs >= 5_000) {
                entry.lastReminderSentAtMs = nowMs;
                reminders.push({
                    matchId: entry.matchId,
                    uid: entry.uid,
                    remainingGraceSec: Math.max(1, Math.ceil((entry.expiresAtMs - nowMs) / 1000)),
                });
            }
        }
        return { expired, reminders };
    }
    size() {
        return this.entries.size;
    }
}
exports.ReconnectManager = ReconnectManager;
