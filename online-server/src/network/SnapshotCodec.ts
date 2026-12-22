import {
  PROTOCOL_VERSION,
  SNAPSHOT_ENCODING_VERSION,
  type AuthoritativePilotSnapshot,
  type BaseMessage,
  type DuelMatchStatus,
  type DuelWinReason,
  type PilotSlot,
  type ProjectileSnapshot,
  type SnapshotOutcomeSummary,
  type StateSnapshotMessage,
} from "./Protocol";

export const COMPACT_SNAPSHOT_ENCODING = "c2" as const;

export const PROJECTILE_KINDS = [
  "AUTOCANNON",
  "PLASMA_OVERDRIVE",
  "MRL_ROCKET",
  "GUIDED_MISSILE",
] as const;

export const WIN_REASONS: readonly DuelWinReason[] = [
  "OPPONENT_DESTROYED",
  "TIME_EXPIRED_HIGHER_HP",
  "TIE_DRAW",
  "FORFEIT",
];

export const MATCH_STATUSES: readonly DuelMatchStatus[] = [
  "WAITING",
  "COUNTDOWN",
  "ACTIVE",
  "FINISHED",
];

/**
 * Compact projectile tuple (10 numeric elements):
 * [id, ownerIdx, kindIdx, x, y, z, vx, vy, vz, targetIdx]
 * - ownerIdx: 0 = PLAYER_1, 1 = PLAYER_2
 * - kindIdx:  0 = AUTOCANNON, 1 = PLASMA_OVERDRIVE, 2 = MRL_ROCKET, 3 = GUIDED_MISSILE
 * - targetIdx: -1 = none, 0 = PLAYER_1, 1 = PLAYER_2
 */
export type CompactProjectileTuple = readonly [
  number,
  number,
  number,
  number,
  number,
  number,
  number,
  number,
  number,
  number,
];

/**
 * Compact pilot tuple (28 numeric elements):
 * [slotIdx, x, y, z, vx, vy, headingAngle, rollAngle, pitchAngle,
 *  hp, maxHp, armor, maxArmor, shield, maxShield,
 *  alive, isAi, rocketAmmo, missileAmmo,
 *  rocketCd, missileCd, flareCd, flareActive, flareTimer,
 *  nextMissileLeft, lockProgress, lockedTargetIdx, lastAckSequence]
 */
export type CompactPilotTuple = readonly [
  number, number, number, number, number, number, number, number, number,
  number, number, number, number, number, number,
  number, number, number, number,
  number, number, number, number, number,
  number, number, number, number,
];

/**
 * Compact outcome tuple (3 numeric elements):
 * [winnerIdx (-1/0/1), isDraw (0/1), reasonIdx (0..3)]
 */
export type CompactOutcomeTuple = readonly [number, number, number];

export interface CompactStateSnapshotMessage extends BaseMessage {
  type: "STATE_SNAPSHOT";
  sv: typeof SNAPSHOT_ENCODING_VERSION;
  enc: typeof COMPACT_SNAPSHOT_ENCODING;
  matchId: string;
  tick: number;
  status: DuelMatchStatus;
  rem: number;
  auth: 0 | 1;
  p1: CompactPilotTuple;
  p2: CompactPilotTuple;
  pr: CompactProjectileTuple[];
  out: CompactOutcomeTuple | null;
  serverTimeMs: number;
}

export type SnapshotDecodeResult =
  | { ok: true; value: StateSnapshotMessage }
  | { ok: false; reason: string };

function r1(n: number): number {
  return Math.round(n * 10) / 10;
}

function r2(n: number): number {
  return Math.round(n * 100) / 100;
}

function r3(n: number): number {
  return Math.round(n * 1000) / 1000;
}

function encodeSlot(slot: PilotSlot): 0 | 1 {
  return slot === "PLAYER_1" ? 0 : 1;
}

