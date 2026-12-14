/**
 * Counts failed authentications per client address. Successful requests are
 * limited per user elsewhere; this stops a flood of bad or guessed tokens,
 * which never reaches that limiter. Counting only failures means many people
 * behind one carrier NAT address aren't throttled for each other's traffic.
 *
 * The count lives in this process. With several replicas each keeps its own,
 * so the effective limit is per replica; the load balancer's limits sit in front.
 */
export class AuthFailureLimiter {
  private readonly windows = new Map<string, { count: number; resetAt: number }>();
  private readonly maxFailures: number;
  private readonly windowMs: number;
  private readonly maxTracked: number;

  constructor(maxFailures: number, windowMs = 60_000, maxTracked = 50_000) {
    this.maxFailures = maxFailures;
    this.windowMs = windowMs;
    this.maxTracked = maxTracked;
  }

  /** True when this address has used up its failures for the current window. */
  isBlocked(key: string, now = Date.now()): boolean {
    const entry = this.windows.get(key);
    if (!entry) return false;
    if (entry.resetAt <= now) {
      this.windows.delete(key);
      return false;
    }
    return entry.count >= this.maxFailures;
  }

  recordFailure(key: string, now = Date.now()): void {
    const entry = this.windows.get(key);
    if (entry && entry.resetAt > now) {
      entry.count += 1;
      return;
    }
    if (this.windows.size >= this.maxTracked) this.prune(now);
    this.windows.set(key, { count: 1, resetAt: now + this.windowMs });
  }

  private prune(now: number) {
    for (const [key, entry] of this.windows) if (entry.resetAt <= now) this.windows.delete(key);
    // Still full: drop the oldest entries rather than grow without bound.
    while (this.windows.size >= this.maxTracked) {
      const oldest = this.windows.keys().next().value;
      if (oldest === undefined) break;
      this.windows.delete(oldest);
    }
  }
}
