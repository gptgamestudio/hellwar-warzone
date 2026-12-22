export interface ReconnectEntry {
  matchId: string;
  uid: string;
  disconnectedAtMs: number;
  expiresAtMs: number;
  lastReminderSentAtMs: number;
}

export interface ReconnectExpiredEvent {
  matchId: string;
  uid: string;
  disconnectedAtMs: number;
  expiresAtMs: number;
}

/**
 * Tracks temporarily disconnected match participants during the configurable grace window.
 * Does NOT reset match state or allow any other UID to claim the disconnected slot.
 */
export class ReconnectManager {
  private readonly entries = new Map<string, ReconnectEntry>();

  constructor(private readonly gracePeriodMs: number) {}

  private key(matchId: string, uid: string): string {
    return `${matchId}::${uid}`;
  }

  getGracePeriodMs(): number {
    return this.gracePeriodMs;
  }

  markDisconnected(matchId: string, uid: string, nowMs: number = Date.now()): ReconnectEntry {
    const key = this.key(matchId, uid);
    const existing = this.entries.get(key);
    if (existing) {
      return { ...existing };
    }
    const entry: ReconnectEntry = {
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
  completeReconnect(matchId: string, uid: string, nowMs: number = Date.now()): {
    ok: boolean;
    reason?: "NOT_DISCONNECTED" | "GRACE_EXPIRED";
  } {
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

  getEntry(matchId: string, uid: string): ReconnectEntry | null {
    const entry = this.entries.get(this.key(matchId, uid));
    return entry ? { ...entry } : null;
  }

  clearMatch(matchId: string): void {
    for (const [key, entry] of this.entries.entries()) {
      if (entry.matchId === matchId) {
        this.entries.delete(key);
      }
    }
  }

  processExpirations(nowMs: number = Date.now()): {
    expired: ReconnectExpiredEvent[];
    reminders: Array<{ matchId: string; uid: string; remainingGraceSec: number }>;
  } {
    const expired: ReconnectExpiredEvent[] = [];
    const reminders: Array<{ matchId: string; uid: string; remainingGraceSec: number }> = [];

    for (const [key, entry] of this.entries.entries()) {
      if (nowMs >= entry.expiresAtMs) {
        this.entries.delete(key);
        expired.push({
          matchId: entry.matchId,
          uid: entry.uid,
          disconnectedAtMs: entry.disconnectedAtMs,
          expiresAtMs: entry.expiresAtMs,
        });
      } else if (nowMs - entry.lastReminderSentAtMs >= 5_000) {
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

  size(): number {
    return this.entries.size;
  }
}
