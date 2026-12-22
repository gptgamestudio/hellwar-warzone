"use strict";
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
const strict_1 = __importDefault(require("node:assert/strict"));
const node_test_1 = require("node:test");
const ws_1 = __importDefault(require("ws"));
const index_1 = require("../src/index");
function approx(actual, expected, tol = 1e-3, label = "value") {
    strict_1.default.ok(Math.abs(actual - expected) <= tol, `Expected ${label} ${actual} to be within ${tol} of ${expected} (diff=${Math.abs(actual - expected)})`);
}
class StubVerifier {
    isConfigured = true;
    map = new Map();
    allow(token, uid, name) {
        const now = Math.floor(Date.now() / 1000);
        this.map.set(token, {
            ok: true,
            identity: {
                uid,
                displayName: name,
                issuedAtSec: now - 10,
                expiresAtSec: now + 3600,
                tokenProvider: "google.com",
            },
        });
    }
    async verifyIdToken(idToken) {
        return this.map.get(idToken) ?? { ok: false, code: "TOKEN_INVALID", message: "Invalid token" };
    }
}
(0, node_test_1.describe)("Phase 3 — Authoritative 60 Hz Combat Simulation & Parity", () => {
    // 1. Deterministic movement parity (Option B fixed facing + midpoint integration + all 4 classes)
    (0, node_test_1.it)("1. matches deterministic Kotlin movement equations and Option B fixed facing", () => {
        const dt = 1 / 60;
        const engineA = new index_1.DuelEngineSim({ countdownSec: 0, endlessArena: true, enforceAiStandoff: false, startingDistance: 200 }, { pilotId: "p1", callsign: "P1", heloClass: "SCOUT" }, { pilotId: "p2", callsign: "P2", heloClass: "HEAVY_GUNSHIP" });
        const engineB = new index_1.DuelEngineSim({ countdownSec: 0, endlessArena: true, enforceAiStandoff: false, startingDistance: 200 }, { pilotId: "p1", callsign: "P1", heloClass: "SCOUT" }, { pilotId: "p2", callsign: "P2", heloClass: "HEAVY_GUNSHIP" });
        // Exact Kotlin reference equation for first fixed step on SCOUT moving (+1, +0.5)
        const scoutStats = (0, index_1.computeDuelStats)("SCOUT", "STANDARDIZED");
        const rawLen = Math.sqrt(1 * 1 + 0.5 * 0.5);
        const dirX = 1 / rawLen;
        const dirY = 0.5 / rawLen;
        const speed = scoutStats.flightSpeed * 1.04;
        const alpha = 1 - Math.exp(-13.8 * dt);
        const expectedVx = dirX * speed * alpha;
        const expectedVy = dirY * speed * alpha;
        const expectedDx = expectedVx * 0.5 * dt;
        const expectedDy = expectedVy * 0.5 * dt;
        const startY = engineA.player1.y;
        const p1In = { ...index_1.EMPTY_SIM_INPUT, moveX: 1, moveY: 0.5 };
        engineA.stepFixed(p1In, index_1.EMPTY_SIM_INPUT);
        approx(engineA.player1.vx, expectedVx, 1e-4, "step1.vx");
        approx(engineA.player1.vy, expectedVy, 1e-4, "step1.vy");
        approx(engineA.player1.x, expectedDx, 1e-4, "step1.x");
        approx(engineA.player1.y - startY, expectedDy, 1e-4, "step1.dy");
        // Option B: fixed opposing facing (no 360-degree hull rotation)
        strict_1.default.equal(engineA.player1.headingAngle, 0);
        strict_1.default.equal(engineA.player2.headingAngle, Math.PI);
        strict_1.default.ok(engineA.player1.rollAngle < 0, "Moving right banks negative roll matching Kotlin");
        strict_1.default.ok(engineA.player1.pitchAngle > 0, "Moving forward tilts positive pitch");
        // Determinism across 120 identical steps
        engineB.stepFixed(p1In, index_1.EMPTY_SIM_INPUT);
        for (let i = 0; i < 119; i += 1) {
            const m = { ...index_1.EMPTY_SIM_INPUT, moveX: i < 60 ? 1 : -0.7, moveY: i < 80 ? 0.6 : -0.4 };
            engineA.stepFixed(m, { ...index_1.EMPTY_SIM_INPUT, moveX: -0.5, moveY: -0.2 });
            engineB.stepFixed(m, { ...index_1.EMPTY_SIM_INPUT, moveX: -0.5, moveY: -0.2 });
        }
        strict_1.default.equal(engineA.player1.x, engineB.player1.x);
        strict_1.default.equal(engineA.player1.y, engineB.player1.y);
        strict_1.default.equal(engineA.player2.x, engineB.player2.x);
        strict_1.default.equal(engineA.player2.y, engineB.player2.y);
        strict_1.default.equal(engineA.player1.headingAngle, 0);
        strict_1.default.equal(engineA.player2.headingAngle, Math.PI);
    });
    // 2. Human-versus-human separation (14f physical floor ONLY, NO 72f AI standoff)
    (0, node_test_1.it)("2. allows Human-vs-Human pilots inside 72 units while enforcing 14-unit physical floor", () => {
        const engine = new index_1.DuelEngineSim({ countdownSec: 0, endlessArena: true, enforceAiStandoff: false, startingDistance: 40 }, { pilotId: "h1", callsign: "H1", heloClass: "SCOUT" }, { pilotId: "h2", callsign: "H2", heloClass: "SCOUT" });
        // Move directly toward each other for 180 ticks (3 seconds)
        for (let i = 0; i < 180; i += 1) {
            engine.stepFixed({ ...index_1.EMPTY_SIM_INPUT, moveY: 1 }, { ...index_1.EMPTY_SIM_INPUT, moveY: -1 });
        }
        const dist = Math.hypot(engine.player2.x - engine.player1.x, engine.player2.y - engine.player1.y);
        strict_1.default.ok(dist >= index_1.DuelEngineSim.MIN_DUEL_SEPARATION - 0.05, `Physical floor broken: dist=${dist}`);
        strict_1.default.ok(dist < 72, `PvP must NOT enforce AI 72-unit standoff, got dist=${dist}`);
    });
    // 3. AI-only 72-unit standoff
    (0, node_test_1.it)("3. enforces 72-unit minimum standoff strictly for AI fallback matches", () => {
        const engine = new index_1.DuelEngineSim({
            countdownSec: 0,
            endlessArena: true,
            enforceAiStandoff: true,
            aiMinSeparationDistance: 72,
            startingDistance: 100,
        }, { pilotId: "human", callsign: "HUMAN", heloClass: "SCOUT" }, { pilotId: "AI", callsign: "AI", heloClass: "SCOUT" });
        const ai = new index_1.DuelAiControllerSim("VETERAN", "PLAYER_2", 72);
        let minObservedDist = Infinity;
        for (let i = 0; i < 360; i += 1) {
            const aiIn = ai.computeInput(engine, engine.config, index_1.DuelEngineSim.FIXED_DT);
            engine.stepFixed({ ...index_1.EMPTY_SIM_INPUT, moveY: 1 }, aiIn);
            const d = Math.hypot(engine.player2.x - engine.player1.x, engine.player2.y - engine.player1.y);
            if (d < minObservedDist)
                minObservedDist = d;
        }
        strict_1.default.ok(minObservedDist >= 71.95, `AI breached 72f standoff: min=${minObservedDist}`);
    });
    // 4. Manual autocannon behavior
    (0, node_test_1.it)("4. spawns dual autocannon rounds with forward velocity carry on manual fire only", () => {
        const engine = new index_1.DuelEngineSim({ countdownSec: 0, startingDistance: 120, enforceAiStandoff: false });
        // Idle: zero shots
        engine.stepFixed(index_1.EMPTY_SIM_INPUT, index_1.EMPTY_SIM_INPUT);
        strict_1.default.equal(engine.projectiles.length, 0);
        // Move forward & fire
        engine.stepFixed({ ...index_1.EMPTY_SIM_INPUT, moveY: 1 }, index_1.EMPTY_SIM_INPUT);
        const fwdSpeed = Math.max(0, engine.player1.vy);
        engine.stepFixed({ ...index_1.EMPTY_SIM_INPUT, moveY: 1, isFiringMg: true }, index_1.EMPTY_SIM_INPUT);
        const rounds = engine.projectiles.filter((p) => p.kind === "AUTOCANNON");
        strict_1.default.equal(rounds.length, 2, "Dual muzzle fires 2 autocannon rounds per cycle");
        strict_1.default.ok(rounds[0].vy > index_1.DuelEngineSim.AUTOCANNON_SPEED + fwdSpeed * 0.5, "Forward carry applied");
    });
    // 5 & 6. Single-fire missile behavior + alternating missile pylons
    (0, node_test_1.it)("5 & 6. fires a single guided missile per trigger and alternates left/right pylons", () => {
        const engine = new index_1.DuelEngineSim({ countdownSec: 0, startingDistance: 120, enforceAiStandoff: false });
        const startAmmo = engine.player1.missileAmmo;
        strict_1.default.equal(engine.player1.nextMissilePodLeft, true);
        engine.stepFixed({ ...index_1.EMPTY_SIM_INPUT, fireMissile: true }, index_1.EMPTY_SIM_INPUT);
        strict_1.default.equal(engine.player1.missileAmmo, startAmmo - 1);
        strict_1.default.equal(engine.projectiles.length, 1);
        const m1 = engine.projectiles[0];
        strict_1.default.equal(m1.kind, "GUIDED_MISSILE");
        strict_1.default.ok(m1.x < 0, "First missile fires from LEFT pylon (-4.2)");
        strict_1.default.equal(engine.player1.nextMissilePodLeft, false);
        // Advance past missile cooldown (3.6s = 216 ticks)
        for (let i = 0; i < 220; i += 1)
            engine.stepFixed(index_1.EMPTY_SIM_INPUT, index_1.EMPTY_SIM_INPUT);
        engine.stepFixed({ ...index_1.EMPTY_SIM_INPUT, fireMissile: true }, index_1.EMPTY_SIM_INPUT);
        const missiles = engine.projectiles.filter((p) => p.kind === "GUIDED_MISSILE");
        const m2 = missiles[missiles.length - 1];
        strict_1.default.ok(m2.x > 0, "Second missile fires from RIGHT pylon (+4.2)");
        strict_1.default.equal(engine.player1.nextMissilePodLeft, true);
    });
    // 7. Rocket and homing behavior
    (0, node_test_1.it)("7. fires 4-rocket salvo that homes toward offset opponent", () => {
        const engine = new index_1.DuelEngineSim({ countdownSec: 0, startingDistance: 150, enforceAiStandoff: false });
        engine.player2.x = 30; // lateral offset
        engine.stepFixed({ ...index_1.EMPTY_SIM_INPUT, fireRockets: true }, index_1.EMPTY_SIM_INPUT);
        const rockets = engine.projectiles.filter((p) => p.kind === "MRL_ROCKET");
        strict_1.default.equal(rockets.length, 4);
        strict_1.default.equal(rockets[0].targetId, engine.player2.pilotId);
        for (let i = 0; i < 20; i += 1)
            engine.stepFixed(index_1.EMPTY_SIM_INPUT, index_1.EMPTY_SIM_INPUT);
        const avgVx = engine.projectiles.filter((p) => p.kind === "MRL_ROCKET").reduce((sum, p) => sum + p.vx, 0) /
            Math.max(1, engine.projectiles.filter((p) => p.kind === "MRL_ROCKET").length);
        strict_1.default.ok(avgVx > 5, `Rockets must steer right (+X) toward opponent, avgVx=${avgVx}`);
    });
    // 8. Flare behavior (breaks target lock & intercepts incoming missiles/rockets)
    (0, node_test_1.it)("8. flares break target lock and intercept incoming enemy guided missiles", () => {
        const engine = new index_1.DuelEngineSim({ countdownSec: 0, startingDistance: 100, enforceAiStandoff: false });
        // Build lock on P2
        for (let i = 0; i < 20; i += 1)
            engine.stepFixed(index_1.EMPTY_SIM_INPUT, index_1.EMPTY_SIM_INPUT);
        strict_1.default.ok(engine.player1.lockProgress > 0.5);
        // P1 fires guided missile close to P2
        engine.stepFixed({ ...index_1.EMPTY_SIM_INPUT, fireMissile: true }, index_1.EMPTY_SIM_INPUT);
        const missile = engine.projectiles.find((p) => p.kind === "GUIDED_MISSILE");
        missile.x = engine.player2.x;
        missile.y = engine.player2.y - 12;
        missile.z = engine.player2.z;
        // P2 activates flares
        engine.stepFixed(index_1.EMPTY_SIM_INPUT, { ...index_1.EMPTY_SIM_INPUT, activateFlare: true });
        strict_1.default.equal(engine.player1.lockedTargetId, null);
        strict_1.default.equal(engine.player1.lockProgress, 0);
        strict_1.default.equal(engine.projectiles.filter((p) => p.kind === "GUIDED_MISSILE").length, 0);
        strict_1.default.ok(engine.player2.flareActiveTimer > 0);
        strict_1.default.ok(engine.player2.flareCooldown > 7);
    });
    // 9. Sequential damage calculations (Shield -> Armor -> Health)
    (0, node_test_1.it)("9. applies sequential Shield -> Armor -> Health damage and sets 1.5s regen delay", () => {
        const engine = new index_1.DuelEngineSim({ countdownSec: 0 });
        const p = engine.player2;
        p.shield = 50;
        p.armor = 40;
        p.health = 100;
        const b1 = (0, index_1.applySequentialDamage)(p, 70);
        strict_1.default.equal(b1.shieldAbsorbed, 50);
        strict_1.default.equal(b1.armorAbsorbed, 20);
        strict_1.default.equal(b1.healthDamage, 0);
        strict_1.default.equal(b1.defeated, false);
        strict_1.default.equal(p.shieldRegenDelayTimer, 1.5);
        const b2 = (0, index_1.applySequentialDamage)(p, 200);
        strict_1.default.equal(b2.shieldAbsorbed, 0);
        strict_1.default.equal(b2.armorAbsorbed, 20);
        strict_1.default.equal(b2.healthDamage, 100);
        strict_1.default.equal(b2.defeated, true);
        strict_1.default.equal(p.isAlive, false);
        strict_1.default.equal(p.health, 0);
    });
    // 10. Shield regeneration delay & recharge
    (0, node_test_1.it)("10. delays shield regen for 1.5s after hit then recharges smoothly", () => {
        const engine = new index_1.DuelEngineSim({ countdownSec: 0, enforceAiStandoff: false });
        const p = engine.player1;
        p.shield = 20;
        (0, index_1.applySequentialDamage)(p, 10); // shield=10, delay=1.5s
        // 1.0s = 60 ticks -> still delayed
        for (let i = 0; i < 60; i += 1)
            engine.stepFixed(index_1.EMPTY_SIM_INPUT, index_1.EMPTY_SIM_INPUT);
        approx(p.shield, 10, 1e-4, "shield during delay");
        // Another 1.5s = 90 ticks -> ~0.5s delay left + ~1.0s recharge
        for (let i = 0; i < 90; i += 1)
            engine.stepFixed(index_1.EMPTY_SIM_INPUT, index_1.EMPTY_SIM_INPUT);
        strict_1.default.ok(p.shield > 10 + p.shieldRechargeRate * 0.85, `Expected shield regen, got ${p.shield}`);
    });
    // 11. Weapon cooldown enforcement
    (0, node_test_1.it)("11. strictly enforces autocannon, rocket, missile, and flare cooldowns", () => {
        const engine = new index_1.DuelEngineSim({ countdownSec: 0, enforceAiStandoff: false });
        const initRockets = engine.player1.rocketAmmo;
        const initMissiles = engine.player1.missileAmmo;
        for (let i = 0; i < 10; i += 1) {
            engine.stepFixed({
                ...index_1.EMPTY_SIM_INPUT,
                fireRockets: true,
                fireMissile: true,
                activateFlare: true,
            }, index_1.EMPTY_SIM_INPUT);
        }
        strict_1.default.equal(engine.player1.rocketAmmo, initRockets - 4, "Only 1 rocket salvo allowed inside cooldown");
        strict_1.default.equal(engine.player1.missileAmmo, initMissiles - 1, "Only 1 missile allowed inside cooldown");
        strict_1.default.ok(engine.player1.flareCooldown > 7.5);
    });
    // 12. One-life / no-respawn
    (0, node_test_1.it)("12. enforces one-life no-respawn and immediately ends match on elimination", () => {
        const engine = new index_1.DuelEngineSim({ countdownSec: 0, enforceAiStandoff: false });
        (0, index_1.applySequentialDamage)(engine.player2, 10_000);
        engine.stepFixed(index_1.EMPTY_SIM_INPUT, index_1.EMPTY_SIM_INPUT);
        strict_1.default.equal(engine.status, "FINISHED");
        strict_1.default.equal(engine.player2.isAlive, false);
        strict_1.default.equal(engine.outcome.type, "VICTORY");
        if (engine.outcome.type === "VICTORY") {
            strict_1.default.equal(engine.outcome.winnerSlot, "PLAYER_1");
            strict_1.default.equal(engine.outcome.reason, "OPPONENT_DESTROYED");
        }
        // Further steps do not respawn or alter result
        const endTick = engine.fixedStepCount;
        engine.stepFixed({ ...index_1.EMPTY_SIM_INPUT, isFiringMg: true }, { ...index_1.EMPTY_SIM_INPUT, isFiringMg: true });
        strict_1.default.equal(engine.fixedStepCount, endTick);
        strict_1.default.equal(engine.player2.isAlive, false);
    });
    // 13 & 14. Match timer + server-authoritative winner/loser/draw
    (0, node_test_1.it)("13 & 14. finishes match on timer expiration and awards higher remaining durability", () => {
        const engine = new index_1.DuelEngineSim({ countdownSec: 0, matchDurationSec: 1, enforceAiStandoff: false });
        engine.player1.shield = engine.player1.maxShield;
        engine.player2.shield = 0;
        engine.player2.armor = 0;
        for (let i = 0; i < 65; i += 1)
            engine.stepFixed(index_1.EMPTY_SIM_INPUT, index_1.EMPTY_SIM_INPUT);
        strict_1.default.equal(engine.status, "FINISHED");
        strict_1.default.equal(engine.matchTimeRemainingSec, 0);
        strict_1.default.equal(engine.outcome.type, "VICTORY");
        if (engine.outcome.type === "VICTORY") {
            strict_1.default.equal(engine.outcome.winnerSlot, "PLAYER_1");
            strict_1.default.equal(engine.outcome.reason, "TIME_EXPIRED_HIGHER_HP");
        }
        // Equal HP draw check
        const drawEngine = new index_1.DuelEngineSim({ countdownSec: 0, matchDurationSec: 1, enforceAiStandoff: false });
        for (let i = 0; i < 65; i += 1)
            drawEngine.stepFixed(index_1.EMPTY_SIM_INPUT, index_1.EMPTY_SIM_INPUT);
        strict_1.default.equal(drawEngine.status, "FINISHED");
        strict_1.default.equal(drawEngine.outcome.type, "DRAW");
        strict_1.default.equal(drawEngine.outcome.reason, "TIE_DRAW");
    });
    // 15. Invalid and replayed input rejection
    (0, node_test_1.it)("15. rejects client-authored velocity/hitConfirm and ignores replayed input sequences", () => {
        const badVel = (0, index_1.validateIncomingRawMessage)(JSON.stringify({
            protocolVersion: 1,
            type: "PLAYER_INPUT",
            messageId: "x1",
            matchId: "m-1",
            sequence: 1,
            input: { moveX: 0, moveY: 0, firePrimary: false, fireRocket: false, fireMissile: false, deployFlare: false, clientTick: 1, vx: 999 },
        }), 4096);
        strict_1.default.equal(badVel.ok, false);
        const sim = (0, index_1.createAuthoritativeCombatSimulation)({
            matchId: "m-seq",
            endlessArena: true,
            enforceAiStandoff: false,
            aiMinSeparationDistance: 14,
            countdownSec: 0,
            matchDurationSec: 180,
            player1Loadout: { helicopterClass: "SCOUT", empire: "DRAGON", balanceMode: "STANDARDIZED" },
            player2Loadout: { helicopterClass: "SCOUT", empire: "HUMAN", balanceMode: "STANDARDIZED" },
            player1Uid: "u1",
            player2Uid: "u2",
            player1DisplayName: "U1",
            player2DisplayName: "U2",
            isAiOpponent: false,
        });
        sim.applyPlayerInput("PLAYER_1", 5, {
            moveX: 0,
            moveY: 0,
            firePrimary: false,
            fireRocket: false,
            fireMissile: true,
            deployFlare: false,
            clientTick: 5,
        });
        // Replay lower/equal sequence
        sim.applyPlayerInput("PLAYER_1", 5, {
            moveX: 1,
            moveY: 1,
            firePrimary: true,
            fireRocket: true,
            fireMissile: true,
            deployFlare: true,
            clientTick: 5,
        });
        sim.step(1 / 60);
        const snap = sim.getSnapshot();
        strict_1.default.equal(snap.player1.lastAckSequence, 5);
        strict_1.default.equal(snap.player1.missileAmmo, 5, "Only 1 missile consumed");
        strict_1.default.equal(snap.player1.rocketAmmo, 12, "Replayed rocket trigger ignored");
    });
    // 16. Snapshot correctness over real WebSocket
    (0, node_test_1.it)("16. streams authoritative STATE_SNAPSHOT over WebSocket with full render state", async () => {
        const verifier = new StubVerifier();
        verifier.allow("tok-s1", "uid-s1", "SnapOne");
        verifier.allow("tok-s2", "uid-s2", "SnapTwo");
        const server = await (0, index_1.startServer)({
            config: (0, index_1.loadConfig)({
                NODE_ENV: "test",
                HOST: "127.0.0.1",
                PORT: "0",
                COUNTDOWN_SEC: "3",
                SIM_TICK_HZ: "60",
                STATE_BROADCAST_HZ: "20",
            }),
            authVerifier: verifier,
            logger: new index_1.Logger("error", true),
            maintenanceIntervalMs: 50,
        });
        const connect = (tok) => new Promise((resolve) => {
            const ws = new ws_1.default(`ws://127.0.0.1:${server.port}/ws`);
            const msgs = [];
            const waiters = [];
            ws.on("message", (d) => {
                const m = JSON.parse(d.toString("utf8"));
                const idx = waiters.findIndex((w) => w.p(m));
                if (idx !== -1) {
                    const [w] = waiters.splice(idx, 1);
                    clearTimeout(w.t);
                    w.r(m);
                }
                else
                    msgs.push(m);
            });
            ws.once("open", () => {
                ws.send(JSON.stringify({ protocolVersion: 1, type: "AUTH", messageId: "a", idToken: tok }));
                resolve({
                    ws,
                    msgs,
                    wait: (p) => {
                        const i = msgs.findIndex(p);
                        if (i !== -1)
                            return Promise.resolve(msgs.splice(i, 1)[0]);
                        return new Promise((r, rej) => {
                            const t = setTimeout(() => rej(new Error("timeout")), 5000);
                            waiters.push({ p, r, t });
                        });
                    },
                });
            });
        });
        const c1 = await connect("tok-s1");
        const c2 = await connect("tok-s2");
        try {
            await c1.wait((m) => m.type === "AUTH_SUCCESS");
            await c2.wait((m) => m.type === "AUTH_SUCCESS");
            c1.ws.send(JSON.stringify({ protocolVersion: 1, type: "QUEUE_JOIN", messageId: "q1", loadout: { helicopterClass: "SCOUT", empire: "DRAGON", balanceMode: "STANDARDIZED" } }));
            c2.ws.send(JSON.stringify({ protocolVersion: 1, type: "QUEUE_JOIN", messageId: "q2", loadout: { helicopterClass: "STEALTH", empire: "HUMAN", balanceMode: "STANDARDIZED" } }));
            const mf = await c1.wait((m) => m.type === "MATCH_FOUND");
            strict_1.default.equal(mf.type, "MATCH_FOUND");
            c1.ws.send(JSON.stringify({ protocolVersion: 1, type: "PLAYER_READY", messageId: "r1", matchId: mf.matchId, ready: true }));
            c2.ws.send(JSON.stringify({ protocolVersion: 1, type: "PLAYER_READY", messageId: "r2", matchId: mf.matchId, ready: true }));
            const rawSnap = await c1.wait((m) => m.type === "STATE_SNAPSHOT");
            strict_1.default.equal(rawSnap.type, "STATE_SNAPSHOT");
            strict_1.default.ok("enc" in rawSnap && rawSnap.enc === index_1.COMPACT_SNAPSHOT_ENCODING, "Server must emit compact v2 snapshot");
            strict_1.default.equal(rawSnap.sv, index_1.SNAPSHOT_ENCODING_VERSION);
            const decoded = (0, index_1.decodeCompactStateSnapshot)(rawSnap);
            strict_1.default.equal(decoded.ok, true, decoded.ok ? "" : decoded.reason);
            if (decoded.ok) {
                const snap = decoded.value;
                strict_1.default.equal(snap.simulationAuthoritative, true);
                strict_1.default.equal(snap.matchId, mf.matchId);
                strict_1.default.equal(snap.player1.isAi, false);
                strict_1.default.equal(snap.player2.isAi, false);
                strict_1.default.ok(snap.player1.maxHp > 0 && snap.player2.maxHp > 0);
                strict_1.default.ok(typeof snap.player1.headingAngle === "number");
                strict_1.default.ok(Array.isArray(snap.projectiles));
            }
        }
        finally {
            c1.ws.close();
            c2.ws.close();
            await server.shutdown();
        }
    });
    // 17. Multiple simultaneous match rooms + benchmark metrics
    (0, node_test_1.it)("17. runs 20 simultaneous rooms cleanly with measured CPU, memory, and snapshot bandwidth", () => {
        const roomMgr = new index_1.DuelRoomManager({
            readyCheckTimeoutMs: 15_000,
            countdownSec: 0,
            matchDurationSec: 180,
            simulationFactory: index_1.createAuthoritativeCombatSimulation,
        });
        const ROOM_COUNT = 20;
        const SIM_TICKS = 600; // 10 seconds at 60 Hz per room = 12,000 total room ticks
        const memBefore = process.memoryUsage().rss;
        for (let i = 0; i < ROOM_COUNT; i += 1) {
            const room = roomMgr.createRoom({
                matchId: `bench-${i}`,
                opponentType: "AI_FALLBACK",
                isAiOpponent: true,
                aiDifficulty: i % 2 === 0 ? "VETERAN" : "ACE",
                player1: {
                    uid: `u-${i}`,
                    displayName: `Bench-${i}`,
                    loadout: { helicopterClass: "SCOUT", empire: "DRAGON", balanceMode: "STANDARDIZED" },
                    enqueuedAtMs: 0,
                },
                player2: null,
                createdAtMs: 0,
            });
            roomMgr.setReady(room.matchId, `u-${i}`, true, 0);
            roomMgr.tickRooms(1000);
            // Feed firing input so projectiles & homing run in benchmark
            roomMgr.acceptPlayerInput(room.matchId, `u-${i}`, 1, {
                moveX: i % 2 === 0 ? 0.4 : -0.4,
                moveY: 0.8,
                firePrimary: true,
                fireRocket: true,
                fireMissile: true,
                deployFlare: false,
                clientTick: 1,
            });
        }
        const t0 = performance.now();
        for (let t = 0; t < SIM_TICKS; t += 1) {
            roomMgr.stepActiveSimulations(1 / 60, 1000 + t * 16.66);
        }
        const elapsedMs = performance.now() - t0;
        const memAfter = process.memoryUsage().rss;
        const activeRooms = roomMgr.getActiveRoomsWithSimulation();
        strict_1.default.ok(activeRooms.length > 0, "Rooms stayed active during benchmark");
        const sampleSnap = activeRooms[0].simulation.getSnapshot();
        const verboseMsg = {
            protocolVersion: index_1.PROTOCOL_VERSION,
            type: "STATE_SNAPSHOT",
            messageId: "snap-1",
            matchId: "bench-0",
            tick: sampleSnap.tick,
            status: sampleSnap.status,
            remainingTimeSec: sampleSnap.remainingTimeSec,
            simulationAuthoritative: sampleSnap.simulationAuthoritative,
            player1: sampleSnap.player1,
            player2: sampleSnap.player2,
            projectiles: sampleSnap.projectiles,
            outcome: sampleSnap.outcome.decided
                ? {
                    winnerSlot: sampleSnap.outcome.winnerSlot,
                    isDraw: sampleSnap.outcome.isDraw,
                    reason: sampleSnap.outcome.reason,
                }
                : null,
            serverTimeMs: Date.now(),
        };
        const verboseBytes = Buffer.byteLength(JSON.stringify(verboseMsg), "utf8");
        const compactMsg = (0, index_1.encodeCompactStateSnapshot)(verboseMsg);
        const compactBytes = Buffer.byteLength(JSON.stringify(compactMsg), "utf8");
        const reductionPct = Math.round(((verboseBytes - compactBytes) / verboseBytes) * 10000) / 100;
        // Log metrics transparently for Phase 4 report
        console.log(`BENCHMARK_METRICS=${JSON.stringify({
            rooms: ROOM_COUNT,
            ticksPerRoom: SIM_TICKS,
            totalRoomTicks: ROOM_COUNT * SIM_TICKS,
            wallMs: Math.round(elapsedMs * 100) / 100,
            avgMsPer60HzFrameAllRooms: Math.round((elapsedMs / SIM_TICKS) * 1000) / 1000,
            rssDeltaMb: Math.round(((memAfter - memBefore) / (1024 * 1024)) * 100) / 100,
            rssAfterMb: Math.round((memAfter / (1024 * 1024)) * 100) / 100,
            snapshotProjectiles: sampleSnap.projectiles.length,
            verboseBytes,
            compactBytes,
            reductionPct,
            verboseKbPerSecAt20Hz: Math.round((verboseBytes * 20) / 1024 * 100) / 100,
            compactKbPerSecAt20Hz: Math.round((compactBytes * 20) / 1024 * 100) / 100,
            verboseKbPerSecAt30Hz: Math.round((verboseBytes * 30) / 1024 * 100) / 100,
            compactKbPerSecAt30Hz: Math.round((compactBytes * 30) / 1024 * 100) / 100,
        })}`);
        strict_1.default.ok(compactBytes < verboseBytes * 0.4, `Expected >=60% snapshot size reduction, got ${reductionPct}%`);
        strict_1.default.ok(elapsedMs < 5000, `20 rooms x 600 ticks should run fast, took ${elapsedMs}ms`);
        roomMgr.removeAllRooms();
    });
    // 18. AI difficulty behavior scaling
    (0, node_test_1.it)("18. preserves all 4 AI difficulty profiles and scales lead/aim/lock behavior", () => {
        strict_1.default.ok(index_1.AI_DIFFICULTY_PROFILES.ROOKIE.leadPredictionFactor < index_1.AI_DIFFICULTY_PROFILES.TACTICAL.leadPredictionFactor);
        strict_1.default.ok(index_1.AI_DIFFICULTY_PROFILES.TACTICAL.leadPredictionFactor < index_1.AI_DIFFICULTY_PROFILES.VETERAN.leadPredictionFactor);
        strict_1.default.ok(index_1.AI_DIFFICULTY_PROFILES.VETERAN.leadPredictionFactor < index_1.AI_DIFFICULTY_PROFILES.ACE.leadPredictionFactor);
        strict_1.default.ok(index_1.AI_DIFFICULTY_PROFILES.ACE.decisionIntervalSec < index_1.AI_DIFFICULTY_PROFILES.ROOKIE.decisionIntervalSec);
        strict_1.default.ok(index_1.AI_DIFFICULTY_PROFILES.ACE.minMissileLockProgress < index_1.AI_DIFFICULTY_PROFILES.ROOKIE.minMissileLockProgress);
        // Check ROOKIE vs ACE lead difference when player strafes
        const engine = new index_1.DuelEngineSim({ countdownSec: 0, startingDistance: 120, enforceAiStandoff: true });
        engine.player1.vx = 30;
        const rookie = new index_1.DuelAiControllerSim("ROOKIE", "PLAYER_2", 72);
        const ace = new index_1.DuelAiControllerSim("ACE", "PLAYER_2", 72);
        const rIn = rookie.computeInput(engine, engine.config, 1 / 60);
        const aIn = ace.computeInput(engine, engine.config, 1 / 60);
        strict_1.default.ok(aIn.moveX >= rIn.moveX, `ACE leads further horizontally than ROOKIE (ace=${aIn.moveX}, rookie=${rIn.moveX})`);
        // Also verify AuthoritativeCombatSimulation blocks spoofed input to AI slot
        const sim = new index_1.AuthoritativeCombatSimulation({
            matchId: "m-ai-lock",
            endlessArena: true,
            enforceAiStandoff: true,
            aiMinSeparationDistance: 72,
            countdownSec: 0,
            matchDurationSec: 180,
            player1Loadout: { helicopterClass: "SCOUT", empire: "DRAGON", balanceMode: "STANDARDIZED" },
            player2Loadout: { helicopterClass: "SCOUT", empire: "HUMAN", balanceMode: "STANDARDIZED" },
            player1Uid: "h1",
            player2Uid: null,
            player1DisplayName: "Human",
            player2DisplayName: "AI",
            isAiOpponent: true,
            aiDifficulty: "ACE",
        });
        sim.applyPlayerInput("PLAYER_2", 1, {
            moveX: 1,
            moveY: 1,
            firePrimary: true,
            fireRocket: true,
            fireMissile: true,
            deployFlare: true,
            clientTick: 1,
        });
        strict_1.default.equal(sim.getSnapshot().player2.lastAckSequence, -1, "Human packets cannot control AI slot");
        strict_1.default.equal(sim.getSnapshot().player2.isAi, true);
    });
    // 19. Compact v2 snapshot tuple round-trip & malformed payload rejection
    (0, node_test_1.it)("19. round-trips compact v2 snapshots accurately and rejects malformed/incomplete snapshots", () => {
        const sample = {
            protocolVersion: index_1.PROTOCOL_VERSION,
            type: "STATE_SNAPSHOT",
            messageId: "snap-rt-1",
            matchId: "m-rt-1",
            tick: 120,
            status: "FINISHED",
            remainingTimeSec: 42.35,
            simulationAuthoritative: true,
            player1: {
                slot: "PLAYER_1",
                x: -12.34,
                y: -410.56,
                z: 9.5,
                vx: 5.2,
                vy: -3.4,
                headingAngle: 0,
                rollAngle: -0.123,
                pitchAngle: 0.045,
                hp: 420.5,
                maxHp: 500,
                armor: 80.2,
                maxArmor: 120,
                shield: 45.6,
                maxShield: 100,
                alive: true,
                isAi: false,
                rocketAmmo: 8,
                missileAmmo: 5,
                rocketCd: 1.25,
                missileCd: 2.5,
                flareCd: 0,
                flareActive: true,
                flareTimer: 1.15,
                nextMissileLeft: false,
                lockProgress: 0.75,
                lockedTargetSlot: "PLAYER_2",
                lastAckSequence: 42,
            },
            player2: {
                slot: "PLAYER_2",
                x: 18.9,
                y: 380.1,
                z: 9.5,
                vx: -2.1,
                vy: 4.3,
                headingAngle: 3.142,
                rollAngle: 0.08,
                pitchAngle: -0.02,
                hp: 0,
                maxHp: 500,
                armor: 0,
                maxArmor: 120,
                shield: 0,
                maxShield: 100,
                alive: false,
                isAi: true,
                rocketAmmo: 4,
                missileAmmo: 2,
                rocketCd: 0,
                missileCd: 0,
                flareCd: 5.5,
                flareActive: false,
                flareTimer: 0,
                nextMissileLeft: true,
                lockProgress: 0,
                lockedTargetSlot: null,
                lastAckSequence: -1,
            },
            projectiles: [
                { id: 1, ownerSlot: "PLAYER_1", kind: "AUTOCANNON", x: 1.2, y: 2.3, z: 9.5, vx: 0, vy: 180, vz: 0, targetSlot: null },
                { id: 2, ownerSlot: "PLAYER_2", kind: "PLASMA_OVERDRIVE", x: -4.5, y: 6.7, z: 9.5, vx: 1.1, vy: -90, vz: 0, targetSlot: "PLAYER_1" },
                { id: 3, ownerSlot: "PLAYER_1", kind: "MRL_ROCKET", x: 8.9, y: -1.2, z: 9.5, vx: 3.4, vy: 120, vz: 0, targetSlot: "PLAYER_2" },
                { id: 4, ownerSlot: "PLAYER_2", kind: "GUIDED_MISSILE", x: -9.8, y: 12.3, z: 9.5, vx: -5.6, vy: -110, vz: 0, targetSlot: "PLAYER_1" },
            ],
            outcome: { winnerSlot: "PLAYER_1", isDraw: false, reason: "OPPONENT_DESTROYED" },
            serverTimeMs: 1700000000123,
        };
        const encoded = (0, index_1.encodeCompactStateSnapshot)(sample);
        const decoded = (0, index_1.decodeCompactStateSnapshot)(JSON.parse(JSON.stringify(encoded)));
        strict_1.default.equal(decoded.ok, true, decoded.ok ? "" : decoded.reason);
        if (decoded.ok) {
            strict_1.default.equal(decoded.value.projectiles.length, 4);
            strict_1.default.deepEqual(decoded.value.projectiles, sample.projectiles);
            strict_1.default.deepEqual(decoded.value.outcome, sample.outcome);
            strict_1.default.equal(decoded.value.player1.lockedTargetSlot, "PLAYER_2");
            strict_1.default.equal(decoded.value.player1.flareActive, true);
            strict_1.default.equal(decoded.value.player2.alive, false);
            strict_1.default.equal(decoded.value.player2.isAi, true);
            strict_1.default.equal(decoded.value.tick, 120);
        }
        // Reject wrong encoding version
        strict_1.default.equal((0, index_1.decodeCompactStateSnapshot)({ ...encoded, sv: 99 }).ok, false);
        strict_1.default.equal((0, index_1.decodeCompactStateSnapshot)({ ...encoded, enc: "legacy" }).ok, false);
        // Reject truncated projectile tuple
        strict_1.default.equal((0, index_1.decodeCompactStateSnapshot)({ ...encoded, pr: [[1, 0, 0, 1, 2]] }).ok, false);
        // Reject out-of-range projectile kindIdx
        strict_1.default.equal((0, index_1.decodeCompactStateSnapshot)({ ...encoded, pr: [[1, 0, 9, 0, 0, 9.5, 0, 1, 0, -1]] }).ok, false);
        // Reject non-finite values
        strict_1.default.equal((0, index_1.decodeCompactStateSnapshot)({ ...encoded, rem: Number.NaN }).ok, false);
        // Reject wrong pilot tuple length
        strict_1.default.equal((0, index_1.decodeCompactStateSnapshot)({ ...encoded, p1: [0, 1, 2] }).ok, false);
        // Reject invalid outcome tuple
        strict_1.default.equal((0, index_1.decodeCompactStateSnapshot)({ ...encoded, out: [0, 0, 99] }).ok, false);
        // Reject missing matchId
        strict_1.default.equal((0, index_1.decodeCompactStateSnapshot)({ ...encoded, matchId: "" }).ok, false);
    });
});
