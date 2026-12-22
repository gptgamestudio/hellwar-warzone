import http from "node:http";
import { FirebaseAuthVerifier, type TokenVerifier } from "./auth/AuthVerifier";
import { loadConfig, type ServerConfig } from "./config/Environment";
import { HealthController } from "./health/HealthController";
import { WebSocketGateway } from "./network/WebSocketGateway";
import type { ICombatSimulation, SimulationRoomConfig } from "./rooms/CombatSimulationInterface";
import { Logger } from "./utils/Logger";

export interface ServerInstance {
  config: ServerConfig;
  httpServer: http.Server;
  gateway: WebSocketGateway;
  logger: Logger;
  port: number;
  shutdown: () => Promise<void>;
}

export async function startServer(overrides?: {
  config?: ServerConfig;
  authVerifier?: TokenVerifier;
  logger?: Logger;
  simulationFactory?: (config: SimulationRoomConfig) => ICombatSimulation;
  maintenanceIntervalMs?: number;
}): Promise<ServerInstance> {
  const config = overrides?.config ?? loadConfig();
  const logger = overrides?.logger ?? new Logger(config.logLevel);
  const authVerifier = overrides?.authVerifier ?? new FirebaseAuthVerifier(config, logger);

  let gatewayRef: WebSocketGateway | null = null;
  const healthController = new HealthController(() => {
    if (!gatewayRef) {
      return {
        status: "shutting_down",
        authConfigured: authVerifier.isConfigured,
        connections: 0,
        sessions: { totalSessions: 0, connectedSessions: 0, queued: 0, inMatch: 0 },
        queueSize: 0,
        rooms: { totalRooms: 0, waiting: 0, countdown: 0, active: 0, finished: 0 },
        pendingReconnects: 0,
      };
    }
    return gatewayRef.getStatusSnapshot();
  });

  const httpServer = http.createServer((req, res) => {
    healthController.handleRequest(req, res);
  });

  httpServer.headersTimeout = 15_000;
  httpServer.requestTimeout = 15_000;
  httpServer.keepAliveTimeout = 5_000;

  const gateway = new WebSocketGateway(httpServer, {
    config,
    authVerifier,
    logger,
    simulationFactory: overrides?.simulationFactory,
    maintenanceIntervalMs: overrides?.maintenanceIntervalMs,
  });
  gatewayRef = gateway;

  await new Promise<void>((resolve, reject) => {
    httpServer.once("error", reject);
    httpServer.listen(config.port, config.host, () => {
      httpServer.removeListener("error", reject);
      resolve();
    });
  });

  const address = httpServer.address();
  const boundPort = typeof address === "object" && address ? address.port : config.port;

  logger.info("server.started", {
    host: config.host,
    port: boundPort,
    env: config.nodeEnv,
    authConfigured: authVerifier.isConfigured,
    aiFallbackTimeoutSec: Math.round(config.aiFallbackTimeoutMs / 1000),
    reconnectGraceSec: Math.round(config.reconnectGraceMs / 1000),
  });

  let shutdownPromise: Promise<void> | null = null;
  const shutdown = (): Promise<void> => {
    if (!shutdownPromise) {
      shutdownPromise = (async () => {
        logger.info("server.shutting_down");
        await gateway.shutdown();
        await new Promise<void>((resolve) => {
          httpServer.close(() => resolve());
        });
        logger.info("server.stopped");
      })();
    }
    return shutdownPromise;
  };

  return {
    config,
    httpServer,
    gateway,
    logger,
    port: boundPort,
    shutdown,
  };
}

if (require.main === module) {
  void startServer()
    .then((instance) => {
      const handleSignal = (signal: string) => {
        instance.logger.info("server.signal_received", { signal });
        void instance.shutdown().finally(() => {
          process.exit(0);
        });
      };
      process.once("SIGINT", () => handleSignal("SIGINT"));
      process.once("SIGTERM", () => handleSignal("SIGTERM"));
    })
    .catch((err) => {
      process.stderr.write(
        JSON.stringify({
          ts: new Date().toISOString(),
          level: "error",
          event: "server.fatal_startup_error",
          meta: { message: err instanceof Error ? err.message : "unknown_error" },
        }) + "\n"
      );
      process.exit(1);
    });
}
