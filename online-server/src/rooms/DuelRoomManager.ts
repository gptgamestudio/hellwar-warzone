import type {
  DuelAiDifficulty,
  DuelMatchStatus,
  DuelWinReason,
  MatchOpponentType,
  PilotLoadout,
  PilotSlot,
  PlayerInputPayload,
} from "../network/Protocol";
import type { MatchPairing } from "../matchmaking/MatchmakingQueue";
import {
  DUEL_REFERENCE_CONSTANTS,
  type ICombatSimulation,
  type SimulationRoomConfig,
} from "./CombatSimulationInterface";

export interface RoomParticipant {
  slot: PilotSlot;
  uid: string | null; // null only for AI_FALLBACK opponent
  displayName: string;
  isAi: boolean;
  loadout: PilotLoadout;
  ready: boolean;
  connected: boolean;
  lastAcceptedSequence: number;
  lastInput: PlayerInputPayload | null;
}

export interface DuelRoom {
  matchId: string;
  opponentType: MatchOpponentType;
  isAiOpponent: boolean;
  aiDifficulty?: DuelAiDifficulty;
  /** Strictly false for Human-vs-Human; true only for AI fallback (72f standoff). */
  enforceAiStandoff: boolean;
  aiMinSeparationDistance: number;
  endlessArena: boolean;
  status: DuelMatchStatus;
  createdAtMs: number;
  readyDeadlineMs: number;
  countdownEndsAtMs: number | null;
  lastCountdownSecondSent: number | null;
  startedAtMs: number | null;
  matchDurationSec: number;
  countdownSec: number;
  participants: [RoomParticipant, RoomParticipant];
  simulation: ICombatSimulation | null;
  outcome:
    | null
    | {
        winnerUid: string | null;
        loserUid: string | null;
        winnerSlot: PilotSlot | null;
        isDraw: boolean;
        reason: DuelWinReason;
        finishedAtMs: number;
      };
}

export interface RoomConfigOptions {
  readyCheckTimeoutMs: number;
  countdownSec: number;
  matchDurationSec: number;
  simulationFactory?: (config: SimulationRoomConfig) => ICombatSimulation;
}

export type ReadyUpdateResult =
  | {
      ok: true;
      allReady: boolean;
      transitionedToCountdown: boolean;
      room: DuelRoom;
    }
  | {
      ok: false;
      code: "MATCH_NOT_FOUND" | "NOT_MATCH_PARTICIPANT" | "INVALID_MATCH_STATE";
      message: string;
    };

export type InputAcceptResult =
  | { ok: true; room: DuelRoom; slot: PilotSlot }
  | {
      ok: false;
      code: "MATCH_NOT_FOUND" | "NOT_MATCH_PARTICIPANT" | "INVALID_MATCH_STATE" | "INVALID_PAYLOAD";
      message: string;
    };

/**
 * Owns active duel rooms, ready-check gates, countdown progression, input validation
 * ownership, disconnect flags, and match result finalization.
 *
 * Phase 2 scope:
 * - Room lifecycle, ownership, ready-check, countdown, forfeit, and interface wiring.
 * - Full authoritative physics simulation plugs in via `simulationFactory` in Phase 3.
 */
export class DuelRoomManager {
  private readonly rooms = new Map<string, DuelRoom>();
  private readonly matchIdByUid = new Map<string, string>();

  constructor(private readonly options: RoomConfigOptions) {}

