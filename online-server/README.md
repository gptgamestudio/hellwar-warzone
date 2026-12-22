# Heliwar Global 1v1 Online — WebSocket Server Foundation (Phase 2)

Dedicated lightweight Node.js / TypeScript WebSocket server foundation for **Heliwar Empire Endless Battle — Global 1v1 Online**.

> **Phase 2 Scope Note:** This server implements authentication, session ownership, FIFO matchmaking, explicit AI fallback labeling, ready-check & countdown gating, input validation, rate limiting, reconnect grace handling, health endpoints, and Docker packaging. **Full 60 Hz deterministic combat simulation (`DuelEngine` TypeScript parity) is NOT implemented yet** — it is prepared via `src/rooms/CombatSimulationInterface.ts` for Phase 3.

---

## Architecture

```
online-server/
├── src/
│   ├── ServerMain.ts                        # HTTP server + WS gateway + SIGINT/SIGTERM shutdown
│   ├── index.ts                             # Module exports
│   ├── config/Environment.ts                # Validated env config & safe bounds clamping
│   ├── auth/AuthVerifier.ts                 # Firebase Admin ID token verification (revocation-aware)
│   ├── network/
│   │   ├── Protocol.ts                      # Typed v1 protocol messages & Kotlin enum parity
│   │   └── WebSocketGateway.ts              # WSS/WS gateway, auth gate, ticks, broadcasts, shutdown
│   ├── sessions/SessionRegistry.ts          # 1 active queue/match per UID + safe socket replacement
│   ├── matchmaking/MatchmakingQueue.ts      # FIFO pairing + duplicate guard + explicit AI_FALLBACK
│   ├── rooms/
│   │   ├── DuelRoomManager.ts               # Room ownership, ready-check, countdown, input seq, forfeits
│   │   └── CombatSimulationInterface.ts     # Phase 3 combat contract + exact Kotlin reference constants
│   ├── reconnect/ReconnectManager.ts        # Configurable grace period (default 20s) & forfeit expiry
│   ├── health/HealthController.ts           # GET /health & GET /ready endpoints
│   ├── security/
│   │   ├── InputValidator.ts                # Strict schema validation & forbidden-field blocking
│   │   └── RateLimiter.ts                   # Per-connection sliding-window limits
│   └── utils/Logger.ts                      # Structured JSON logger with secret/token redaction
├── tests/ServerFoundation.test.ts           # Automated unit & integration tests (Node test runner)
├── Dockerfile                               # Multi-stage non-root node:22-alpine container
├── .dockerignore
├── .env.example
├── package.json
├── tsconfig.json
└── tsconfig.test.json
```

---

## Local Build, Run & Test

```bash
cd online-server
npm install
npm run typecheck
npm test
npm run build
npm start
```

- HTTP Health: `GET http://localhost:8080/health`
- HTTP Readiness: `GET http://localhost:8080/ready`
- WebSocket Endpoint: `ws://localhost:8080/ws` (use **`wss://`** in production behind TLS proxy)

### Environment Configuration

Copy `.env.example` to `.env` (never commit `.env` or service account keys):

| Variable | Default | Purpose |
|---|---|---|
| `FIREBASE_PROJECT_ID` | `hellwar-warzone` | Firebase project for Admin ID token verification |
| `FIREBASE_SERVICE_ACCOUNT_JSON` | *(secret)* | Single-line service account JSON from secret manager |
| `GOOGLE_APPLICATION_CREDENTIALS` | *(secret)* | Alternative path to mounted credential file outside git |
| `ALLOWED_ORIGINS` | *(empty)* | Comma-separated origin allowlist (native Android clients omit `Origin`) |
| `AI_FALLBACK_TIMEOUT_SEC` | `25` | Seconds waiting before offering explicit `AI_FALLBACK` match |
| `MATCHMAKING_TIMEOUT_SEC` | `60` | Absolute queue timeout |
| `READY_CHECK_TIMEOUT_SEC` | `15` | Seconds to confirm ready before forfeit/cancel |
| `RECONNECT_GRACE_SEC` | `20` | Grace window preserving match ownership on disconnect |
| `COUNTDOWN_SEC` | `5` | Synchronized countdown seconds |
| `MATCH_DURATION_SEC` | `180` | Match timer duration |
| `MAX_CONNECTIONS` | `200` | Concurrent WebSocket cap |
| `MAX_MESSAGE_BYTES` | `4096` | Max incoming WS frame size |

---

## Reference Combat Constants (Kotlin Parity)

Mirrored verbatim in `src/rooms/CombatSimulationInterface.ts` from `DuelModels.kt`:

- **Human vs Human (`HUMAN`):** `enforceAiStandoff = false` (only physical floor `MIN_DUEL_SEPARATION = 14` applies).
- **AI Fallback (`AI_FALLBACK`):** `enforceAiStandoff = true` (`DEFAULT_AI_MIN_SEPARATION_DISTANCE = 72` applies).
- **Endless airspace:** `endlessArena = true`, no invisible borders.
- **Flight rule:** Option B (up/down, left/right, fixed opposing facing, no 360° rotation).
- **Lives:** One-life, no respawn.

---

## Single-Instance vs Future Multi-Instance Scaling

This Phase 2 server runs cleanly as a **single instance** with zero paid external dependencies (no Redis or paid DB).

| Component | Phase 2 Scope | Multi-Instance Upgrade Path |
|---|---|---|
| `AuthVerifier` | Stateless per instance | Already horizontally scalable |
| `InputValidator` / `RateLimiter` | Per-connection local | Add edge/shared rate limiter behind LB |
| `SessionRegistry` | In-memory Map | Shared session store or sticky routing |
| `MatchmakingQueue` | In-memory FIFO | Transactional queue service / worker |
| `DuelRoomManager` | In-memory rooms | Room directory + pub/sub routing |
| `ReconnectManager` | In-memory grace timers | Co-located with owning room node |

*Do not claim high-concurrency capacity (e.g. 50,000 CCU) without real load-test evidence on the target hosting tier.*

---

## Koyeb Eco Nano Preparation (Do NOT Deploy Yet)

1. Build locally or via Koyeb Git/Docker builder using `online-server/Dockerfile`.
2. Configure **Health Check** path: `/health` on port `8080`.
3. Add `FIREBASE_SERVICE_ACCOUNT_JSON` via **Koyeb Secrets** (never commit JSON keys).
4. Set `NODE_ENV=production` and `ALLOWED_ORIGINS` if serving any web clients.
5. Verify actual RSS memory usage under real connected sockets before choosing Eco Nano (256–512 MB RAM tiers). `firebase-admin` + Node 22 baseline footprint should be benchmarked on staging before enabling traffic.
6. Leave auto-scaling **disabled** until approved and load-tested.
7. Production Android clients must connect exclusively over **`wss://`** (TLS terminated by Koyeb).
