import type { IncomingMessage, ServerResponse } from "node:http";

export interface HealthSnapshot {
  status: "ok" | "shutting_down";
  uptimeSec: number;
  authConfigured: boolean;
  connections: number;
  sessions: {
    totalSessions: number;
    connectedSessions: number;
    queued: number;
    inMatch: number;
  };
  queueSize: number;
  rooms: {
    totalRooms: number;
    waiting: number;
    countdown: number;
    active: number;
    finished: number;
  };
  pendingReconnects: number;
  memoryMb: {
    rss: number;
    heapUsed: number;
    heapTotal: number;
  };
  cpu: {
    userMs: number;
    systemMs: number;
    avgPercentSinceStart: number;
  };
  timestampMs: number;
}

export class HealthController {
  private readonly startedAtMs = Date.now();
  private readonly startCpuUsage = process.cpuUsage();

  constructor(private readonly getSnapshot: () => Omit<HealthSnapshot, "uptimeSec" | "memoryMb" | "cpu" | "timestampMs">) {}

  private buildSnapshot(): HealthSnapshot {
    const mem = process.memoryUsage();
    const cpuDelta = process.cpuUsage(this.startCpuUsage);
    const nowMs = Date.now();
    const elapsedMs = Math.max(1, nowMs - this.startedAtMs);
    const userMs = Math.round((cpuDelta.user / 1000) * 100) / 100;
    const systemMs = Math.round((cpuDelta.system / 1000) * 100) / 100;
    const avgPercentSinceStart = Math.round((((userMs + systemMs) / elapsedMs) * 100) * 100) / 100;
    const toMb = (bytes: number) => Math.round((bytes / (1024 * 1024)) * 100) / 100;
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

  handleRequest(req: IncomingMessage, res: ServerResponse): boolean {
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
      } else {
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
      } else {
        res.end(
          JSON.stringify({
            ready,
            status: snapshot.status,
            authConfigured: snapshot.authConfigured,
            timestampMs: snapshot.timestampMs,
          })
        );
      }
      return true;
    }

    res.writeHead(404, { "Content-Type": "application/json", "Cache-Control": "no-store" });
    res.end(JSON.stringify({ error: "NOT_FOUND" }));
    return true;
  }
}