  createRoom(pairing: MatchPairing, nowMs: number = Date.now()): DuelRoom {
    const isAi = pairing.isAiOpponent;
    const aiLoadout: PilotLoadout = pairing.aiLoadout ?? {
      helicopterClass: "SCOUT",
      empire: pairing.player1.loadout.empire,
      balanceMode: pairing.player1.loadout.balanceMode,
    };

    const p1: RoomParticipant = {
      slot: "PLAYER_1",
      uid: pairing.player1.uid,
      displayName: pairing.player1.displayName,
      isAi: false,
      loadout: { ...pairing.player1.loadout },
      ready: false,
      connected: true,
      lastAcceptedSequence: -1,
      lastInput: null,
    };

    const p2: RoomParticipant = isAi
      ? {
          slot: "PLAYER_2",
          uid: null,
          displayName: `AI Pilot (${pairing.aiDifficulty ?? "VETERAN"})`,
          isAi: true,
          loadout: aiLoadout,
          ready: true, // AI fallback is always ready
          connected: true,
          lastAcceptedSequence: -1,
          lastInput: null,
        }
      : {
          slot: "PLAYER_2",
          uid: pairing.player2!.uid,
          displayName: pairing.player2!.displayName,
          isAi: false,
          loadout: { ...pairing.player2!.loadout },
          ready: false,
          connected: true,
          lastAcceptedSequence: -1,
          lastInput: null,
        };

    // Keep AI-only one-sided push strictly for AI fallback; both AI and PvP share the +50% fixed spacing (108u).
    const enforceAiStandoff = isAi;
    const aiMinSeparationDistance = DUEL_REFERENCE_CONSTANTS.DEFAULT_AI_MIN_SEPARATION_DISTANCE;

    const simulation = this.options.simulationFactory
      ? this.options.simulationFactory({
          matchId: pairing.matchId,
          endlessArena: DUEL_REFERENCE_CONSTANTS.ENDLESS_ARENA,
          enforceAiStandoff,
          aiMinSeparationDistance,
          countdownSec: this.options.countdownSec,
          matchDurationSec: this.options.matchDurationSec,
          player1Loadout: p1.loadout,
          player2Loadout: p2.loadout,
          player1Uid: p1.uid!,
          player2Uid: p2.uid,
          player1DisplayName: p1.displayName,
          player2DisplayName: p2.displayName,
          isAiOpponent: isAi,
          aiDifficulty: pairing.aiDifficulty,
        })
      : null;

    const room: DuelRoom = {
      matchId: pairing.matchId,
      opponentType: pairing.opponentType,
      isAiOpponent: isAi,
      aiDifficulty: pairing.aiDifficulty,
      enforceAiStandoff,
      aiMinSeparationDistance,
      endlessArena: DUEL_REFERENCE_CONSTANTS.ENDLESS_ARENA,
      status: "WAITING",
      createdAtMs: nowMs,
      readyDeadlineMs: nowMs + this.options.readyCheckTimeoutMs,
      countdownEndsAtMs: null,
      lastCountdownSecondSent: null,
      startedAtMs: null,
      matchDurationSec: this.options.matchDurationSec,
      countdownSec: this.options.countdownSec,
      participants: [p1, p2],
      simulation,
      outcome: null,
    };

    this.rooms.set(room.matchId, room);
    this.matchIdByUid.set(p1.uid!, room.matchId);
    if (p2.uid) {
      this.matchIdByUid.set(p2.uid, room.matchId);
    }

    return room;
  }

  getRoom(matchId: string): DuelRoom | null {
    return this.rooms.get(matchId) ?? null;
  }

  getRoomForUid(uid: string): DuelRoom | null {
    const matchId = this.matchIdByUid.get(uid);
    if (!matchId) return null;
    return this.rooms.get(matchId) ?? null;
  }

  getParticipant(room: DuelRoom, uid: string): RoomParticipant | null {
    return room.participants.find((p) => p.uid === uid) ?? null;
  }

  getOpponent(room: DuelRoom, uid: string): RoomParticipant | null {
    return room.participants.find((p) => p.uid !== uid) ?? null;
  }

