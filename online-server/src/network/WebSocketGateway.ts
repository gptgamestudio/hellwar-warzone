import { randomUUID } from "node:crypto";
import type { IncomingMessage, Server as HttpServer } from "node:http";
import { WebSocket, WebSocketServer } from "ws";
import type { TokenVerifier } from "../auth/AuthVerifier";
import type { ServerConfig } from "../config/Environment";
import {
  MatchmakingQueue,
  type MatchPairing,
} from "../matchmaking/MatchmakingQueue";
import { ReconnectManager } from "../reconnect/ReconnectManager";
import {
  DuelRoomManager,
  type DuelRoom,
} from "../rooms/DuelRoomManager";
import type { SimulationRoomConfig, ICombatSimulation } from "../rooms/CombatSimulationInterface";
import { createAuthoritativeCombatSimulation } from "../simulation/AuthoritativeCombatSimulation";
import { validateIncomingRawMessage } from "../security/InputValidator";
import { RateLimiter } from "../security/RateLimiter";
import { SessionRegistry } from "../sessions/SessionRegistry";
import type { Logger } from "../utils/Logger";
import {
  createMessageId,
  PROTOCOL_VERSION,
  type ErrorCode,
  type MatchFoundMessage,
  type MatchResultMessage,
  type ServerMessage,
  type StateSnapshotMessage,
} from "./Protocol";
import { encodeCompactStateSnapshot } from "./SnapshotCodec";

interface ConnectionMeta {
  id: string;
  ws: WebSocket;
  connectedAtMs: number;
  isAlive: boolean;
  authenticatedUid: string | null;
  authTimer: NodeJS.Timeout | null;
}

export interface GatewayDependencies {
  config: ServerConfig;
  authVerifier: TokenVerifier;
  logger: Logger;
  simulationFactory?: (config: SimulationRoomConfig) => ICombatSimulation;
  maintenanceIntervalMs?: number;
}

export class WebSocketGateway {
  private readonly wss: WebSocketServer;
  private readonly connections = new Map<string, ConnectionMeta>();
  private readonly socketsByUid = new Map<string, ConnectionMeta>();
  private readonly sessions = new SessionRegistry();
  private readonly matchmaking: MatchmakingQueue;
  private readonly rooms: DuelRoomManager;
  private readonly reconnects: ReconnectManager;
  private readonly rateLimiter: RateLimiter;
  private readonly maintenanceTimer: NodeJS.Timeout;
  private readonly heartbeatTimer: NodeJS.Timeout;
  private readonly simTimer: NodeJS.Timeout;
  private readonly snapshotTimer: NodeJS.Timeout;
  private lastSimTickMs: number;
  private shuttingDown = false;

