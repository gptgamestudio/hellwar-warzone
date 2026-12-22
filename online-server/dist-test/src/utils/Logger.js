"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.Logger = void 0;
const LEVEL_PRIORITY = {
    debug: 10,
    info: 20,
    warn: 30,
    error: 40,
};
const SENSITIVE_KEY_PATTERN = /token|secret|password|key|credential|authorization|cookie|email|private|serviceaccount/i;
function sanitizeValue(value, depth = 0) {
    if (depth > 4)
        return "[truncated]";
    if (value === null || value === undefined)
        return value;
    if (typeof value === "string") {
        if (value.includes("BEGIN PRIVATE KEY") || value.length > 300) {
            return "[redacted]";
        }
        return value;
    }
    if (typeof value === "number" || typeof value === "boolean")
        return value;
    if (value instanceof Error) {
        return {
            name: value.name,
            message: value.message.slice(0, 200),
        };
    }
    if (Array.isArray(value)) {
        return value.slice(0, 20).map((item) => sanitizeValue(item, depth + 1));
    }
    if (typeof value === "object") {
        const out = {};
        for (const [key, entry] of Object.entries(value)) {
            if (SENSITIVE_KEY_PATTERN.test(key)) {
                out[key] = "[redacted]";
            }
            else {
                out[key] = sanitizeValue(entry, depth + 1);
            }
        }
        return out;
    }
    return String(value);
}
class Logger {
    silent;
    minPriority;
    constructor(level = "info", silent = false) {
        this.silent = silent;
        this.minPriority = LEVEL_PRIORITY[level] ?? LEVEL_PRIORITY.info;
    }
    emit(level, event, meta) {
        if (this.silent)
            return;
        if (LEVEL_PRIORITY[level] < this.minPriority)
            return;
        const entry = {
            ts: new Date().toISOString(),
            level,
            event,
        };
        if (meta) {
            entry.meta = sanitizeValue(meta);
        }
        const line = JSON.stringify(entry);
        if (level === "error") {
            process.stderr.write(line + "\n");
        }
        else {
            process.stdout.write(line + "\n");
        }
    }
    debug(event, meta) {
        this.emit("debug", event, meta);
    }
    info(event, meta) {
        this.emit("info", event, meta);
    }
    warn(event, meta) {
        this.emit("warn", event, meta);
    }
    error(event, meta) {
        this.emit("error", event, meta);
    }
}
exports.Logger = Logger;