function encodeOptionalSlot(slot: PilotSlot | null): -1 | 0 | 1 {
  if (slot === "PLAYER_1") return 0;
  if (slot === "PLAYER_2") return 1;
  return -1;
}

function decodeSlotIndex(idx: unknown): PilotSlot | null {
  if (idx === 0) return "PLAYER_1";
  if (idx === 1) return "PLAYER_2";
  return null;
}

export function encodeProjectileTuple(p: ProjectileSnapshot): CompactProjectileTuple {
  const kindIdx = PROJECTILE_KINDS.indexOf(p.kind);
  return [
    p.id,
    encodeSlot(p.ownerSlot),
    kindIdx >= 0 ? kindIdx : 0,
    r1(p.x),
    r1(p.y),
    r1(p.z),
    r1(p.vx),
    r1(p.vy),
    r1(p.vz),
    encodeOptionalSlot(p.targetSlot),
  ];
}

export function encodePilotTuple(p: AuthoritativePilotSnapshot): CompactPilotTuple {
  return [
    encodeSlot(p.slot),
    r2(p.x),
    r2(p.y),
    r2(p.z),
    r1(p.vx),
    r1(p.vy),
    r3(p.headingAngle),
    r3(p.rollAngle),
    r3(p.pitchAngle),
    r1(p.hp),
    r1(p.maxHp),
    r1(p.armor),
    r1(p.maxArmor),
    r1(p.shield),
    r1(p.maxShield),
    p.alive ? 1 : 0,
    p.isAi ? 1 : 0,
    p.rocketAmmo,
    p.missileAmmo,
    r2(p.rocketCd),
    r2(p.missileCd),
    r2(p.flareCd),
    p.flareActive ? 1 : 0,
    r2(p.flareTimer),
    p.nextMissileLeft ? 1 : 0,
    r2(p.lockProgress),
    encodeOptionalSlot(p.lockedTargetSlot),
    p.lastAckSequence,
  ];
}

export function encodeOutcomeTuple(outcome: SnapshotOutcomeSummary | null): CompactOutcomeTuple | null {
  if (!outcome) return null;
  const reasonIdx = WIN_REASONS.indexOf(outcome.reason);
  return [
    encodeOptionalSlot(outcome.winnerSlot),
    outcome.isDraw ? 1 : 0,
    reasonIdx >= 0 ? reasonIdx : 0,
  ];
}

export function encodeCompactStateSnapshot(
  snapshot: StateSnapshotMessage
): CompactStateSnapshotMessage {
  return {
    protocolVersion: PROTOCOL_VERSION,
    type: "STATE_SNAPSHOT",
    sv: SNAPSHOT_ENCODING_VERSION,
    enc: COMPACT_SNAPSHOT_ENCODING,
    messageId: snapshot.messageId,
    matchId: snapshot.matchId,
    tick: snapshot.tick,
    status: snapshot.status,
    rem: r2(snapshot.remainingTimeSec),
    auth: snapshot.simulationAuthoritative ? 1 : 0,
    p1: encodePilotTuple(snapshot.player1),
    p2: encodePilotTuple(snapshot.player2),
    pr: snapshot.projectiles.map(encodeProjectileTuple),
    out: encodeOutcomeTuple(snapshot.outcome),
    serverTimeMs: snapshot.serverTimeMs,
  };
}

function isFiniteNum(v: unknown): v is number {
  return typeof v === "number" && Number.isFinite(v);
}

function isBoolBit(v: unknown): v is 0 | 1 {
  return v === 0 || v === 1;
}