  constructor(
    httpServer: HttpServer,
    private readonly deps: GatewayDependencies
  ) {
    this.matchmaking = new MatchmakingQueue({
      aiFallbackTimeoutMs: deps.config.aiFallbackTimeoutMs,
      matchmakingTimeoutMs: deps.config.matchmakingTimeoutMs,
      defaultAiDifficulty: deps.config.defaultAiDifficulty,
    });

    this.rooms = new DuelRoomManager({
      readyCheckTimeoutMs: deps.config.readyCheckTimeoutMs,
      countdownSec: deps.config.countdownSec,
      matchDurationSec: deps.config.matchDurationSec,
      simulationFactory: deps.simulationFactory ?? createAuthoritativeCombatSimulation,
    });

    this.reconnects = new ReconnectManager(deps.config.reconnectGraceMs);

    this.rateLimiter = new RateLimiter({
      maxMessagesPerSec: deps.config.rateLimitMaxMessagesPerSec,
      maxInputsPerSec: deps.config.rateLimitMaxInputsPerSec,
      maxAuthAttemptsPerMin: deps.config.rateLimitMaxAuthAttemptsPerMin,
      maxQueueOpsPerMin: deps.config.rateLimitMaxQueueOpsPerMin,
    });

    this.wss = new WebSocketServer({
      server: httpServer,
      path: "/ws",
      maxPayload: deps.config.maxMessageBytes,
      perMessageDeflate: false, // Safer memory profile under small Eco Nano instances
      verifyClient: ({ req }, callback) => {
        if (this.shuttingDown) {
          callback(false, 503, "Server shutting down");
          return;
        }
        if (this.connections.size >= deps.config.maxConnections) {
          callback(false, 503, "Server connection limit reached");
          return;
        }
        if (!this.isOriginAllowed(req)) {
          callback(false, 403, "Origin not allowed");
          return;
        }
        callback(true);
      },
    });

    this.wss.on("connection", (ws, req) => this.onConnection(ws, req));
    this.wss.on("error", (err) => {
      this.deps.logger.error("ws.server_error", { error: err });
    });

    const maintMs = deps.maintenanceIntervalMs ?? 250;
    this.maintenanceTimer = setInterval(() => this.runMaintenanceTick(), maintMs);
    this.heartbeatTimer = setInterval(
      () => this.runHeartbeat(),
      deps.config.heartbeatIntervalMs
    );

    const simIntervalMs = Math.max(8, Math.round(1000 / Math.max(20, deps.config.simTickHz)));
    const snapshotIntervalMs = Math.max(16, Math.round(1000 / Math.max(5, deps.config.stateBroadcastHz)));
    this.lastSimTickMs = Date.now();
    this.simTimer = setInterval(() => this.runSimulationTick(), simIntervalMs);
    this.snapshotTimer = setInterval(() => this.broadcastSnapshots(), snapshotIntervalMs);
  }

  private isOriginAllowed(req: IncomingMessage): boolean {
    const originHeader = req.headers.origin;
    // Native Android OkHttp WebSocket clients do not send an Origin header.
    if (!originHeader) return true;
    const normalized = originHeader.trim().toLowerCase();
    if (this.deps.config.allowedOrigins.length === 0) {
      return this.deps.config.nodeEnv !== "production";
    }
    return this.deps.config.allowedOrigins.includes(normalized);
  }

  getStatusSnapshot() {
    return {
      status: this.shuttingDown ? ("shutting_down" as const) : ("ok" as const),
      authConfigured: this.deps.authVerifier.isConfigured,
      connections: this.connections.size,
      sessions: this.sessions.getStats(),
      queueSize: this.matchmaking.size(),
      rooms: this.rooms.getStats(),
      pendingReconnects: this.reconnects.size(),
    };
  }

  /** Exposed for deterministic unit/integration tests and internal monitoring. */
  getInternals() {
    return {
      sessions: this.sessions,
      matchmaking: this.matchmaking,
      rooms: this.rooms,
      reconnects: this.reconnects,
      rateLimiter: this.rateLimiter,
    };
  }

  private onConnection(ws: WebSocket, _req: IncomingMessage): void {
    const connId = `c-${randomUUID()}`;
    const meta: ConnectionMeta = {
      id: connId,
      ws,
      connectedAtMs: Date.now(),
      isAlive: true,
      authenticatedUid: null,
      authTimer: null,
    };

    meta.authTimer = setTimeout(() => {
      if (!meta.authenticatedUid) {
        this.sendError(ws, "UNAUTHORIZED", "Authentication timed out.");
        ws.close(4001, "Auth timeout");
      }
    }, this.deps.config.authTimeoutMs);

    this.connections.set(connId, meta);
    this.deps.logger.debug("ws.connected", { connId, activeConnections: this.connections.size });

    ws.on("pong", () => {
      meta.isAlive = true;
    });

    ws.on("message", (data, isBinary) => {
      if (isBinary) {
        this.sendError(ws, "INVALID_PAYLOAD", "Binary frames are not supported.");
        return;
      }
      const raw = Array.isArray(data)
        ? Buffer.concat(data)
        : data instanceof ArrayBuffer
          ? Buffer.from(data)
          : data;
      void this.handleRawMessage(meta, raw);
    });

    ws.on("close", () => this.onDisconnect(meta));
    ws.on("error", (err) => {
      this.deps.logger.warn("ws.socket_error", { connId, error: err });
    });
  }

