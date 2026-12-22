# Phase 5 Deployment Guide — `online-server`

This guide deploys the existing **Heliwar Empire Endless Battle** Global 1v1 WebSocket server without storing any credentials in GitHub or Android assets.

## Recommended Hosting Option: Fly.io (~$3.69/month)
- Always-on `shared-cpu-1x` with `512 MB RAM` (idle RSS `~144 MB`, 20 active rooms `~157 MB`).
- Native TLS WebSocket (`wss://`) via `force_https = true`.
- Built-in `/health` checks, auto-restart, and graceful `SIGTERM` shutdown.
- Pre-configured in `online-server/fly.toml` (region `sin`).

Alternative: **Railway** (`online-server/railway.json`, Hobby Plan **$5/month** base with $5 usage credit).

## Prerequisites (Owner Action Required)
1. Approve hosting account / billing for your chosen provider (Fly.io or Railway).
2. Download a Firebase Admin service account JSON key for **`hellwar-warzone`** from Firebase Console → Project Settings → Service Accounts.
   - **NEVER commit this JSON file to Git.**
   - **NEVER add it to Android `assets/` or `res/`.**

## Fly.io Deployment Commands
```bash
cd online-server
fly auth login
fly launch --copy-config --no-deploy
# Paste the single-line JSON contents securely into Fly secrets:
fly secrets set FIREBASE_SERVICE_ACCOUNT_JSON="$(cat /path/to/hellwar-warzone-service-account.json)"
fly deploy
```

Verify deployment:
```bash
curl -i https://<your-fly-app>.fly.dev/health
curl -i https://<your-fly-app>.fly.dev/ready
```
`/ready` must return HTTP `200` with `"authConfigured": true`.

## Connect Android App
1. Open the app → **GLOBAL 1v1 ONLINE** → **SET** server endpoint.
2. Enter: `wss://<your-fly-app>.fly.dev/ws`
3. Tap **SAVE** (release builds strictly enforce `wss://`).
4. Run the two-device live checklist:
   - Google Sign-In auth on Device A & Device B
   - Matchmaking pairing, shared `matchId`, 5s countdown, active combat & weapon sync
   - Winner (no interstitial ad, waiting lobby) vs Loser (single interstitial if ready/consented)
   - Mobile data toggle / backgrounding within 20s reconnect grace window
   - Odd-player AI fallback badge check (`AI FALLBACK • <DIFFICULTY>`)