function decodePilotTuple(raw: unknown, expectedSlot: PilotSlot): { ok: true; value: AuthoritativePilotSnapshot } | { ok: false; reason: string } {
  if (!Array.isArray(raw) || raw.length !== 28) {
    return { ok: false, reason: `Pilot tuple must have length 28 for ${expectedSlot}.` };
  }
  for (let i = 0; i < 28; i += 1) {
    if (!isFiniteNum(raw[i])) {
      return { ok: false, reason: `Pilot tuple index ${i} is not a finite number.` };
    }
  }
  const slot = decodeSlotIndex(raw[0]);
  if (!slot || slot !== expectedSlot) {
    return { ok: false, reason: `Pilot slot mismatch: expected ${expectedSlot}.` };
  }
  if (!isBoolBit(raw[15]) || !isBoolBit(raw[16]) || !isBoolBit(raw[22]) || !isBoolBit(raw[24])) {
    return { ok: false, reason: `Pilot boolean flags must be 0 or 1.` };
  }
  const lockedIdx = raw[26];
  if (lockedIdx !== -1 && lockedIdx !== 0 && lockedIdx !== 1) {
    return { ok: false, reason: `Invalid lockedTargetIdx: ${lockedIdx}.` };
  }
  if (raw[10] <= 0 || raw[9] < 0 || raw[11] < 0 || raw[12] < 0 || raw[13] < 0 || raw[14] < 0) {
    return { ok: false, reason: `Invalid pilot durability bounds.` };
  }

  return {
    ok: true,
    value: {
      slot,
      x: raw[1],
      y: raw[2],
      z: raw[3],
      vx: raw[4],
      vy: raw[5],
      headingAngle: raw[6],
      rollAngle: raw[7],
      pitchAngle: raw[8],
      hp: raw[9],
      maxHp: raw[10],
      armor: raw[11],
      maxArmor: raw[12],
      shield: raw[13],
      maxShield: raw[14],
      alive: raw[15] === 1,
      isAi: raw[16] === 1,
      rocketAmmo: Math.trunc(raw[17]),
      missileAmmo: Math.trunc(raw[18]),
      rocketCd: raw[19],
      missileCd: raw[20],
      flareCd: raw[21],
      flareActive: raw[22] === 1,
      flareTimer: raw[23],
      nextMissileLeft: raw[24] === 1,
      lockProgress: raw[25],
      lockedTargetSlot: decodeSlotIndex(lockedIdx),
      lastAckSequence: Math.trunc(raw[27]),
    },
  };
}

function decodeProjectileTuple(raw: unknown): { ok: true; value: ProjectileSnapshot } | { ok: false; reason: string } {
  if (!Array.isArray(raw) || raw.length !== 10) {
    return { ok: false, reason: "Projectile tuple must have length 10." };
  }
  for (let i = 0; i < 10; i += 1) {
    if (!isFiniteNum(raw[i])) {
      return { ok: false, reason: `Projectile tuple index ${i} is not a finite number.` };
    }
  }
  const ownerSlot = decodeSlotIndex(raw[1]);
  if (!ownerSlot) {
    return { ok: false, reason: `Invalid projectile ownerIdx: ${raw[1]}.` };
  }
  const kindIdx = raw[2];
  if (!Number.isInteger(kindIdx) || kindIdx < 0 || kindIdx >= PROJECTILE_KINDS.length) {
    return { ok: false, reason: `Invalid projectile kindIdx: ${kindIdx}.` };
  }
  const targetIdx = raw[9];
  if (targetIdx !== -1 && targetIdx !== 0 && targetIdx !== 1) {
    return { ok: false, reason: `Invalid projectile targetIdx: ${targetIdx}.` };
  }
  return {
    ok: true,
    value: {
      id: Math.trunc(raw[0]),
      ownerSlot,
      kind: PROJECTILE_KINDS[kindIdx],
      x: raw[3],
      y: raw[4],
      z: raw[5],
      vx: raw[6],
      vy: raw[7],
      vz: raw[8],
      targetSlot: decodeSlotIndex(targetIdx),
    },
  };
}

