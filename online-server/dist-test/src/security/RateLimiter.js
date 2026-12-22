"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.RateLimiter = void 0;
const BUCKET_WINDOW_MS = {
    message: 1_000,
    input: 1_000,
    auth: 60_000,
    queue: 60_000,
};
class RateLimiter {
    states = new Map();
    limits;
    constructor(config) {
        this.limits = {
            message: config.maxMessagesPerSec,
            input: config.maxInputsPerSec,
            auth: config.maxAuthAttemptsPerMin,
            queue: config.maxQueueOpsPerMin,
        };
    }
    allow(connectionId, bucket, nowMs = Date.now()) {
        const windowMs = BUCKET_WINDOW_MS[bucket];
        const maxCount = this.limits[bucket];
        let buckets = this.states.get(connectionId);
        if (!buckets) {
            buckets = new Map();
            this.states.set(connectionId, buckets);
        }
        const existing = buckets.get(bucket);
        if (!existing || nowMs - existing.windowStartMs >= windowMs) {
            buckets.set(bucket, { windowStartMs: nowMs, count: 1 });
            return true;
        }
        if (existing.count >= maxCount) {
            return false;
        }
        existing.count += 1;
        return true;
    }
    remove(connectionId) {
        this.states.delete(connectionId);
    }
    size() {
        return this.states.size;
    }
}
exports.RateLimiter = RateLimiter;
