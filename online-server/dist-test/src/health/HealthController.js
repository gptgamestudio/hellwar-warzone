"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.HealthController = void 0;
class HealthController {
    getSnapshot;
    startedAtMs = Date.now();
    startCpuUsage = process.cpuUsage();
    constructor(getSnapshot) {
        this.getSnapshot = getSnapshot;
    }
    buildSnapshot() {
        const mem = process.memoryUsage();
        const cpuDelta = process.cpuUsage(this.startCpuUsage);
        const nowMs = Date.now();
        const elapsedMs = Math.max(1, nowMs - this.startedAtMs);
        const userMs = Math.round((cpuDelta.user / 1000) * 100) / 100;
        const systemMs = Math.round((cpuDelta.system / 1000) * 100) / 100;
        const avgPercentSinceStart = Math.round((((userMs + systemMs) / elapsedMs) * 100) * 100) / 100;
        const toMb = (bytes) => Math.round((bytes / (1024 * 1024)) * 100) / 100;
        const base = this.getSnapshot();
        return {
            ...base,
            uptimeSec: Math.floor(elapsedMs / 1000),
            memoryMb: {
                rss: toMb(mem.rss),
                heapUsed: toMb(mem.heapUsed),
                heapTotal: toMb(mem.heapTotal),
            },
            cpu: {
                userMs,
                systemMs,
                avgPercentSinceStart,
            },
            timestampMs: nowMs,
        };
    }
    handleRequest(req, res) {
        const urlPath = (req.url ?? "/").split("?")[0];
        if (req.method !== "GET" && req.method !== "HEAD") {
            res.writeHead(405, { "Content-Type": "application/json", "Cache-Control": "no-store" });
            res.end(JSON.stringify({ error: "METHOD_NOT_ALLOWED" }));
            return true;
        }
        if (urlPath === "/health") {
            const snapshot = this.buildSnapshot();
            const statusCode = snapshot.status === "ok" ? 200 : 503;
            res.writeHead(statusCode, { "Content-Type": "application/json", "Cache-Control": "no-store" });
            if (req.method === "HEAD") {
                res.end();
            }
            else {
                res.end(JSON.stringify(snapshot));
            }
            return true;
        }
        if (urlPath === "/ready") {
            const snapshot = this.buildSnapshot();
            const ready = snapshot.status === "ok" && snapshot.authConfigured;
            res.writeHead(ready ? 200 : 503, {
                "Content-Type": "application/json",
                "Cache-Control": "no-store",
            });
            if (req.method === "HEAD") {
                res.end();
            }
            else {
                res.end(JSON.stringify({
                    ready,
                    status: snapshot.status,
                    authConfigured: snapshot.authConfigured,
                    timestampMs: snapshot.timestampMs,
                }));
            }
            return true;
        }
        res.writeHead(404, { "Content-Type": "application/json", "Cache-Control": "no-store" });
        res.end(JSON.stringify({ error: "NOT_FOUND" }));
        return true;
    }
}
exports.HealthController = HealthController;