  private async handleRawMessage(meta: ConnectionMeta, raw: Buffer): Promise<void> {
    if (this.shuttingDown) {
      this.sendError(meta.ws, "SERVER_SHUTTING_DOWN", "Server is shutting down.");
      return;
    }

    if (!this.rateLimiter.allow(meta.id, "message")) {
      this.sendError(meta.ws, "RATE_LIMITED", "Message rate limit exceeded.");
      return;
    }

    const validation = validateIncomingRawMessage(raw, this.deps.config.maxMessageBytes);
    if (!validation.ok) {
      this.sendError(meta.ws, validation.code, validation.message);
      return;
    }

    const msg = validation.value;

    try {
      if (msg.type === "PING") {
        this.sessions.touch(meta.id);
        this.send(meta.ws, {
          protocolVersion: PROTOCOL_VERSION,
          type: "PONG",
          messageId: createMessageId("pong"),
          clientTimeMs: msg.clientTimeMs,
          serverTimeMs: Date.now(),
        });
        return;
      }

      if (msg.type === "AUTH") {
        await this.handleAuth(meta, msg.idToken, msg.reconnectMatchId);
        return;
      }

      // Every non-AUTH, non-PING message requires a verified Firebase session.
      if (!meta.authenticatedUid) {
        this.sendError(meta.ws, "UNAUTHORIZED", "Authentication required before sending commands.");
        return;
      }

      this.sessions.touch(meta.id);

      switch (msg.type) {
        case "QUEUE_JOIN":
          this.handleQueueJoin(meta, msg.loadout);
          break;
        case "QUEUE_CANCEL":
          this.handleQueueCancel(meta);
          break;
        case "PLAYER_READY":
          this.handlePlayerReady(meta, msg.matchId, msg.ready);
          break;
        case "PLAYER_INPUT":
          this.handlePlayerInput(meta, msg.matchId, msg.sequence, msg.input);
          break;
      }
    } catch (err) {
      this.deps.logger.error("ws.handler_error", {
        connId: meta.id,
        type: msg.type,
        error: err,
      });
      this.sendError(meta.ws, "INTERNAL_ERROR", "Unable to process request.");
    }
  }