  setReady(
    matchId: string,
    uid: string,
    ready: boolean,
    nowMs: number = Date.now()
  ): ReadyUpdateResult {
    const room = this.rooms.get(matchId);
    if (!room) {
      return { ok: false, code: "MATCH_NOT_FOUND", message: "Match does not exist." };
    }
    const participant = this.getParticipant(room, uid);
    if (!participant) {
      return {
        ok: false,
        code: "NOT_MATCH_PARTICIPANT",
        message: "Authenticated player is not a participant in this match.",
      };
    }
    if (room.status !== "WAITING") {
      return {
        ok: false,
        code: "INVALID_MATCH_STATE",
        message: "Ready state can only change before countdown starts.",
      };
    }

    participant.ready = ready;
    const allReady = room.participants.every((p) => p.ready);
    let transitionedToCountdown = false;

    if (allReady) {
      room.status = "COUNTDOWN";
      room.countdownEndsAtMs = nowMs + room.countdownSec * 1000;
      room.lastCountdownSecondSent = room.countdownSec;
      transitionedToCountdown = true;
    }

    return { ok: true, allReady, transitionedToCountdown, room };
  }

  acceptPlayerInput(
    matchId: string,
    uid: string,
    sequence: number,
    input: PlayerInputPayload
  ): InputAcceptResult {
    const room = this.rooms.get(matchId);
    if (!room) {
      return { ok: false, code: "MATCH_NOT_FOUND", message: "Match does not exist." };
    }
    const participant = this.getParticipant(room, uid);
    if (!participant) {
      return {
        ok: false,
        code: "NOT_MATCH_PARTICIPANT",
        message: "Authenticated player is not a participant in this match.",
      };
    }
    if (room.status !== "ACTIVE") {
      return {
        ok: false,
        code: "INVALID_MATCH_STATE",
        message: "Player inputs are accepted only while match is active.",
      };
    }
    if (sequence <= participant.lastAcceptedSequence) {
      return {
        ok: false,
        code: "INVALID_PAYLOAD",
        message: "Out-of-order or duplicate input sequence rejected.",
      };
    }

    participant.lastAcceptedSequence = sequence;
    participant.lastInput = input;

    if (room.simulation) {
      room.simulation.applyPlayerInput(participant.slot, sequence, input);
    }

    return { ok: true, room, slot: participant.slot };
  }

  markParticipantConnection(matchId: string, uid: string, connected: boolean): DuelRoom | null {
    const room = this.rooms.get(matchId);
    if (!room) return null;
    const participant = this.getParticipant(room, uid);
    if (!participant) return null;
    participant.connected = connected;
    return room;
  }

  finalizeMatch(
    matchId: string,
    winnerUid: string | null,
    reason: DuelWinReason,
    nowMs: number = Date.now(),
    winnerSlotOverride: PilotSlot | null = null
  ): DuelRoom | null {
    const room = this.rooms.get(matchId);
    if (!room || room.status === "FINISHED") return null;

    const winnerParticipant = winnerUid
      ? this.getParticipant(room, winnerUid)
      : winnerSlotOverride
        ? room.participants.find((p) => p.slot === winnerSlotOverride) ?? null
        : room.isAiOpponent && reason === "FORFEIT"
          ? room.participants.find((p) => p.isAi) ?? null
          : null;
    const loserParticipant = winnerParticipant
      ? room.participants.find((p) => p.slot !== winnerParticipant.slot) ?? null
      : null;

    room.status = "FINISHED";
    room.outcome = {
      winnerUid: winnerParticipant ? winnerParticipant.uid : null,
      loserUid: loserParticipant ? loserParticipant.uid : null,
      winnerSlot: winnerParticipant ? winnerParticipant.slot : null,
      isDraw: reason === "TIE_DRAW" || (!winnerParticipant && !loserParticipant),
      reason,
      finishedAtMs: nowMs,
    };

    if (room.simulation) {
      room.simulation.forceOutcome(room.outcome.winnerSlot, reason);
    }

    for (const p of room.participants) {
      if (p.uid && this.matchIdByUid.get(p.uid) === room.matchId) {
        this.matchIdByUid.delete(p.uid);
      }
    }

    return room;
  }

