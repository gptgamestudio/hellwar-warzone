import type { AuthenticatedIdentity } from "../auth/AuthVerifier";

export type SessionState = "IDLE" | "QUEUED" | "IN_MATCH";

export interface SessionRecord {
  uid: string;
  displayName: string;
  connectionId: string;
  state: SessionState;
  activeMatchId: string | null;
  connectedAtMs: number;
  lastActivityMs: number;
  tokenExpiresAtSec: number;
  isConnected: boolean;
  disconnectedAtMs: number | null;
}

export type RegisterSessionResult =
  | {
      ok: true;
      session: SessionRecord;
      replacedConnectionId: string | null;
      reconnectedMatchId: string | null;
    }
  | {
      ok: false;
      code: "SESSION_CONFLICT";
      message: string;
    };

export class SessionRegistry {
  private readonly byUid = new Map<string, SessionRecord>();
  private readonly uidByConnection = new Map<string, string>();

  registerAuthenticated(
    identity: AuthenticatedIdentity,
    connectionId: string,
    options: {
      reconnectMatchId?: string;
      nowMs?: number;
    } = {}
  ): RegisterSessionResult {
    const nowMs = options.nowMs ?? Date.now();
    const existingConnectionOwner = this.uidByConnection.get(connectionId);
    if (existingConnectionOwner && existingConnectionOwner !== identity.uid) {
      return {
        ok: false,
        code: "SESSION_CONFLICT",
        message: "Connection is already bound to a different authenticated session.",
      };
    }

    const existing = this.byUid.get(identity.uid);
    if (existing) {
      // Only allow replacing the socket after fresh Firebase token verification for the same UID.
      // Reject if someone tries to claim a different player's matchId.
      if (options.reconnectMatchId && existing.activeMatchId !== options.reconnectMatchId) {
        return {
          ok: false,
          code: "SESSION_CONFLICT",
          message: "Reconnect target does not belong to this authenticated session.",
        };
      }

      const replacedConnectionId =
        existing.connectionId !== connectionId && existing.isConnected
          ? existing.connectionId
          : null;

      if (existing.connectionId !== connectionId) {
        this.uidByConnection.delete(existing.connectionId);
      }

      existing.connectionId = connectionId;
      existing.displayName = identity.displayName;
      existing.tokenExpiresAtSec = identity.expiresAtSec;
      existing.lastActivityMs = nowMs;
      existing.isConnected = true;
      existing.disconnectedAtMs = null;

      this.uidByConnection.set(connectionId, identity.uid);

      return {
        ok: true,
        session: { ...existing },
        replacedConnectionId,
        reconnectedMatchId: existing.activeMatchId,
      };
    }

    const record: SessionRecord = {
      uid: identity.uid,
      displayName: identity.displayName,
      connectionId,
      state: "IDLE",
      activeMatchId: null,
      connectedAtMs: nowMs,
      lastActivityMs: nowMs,
      tokenExpiresAtSec: identity.expiresAtSec,
      isConnected: true,
      disconnectedAtMs: null,
    };

    this.byUid.set(identity.uid, record);
    this.uidByConnection.set(connectionId, identity.uid);

    return {
      ok: true,
      session: { ...record },
      replacedConnectionId: null,
      reconnectedMatchId: null,
    };
  }

  getByUid(uid: string): SessionRecord | null {
    const rec = this.byUid.get(uid);
    return rec ? { ...rec } : null;
  }

  getByConnection(connectionId: string): SessionRecord | null {
    const uid = this.uidByConnection.get(connectionId);
    if (!uid) return null;
    return this.getByUid(uid);
  }

  touch(connectionId: string, nowMs: number = Date.now()): void {
    const uid = this.uidByConnection.get(connectionId);
    if (!uid) return;
    const rec = this.byUid.get(uid);
    if (rec) rec.lastActivityMs = nowMs;
  }

  setQueued(uid: string): boolean {
    const rec = this.byUid.get(uid);
    if (!rec || rec.state !== "IDLE") return false;
    rec.state = "QUEUED";
    rec.activeMatchId = null;
    return true;
  }

  setIdle(uid: string): boolean {
    const rec = this.byUid.get(uid);
    if (!rec) return false;
    rec.state = "IDLE";
    rec.activeMatchId = null;
    return true;
  }

  setInMatch(uid: string, matchId: string): boolean {
    const rec = this.byUid.get(uid);
    if (!rec) return false;
    if (rec.state === "IN_MATCH" && rec.activeMatchId !== matchId) return false;
    rec.state = "IN_MATCH";
    rec.activeMatchId = matchId;
    return true;
  }

  /**
   * Returns true if the socket disconnect ended the active connection for that UID.
   * Idle sessions are removed immediately; active match sessions are kept for reconnect grace.
   */
  markDisconnected(
    connectionId: string,
    nowMs: number = Date.now()
  ): { uid: string; activeMatchId: string | null; wasQueued: boolean } | null {
    const uid = this.uidByConnection.get(connectionId);
    if (!uid) return null;

    this.uidByConnection.delete(connectionId);

    const rec = this.byUid.get(uid);
    if (!rec) return null;

    // Ignore stale close events from a replaced socket.
    if (rec.connectionId !== connectionId) {
      return null;
    }

    const wasQueued = rec.state === "QUEUED";
    const activeMatchId = rec.activeMatchId;

    rec.isConnected = false;
    rec.disconnectedAtMs = nowMs;

    if (!activeMatchId) {
      this.byUid.delete(uid);
    }

    return { uid, activeMatchId, wasQueued };
  }

  releaseMatch(uid: string, matchId: string): void {
    const rec = this.byUid.get(uid);
    if (!rec || rec.activeMatchId !== matchId) return;
    rec.activeMatchId = null;
    rec.state = "IDLE";
    if (!rec.isConnected) {
      this.byUid.delete(uid);
    }
  }

  cleanupExpiredIdle(idleTimeoutMs: number, nowMs: number = Date.now()): string[] {
    const expiredConnectionIds: string[] = [];
    for (const [uid, rec] of this.byUid.entries()) {
      if (rec.state === "IDLE" && nowMs - rec.lastActivityMs >= idleTimeoutMs) {
        if (rec.isConnected) {
          expiredConnectionIds.push(rec.connectionId);
          this.uidByConnection.delete(rec.connectionId);
        }
        this.byUid.delete(uid);
      } else if (!rec.isConnected && !rec.activeMatchId) {
        this.byUid.delete(uid);
      }
    }
    return expiredConnectionIds;
  }

  getStats(): { totalSessions: number; connectedSessions: number; queued: number; inMatch: number } {
    let connectedSessions = 0;
    let queued = 0;
    let inMatch = 0;
    for (const rec of this.byUid.values()) {
      if (rec.isConnected) connectedSessions += 1;
      if (rec.state === "QUEUED") queued += 1;
      if (rec.state === "IN_MATCH") inMatch += 1;
    }
    return {
      totalSessions: this.byUid.size,
      connectedSessions,
      queued,
      inMatch,
    };
  }
}