  private async handleAuth(
    meta: ConnectionMeta,
    idToken: string,
    reconnectMatchId?: string
  ): Promise<void> {
    if (!this.rateLimiter.allow(meta.id, "auth")) {
      this.sendError(meta.ws, "RATE_LIMITED", "Too many authentication attempts.");
      return;
    }

    const result = await this.deps.authVerifier.verifyIdToken(idToken);
    if (meta.ws.readyState !== WebSocket.OPEN) return;

    if (!result.ok) {
      this.send(meta.ws, {
        protocolVersion: PROTOCOL_VERSION,
        type: "AUTH_FAILED",
        messageId: createMessageId("authf"),
        code: result.code,
        reason: result.message,
        serverTimeMs: Date.now(),
      });
      this.deps.logger.info("auth.rejected", { connId: meta.id, code: result.code });
      return;
    }

    const identity = result.identity;

    // Prevent a reconnecting player from binding to a match owned by someone else.
    if (reconnectMatchId) {
      const targetRoom = this.rooms.getRoom(reconnectMatchId);
      if (targetRoom && !this.rooms.getParticipant(targetRoom, identity.uid)) {
        this.sendError(
          meta.ws,
          "NOT_MATCH_PARTICIPANT",
          "Reconnect match does not belong to this authenticated user.",
          reconnectMatchId
        );
        return;
      }
    }

    const registration = this.sessions.registerAuthenticated(identity, meta.id, {
      reconnectMatchId,
    });
    if (!registration.ok) {
      this.sendError(meta.ws, registration.code, registration.message);
      return;
    }

    if (meta.authTimer) {
      clearTimeout(meta.authTimer);
      meta.authTimer = null;
    }

    // Close replaced socket for the same UID after fresh token verification.
    if (registration.replacedConnectionId) {
      const oldMeta = this.connections.get(registration.replacedConnectionId);
      if (oldMeta && oldMeta.id !== meta.id) {
        oldMeta.ws.close(4002, "Session replaced by newer authenticated connection");
      }
    }

    meta.authenticatedUid = identity.uid;
    this.socketsByUid.set(identity.uid, meta);

    let activeReconnectedMatchId: string | null = null;
    const candidateMatchId = registration.reconnectedMatchId;
    if (candidateMatchId) {
      const room = this.rooms.getRoom(candidateMatchId);
      if (room && room.status !== "FINISHED") {
        const recResult = this.reconnects.completeReconnect(candidateMatchId, identity.uid);
        this.rooms.markParticipantConnection(candidateMatchId, identity.uid, true);
        activeReconnectedMatchId = candidateMatchId;

        if (recResult.ok) {
          this.notifyOpponent(room, identity.uid, {
            protocolVersion: PROTOCOL_VERSION,
            type: "OPPONENT_RECONNECTED",
            messageId: createMessageId("reconn"),
            matchId: room.matchId,
            serverTimeMs: Date.now(),
          });
        }

        // Re-send authoritative slot assignment so client restores view state cleanly.
        this.sendMatchAssigned(room, identity.uid);
      } else {
        this.sessions.releaseMatch(identity.uid, candidateMatchId);
      }
    }

    this.send(meta.ws, {
      protocolVersion: PROTOCOL_VERSION,
      type: "AUTH_SUCCESS",
      messageId: createMessageId("auth"),
      uid: identity.uid,
      displayName: identity.displayName,
      reconnectedMatchId: activeReconnectedMatchId,
      serverTimeMs: Date.now(),
    });

    this.deps.logger.info("auth.accepted", {
      connId: meta.id,
      uid: identity.uid,
      reconnected: activeReconnectedMatchId !== null,
    });
  }

  private handleQueueJoin(
    meta: ConnectionMeta,
    loadout: { helicopterClass: "SCOUT" | "HEAVY_GUNSHIP" | "STEALTH" | "ULTIMATE_WAR"; empire: "DRAGON" | "ALIEN" | "ORC" | "HUMAN"; balanceMode: "STANDARDIZED" | "POWER_BRACKET" | "HANGAR_SCALED" }
  ): void {
    const uid = meta.authenticatedUid!;
    if (!this.rateLimiter.allow(meta.id, "queue")) {
      this.sendError(meta.ws, "RATE_LIMITED", "Too many matchmaking requests.");
      return;
    }

    const session = this.sessions.getByUid(uid);
    if (!session) {
      this.sendError(meta.ws, "UNAUTHORIZED", "Session expired. Please reauthenticate.");
      return;
    }

    const isAlreadyInMatch = session.state === "IN_MATCH" && session.activeMatchId !== null;
    const enqueueResult = this.matchmaking.enqueue(
      {
        uid,
        displayName: session.displayName,
        loadout,
      },
      isAlreadyInMatch
    );

    if (!enqueueResult.ok) {
      this.sendError(meta.ws, enqueueResult.code, enqueueResult.message);
      return;
    }

    if (enqueueResult.paired) {
      this.activatePairing(enqueueResult.paired);
      return;
    }

    this.sessions.setQueued(uid);
    this.send(meta.ws, {
      protocolVersion: PROTOCOL_VERSION,
      type: "QUEUE_JOINED",
      messageId: createMessageId("qj"),
      queuePosition: enqueueResult.position,
      aiFallbackAfterSec: Math.ceil(this.deps.config.aiFallbackTimeoutMs / 1000),
      matchmakingTimeoutSec: Math.ceil(this.deps.config.matchmakingTimeoutMs / 1000),
      serverTimeMs: Date.now(),
    });
  }

