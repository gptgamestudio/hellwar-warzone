export type RateLimitBucket = "message" | "input" | "auth" | "queue";

interface WindowState {
  windowStartMs: number;
  count: number;
}

export interface RateLimitConfig {
  maxMessagesPerSec: number;
  maxInputsPerSec: number;
  maxAuthAttemptsPerMin: number;
  maxQueueOpsPerMin: number;
}

const BUCKET_WINDOW_MS: Record<RateLimitBucket, number> = {
  message: 1_000,
  input: 1_000,
  auth: 60_000,
  queue: 60_000,
};

export class RateLimiter {
  private readonly states = new Map<string, Map<RateLimitBucket, WindowState>>();
  private readonly limits: Record<RateLimitBucket, number>;

  constructor(config: RateLimitConfig) {
    this.limits = {
      message: config.maxMessagesPerSec,
      input: config.maxInputsPerSec,
      auth: config.maxAuthAttemptsPerMin,
      queue: config.maxQueueOpsPerMin,
    };
  }

  allow(connectionId: string, bucket: RateLimitBucket, nowMs: number = Date.now()): boolean {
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

  remove(connectionId: string): void {
    this.states.delete(connectionId);
  }

  size(): number {
    return this.states.size;
  }
}