export function decodeCompactStateSnapshot(raw: unknown): SnapshotDecodeResult {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) {
    return { ok: false, reason: "Snapshot must be a JSON object." };
  }
  const obj = raw as Record<string, unknown>;
  if (obj.protocolVersion !== PROTOCOL_VERSION) {
    return { ok: false, reason: `Unsupported protocolVersion: ${String(obj.protocolVersion)}.` };
  }
  if (obj.type !== "STATE_SNAPSHOT") {
    return { ok: false, reason: `Unexpected message type: ${String(obj.type)}.` };
  }
  if (obj.sv !== SNAPSHOT_ENCODING_VERSION || obj.enc !== COMPACT_SNAPSHOT_ENCODING) {
    return { ok: false, reason: "Unsupported snapshot encoding version." };
  }
  if (typeof obj.messageId !== "string" || obj.messageId.length === 0) {
    return { ok: false, reason: "Missing messageId." };
  }
  if (typeof obj.matchId !== "string" || obj.matchId.length === 0) {
    return { ok: false, reason: "Missing matchId." };
  }
  if (!isFiniteNum(obj.tick) || obj.tick < 0 || !Number.isInteger(obj.tick)) {
    return { ok: false, reason: "Invalid tick." };
  }
  if (typeof obj.status !== "string" || !MATCH_STATUSES.includes(obj.status as DuelMatchStatus)) {
    return { ok: false, reason: `Invalid match status: ${String(obj.status)}.` };
  }
  if (!isFiniteNum(obj.rem) || obj.rem < 0) {
    return { ok: false, reason: "Invalid remaining time." };
  }
  if (!isBoolBit(obj.auth)) {
    return { ok: false, reason: "Invalid simulationAuthoritative bit." };
  }
  if (!isFiniteNum(obj.serverTimeMs) || obj.serverTimeMs <= 0) {
    return { ok: false, reason: "Invalid serverTimeMs." };
  }

  const p1 = decodePilotTuple(obj.p1, "PLAYER_1");
  if (!p1.ok) return p1;
  const p2 = decodePilotTuple(obj.p2, "PLAYER_2");
  if (!p2.ok) return p2;

  if (!Array.isArray(obj.pr)) {
    return { ok: false, reason: "Projectiles field 'pr' must be an array." };
  }
  if (obj.pr.length > 512) {
    return { ok: false, reason: "Projectile count exceeds safety limit." };
  }
  const projectiles: ProjectileSnapshot[] = new Array(obj.pr.length);
  for (let i = 0; i < obj.pr.length; i += 1) {
    const dp = decodeProjectileTuple(obj.pr[i]);
    if (!dp.ok) return { ok: false, reason: `pr[${i}]: ${dp.reason}` };
    projectiles[i] = dp.value;
  }

  let outcome: SnapshotOutcomeSummary | null = null;
  if (obj.out !== null && obj.out !== undefined) {
    if (!Array.isArray(obj.out) || obj.out.length !== 3) {
      return { ok: false, reason: "Outcome tuple 'out' must have length 3." };
    }
    const [wIdx, isDrawBit, rIdx] = obj.out;
    if ((wIdx !== -1 && wIdx !== 0 && wIdx !== 1) || !isBoolBit(isDrawBit)) {
      return { ok: false, reason: "Invalid outcome winner/draw values." };
    }
    if (!Number.isInteger(rIdx) || rIdx < 0 || rIdx >= WIN_REASONS.length) {
      return { ok: false, reason: "Invalid outcome reasonIdx." };
    }
    outcome = {
      winnerSlot: decodeSlotIndex(wIdx),
      isDraw: isDrawBit === 1,
      reason: WIN_REASONS[rIdx],
    };
  }

  return {
    ok: true,
    value: {
      protocolVersion: PROTOCOL_VERSION,
      type: "STATE_SNAPSHOT",
      messageId: obj.messageId,
      matchId: obj.matchId,
      tick: obj.tick,
      status: obj.status as DuelMatchStatus,
      remainingTimeSec: obj.rem,
      simulationAuthoritative: obj.auth === 1,
      player1: p1.value,
      player2: p2.value,
      projectiles,
      outcome,
      serverTimeMs: obj.serverTimeMs,
    },
  };
}