  private handleQueueCancel(meta: ConnectionMeta): void {
    const uid = meta.authenticatedUid!;
    if (!this.rateLimiter.allow(meta.id, "queue")) {
      this.sendError(meta.ws, "RATE_LIMITED", "Too many matchmaking requests.");
      return;
    }

    const cancelled = this.matchmaking.cancel(uid);
    if (!cancelled) {
      this.sendError(meta.ws, "NOT_IN_QUEUE", "Player is not currently in the queue.");
      return;
    }
    this.sessions.setIdle(uid);
  }

  private handlePlayerReady(meta: ConnectionMeta, matchId: string, ready: boolean): void {
    const uid = meta.authenticatedUid!;
    const result = this.rooms.setReady(matchId, uid, ready);
    if (!result.ok) {
      this.sendError(meta.ws, result.code, result.message, matchId);
      return;
    }

    if (result.transitionedToCountdown) {
      this.broadcastToRoom(result.room, {
        protocolVersion: PROTOCOL_VERSION,
        type: "COUNTDOWN",
        messageId: createMessageId("cd"),
        matchId: result.room.matchId,
        secondsRemaining: result.room.countdownSec,
        serverTimeMs: Date.now(),
      });
    }
  }

  private handlePlayerInput(
    meta: ConnectionMeta,
    matchId: string,
    sequence: number,
    input: {
      moveX: number;
      moveY: number;
      firePrimary: boolean;
      fireRocket: boolean;
      fireMissile: boolean;
      deployFlare: boolean;
      clientTick: number;
    }
  ): void {
    const uid = meta.authenticatedUid!;
    if (!this.rateLimiter.allow(meta.id, "input")) {
      this.sendError(meta.ws, "RATE_LIMITED", "Input rate limit exceeded.", matchId);
      return;
    }

    const result = this.rooms.acceptPlayerInput(matchId, uid, sequence, input);
    if (!result.ok) {
      this.sendError(meta.ws, result.code, result.message, matchId);
    }
  }

  private activatePairing(pairing: MatchPairing): void {
    const room = this.rooms.createRoom(pairing);
    this.sessions.setInMatch(pairing.player1.uid, room.matchId);
    if (pairing.player2) {
      this.sessions.setInMatch(pairing.player2.uid, room.matchId);
    }

    const readyTimeoutSec = Math.ceil(this.deps.config.readyCheckTimeoutMs / 1000);
    const nowMs = Date.now();

    const p1 = room.participants[0];
    const p2 = room.participants[1];

    const foundForP1: MatchFoundMessage = {
      protocolVersion: PROTOCOL_VERSION,
      type: "MATCH_FOUND",
      messageId: createMessageId("mf"),
      matchId: room.matchId,
      opponentType: room.opponentType,
      isAiOpponent: room.isAiOpponent,
      readyTimeoutSec,
      opponent: {
        displayName: p2.displayName,
        isAiOpponent: p2.isAi,
        opponentType: room.opponentType,
        aiDifficulty: room.aiDifficulty,
        loadout: p2.loadout,
      },
      serverTimeMs: nowMs,
    };
    this.sendToUid(p1.uid!, foundForP1);
    this.sendMatchAssigned(room, p1.uid!);

    if (p2.uid) {
      const foundForP2: MatchFoundMessage = {
        protocolVersion: PROTOCOL_VERSION,
        type: "MATCH_FOUND",
        messageId: createMessageId("mf"),
        matchId: room.matchId,
        opponentType: room.opponentType,
        isAiOpponent: false,
        readyTimeoutSec,
        opponent: {
          displayName: p1.displayName,
          isAiOpponent: false,
          opponentType: "HUMAN",
          loadout: p1.loadout,
        },
        serverTimeMs: nowMs,
      };
      this.sendToUid(p2.uid, foundForP2);
      this.sendMatchAssigned(room, p2.uid);
    }

    this.deps.logger.info("match.created", {
      matchId: room.matchId,
      opponentType: room.opponentType,
      enforceAiStandoff: room.enforceAiStandoff,
      aiMinSeparationDistance: room.aiMinSeparationDistance,
    });
  }

