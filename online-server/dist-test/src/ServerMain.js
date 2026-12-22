"use strict";
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
exports.startServer = startServer;
const node_http_1 = __importDefault(require("node:http"));
const AuthVerifier_1 = require("./auth/AuthVerifier");
const Environment_1 = require("./config/Environment");
const HealthController_1 = require("./health/HealthController");
const WebSocketGateway_1 = require("./network/WebSocketGateway");
const Logger_1 = require("./utils/Logger");
async function startServer(overrides) {
    const config = overrides?.config ?? (0, Environment_1.loadConfig)();
    const logger = overrides?.logger ?? new Logger_1.Logger(config.logLevel);
    const authVerifier = overrides?.authVerifier ?? new AuthVerifier_1.FirebaseAuthVerifier(config, logger);
    let gatewayRef = null;
    const healthController = new HealthController_1.HealthController(() => {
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
    const httpServer = node_http_1.default.createServer((req, res) => {
        healthController.handleRequest(req, res);
    });
    httpServer.headersTimeout = 15_000;
    httpServer.requestTimeout = 15_000;
    httpServer.keepAliveTimeout = 5_000;
    const gateway = new WebSocketGateway_1.WebSocketGateway(httpServer, {
        config,
        authVerifier,
        logger,
        simulationFactory: overrides?.simulationFactory,
        maintenanceIntervalMs: overrides?.maintenanceIntervalMs,
    });
    gatewayRef = gateway;
    await new Promise((resolve, reject) => {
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
    let shutdownPromise = null;
    const shutdown = () => {
        if (!shutdownPromise) {
            shutdownPromise = (async () => {
                logger.info("server.shutting_down");
                await gateway.shutdown();
                await new Promise((resolve) => {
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
        const handleSignal = (signal) => {
            instance.logger.info("server.signal_received", { signal });
            void instance.shutdown().finally(() => {
                process.exit(0);
            });
        };
        process.once("SIGINT", () => handleSignal("SIGINT"));
        process.once("SIGTERM", () => handleSignal("SIGTERM"));
    })
        .catch((err) => {
        process.stderr.write(JSON.stringify({
            ts: new Date().toISOString(),
            level: "error",
            event: "server.fatal_startup_error",
            meta: { message: err instanceof Error ? err.message : "unknown_error" },
        }) + "\n");
        process.exit(1);
    });
}
