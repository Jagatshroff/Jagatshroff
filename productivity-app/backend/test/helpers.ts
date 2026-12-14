import { randomBytes, randomUUID } from "node:crypto";
import type { FastifyInstance } from "fastify";
import { SignJWT, exportSPKI, generateKeyPair } from "jose";
import { buildApp } from "../src/app.ts";
import type { PlanAi } from "../src/ai/planner-ai.ts";
import { createClerkVerifier } from "../src/auth/clerk.ts";
import { type AppConfig, loadConfig } from "../src/config.ts";
import { type Database, createDatabase } from "../src/db/pool.ts";
import type { AppDeps, IdentityAdmin } from "../src/http/context.ts";
import { FieldCipher } from "../src/lib/crypto.ts";
import type { PlayBilling } from "../src/billing/service.ts";
import type { PushVerifier } from "../src/billing/pubsub.ts";

export const ISSUER = "https://test-instance.clerk.accounts.dev";
export const AUTHORIZED_PARTY = "https://app.example.test";

const keys = await generateKeyPair("RS256", { extractable: true });
export const otherKeys = await generateKeyPair("RS256", { extractable: true });
const publicPem = await exportSPKI(keys.publicKey);

/** Signs a Clerk-shaped session token with the test key (or another key). */
export async function signToken(
  sub: string,
  options: { expiresIn?: number; notBefore?: number; azp?: string; sts?: string; key?: CryptoKey; issuer?: string } = {},
) {
  const now = Math.floor(Date.now() / 1000);
  const claims: Record<string, unknown> = { sid: `sess_${sub.slice(5)}`, v: 2 };
  if (options.azp) claims.azp = options.azp;
  if (options.sts) claims.sts = options.sts;
  return new SignJWT(claims)
    .setProtectedHeader({ alg: "RS256", kid: "ins_test", typ: "JWT", cat: "cl_B7d4PD111AAA" }) // Clerk session-token category
    .setSubject(sub)
    .setIssuer(options.issuer ?? ISSUER)
    .setIssuedAt(now - 5)
    .setNotBefore(now - 5 + (options.notBefore ?? 0))
    .setExpirationTime(now + (options.expiresIn ?? 60))
    .sign(options.key ?? keys.privateKey);
}

export function newClerkId() {
  return `user_${randomUUID().replaceAll("-", "").slice(0, 24)}`;
}

export interface TestContext {
  app: FastifyInstance;
  deps: AppDeps;
  db: Database;
  clock: { now: Date };
  close(): Promise<void>;
}

export async function createTestApp(
  overrides: {
    config?: Partial<Record<keyof AppConfig, string>>;
    planAi?: PlanAi | null;
    identity?: IdentityAdmin | null;
    logStream?: NodeJS.WritableStream;
    play?: PlayBilling | null;
    pushVerifier?: PushVerifier | null;
  } = {},
): Promise<TestContext> {
  const config = loadConfig({
    NODE_ENV: "test",
    LOG_LEVEL: "silent",
    DATABASE_URL: process.env.TEST_DATABASE_URL,
    DATABASE_OWNER_URL: process.env.TEST_DATABASE_OWNER_URL,
    DATABASE_POOL_MAX: "10",
    CLERK_JWT_KEY: publicPem,
    CLERK_AUTHORIZED_PARTIES: AUTHORIZED_PARTY,
    CLERK_ISSUER: ISSUER,
    FIELD_ENCRYPTION_KEY: randomBytes(32).toString("base64"),
    RATE_LIMIT_PER_MINUTE: "10000",
    AUTH_FAILURES_PER_MINUTE: "10000",
    ...overrides.config,
  });
  const db = createDatabase(config.DATABASE_URL, config.DATABASE_OWNER_URL, config.DATABASE_POOL_MAX);
  const clock = { now: new Date() };
  const deps: AppDeps = {
    config,
    db,
    verifier: createClerkVerifier({
      jwtKey: config.CLERK_JWT_KEY,
      authorizedParties: config.CLERK_AUTHORIZED_PARTIES,
      issuer: config.CLERK_ISSUER,
    }),
    cipher: new FieldCipher(config.FIELD_ENCRYPTION_KEY),
    planAi: overrides.planAi ?? null,
    identity: overrides.identity === undefined ? { deleteUser: async () => undefined } : overrides.identity,
    now: () => clock.now,
    play: overrides.play ?? null,
    pushVerifier: overrides.pushVerifier ?? null,
    ...(overrides.logStream ? { logStream: overrides.logStream } : {}),
  };
  const app = await buildApp(deps);
  await app.ready();
  return {
    app,
    deps,
    db,
    clock,
    async close() {
      await app.close();
      await db.close();
    },
  };
}

/** A signed-in test user with a convenience request helper. */
export async function signIn(ctx: TestContext, options: { timeZone?: string; displayName?: string; profile?: boolean } = {}) {
  const clerkUserId = newClerkId();
  const token = await signToken(clerkUserId);
  const call = async (method: "GET" | "POST" | "PUT" | "PATCH" | "DELETE", url: string, body?: unknown, headers: Record<string, string> = {}) => {
    const response = await ctx.app.inject({
      method,
      url,
      headers: { authorization: `Bearer ${token}`, ...headers },
      ...(body === undefined ? {} : { payload: body as object }),
    });
    return { status: response.statusCode, body: response.body ? (JSON.parse(response.body) as any) : null, headers: response.headers };
  };
  const me = await call("GET", "/v1/me");
  if (me.status !== 200) throw new Error(`sign-in failed: ${me.status} ${JSON.stringify(me.body)}`);
  if (options.profile !== false) {
    const saved = await call("PUT", "/v1/onboarding/sections/profile", {
      answers: { displayName: options.displayName ?? "Test user", ageRange: "18-24", timeZone: options.timeZone ?? "UTC" },
    });
    if (saved.status !== 200) throw new Error(`profile failed: ${saved.status} ${JSON.stringify(saved.body)}`);
  }
  const userId = (await ctx.db.owner.query<{ id: string }>("SELECT id FROM users WHERE clerk_user_id = $1", [clerkUserId])).rows[0]!.id;
  return { clerkUserId, token, userId, call };
}

export function todayUtc(date = new Date()) {
  return date.toISOString().slice(0, 10);
}