  private sendMatchAssigned(room: DuelRoom, uid: string): void {
    const participant = this.rooms.getParticipant(room, uid);
    if (!participant) return;

    this.sendToUid(uid, {
      protocolVersion: PROTOCOL_VERSION,
      type: "MATCH_ASSIGNED",
      messageId: createMessageId("ma"),
      matchId: room.matchId,
      localSlot: participant.slot,
      opponentType: room.opponentType,
      isAiOpponent: room.isAiOpponent,
      enforceAiStandoff: room.enforceAiStandoff,
      aiMinSeparationDistance: room.aiMinSeparationDistance,
      endlessArena: room.endlessArena,
      countdownSec: room.countdownSec,
      matchDurationSec: room.matchDurationSec,
      simulationReady: room.simulation?.isAuthoritativeCombatImplemented ?? false,
      serverTimeMs: Date.now(),
    });
  }

  private onDisconnect(meta: ConnectionMeta): void {
    if (meta.authTimer) {
      clearTimeout(meta.authTimer);
      meta.authTimer = null;
    }

    this.connections.delete(meta.id);
    this.rateLimiter.remove(meta.id);

    if (meta.authenticatedUid) {
      const currentForUid = this.socketsByUid.get(meta.authenticatedUid);
      if (currentForUid?.id === meta.id) {
        this.socketsByUid.delete(meta.authenticatedUid);
      }
    }

    const sessionDrop = this.sessions.markDisconnected(meta.id);
    if (!sessionDrop) return;

    if (sessionDrop.wasQueued) {
      this.matchmaking.cancel(sessionDrop.uid);
    }

    if (sessionDrop.activeMatchId) {
      const room = this.rooms.markParticipantConnection(
        sessionDrop.activeMatchId,
        sessionDrop.uid,
        false
      );
      if (room && room.status !== "FINISHED") {
        const entry = this.reconnects.markDisconnected(room.matchId, sessionDrop.uid);
        this.notifyOpponent(room, sessionDrop.uid, {
          protocolVersion: PROTOCOL_VERSION,
          type: "OPPONENT_DISCONNECTED",
          messageId: createMessageId("disc"),
          matchId: room.matchId,
          gracePeriodSec: Math.ceil(this.reconnects.getGracePeriodMs() / 1000),
          expiresAtServerMs: entry.expiresAtMs,
          serverTimeMs: Date.now(),
        });
      } else {
        this.sessions.releaseMatch(sessionDrop.uid, sessionDrop.activeMatchId);
      }
    }

    this.deps.logger.debug("ws.disconnected", {
      connId: meta.id,
      activeConnections: this.connections.size,
    });
  }

