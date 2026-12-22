"use strict";
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
const strict_1 = __importDefault(require("node:assert/strict"));
const node_test_1 = require("node:test");
const ws_1 = __importDefault(require("ws"));
const index_1 = require("../src/index");
function createTestConfig(overrides = {}) {
    return (0, index_1.loadConfig)({
        NODE_ENV: "test",
        HOST: "127.0.0.1",
        PORT: "0",
        AI_FALLBACK_TIMEOUT_SEC: "25",
        MATCHMAKING_TIMEOUT_SEC: "60",
        READY_CHECK_TIMEOUT_SEC: "15",
        RECONNECT_GRACE_SEC: "20",
        COUNTDOWN_SEC: "5",
        AUTH_TIMEOUT_MS: "5000",
        IDLE_SESSION_TIMEOUT_MS: "60000",
        HEARTBEAT_INTERVAL_MS: "60000",
        SHUTDOWN_GRACE_MS: "2000",
        ...overridesToEnv(overrides),
    });
}
function overridesToEnv(overrides) {
    const out = {};
    if (overrides.port !== undefined)
        out.PORT = String(overrides.port);
    if (overrides.aiFallbackTimeoutMs !== undefined) {
        out.AI_FALLBACK_TIMEOUT_SEC = String(Math.round(overrides.aiFallbackTimeoutMs / 1000));
    }
    if (overrides.reconnectGraceMs !== undefined) {
        out.RECONNECT_GRACE_SEC = String(Math.round(overrides.reconnectGraceMs / 1000));
    }
    if (overrides.countdownSec !== undefined)
        out.COUNTDOWN_SEC = String(overrides.countdownSec);
    if (overrides.rateLimitMaxMessagesPerSec !== undefined) {
        out.RATE_LIMIT_MAX_MESSAGES_PER_SEC = String(overrides.rateLimitMaxMessagesPerSec);
    }
    if (overrides.rateLimitMaxInputsPerSec !== undefined) {
        out.RATE_LIMIT_MAX_INPUTS_PER_SEC = String(overrides.rateLimitMaxInputsPerSec);
    }
    if (overrides.rateLimitMaxAuthAttemptsPerMin !== undefined) {
        out.RATE_LIMIT_MAX_AUTH_ATTEMPTS_PER_MIN = String(overrides.rateLimitMaxAuthAttemptsPerMin);
    }
    return out;
}
class StubTokenVerifier {
    isConfigured = true;
    tokens = new Map();
    allow(token, uid, displayName = `Pilot-${uid}`) {
        const nowSec = Math.floor(Date.now() / 1000);
        this.tokens.set(token, {
            ok: true,
            identity: {
                uid,
                displayName,
                issuedAtSec: nowSec - 10,
                expiresAtSec: nowSec + 3600,
                tokenProvider: "google.com",
            },
        });
    }
    reject(token, code, message) {
        this.tokens.set(token, { ok: false, code, message });
    }
    async verifyIdToken(idToken) {
        if (!idToken || idToken.trim().length === 0) {
            return { ok: false, code: "TOKEN_MISSING", message: "Missing token." };
        }
        const found = this.tokens.get(idToken);
        if (!found) {
            return { ok: false, code: "TOKEN_INVALID", message: "Invalid token." };
        }
        return found;
    }
}
class TestWsClient {
    ws;
    messages = [];
    waiters = [];
    constructor(url) {
        this.ws = new ws_1.default(url);
        this.ws.on("message", (data) => {
            const msg = JSON.parse(data.toString("utf8"));
            const idx = this.waiters.findIndex((w) => w.predicate(msg));
            if (idx !== -1) {
                const [waiter] = this.waiters.splice(idx, 1);
                clearTimeout(waiter.timer);
                waiter.resolve(msg);
            }
            else {
                this.messages.push(msg);
            }
        });
    }
    async open() {
        if (this.ws.readyState === ws_1.default.OPEN)
            return;
        await new Promise((resolve, reject) => {
            this.ws.once("open", () => resolve());
            this.ws.once("error", reject);
        });
    }
    sendJson(payload) {
        this.ws.send(JSON.stringify(payload));
    }
    waitFor(predicate, timeoutMs = 4000) {
        const existingIdx = this.messages.findIndex(predicate);
        if (existingIdx !== -1) {
            const [msg] = this.messages.splice(existingIdx, 1);
            return Promise.resolve(msg);
        }
        return new Promise((resolve, reject) => {
            const timer = setTimeout(() => {
                const idx = this.waiters.findIndex((w) => w.timer === timer);
                if (idx !== -1)
                    this.waiters.splice(idx, 1);
                reject(new Error(`Timed out waiting for WebSocket message after ${timeoutMs}ms`));
            }, timeoutMs);
            this.waiters.push({ predicate, resolve, reject, timer });
        });
    }
    async close() {
        if (this.ws.readyState === ws_1.default.CLOSED)
            return;
        await new Promise((resolve) => {
            this.ws.once("close", () => resolve());
            this.ws.close();
        });
    }
}
let msgSeq = 0;
function nextMsgId(prefix = "c") {
    msgSeq += 1;
    return `${prefix}-${msgSeq}`;
}
(0, node_test_1.describe)("Phase 2 — Heliwar Online WebSocket Server Foundation", () => {
    const silentLogger = new index_1.Logger("error", true);
    // Tests 1 & 2: Valid, invalid, and expired Firebase token verification
    (0, node_test_1.it)("1. accepts valid authenticated token via AUTH handshake", async () => {
        const verifier = new StubTokenVerifier();
        verifier.allow("valid-token-uid1-aaaa-bbbb-cccc-dddd", "uid-alpha", "AlphaOne");
        const server = await (0, index_1.startServer)({
            config: createTestConfig(),
            authVerifier: verifier,
            logger: silentLogger,
        });
        const client = new TestWsClient(`ws://127.0.0.1:${server.port}/ws`);
        try {
            await client.open();
            client.sendJson({
                protocolVersion: index_1.PROTOCOL_VERSION,
                type: "AUTH",
                messageId: nextMsgId(),
                idToken: "valid-token-uid1-aaaa-bbbb-cccc-dddd",
            });
            const res = await client.waitFor((m) => m.type === "AUTH_SUCCESS");
            strict_1.default.equal(res.type, "AUTH_SUCCESS");
            strict_1.default.equal(res.uid, "uid-alpha");
            strict_1.default.equal(res.displayName, "AlphaOne");
            strict_1.default.equal(res.reconnectedMatchId, null);
        }
        finally {
            await client.close();
            await server.shutdown();
        }
    });
    (0, node_test_1.it)("2. rejects invalid, expired, malformed, and unconfigured Firebase tokens", async () => {
        // Also verify real FirebaseAuthVerifier safely rejects malformed/missing tokens when unconfigured
        const realVerifier = new index_1.FirebaseAuthVerifier(createTestConfig(), silentLogger);
        const missingRes = await realVerifier.verifyIdToken("");
        strict_1.default.equal(missingRes.ok, false);
        strict_1.default.equal(missingRes.code, "TOKEN_MISSING");
        const malformedRes = await realVerifier.verifyIdToken("not-a-jwt");
        strict_1.default.equal(malformedRes.ok, false);
        strict_1.default.equal(malformedRes.code, "TOKEN_MALFORMED");
        const unavailableRes = await realVerifier.verifyIdToken("a".repeat(20) + "." + "b".repeat(20) + "." + "c".repeat(20));
        strict_1.default.equal(unavailableRes.ok, false);
        strict_1.default.equal(unavailableRes.code, "AUTH_UNAVAILABLE");
        // End-to-end WS rejection for expired & invalid tokens
        const verifier = new StubTokenVerifier();
        verifier.reject("expired-token", "TOKEN_EXPIRED", "Authentication token has expired.");
        const server = await (0, index_1.startServer)({
            config: createTestConfig(),
            authVerifier: verifier,
            logger: silentLogger,
        });
        const client = new TestWsClient(`ws://127.0.0.1:${server.port}/ws`);
        try {
            await client.open();
            client.sendJson({
                protocolVersion: index_1.PROTOCOL_VERSION,
                type: "AUTH",
                messageId: nextMsgId(),
                idToken: "expired-token",
            });
            const expired = await client.waitFor((m) => m.type === "AUTH_FAILED");
            strict_1.default.equal(expired.type, "AUTH_FAILED");
            strict_1.default.equal(expired.code, "TOKEN_EXPIRED");
            client.sendJson({
                protocolVersion: index_1.PROTOCOL_VERSION,
                type: "AUTH",
                messageId: nextMsgId(),
                idToken: "completely-invalid-token",
            });
            const invalid = await client.waitFor((m) => m.type === "AUTH_FAILED");
            strict_1.default.equal(invalid.type, "AUTH_FAILED");
            strict_1.default.equal(invalid.code, "TOKEN_INVALID");
        }
        finally {
            await client.close();
            await server.shutdown();
        }
    });
    // Test 3: Duplicate queue prevention
    (0, node_test_1.it)("3. prevents duplicate queue entries for the same UID", () => {
        const queue = new index_1.MatchmakingQueue({
            aiFallbackTimeoutMs: 25_000,
            matchmakingTimeoutMs: 60_000,
        });
        const first = queue.enqueue({
            uid: "uid-dup",
            displayName: "PilotDup",
            loadout: { helicopterClass: "SCOUT", empire: "DRAGON", balanceMode: "STANDARDIZED" },
        }, false, 1000);
        strict_1.default.equal(first.ok, true);
        strict_1.default.equal(queue.size(), 1);
        const dup = queue.enqueue({
            uid: "uid-dup",
            displayName: "PilotDup",
            loadout: { helicopterClass: "STEALTH", empire: "ALIEN", balanceMode: "STANDARDIZED" },
        }, false, 1100);
        strict_1.default.equal(dup.ok, false);
        strict_1.default.equal(dup.code, "ALREADY_IN_QUEUE");
        strict_1.default.equal(queue.size(), 1);
    });
    // Test 4: One active match per UID
    (0, node_test_1.it)("4. enforces one active match per UID in SessionRegistry and MatchmakingQueue", () => {
        const sessions = new index_1.SessionRegistry();
        const nowSec = Math.floor(Date.now() / 1000);
        const reg = sessions.registerAuthenticated({ uid: "uid-1", displayName: "One", issuedAtSec: nowSec, expiresAtSec: nowSec + 3600, tokenProvider: "google.com" }, "conn-1");
        strict_1.default.equal(reg.ok, true);
        strict_1.default.equal(sessions.setInMatch("uid-1", "m-first"), true);
        strict_1.default.equal(sessions.setInMatch("uid-1", "m-second"), false);
        strict_1.default.equal(sessions.setQueued("uid-1"), false);
        const queue = new index_1.MatchmakingQueue({ aiFallbackTimeoutMs: 25_000, matchmakingTimeoutMs: 60_000 });
        const join = queue.enqueue({ uid: "uid-1", displayName: "One", loadout: { helicopterClass: "SCOUT", empire: "HUMAN", balanceMode: "STANDARDIZED" } }, true);
        strict_1.default.equal(join.ok, false);
        strict_1.default.equal(join.code, "ALREADY_IN_MATCH");
    });
    // Test 5: Two-player FIFO pairing (enforceAiStandoff = false for PvP!)
    (0, node_test_1.it)("5. pairs two real authenticated players in FIFO order without AI 72f standoff", async () => {
        const verifier = new StubTokenVerifier();
        verifier.allow("tok-p1", "uid-p1", "EagleOne");
        verifier.allow("tok-p2", "uid-p2", "ViperTwo");
        const server = await (0, index_1.startServer)({
            config: createTestConfig(),
            authVerifier: verifier,
            logger: silentLogger,
        });
        const p1 = new TestWsClient(`ws://127.0.0.1:${server.port}/ws`);
        const p2 = new TestWsClient(`ws://127.0.0.1:${server.port}/ws`);
        try {
            await Promise.all([p1.open(), p2.open()]);
            p1.sendJson({ protocolVersion: 1, type: "AUTH", messageId: nextMsgId(), idToken: "tok-p1" });
            p2.sendJson({ protocolVersion: 1, type: "AUTH", messageId: nextMsgId(), idToken: "tok-p2" });
            await p1.waitFor((m) => m.type === "AUTH_SUCCESS");
            await p2.waitFor((m) => m.type === "AUTH_SUCCESS");
            p1.sendJson({
                protocolVersion: 1,
                type: "QUEUE_JOIN",
                messageId: nextMsgId(),
                loadout: { helicopterClass: "SCOUT", empire: "DRAGON", balanceMode: "STANDARDIZED" },
            });
            const queued = await p1.waitFor((m) => m.type === "QUEUE_JOINED");
            strict_1.default.equal(queued.type, "QUEUE_JOINED");
            strict_1.default.equal(queued.queuePosition, 1);
            p2.sendJson({
                protocolVersion: 1,
                type: "QUEUE_JOIN",
                messageId: nextMsgId(),
                loadout: { helicopterClass: "HEAVY_GUNSHIP", empire: "ORC", balanceMode: "STANDARDIZED" },
            });
            const [mf1, ma1, mf2, ma2] = await Promise.all([
                p1.waitFor((m) => m.type === "MATCH_FOUND"),
                p1.waitFor((m) => m.type === "MATCH_ASSIGNED"),
                p2.waitFor((m) => m.type === "MATCH_FOUND"),
                p2.waitFor((m) => m.type === "MATCH_ASSIGNED"),
            ]);
            strict_1.default.equal(mf1.type, "MATCH_FOUND");
            strict_1.default.equal(mf2.type, "MATCH_FOUND");
            strict_1.default.equal(mf1.matchId, mf2.matchId);
            strict_1.default.equal(mf1.opponentType, "HUMAN");
            strict_1.default.equal(mf1.isAiOpponent, false);
            strict_1.default.equal(mf2.isAiOpponent, false);
            strict_1.default.equal(ma1.type, "MATCH_ASSIGNED");
            strict_1.default.equal(ma2.type, "MATCH_ASSIGNED");
            strict_1.default.equal(ma1.localSlot, "PLAYER_1");
            strict_1.default.equal(ma2.localSlot, "PLAYER_2");
            // Strictly NO 72-unit AI standoff in Human-vs-Human matches!
            strict_1.default.equal(ma1.enforceAiStandoff, false);
            strict_1.default.equal(ma1.aiMinSeparationDistance, index_1.DUEL_REFERENCE_CONSTANTS.MIN_DUEL_SEPARATION);
            strict_1.default.equal(ma2.enforceAiStandoff, false);
        }
        finally {
            await Promise.all([p1.close(), p2.close()]);
            await server.shutdown();
        }
    });
    // Test 6: Queue cancellation
    (0, node_test_1.it)("6. supports queue cancellation cleanly", () => {
        const queue = new index_1.MatchmakingQueue({ aiFallbackTimeoutMs: 25_000, matchmakingTimeoutMs: 60_000 });
        queue.enqueue({ uid: "uid-cancel", displayName: "CancelMe", loadout: { helicopterClass: "STEALTH", empire: "ALIEN", balanceMode: "STANDARDIZED" } }, false);
        strict_1.default.equal(queue.has("uid-cancel"), true);
        strict_1.default.equal(queue.cancel("uid-cancel"), true);
        strict_1.default.equal(queue.has("uid-cancel"), false);
        strict_1.default.equal(queue.size(), 0);
        strict_1.default.equal(queue.cancel("uid-cancel"), false);
    });
    // Test 7: AI fallback identification (explicit AI_FALLBACK + 72f standoff!)
    (0, node_test_1.it)("7. explicitly marks AI fallback matches and applies 72-unit standoff rule", () => {
        const queue = new index_1.MatchmakingQueue({
            aiFallbackTimeoutMs: 25_000,
            matchmakingTimeoutMs: 60_000,
        });
        const t0 = 10_000;
        queue.enqueue({ uid: "uid-solo", displayName: "SoloPilot", loadout: { helicopterClass: "ULTIMATE_WAR", empire: "HUMAN", balanceMode: "STANDARDIZED" } }, false, t0);
        const beforeTimeout = queue.processTimeouts(t0 + 24_999);
        strict_1.default.equal(beforeTimeout.pairings.length, 0);
        const atTimeout = queue.processTimeouts(t0 + 25_000);
        strict_1.default.equal(atTimeout.pairings.length, 1);
        const aiPairing = atTimeout.pairings[0];
        strict_1.default.equal(aiPairing.opponentType, "AI_FALLBACK");
        strict_1.default.equal(aiPairing.isAiOpponent, true);
        strict_1.default.equal(aiPairing.player2, null);
        const rooms = new index_1.DuelRoomManager({
            readyCheckTimeoutMs: 15_000,
            countdownSec: 5,
            matchDurationSec: 180,
        });
        const room = rooms.createRoom(aiPairing, t0 + 25_000);
        strict_1.default.equal(room.isAiOpponent, true);
        strict_1.default.equal(room.enforceAiStandoff, true);
        strict_1.default.equal(room.aiMinSeparationDistance, 72);
        strict_1.default.equal(room.participants[1].isAi, true);
        strict_1.default.equal(room.participants[1].uid, null);
    });
    // Test 8: Ready-check behavior
    (0, node_test_1.it)("8. refuses to start countdown until all required participants are ready", () => {
        const rooms = new index_1.DuelRoomManager({
            readyCheckTimeoutMs: 15_000,
            countdownSec: 5,
            matchDurationSec: 180,
        });
        const room = rooms.createRoom({
            matchId: "m-ready-test",
            opponentType: "HUMAN",
            isAiOpponent: false,
            player1: { uid: "u1", displayName: "P1", loadout: { helicopterClass: "SCOUT", empire: "DRAGON", balanceMode: "STANDARDIZED" }, enqueuedAtMs: 0 },
            player2: { uid: "u2", displayName: "P2", loadout: { helicopterClass: "SCOUT", empire: "HUMAN", balanceMode: "STANDARDIZED" }, enqueuedAtMs: 0 },
            createdAtMs: 0,
        }, 1000);
        const r1 = rooms.setReady(room.matchId, "u1", true, 1200);
        strict_1.default.equal(r1.ok, true);
        strict_1.default.equal(r1.allReady, false);
        strict_1.default.equal(r1.transitionedToCountdown, false);
        strict_1.default.equal(room.status, "WAITING");
        // Non-participant cannot mark ready
        const intruder = rooms.setReady(room.matchId, "u-intruder", true, 1300);
        strict_1.default.equal(intruder.ok, false);
        strict_1.default.equal(intruder.code, "NOT_MATCH_PARTICIPANT");
        // Second real player readies up -> transitions to COUNTDOWN
        const r2 = rooms.setReady(room.matchId, "u2", true, 1400);
        strict_1.default.equal(r2.ok, true);
        strict_1.default.equal(r2.allReady, true);
        strict_1.default.equal(r2.transitionedToCountdown, true);
        strict_1.default.equal(room.status, "COUNTDOWN");
        // Tick after 5s transitions to ACTIVE
        const tickActive = rooms.tickRooms(1400 + 5000);
        strict_1.default.equal(tickActive.startedRooms.length, 1);
        strict_1.default.equal(room.status, "ACTIVE");
    });
    // Test 9: Unauthorized message rejection
    (0, node_test_1.it)("9. rejects matchmaking and gameplay messages before authentication", async () => {
        const verifier = new StubTokenVerifier();
        const server = await (0, index_1.startServer)({
            config: createTestConfig(),
            authVerifier: verifier,
            logger: silentLogger,
        });
        const client = new TestWsClient(`ws://127.0.0.1:${server.port}/ws`);
        try {
            await client.open();
            client.sendJson({
                protocolVersion: index_1.PROTOCOL_VERSION,
                type: "QUEUE_JOIN",
                messageId: nextMsgId(),
                loadout: { helicopterClass: "SCOUT", empire: "DRAGON", balanceMode: "STANDARDIZED" },
            });
            const err = await client.waitFor((m) => m.type === "ERROR");
            strict_1.default.equal(err.type, "ERROR");
            strict_1.default.equal(err.code, "UNAUTHORIZED");
        }
        finally {
            await client.close();
            await server.shutdown();
        }
    });
    // Test 10: Invalid input rejection (oversized, spoofed identity, spoofed HP/damage, out-of-range axes)
    (0, node_test_1.it)("10. rejects malformed, oversized, spoofed, and out-of-range client inputs", () => {
        const oversized = (0, index_1.validateIncomingRawMessage)("x".repeat(5000), 4096);
        strict_1.default.equal(oversized.ok, false);
        strict_1.default.equal(oversized.code, "MESSAGE_TOO_LARGE");
        const spoofedAuth = (0, index_1.validateIncomingRawMessage)(JSON.stringify({
            protocolVersion: 1,
            type: "AUTH",
            messageId: "m1",
            idToken: "valid-shaped-token",
            uid: "admin-spoof",
        }), 4096);
        strict_1.default.equal(spoofedAuth.ok, false);
        strict_1.default.equal(spoofedAuth.code, "INVALID_PAYLOAD");
        const spoofedHpInput = (0, index_1.validateIncomingRawMessage)(JSON.stringify({
            protocolVersion: 1,
            type: "PLAYER_INPUT",
            messageId: "m2",
            matchId: "m-1",
            sequence: 1,
            input: {
                moveX: 0.5,
                moveY: -0.5,
                firePrimary: true,
                fireRocket: false,
                fireMissile: false,
                deployFlare: false,
                clientTick: 10,
                damage: 99999,
            },
        }), 4096);
        strict_1.default.equal(spoofedHpInput.ok, false);
        strict_1.default.equal(spoofedHpInput.code, "INVALID_PAYLOAD");
        const outOfRangeAxis = (0, index_1.validateIncomingRawMessage)(JSON.stringify({
            protocolVersion: 1,
            type: "PLAYER_INPUT",
            messageId: "m3",
            matchId: "m-1",
            sequence: 1,
            input: {
                moveX: 4.5,
                moveY: 0,
                firePrimary: false,
                fireRocket: false,
                fireMissile: false,
                deployFlare: false,
                clientTick: 11,
            },
        }), 4096);
        strict_1.default.equal(outOfRangeAxis.ok, false);
        strict_1.default.equal(outOfRangeAxis.code, "INVALID_PAYLOAD");
        const unknownType = (0, index_1.validateIncomingRawMessage)(JSON.stringify({ protocolVersion: 1, type: "FORCE_WIN", messageId: "m4" }), 4096);
        strict_1.default.equal(unknownType.ok, false);
        strict_1.default.equal(unknownType.code, "UNKNOWN_MESSAGE_TYPE");
    });
    // Test 11: Rate limiting
    (0, node_test_1.it)("11. enforces per-connection sliding-window rate limits", () => {
        const limiter = new index_1.RateLimiter({
            maxMessagesPerSec: 3,
            maxInputsPerSec: 2,
            maxAuthAttemptsPerMin: 2,
            maxQueueOpsPerMin: 2,
        });
        strict_1.default.equal(limiter.allow("c1", "message", 1000), true);
        strict_1.default.equal(limiter.allow("c1", "message", 1100), true);
        strict_1.default.equal(limiter.allow("c1", "message", 1200), true);
        strict_1.default.equal(limiter.allow("c1", "message", 1300), false);
        // Window resets after 1000ms
        strict_1.default.equal(limiter.allow("c1", "message", 2001), true);
        // Separate connection unaffected
        strict_1.default.equal(limiter.allow("c2", "message", 1300), true);
    });
    // Test 12: Reconnection ownership (same UID resumes; another UID rejected!)
    (0, node_test_1.it)("12. preserves match ownership across reconnects and blocks hijacking by another UID", async () => {
        const verifier = new StubTokenVerifier();
        verifier.allow("tok-owner-1", "uid-owner-1", "OwnerOne");
        verifier.allow("tok-owner-2", "uid-owner-2", "OwnerTwo");
        verifier.allow("tok-hijack", "uid-hijack", "Hijacker");
        const server = await (0, index_1.startServer)({
            config: createTestConfig({ reconnectGraceMs: 20_000 }),
            authVerifier: verifier,
            logger: silentLogger,
            maintenanceIntervalMs: 100,
        });
        const p1 = new TestWsClient(`ws://127.0.0.1:${server.port}/ws`);
        const p2 = new TestWsClient(`ws://127.0.0.1:${server.port}/ws`);
        const hijack = new TestWsClient(`ws://127.0.0.1:${server.port}/ws`);
        let p1Reconn = null;
        try {
            await Promise.all([p1.open(), p2.open(), hijack.open()]);
            p1.sendJson({ protocolVersion: 1, type: "AUTH", messageId: nextMsgId(), idToken: "tok-owner-1" });
            p2.sendJson({ protocolVersion: 1, type: "AUTH", messageId: nextMsgId(), idToken: "tok-owner-2" });
            await Promise.all([
                p1.waitFor((m) => m.type === "AUTH_SUCCESS"),
                p2.waitFor((m) => m.type === "AUTH_SUCCESS"),
            ]);
            p1.sendJson({
                protocolVersion: 1,
                type: "QUEUE_JOIN",
                messageId: nextMsgId(),
                loadout: { helicopterClass: "SCOUT", empire: "DRAGON", balanceMode: "STANDARDIZED" },
            });
            p2.sendJson({
                protocolVersion: 1,
                type: "QUEUE_JOIN",
                messageId: nextMsgId(),
                loadout: { helicopterClass: "STEALTH", empire: "HUMAN", balanceMode: "STANDARDIZED" },
            });
            const mf = await p1.waitFor((m) => m.type === "MATCH_FOUND");
            strict_1.default.equal(mf.type, "MATCH_FOUND");
            const matchId = mf.matchId;
            // Drop P1 socket -> P2 receives OPPONENT_DISCONNECTED
            await p1.close();
            const discMsg = await p2.waitFor((m) => m.type === "OPPONENT_DISCONNECTED");
            strict_1.default.equal(discMsg.type, "OPPONENT_DISCONNECTED");
            strict_1.default.equal(discMsg.matchId, matchId);
            // Different UID attempts to reconnect into P1's match -> rejected!
            hijack.sendJson({
                protocolVersion: 1,
                type: "AUTH",
                messageId: nextMsgId(),
                idToken: "tok-hijack",
                reconnectMatchId: matchId,
            });
            const hijackErr = await hijack.waitFor((m) => m.type === "ERROR");
            strict_1.default.equal(hijackErr.type, "ERROR");
            strict_1.default.equal(hijackErr.code, "NOT_MATCH_PARTICIPANT");
            // Original UID reconnects -> succeeds and P2 receives OPPONENT_RECONNECTED
            p1Reconn = new TestWsClient(`ws://127.0.0.1:${server.port}/ws`);
            await p1Reconn.open();
            p1Reconn.sendJson({
                protocolVersion: 1,
                type: "AUTH",
                messageId: nextMsgId(),
                idToken: "tok-owner-1",
                reconnectMatchId: matchId,
            });
            const [authRes, oppReconn] = await Promise.all([
                p1Reconn.waitFor((m) => m.type === "AUTH_SUCCESS"),
                p2.waitFor((m) => m.type === "OPPONENT_RECONNECTED"),
            ]);
            strict_1.default.equal(authRes.type, "AUTH_SUCCESS");
            strict_1.default.equal(authRes.reconnectedMatchId, matchId);
            strict_1.default.equal(oppReconn.type, "OPPONENT_RECONNECTED");
            strict_1.default.equal(oppReconn.matchId, matchId);
        }
        finally {
            await Promise.all([p1.close(), p2.close(), hijack.close(), p1Reconn?.close()]);
            await server.shutdown();
        }
    });
    // Test 13: Reconnection grace-period expiration
    (0, node_test_1.it)("13. expires reconnection grace window cleanly and rejects late reconnects", () => {
        const manager = new index_1.ReconnectManager(20_000);
        const t0 = 50_000;
        const entry = manager.markDisconnected("m-grace", "uid-dropped", t0);
        strict_1.default.equal(entry.expiresAtMs, t0 + 20_000);
        // Reminder fires during window
        const mid = manager.processExpirations(t0 + 6_000);
        strict_1.default.equal(mid.expired.length, 0);
        strict_1.default.equal(mid.reminders.length, 1);
        // Expiry triggers at 20s
        const after = manager.processExpirations(t0 + 20_000);
        strict_1.default.equal(after.expired.length, 1);
        strict_1.default.equal(after.expired[0].matchId, "m-grace");
        strict_1.default.equal(after.expired[0].uid, "uid-dropped");
        // Late reconnect fails
        const late = manager.completeReconnect("m-grace", "uid-dropped", t0 + 21_000);
        strict_1.default.equal(late.ok, false);
    });
    // Test 14: Health & readiness endpoints
    (0, node_test_1.it)("14. serves HTTP /health and /ready with runtime and memory telemetry", async () => {
        const verifier = new StubTokenVerifier();
        const server = await (0, index_1.startServer)({
            config: createTestConfig(),
            authVerifier: verifier,
            logger: silentLogger,
        });
        try {
            const healthRes = await fetch(`http://127.0.0.1:${server.port}/health`);
            strict_1.default.equal(healthRes.status, 200);
            const healthJson = (await healthRes.json());
            strict_1.default.equal(healthJson.status, "ok");
            strict_1.default.equal(healthJson.authConfigured, true);
            strict_1.default.ok(typeof healthJson.memoryMb === "object" && healthJson.memoryMb !== null);
            const readyRes = await fetch(`http://127.0.0.1:${server.port}/ready`);
            strict_1.default.equal(readyRes.status, 200);
            const readyJson = (await readyRes.json());
            strict_1.default.equal(readyJson.ready, true);
            const notFoundRes = await fetch(`http://127.0.0.1:${server.port}/unknown`);
            strict_1.default.equal(notFoundRes.status, 404);
        }
        finally {
            await server.shutdown();
        }
    });
    // Test 15: Graceful shutdown
    (0, node_test_1.it)("15. notifies connected clients and shuts down cleanly without hanging", async () => {
        const verifier = new StubTokenVerifier();
        verifier.allow("tok-sd", "uid-sd", "ShutDownPilot");
        const server = await (0, index_1.startServer)({
            config: createTestConfig(),
            authVerifier: verifier,
            logger: silentLogger,
        });
        const client = new TestWsClient(`ws://127.0.0.1:${server.port}/ws`);
        await client.open();
        client.sendJson({ protocolVersion: 1, type: "AUTH", messageId: nextMsgId(), idToken: "tok-sd" });
        await client.waitFor((m) => m.type === "AUTH_SUCCESS");
        const closeCodePromise = new Promise((resolve) => {
            client.ws.once("close", (code) => resolve(code));
        });
        await server.shutdown();
        const shutdownErr = await client.waitFor((m) => m.type === "ERROR");
        strict_1.default.equal(shutdownErr.type, "ERROR");
        strict_1.default.equal(shutdownErr.code, "SERVER_SHUTTING_DOWN");
        const closeCode = await closeCodePromise;
        strict_1.default.equal(closeCode, 1001);
    });
});
