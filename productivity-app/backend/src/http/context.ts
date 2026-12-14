import type { FastifyReply, FastifyRequest } from "fastify";
import type { z } from "zod";
import type { AppConfig } from "../config.ts";
import type { TokenVerifier } from "../auth/clerk.ts";
import { extractBearer } from "../auth/clerk.ts";
import { type Client, type Database, withUser } from "../db/pool.ts";
import type { FieldCipher } from "../lib/crypto.ts";
import { localDate } from "../lib/time.ts";
import type { PlanAi } from "../ai/planner-ai.ts";
import type { PlayBilling } from "../billing/service.ts";
import type { PushVerifier } from "../billing/pubsub.ts";
import { AuthFailureLimiter } from "./auth-limit.ts";
import { AppError, fromZod } from "./errors.ts";

export interface AppDeps {
  config: AppConfig;
  db: Database;
  verifier: TokenVerifier;
  cipher: FieldCipher;
  planAi: PlanAi | null;
  /** Deletes the user at the identity provider (Clerk). Null when no secret key is configured. */
  identity: IdentityAdmin | null;
  now: () => Date;
  /** Google Play billing. Null when no service account is configured: purchases can't be verified. */
  play?: PlayBilling | null;
  /** Checks Pub/Sub push tokens for real-time developer notifications. Null when not configured. */
  pushVerifier?: PushVerifier | null;
  /** Where request logs go; stdout when unset. Tests use it to check what gets logged. */
  logStream?: NodeJS.WritableStream;
}

export interface IdentityAdmin {
  deleteUser(clerkUserId: string): Promise<void>;
}

export interface AuthContext {
  userId: string;
  clerkUserId: string;
  timeZone: string;
  onboardingStatus: string;
}

declare module "fastify" {
  interface FastifyRequest {
    auth: AuthContext | null;
  }
}

/**
 * Verifies the Clerk token and maps it to the internal user, creating the user
 * record on first contact. The verified `sub` is the only source of identity;
 * nothing the client sends in a body or path can change whose data is read.
 */
export function authenticate(deps: AppDeps) {
  const failures = new AuthFailureLimiter(deps.config.AUTH_FAILURES_PER_MINUTE);
  return async (request: FastifyRequest) => {
    if (failures.isBlocked(request.ip)) {
      throw new AppError("rate_limited", "Too many requests. Try again shortly.");
    }
    let session;
    try {
      session = await deps.verifier.verify(extractBearer(request.headers.authorization));
    } catch (error) {
      failures.recordFailure(request.ip);
      throw error;
    }
    const clerkUserId = session.clerkUserId;
    const row = await withUser(deps.db.api, { clerkUserId }, async (client) => {
      const existing = await client.query<{
        id: string;
        onboarding_status: string;
        deletion_requested_at: Date | null;
        time_zone: string | null;
      }>(
        `SELECT u.id, u.onboarding_status, u.deletion_requested_at, p.time_zone
           FROM users u LEFT JOIN user_profiles p ON p.user_id = u.id
          WHERE u.clerk_user_id = $1`,
        [clerkUserId],
      );
      if (existing.rows[0]) return existing.rows[0];
      const inserted = await client.query<{ id: string; onboarding_status: string }>(
        `INSERT INTO users (clerk_user_id) VALUES ($1)
         ON CONFLICT (clerk_user_id) DO UPDATE SET updated_at = users.updated_at
         RETURNING id, onboarding_status`,
        [clerkUserId],
      );
      const user = inserted.rows[0]!;
      await client.query("SELECT set_config('app.user_id', $1, true)", [user.id]);
      await client.query("INSERT INTO user_preferences (user_id) VALUES ($1) ON CONFLICT DO NOTHING", [user.id]);
      return { ...user, deletion_requested_at: null, time_zone: null };
    });
    if (row.deletion_requested_at) {
      throw new AppError("forbidden", "This account is being deleted.");
    }
    request.auth = {
      userId: row.id,
      clerkUserId,
      timeZone: row.time_zone ?? "UTC",
      onboardingStatus: row.onboarding_status,
    };
  };
}

export function requireAuth(request: FastifyRequest): AuthContext {
  if (!request.auth) throw new AppError("unauthenticated", "Sign in to continue.");
  return request.auth;
}

/** Runs `fn` inside a transaction scoped (by RLS) to the authenticated user. */
export function userTx<T>(deps: AppDeps, auth: AuthContext, fn: (client: Client) => Promise<T>): Promise<T> {
  return withUser(deps.db.api, { userId: auth.userId, clerkUserId: auth.clerkUserId }, fn);
}

export function today(deps: AppDeps, auth: AuthContext): string {
  return localDate(deps.now(), auth.timeZone);
}

export function parse<S extends z.ZodType>(schema: S, value: unknown): z.infer<S> {
  const result = schema.safeParse(value);
  if (!result.success) throw fromZod(result.error);
  return result.data;
}

export const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

export function idParam(request: FastifyRequest, name = "id"): string {
  const value = (request.params as Record<string, unknown>)[name];
  // A malformed id is indistinguishable from someone else's id: both are "not found".
  if (typeof value !== "string" || !UUID.test(value)) throw new AppError("not_found", "That item was not found.");
  return value;
}

/**
 * Replays the stored response for a repeated Idempotency-Key, or runs `fn` and
 * stores its response in the same transaction. Used for operations clients
 * retry from an offline queue.
 */
export async function idempotent<T extends object>(
  client: Client,
  request: FastifyRequest,
  reply: FastifyReply,
  auth: AuthContext,
  fn: () => Promise<{ status: number; body: T }>,
): Promise<T> {
  const key = request.headers["idempotency-key"];
  if (typeof key !== "string" || key.length === 0) {
    const result = await fn();
    reply.status(result.status);
    return result.body;
  }
  if (key.length < 8 || key.length > 100) {
    throw new AppError("validation_failed", "Idempotency-Key must be 8 to 100 characters.");
  }
  // The concrete path, not the route template: a key reused on another task must not replay this one.
  const route = `${request.method} ${request.url.split("?")[0]}`;
  // Serialise concurrent requests carrying the same key.
  await client.query("SELECT pg_advisory_xact_lock(hashtextextended($1, 0))", [`${auth.userId}:${key}`]);
  const stored = await client.query<{ route: string; status_code: number; response: T }>(
    "SELECT route, status_code, response FROM idempotency_keys WHERE user_id = $1 AND key = $2",
    [auth.userId, key],
  );
  const previous = stored.rows[0];
  if (previous) {
    if (previous.route !== route) {
      throw new AppError("conflict", "This Idempotency-Key was already used for a different request.");
    }
    reply.header("idempotent-replay", "true");
    reply.status(previous.status_code);
    return previous.response;
  }
  const result = await fn();
  await client.query(
    "INSERT INTO idempotency_keys (user_id, key, route, status_code, response) VALUES ($1, $2, $3, $4, $5)",
    [auth.userId, key, route, result.status, JSON.stringify(result.body)],
  );
  reply.status(result.status);
  return result.body;
}
