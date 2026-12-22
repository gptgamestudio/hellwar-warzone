# Oracle Cloud Always Free ($0/mo) Setup — `online-server`

Deploy the **Heliwar Empire Endless Battle** WebSocket server 24/7 with zero monthly fee using an Oracle Cloud Always Free ARM VM (`VM.Standard.A1.Flex`, Ubuntu 22.04/24.04) and Caddy for automatic `wss://` TLS.

> Never commit your Firebase service account JSON key or put it inside the Android project.

## 1. Create the Free VM & Open Ports
- Sign up at Oracle Cloud Free Tier and launch an **Always Free** `VM.Standard.A1.Flex` instance (1–2 OCPU, 6–12 GB RAM is plenty; Ubuntu 24.04).
- In **VCN → Security List → Ingress Rules**, allow TCP ports `80` and `443` from `0.0.0.0/0`.
- On the VM firewall:
  ```bash
  sudo ufw allow 80/tcp
  sudo ufw allow 443/tcp
  ```

## 2. Install Node.js 22 & Caddy (Automatic `wss://`)
```bash
curl -fsSL https://deb.nodesource.com/setup_22.x | sudo -E bash -
sudo apt-get install -y nodejs caddy git
```

## 3. Upload & Build `online-server`
Copy only the `online-server/` folder to `/opt/heliwar-online`:
```bash
cd /opt/heliwar-online
npm ci
npm run build
```

Place your Firebase Admin service account JSON at `/etc/heliwar/firebase-sa.json` with `chmod 600`.

Create `/etc/heliwar/online.env` (`chmod 600`):
```env
NODE_ENV=production
HOST=127.0.0.1
PORT=8080
FIREBASE_PROJECT_ID=hellwar-warzone
FIREBASE_SERVICE_ACCOUNT_JSON=<single-line-json-here>
DEFAULT_AI_DIFFICULTY=VETERAN
AI_FALLBACK_TIMEOUT_SEC=25
SIM_TICK_HZ=60
STATE_BROADCAST_HZ=20
```

## 4. Run 24/7 with `systemd`
Create `/etc/systemd/system/heliwar-online.service`:
```ini
[Unit]
Description=Heliwar Global 1v1 WebSocket Server
After=network.target

[Service]
WorkingDirectory=/opt/heliwar-online
EnvironmentFile=/etc/heliwar/online.env
ExecStart=/usr/bin/node /opt/heliwar-online/dist/ServerMain.js
Restart=always
RestartSec=3
User=ubuntu

[Install]
WantedBy=multi-user.target
```
Start it:
```bash
sudo systemctl daemon-reload
sudo systemctl enable --now heliwar-online
curl -i http://127.0.0.1:8080/ready
```

## 5. Enable Automatic `wss://` with Caddy
Replace `your-domain.example` with a domain or free DuckDNS hostname pointing to the VM's public IP in `/etc/caddy/Caddyfile`:
```caddyfile
your-domain.example {
    reverse_proxy 127.0.0.1:8080
}
```
```bash
sudo systemctl reload caddy
```

## 6. Connect the Android App
1. Open **GLOBAL 1v1 PLAYER MATCH** → **SET**.
2. Paste `your-domain.example` (the app auto-normalizes it to `wss://your-domain.example/ws`).
3. Tap **SAVE**, then tap **TEST** to verify `/ready` returns **ONLINE & READY**.