  private runMaintenanceTick(): void {
    if (this.shuttingDown) return;
    const nowMs = Date.now();

    // 1. Matchmaking timeouts & AI fallback transitions
    const mm = this.matchmaking.processTimeouts(nowMs);
    for (const pairing of mm.pairings) {
      this.activatePairing(pairing);
    }
    for (const expired of mm.expired) {
      this.sessions.setIdle(expired.uid);
      this.sendToUid(expired.uid, {
        protocolVersion: PROTOCOL_VERSION,
        type: "ERROR",
        messageId: createMessageId("err"),
        code: "MATCH_NOT_FOUND",
        message: "Matchmaking timed out. Please try again.",
        serverTimeMs: nowMs,
      });
    }

    // 2. Room ready-check timeouts & countdown transitions
    const roomEvents = this.rooms.tickRooms(nowMs);
    for (const update of roomEvents.countdownUpdates) {
      this.broadcastToRoom(update.room, {
        protocolVersion: PROTOCOL_VERSION,
        type: "COUNTDOWN",
        messageId: createMessageId("cd"),
        matchId: update.room.matchId,
        secondsRemaining: update.secondsRemaining,
        serverTimeMs: nowMs,
      });
    }
    for (const room of roomEvents.startedRooms) {
      this.broadcastToRoom(room, {
        protocolVersion: PROTOCOL_VERSION,
        type: "MATCH_START",
        messageId: createMessageId("ms"),
        matchId: room.matchId,
        matchDurationSec: room.matchDurationSec,
        simulationReady: room.simulation?.isAuthoritativeCombatImplemented ?? false,
        serverTimeMs: nowMs,
      });
    }
    for (const room of roomEvents.readyTimedOutRooms) {
      this.broadcastResultAndRelease(room);
    }

    // 3. Reconnect reminders & grace-period forfeit expirations
    const rec = this.reconnects.processExpirations(nowMs);
    for (const reminder of rec.reminders) {
      const room = this.rooms.getRoom(reminder.matchId);
      if (!room || room.status === "FINISHED") continue;
      this.notifyOpponent(room, reminder.uid, {
        protocolVersion: PROTOCOL_VERSION,
        type: "OPPONENT_RECONNECTING",
        messageId: createMessageId("recc"),
        matchId: room.matchId,
        remainingGraceSec: reminder.remainingGraceSec,
        serverTimeMs: nowMs,
      });
    }
    for (const exp of rec.expired) {
      const room = this.rooms.getRoom(exp.matchId);
      if (!room || room.status === "FINISHED") continue;
      const opponent = this.rooms.getOpponent(room, exp.uid);
      const winnerUid = opponent && !opponent.isAi ? opponent.uid : null;
      const finalized = this.rooms.finalizeMatch(
        exp.matchId,
        winnerUid,
        "FORFEIT",
        nowMs,
        opponent ? opponent.slot : null
      );
      if (finalized) {
        this.broadcastResultAndRelease(finalized);
      }
    }

    // 4. Clean up expired idle sessions
    const expiredConns = this.sessions.cleanupExpiredIdle(this.deps.config.idleSessionTimeoutMs, nowMs);
    for (const connId of expiredConns) {
      const meta = this.connections.get(connId);
      if (meta) {
        meta.ws.close(4003, "Idle session expired");
      }
    }
  }

  private broadcastResultAndRelease(room: DuelRoom): void {
    if (!room.outcome) return;
    this.reconnects.clearMatch(room.matchId);

    const msg: MatchResultMessage = {
      protocolVersion: PROTOCOL_VERSION,
      type: "MATCH_RESULT",
      messageId: createMessageId("res"),
      matchId: room.matchId,
      winnerUid: room.outcome.winnerUid,
      loserUid: room.outcome.loserUid,
      winnerSlot: room.outcome.winnerSlot,
      isDraw: room.outcome.isDraw,
      isAiOpponent: room.isAiOpponent,
      reason: room.outcome.reason,
      serverTimeMs: room.outcome.finishedAtMs,
    };

    this.broadcastToRoom(room, msg);

    for (const p of room.participants) {
      if (p.uid) {
        this.sessions.releaseMatch(p.uid, room.matchId);
      }
    }
    this.rooms.removeFinishedRoom(room.matchId);
  }

  private runSimulationTick(): void {
    if (this.shuttingDown) return;
    const nowMs = Date.now();
    const dtSec = Math.min(0.1, Math.max(0.001, (nowMs - this.lastSimTickMs) / 1000));
    this.lastSimTickMs = nowMs;

    const finishedRooms = this.rooms.stepActiveSimulations(dtSec, nowMs);
    for (const room of finishedRooms) {
      this.sendSnapshotForRoom(room, nowMs);
      this.broadcastResultAndRelease(room);
    }
  }