  /**
   * Advances ready-check timeouts, countdown ticks, and match starts.
   * Returns events for the WebSocket gateway to broadcast.
   */
  tickRooms(nowMs: number = Date.now()): {
    countdownUpdates: Array<{ room: DuelRoom; secondsRemaining: number }>;
    startedRooms: DuelRoom[];
    readyTimedOutRooms: DuelRoom[];
  } {
    const countdownUpdates: Array<{ room: DuelRoom; secondsRemaining: number }> = [];
    const startedRooms: DuelRoom[] = [];
    const readyTimedOutRooms: DuelRoom[] = [];

    for (const room of this.rooms.values()) {
      if (room.status === "WAITING" && nowMs >= room.readyDeadlineMs) {
        const readyHumans = room.participants.filter((p) => !p.isAi && p.ready);
        const winnerUid = readyHumans.length === 1 ? readyHumans[0].uid : null;
        const reason: DuelWinReason = winnerUid ? "FORFEIT" : "TIE_DRAW";
        this.finalizeMatch(room.matchId, winnerUid, reason, nowMs);
        readyTimedOutRooms.push(room);
        continue;
      }

      if (room.status === "COUNTDOWN" && room.countdownEndsAtMs !== null) {
        const remainingMs = room.countdownEndsAtMs - nowMs;
        if (remainingMs <= 0) {
          room.status = "ACTIVE";
          room.startedAtMs = nowMs;
          room.lastCountdownSecondSent = 0;
          room.simulation?.startMatchNow();
          startedRooms.push(room);
        } else {
          const remainingSec = Math.ceil(remainingMs / 1000);
          if (room.lastCountdownSecondSent !== remainingSec) {
            room.lastCountdownSecondSent = remainingSec;
            countdownUpdates.push({ room, secondsRemaining: remainingSec });
          }
        }
      }
    }

    return { countdownUpdates, startedRooms, readyTimedOutRooms };
  }

  /**
   * Advances authoritative combat simulation for all ACTIVE rooms and finalizes
   * any match whose server-authoritative outcome is decided.
   */
  stepActiveSimulations(dtSec: number, nowMs: number = Date.now()): DuelRoom[] {
    const finishedRooms: DuelRoom[] = [];
    for (const room of this.rooms.values()) {
      if (room.status !== "ACTIVE" || !room.simulation) continue;
      room.simulation.step(dtSec);
      const snap = room.simulation.getSnapshot();
      if (snap.outcome.decided) {
        const winnerUid =
          snap.outcome.winnerSlot === "PLAYER_1"
            ? room.participants[0].uid
            : snap.outcome.winnerSlot === "PLAYER_2"
              ? room.participants[1].uid
              : null;
        const finalized = this.finalizeMatch(
          room.matchId,
          winnerUid,
          snap.outcome.reason,
          nowMs,
          snap.outcome.winnerSlot
        );
        if (finalized) {
          finishedRooms.push(finalized);
        }
      }
    }
    return finishedRooms;
  }

  getActiveRoomsWithSimulation(): DuelRoom[] {
    const list: DuelRoom[] = [];
    for (const room of this.rooms.values()) {
      if (room.status === "ACTIVE" && room.simulation) {
        list.push(room);
      }
    }
    return list;
  }

  removeFinishedRoom(matchId: string): boolean {
    const room = this.rooms.get(matchId);
    if (!room || room.status !== "FINISHED") return false;
    this.rooms.delete(matchId);
    return true;
  }

  removeAllRooms(): number {
    const count = this.rooms.size;
    this.rooms.clear();
    this.matchIdByUid.clear();
    return count;
  }

  getStats(): { totalRooms: number; waiting: number; countdown: number; active: number; finished: number } {
    let waiting = 0;
    let countdown = 0;
    let active = 0;
    let finished = 0;
    for (const room of this.rooms.values()) {
      if (room.status === "WAITING") waiting += 1;
      else if (room.status === "COUNTDOWN") countdown += 1;
      else if (room.status === "ACTIVE") active += 1;
      else if (room.status === "FINISHED") finished += 1;
    }
    return {
      totalRooms: this.rooms.size,
      waiting,
      countdown,
      active,
      finished,
    };
  }
}