  private broadcastSnapshots(): void {
    if (this.shuttingDown) return;
    const nowMs = Date.now();
    const activeRooms = this.rooms.getActiveRoomsWithSimulation();
    for (const room of activeRooms) {
      this.sendSnapshotForRoom(room, nowMs);
    }
  }

  private sendSnapshotForRoom(room: DuelRoom, nowMs: number): void {
    if (!room.simulation) return;
    const snap = room.simulation.getSnapshot();
    const msg: StateSnapshotMessage = {
      protocolVersion: PROTOCOL_VERSION,
      type: "STATE_SNAPSHOT",
      messageId: createMessageId("snap"),
      matchId: room.matchId,
      tick: snap.tick,
      status: snap.status,
      remainingTimeSec: snap.remainingTimeSec,
      simulationAuthoritative: snap.simulationAuthoritative,
      player1: snap.player1,
      player2: snap.player2,
      projectiles: snap.projectiles,
      outcome: snap.outcome.decided
        ? {
            winnerSlot: snap.outcome.winnerSlot,
            isDraw: snap.outcome.isDraw,
            reason: snap.outcome.reason,
          }
        : null,
      serverTimeMs: nowMs,
    };
    this.broadcastToRoom(room, encodeCompactStateSnapshot(msg));
  }

  private runHeartbeat(): void {
    for (const meta of this.connections.values()) {
      if (!meta.isAlive) {
        meta.ws.terminate();
        continue;
      }
      meta.isAlive = false;
      if (meta.ws.readyState === WebSocket.OPEN) {
        meta.ws.ping();
      }
    }
  }

  private broadcastToRoom(room: DuelRoom, msg: ServerMessage): void {
    for (const p of room.participants) {
      if (p.uid) {
        this.sendToUid(p.uid, msg);
      }
    }
  }

  private notifyOpponent(room: DuelRoom, senderUid: string, msg: ServerMessage): void {
    const opp = this.rooms.getOpponent(room, senderUid);
    if (opp && opp.uid) {
      this.sendToUid(opp.uid, msg);
    }
  }

  private sendToUid(uid: string, msg: ServerMessage): void {
    const meta = this.socketsByUid.get(uid);
    if (meta) {
      this.send(meta.ws, msg);
    }
  }

  private sendError(ws: WebSocket, code: ErrorCode, message: string, matchId?: string): void {
    this.send(ws, {
      protocolVersion: PROTOCOL_VERSION,
      type: "ERROR",
      messageId: createMessageId("err"),
      code,
      message,
      matchId,
      serverTimeMs: Date.now(),
    });
  }

  private send(ws: WebSocket, msg: ServerMessage): void {
    if (ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify(msg));
    }
  }

  async shutdown(): Promise<void> {
    if (this.shuttingDown) return;
    this.shuttingDown = true;

    clearInterval(this.maintenanceTimer);
    clearInterval(this.heartbeatTimer);
    clearInterval(this.simTimer);
    clearInterval(this.snapshotTimer);

    const queuedUids = this.matchmaking.clear();
    for (const uid of queuedUids) {
      this.sessions.setIdle(uid);
    }

    for (const meta of this.connections.values()) {
      if (meta.authTimer) {
        clearTimeout(meta.authTimer);
        meta.authTimer = null;
      }
      if (meta.ws.readyState === WebSocket.OPEN) {
        this.sendError(meta.ws, "SERVER_SHUTTING_DOWN", "Server is shutting down.");
        meta.ws.close(1001, "Server shutting down");
      }
    }

    await new Promise<void>((resolve) => {
      const timeout = setTimeout(() => {
        for (const meta of this.connections.values()) {
          meta.ws.terminate();
        }
        resolve();
      }, this.deps.config.shutdownGraceMs);

      this.wss.close(() => {
        clearTimeout(timeout);
        resolve();
      });
    });

    this.rooms.removeAllRooms();
    this.connections.clear();
    this.socketsByUid.clear();
  }
}
