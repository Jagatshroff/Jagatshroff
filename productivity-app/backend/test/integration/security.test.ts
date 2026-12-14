/**
 * Adversarial tests: what an attacker with a valid account (or none) tries
 * against the API. Each block is a class of attack from the OWASP API
 * Security Top 10. Everything runs through the full Fastify pipeline.
 */
import { createHmac, randomUUID } from "node:crypto";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { SignJWT, exportSPKI, generateKeyPair } from "jose";
import { type TestContext, ISSUER, createTestApp, newClerkId, signIn, signToken } from "../helpers.ts";

type User = Awaited<ReturnType<typeof signIn>>;
const DAY = "2026-12-13";

let ctx: TestContext;
let a: User;
let b: User;
const owned: Record<string, string> = {};

beforeAll(async () => {
  ctx = await createTestApp({ config: { CLERK_WEBHOOK_SIGNING_SECRET: `whsec_${Buffer.from("test-secret-for-webhooks-123456").toString("base64")}` } });
  ctx.clock.now = new Date(`${DAY}T12:00:00Z`);
  a = await signIn(ctx, { displayName: "Alice" });
  b = await signIn(ctx, { displayName: "Bob" });

  // Alice creates one of everything.
  const task = await a.call("POST", "/v1/tasks", { title: "Alice private task", date: DAY, subtasks: [{ title: "step" }] });
  owned.task = task.body.id;
  owned.subtask = task.body.subtasks?.[0]?.id ?? (await a.call("POST", `/v1/tasks/${task.body.id}/subtasks`, { title: "step" })).body.id;
  const instances = await a.call("GET", `/v1/task-instances?from=${DAY}&to=${DAY}`);
  owned.instance = instances.body.items[0].id;
  const habit = await a.call("POST", "/v1/habits", { name: "Water", measurement: "binary", frequency: { type: "daily" } });
  owned.habit = habit.body.id;
  const goal = await a.call("POST", "/v1/goals", { name: "Finish course", category: "academic", measurement: "milestones", milestones: [{ title: "Unit 1" }] });
  owned.goal = goal.body.id;
  owned.milestone = goal.body.milestones[0].id;
  const routine = await a.call("POST", "/v1/routines", { name: "Morning" });
  owned.routine = routine.body.id;
  const activity = await a.call("POST", `/v1/routines/${routine.body.id}/activities`, { name: "Stretch", startTime: "07:00", endTime: "07:15", days: [1, 2, 3, 4, 5, 6, 7] });
  owned.activity = activity.body.id;
  const bGoal = await a.call("POST", "/v1/behaviour/goals", { label: "Scrolling", approach: "reduce", triggers: [{ kind: "boredom" }] });
  owned.behaviourGoal = bGoal.body.id;
  owned.trigger = bGoal.body.triggers[0].id;
  const log = await a.call("POST", `/v1/behaviour/goals/${bGoal.body.id}/logs`, { kind: "urge", occurredAt: `${DAY}T10:00:00Z`, note: "secret note" });
  owned.behaviourLog = log.body.id;
  owned.focus = randomUUID();
  await a.call("POST", "/v1/focus-sessions", { clientSessionId: owned.focus, mode: "standard", plannedSeconds: 1500, startedAt: `${DAY}T11:00:00Z` });
  for (const [name, id] of Object.entries(owned)) if (!id) throw new Error(`setup failed for ${name}`);
});
afterAll(async () => ctx.close());

describe("broken object-level authorisation (another user's ids)", () => {
  const attempts: [string, string, () => string, unknown?][] = [
    ["GET", "task", () => `/v1/tasks/${owned.task}`],
    ["PATCH", "task", () => `/v1/tasks/${owned.task}`, { title: "pwned", expectedVersion: 1 }],
    ["DELETE", "task", () => `/v1/tasks/${owned.task}`],
    ["POST", "task duplicate", () => `/v1/tasks/${owned.task}/duplicate`, {}],
    ["POST", "task subtask", () => `/v1/tasks/${owned.task}/subtasks`, { title: "x" }],
    ["PATCH", "subtask", () => `/v1/subtasks/${owned.subtask}`, { done: true }],
    ["DELETE", "subtask", () => `/v1/subtasks/${owned.subtask}`],
    ["POST", "instance complete", () => `/v1/task-instances/${owned.instance}/complete`, {}],
    ["POST", "instance uncomplete", () => `/v1/task-instances/${owned.instance}/uncomplete`, {}],
    ["POST", "instance skip", () => `/v1/task-instances/${owned.instance}/skip`, {}],
    ["POST", "instance reschedule", () => `/v1/task-instances/${owned.instance}/reschedule`, { date: "2026-12-20" }],
    ["PATCH", "habit", () => `/v1/habits/${owned.habit}`, { name: "x" }],
    ["DELETE", "habit", () => `/v1/habits/${owned.habit}`],
    ["PUT", "habit log", () => `/v1/habits/${owned.habit}/logs/${DAY}`, {}],
    ["DELETE", "habit log", () => `/v1/habits/${owned.habit}/logs/${DAY}`],
    ["GET", "habit history", () => `/v1/habits/${owned.habit}/history?from=2026-12-01&to=${DAY}`],
    ["GET", "goal", () => `/v1/goals/${owned.goal}`],
    ["PATCH", "goal", () => `/v1/goals/${owned.goal}`, { name: "x" }],
    ["DELETE", "goal", () => `/v1/goals/${owned.goal}`],
    ["POST", "goal milestone", () => `/v1/goals/${owned.goal}/milestones`, { title: "x" }],
    ["POST", "goal progress", () => `/v1/goals/${owned.goal}/progress`, { value: 5 }],
    ["PATCH", "milestone", () => `/v1/milestones/${owned.milestone}`, { done: true }],
    ["DELETE", "milestone", () => `/v1/milestones/${owned.milestone}`],
    ["PATCH", "routine", () => `/v1/routines/${owned.routine}`, { name: "x" }],
    ["DELETE", "routine", () => `/v1/routines/${owned.routine}`],
    ["POST", "routine activity", () => `/v1/routines/${owned.routine}/activities`, { name: "x", startTime: "08:00", endTime: "08:10", days: [1] }],
    ["POST", "routine reorder", () => `/v1/routines/${owned.routine}/reorder`, { activityIds: [owned.activity] }],
    ["PATCH", "activity", () => `/v1/routine-activities/${owned.activity}`, { name: "x", startTime: "07:00", endTime: "07:15", days: [1] }],
    ["DELETE", "activity", () => `/v1/routine-activities/${owned.activity}`],
    ["PUT", "activity log", () => `/v1/routine-activities/${owned.activity}/logs/${DAY}`, { status: "completed" }],
    ["DELETE", "activity log", () => `/v1/routine-activities/${owned.activity}/logs/${DAY}`],
    ["PATCH", "behaviour goal", () => `/v1/behaviour/goals/${owned.behaviourGoal}`, { label: "x" }],
    ["DELETE", "behaviour goal", () => `/v1/behaviour/goals/${owned.behaviourGoal}`],
    ["POST", "behaviour trigger", () => `/v1/behaviour/goals/${owned.behaviourGoal}/triggers`, { kind: "stress" }],
    ["GET", "behaviour logs", () => `/v1/behaviour/goals/${owned.behaviourGoal}/logs`],
    ["POST", "behaviour log", () => `/v1/behaviour/goals/${owned.behaviourGoal}/logs`, { kind: "urge", occurredAt: `${DAY}T10:00:00Z` }],
    ["GET", "behaviour insights", () => `/v1/behaviour/goals/${owned.behaviourGoal}/insights`],
    ["DELETE", "behaviour trigger", () => `/v1/behaviour/triggers/${owned.trigger}`],
    ["DELETE", "behaviour log", () => `/v1/behaviour/logs/${owned.behaviourLog}`],
    ["POST", "focus finish", () => `/v1/focus-sessions/${owned.focus}/finish`, { status: "completed", endedAt: `${DAY}T11:25:00Z` }],
    ["PATCH", "focus reflection", () => `/v1/focus-sessions/${owned.focus}/reflection`, { rating: 5 }],
  ];

  it.each(attempts)("%s on Alice's %s is refused for Bob", async (method, _name, path, body) => {
    const response = await b.call(method as "GET", path(), body);
    expect([400, 404, 422]).toContain(response.status);
    expect(JSON.stringify(response.body ?? {})).not.toContain("Alice");
    expect(JSON.stringify(response.body ?? {})).not.toContain("secret note");
  });

  it("left every one of Alice's records as it was", async () => {
    expect((await a.call("GET", `/v1/tasks/${owned.task}`)).body.title).toBe("Alice private task");
    expect((await a.call("GET", `/v1/goals/${owned.goal}`)).status).toBe(200);
    expect((await a.call("GET", "/v1/habits")).body.habits).toHaveLength(1);
    expect((await a.call("GET", "/v1/routines")).body.routines?.[0]?.activities ?? (await a.call("GET", "/v1/routines")).body.items).toBeTruthy();
    const logs = await a.call("GET", `/v1/behaviour/goals/${owned.behaviourGoal}/logs`);
    expect(JSON.stringify(logs.body)).toContain("secret note");
  });

  it("can't take over another user's record by sending its id on create", async () => {
    const attempts = [
      ["/v1/tasks", { id: owned.task, title: "mine now", date: DAY }],
      ["/v1/habits", { id: owned.habit, name: "mine", measurement: "binary", frequency: { type: "daily" } }],
      ["/v1/goals", { id: owned.goal, name: "mine", category: "academic", measurement: "milestones" }],
    ] as const;
    for (const [path, body] of attempts) {
      const response = await b.call("POST", path, body);
      expect(response.status, path).toBe(409);
      expect(JSON.stringify(response.body), path).not.toContain("Alice");
    }
    const myGoal = await b.call("POST", "/v1/behaviour/goals", { label: "Mine", approach: "stop" });
    const log = await b.call("POST", `/v1/behaviour/goals/${myGoal.body.id}/logs`, { id: owned.behaviourLog, kind: "urge", occurredAt: `${DAY}T10:00:00Z` });
    expect(log.status).toBe(409);
    expect((await a.call("GET", `/v1/tasks/${owned.task}`)).body.title).toBe("Alice private task");
  });

  it("can't link another user's goal or triggers to your own records", async () => {
    expect([400, 404]).toContain((await b.call("POST", "/v1/tasks", { title: "t", date: DAY, goalId: owned.goal })).status);
    expect([400, 404]).toContain((await b.call("POST", "/v1/habits", { name: "h", measurement: "binary", frequency: { type: "daily" }, goalId: owned.goal })).status);
    const myGoal = await b.call("POST", "/v1/behaviour/goals", { label: "Mine 2", approach: "stop" });
    const log = await b.call("POST", `/v1/behaviour/goals/${myGoal.body.id}/logs`, { kind: "urge", occurredAt: `${DAY}T10:00:00Z`, triggerIds: [owned.trigger] });
    expect(log.status).toBe(400);
  });

  it("can't reorder another user's activities into your own routine", async () => {
    const mine = await b.call("POST", "/v1/routines", { name: "Bob's" });
    const response = await b.call("POST", `/v1/routines/${mine.body.id}/reorder`, { activityIds: [owned.activity] });
    expect([400, 404]).toContain(response.status);
  });

  it("export and reports contain only the caller's data", async () => {
    const exported = JSON.stringify((await b.call("GET", "/v1/me/export")).body);
    for (const id of Object.values(owned)) expect(exported).not.toContain(id);
    expect(exported).not.toContain("Alice");
    const report = JSON.stringify((await b.call("GET", `/v1/reports/week?date=${DAY}`)).body);
    expect(report).not.toContain("Alice private task");
  });
});

describe("mass assignment and client-controlled fields", () => {
  it("ignores user ids, points and server fields in bodies", async () => {
    const task = await b.call("POST", "/v1/tasks", { title: "mine", date: DAY, userId: a.userId, user_id: a.userId, points: 999 });
    expect(task.status).toBe(201);
    const row = await ctx.db.owner.query("SELECT user_id FROM tasks WHERE id = $1", [task.body.id]);
    expect(row.rows[0].user_id).toBe(b.userId);
    const profile = await b.call("PATCH", "/v1/me/profile", { displayName: "Bob", clerkUserId: a.clerkUserId, userId: a.userId });
    expect(profile.status).toBe(200);
    const me = await b.call("GET", "/v1/me");
    expect(JSON.stringify(me.body)).not.toContain(a.clerkUserId);
  });

  it("refuses avatar urls that aren't https", async () => {
    for (const avatarUrl of ["javascript:alert(1)", "http://tracker.example/p.png", "file:///etc/passwd", "data:text/html,hi"]) {
      expect((await b.call("PATCH", "/v1/me/profile", { avatarUrl })).status, avatarUrl).toBe(400);
    }
  });
});

describe("injection and malformed input", () => {
  it("treats SQL metacharacters in search and filters as data", async () => {
    for (const q of ["' OR 1=1 --", "%", "_", "\\", "'; DROP TABLE tasks; --", "\u0000"]) {
      const response = await b.call("GET", `/v1/task-instances?from=${DAY}&to=${DAY}&q=${encodeURIComponent(q)}`);
      expect([200, 400]).toContain(response.status);
      expect(JSON.stringify(response.body)).not.toContain("Alice");
    }
    const injected = await b.call("GET", `/v1/task-instances?from=${DAY}&to=${DAY}&category=${encodeURIComponent("x' OR '1'='1")}`);
    expect([200, 400]).toContain(injected.status);
    if (injected.status === 200) expect(injected.body.items).toHaveLength(0);
  });

  it("answers bad ids, dates and numbers with 4xx, never 500", async () => {
    const probes: [string, string, unknown?][] = [
      ["GET", "/v1/tasks/1' OR '1'='1"],
      ["GET", "/v1/tasks/not-a-uuid"],
      ["GET", `/v1/tasks/${"a".repeat(5000)}`],
      ["PUT", `/v1/habits/${owned.habit}/logs/2026-13-45`, {}],
      ["GET", "/v1/task-instances?from=2026-02-30&to=2026-03-01"],
      ["GET", "/v1/task-instances?from=2026-01-01&to=2027-12-31"],
      ["GET", "/v1/leaderboard?limit=1000000&offset=-5"],
      ["GET", "/v1/reports/decade?date=2026-12-13"],
      ["GET", "/v1/reports/week?date=99999-01-01"],
      ["POST", "/v1/tasks", { title: "x".repeat(10_000), date: DAY }],
      ["POST", "/v1/tasks", { title: { $gt: "" }, date: DAY }],
      ["POST", "/v1/tasks", { title: "t", date: DAY, subtasks: Array.from({ length: 500 }, () => ({ title: "s" })) }],
      ["POST", "/v1/goals/" + randomUUID() + "/progress", { value: Number.MAX_VALUE }],
      ["POST", "/v1/focus-sessions", { clientSessionId: randomUUID(), mode: "standard", plannedSeconds: -1, startedAt: `${DAY}T11:00:00Z` }],
      ["POST", "/v1/focus-sessions", { clientSessionId: randomUUID(), mode: "standard", plannedSeconds: 1e12, startedAt: `${DAY}T11:00:00Z` }],
      ["PUT", "/v1/onboarding/sections/__proto__", { answers: {} }],
    ];
    for (const [method, url, body] of probes) {
      const response = await b.call(method as "GET", url, body);
      expect(response.status, `${method} ${url.slice(0, 80)}`).toBeGreaterThanOrEqual(400);
      expect(response.status, `${method} ${url.slice(0, 80)}`).toBeLessThan(500);
    }
  });

  it("rejects prototype pollution payloads without effect", async () => {
    const response = await ctx.app.inject({
      method: "POST",
      url: "/v1/tasks",
      headers: { authorization: `Bearer ${b.token}`, "content-type": "application/json" },
      payload: '{"title":"p","date":"2026-12-13","__proto__":{"polluted":true},"constructor":{"prototype":{"polluted":true}}}',
    });
    expect(response.statusCode).toBeLessThan(500);
    expect(({} as Record<string, unknown>).polluted).toBeUndefined();
  });

  it("answers malformed JSON and wrong content types without a stack trace", async () => {
    const broken = await ctx.app.inject({
      method: "POST",
      url: "/v1/tasks",
      headers: { authorization: `Bearer ${b.token}`, "content-type": "application/json" },
      payload: '{"title": "x", ',
    });
    expect(broken.statusCode).toBe(400);
    expect(broken.body).not.toMatch(/at \w+ \(|node_modules|\.ts:\d+/);
    const xml = await ctx.app.inject({
      method: "POST",
      url: "/v1/tasks",
      headers: { authorization: `Bearer ${b.token}`, "content-type": "application/xml" },
      payload: "<task/>",
    });
    expect(xml.statusCode).toBe(415);
  });

  it("refuses oversized bodies", async () => {
    const response = await ctx.app.inject({
      method: "POST",
      url: "/v1/tasks",
      headers: { authorization: `Bearer ${b.token}`, "content-type": "application/json" },
      payload: JSON.stringify({ title: "big", date: DAY, notes: "x".repeat(300 * 1024) }),
    });
    expect(response.statusCode).toBe(413);
  });
});

describe("authentication attacks", () => {
  const call = (authorization?: string) =>
    ctx.app.inject({ method: "GET", url: "/v1/me", headers: authorization === undefined ? {} : { authorization } });

  it("refuses unsigned (alg: none) tokens", async () => {
    const header = Buffer.from(JSON.stringify({ alg: "none", typ: "JWT" })).toString("base64url");
    const now = Math.floor(Date.now() / 1000);
    const payload = Buffer.from(JSON.stringify({ sub: a.clerkUserId, iss: ISSUER, iat: now, nbf: now, exp: now + 60 })).toString("base64url");
    expect((await call(`Bearer ${header}.${payload}.`)).statusCode).toBe(401);
    expect((await call(`Bearer ${header}.${payload}.x`)).statusCode).toBe(401);
  });

  it("refuses HS256 tokens signed with the public key (algorithm confusion)", async () => {
    const pem = ctx.deps.config.CLERK_JWT_KEY!;
    const now = Math.floor(Date.now() / 1000);
    const token = await new SignJWT({ sid: "sess_x" })
      .setProtectedHeader({ alg: "HS256", typ: "JWT" })
      .setSubject(a.clerkUserId)
      .setIssuer(ISSUER)
      .setIssuedAt(now)
      .setNotBefore(now)
      .setExpirationTime(now + 60)
      .sign(new TextEncoder().encode(pem));
    expect((await call(`Bearer ${token}`)).statusCode).toBe(401);
  });

  it("refuses tokens for a different issuer signed by an attacker key with an embedded jwk", async () => {
    const attacker = await generateKeyPair("RS256", { extractable: true });
    const jwk = await import("jose").then((j) => j.exportJWK(attacker.publicKey));
    const now = Math.floor(Date.now() / 1000);
    const token = await new SignJWT({ sid: "sess_x" })
      .setProtectedHeader({ alg: "RS256", jwk, typ: "JWT" })
      .setSubject(a.clerkUserId)
      .setIssuer(ISSUER)
      .setIssuedAt(now)
      .setNotBefore(now)
      .setExpirationTime(now + 60)
      .sign(attacker.privateKey);
    expect((await call(`Bearer ${token}`)).statusCode).toBe(401);
    void exportSPKI;
  });

  it("refuses a valid token with a tampered subject", async () => {
    const [h, p, s] = a.token.split(".");
    const claims = JSON.parse(Buffer.from(p!, "base64url").toString());
    claims.sub = b.clerkUserId;
    const forged = `${h}.${Buffer.from(JSON.stringify(claims)).toString("base64url")}.${s}`;
    expect((await call(`Bearer ${forged}`)).statusCode).toBe(401);
  });

  it("handles odd Authorization headers without errors", async () => {
    for (const header of ["", "Bearer", "Bearer ", "Basic dXNlcjpwYXNz", `bearer ${a.token}x`, `Bearer ${a.token} ${a.token}`, `Bearer ${"a".repeat(20_000)}.b.c`]) {
      const response = await call(header);
      expect(response.statusCode, header.slice(0, 30)).toBe(401);
    }
  });

  it("limits repeated requests with invalid tokens", async () => {
    const limited = await createTestApp({ config: { AUTH_FAILURES_PER_MINUTE: "20" } });
    try {
      let last = 0;
      for (let i = 0; i < 400; i++) {
        last = (await limited.app.inject({ method: "GET", url: "/v1/me", headers: { authorization: "Bearer a.b.c" }, remoteAddress: "203.0.113.9" })).statusCode;
        if (last === 429) break;
      }
      expect(last).toBe(429);
      // Another address is unaffected.
      const other = await limited.app.inject({ method: "GET", url: "/v1/me", headers: { authorization: "Bearer a.b.c" }, remoteAddress: "203.0.113.10" });
      expect(other.statusCode).toBe(401);
    } finally {
      await limited.close();
    }
  });

  it("a token for a deleted account can't bring it back with someone else's data", async () => {
    const c = await signIn(ctx);
    expect((await c.call("DELETE", "/v1/me")).status).toBe(204);
    const again = await c.call("GET", "/v1/me");
    expect(JSON.stringify(again.body)).not.toContain("Alice");
  });
});

describe("idempotency keys", () => {
  it("a key reused on a different resource doesn't replay the first answer", async () => {
    await b.call("POST", "/v1/tasks", { title: "one", date: DAY });
    await b.call("POST", "/v1/tasks", { title: "two", date: DAY });
    const items = (await b.call("GET", `/v1/task-instances?from=${DAY}&to=${DAY}&q=${encodeURIComponent("o")}`)).body.items;
    const [first, second] = items.filter((x: { title: string }) => x.title === "one" || x.title === "two");
    const key = `key-${randomUUID()}`;
    const one = await b.call("POST", `/v1/task-instances/${first.id}/complete`, {}, { "idempotency-key": key });
    expect(one.status).toBeLessThan(300);
    const two = await b.call("POST", `/v1/task-instances/${second.id}/complete`, {}, { "idempotency-key": key });
    expect(two.status).toBe(409);
    expect(two.headers["idempotent-replay"]).toBeUndefined();
  });

  it("another user's key is independent", async () => {
    const key = `shared-${randomUUID()}`;
    const mine = await b.call("POST", "/v1/tasks", { title: "kb", date: DAY }, { "idempotency-key": key });
    const theirs = await a.call("POST", "/v1/tasks", { title: "ka", date: DAY }, { "idempotency-key": key });
    expect(theirs.status).toBe(201);
    expect(theirs.body.id).not.toBe(mine.body.id);
  });
});

describe("transport and headers", () => {
  it("sends hardening headers and no framework fingerprint", async () => {
    const response = await ctx.app.inject({ method: "GET", url: "/health" });
    expect(response.headers["x-content-type-options"]).toBe("nosniff");
    expect(response.headers["x-powered-by"]).toBeUndefined();
    expect(response.headers["strict-transport-security"]).toBeDefined();
  });

  it("doesn't allow cross-origin browser reads", async () => {
    const response = await ctx.app.inject({ method: "GET", url: "/v1/me", headers: { origin: "https://evil.example", authorization: `Bearer ${b.token}` } });
    expect(response.headers["access-control-allow-origin"]).toBeUndefined();
    const preflight = await ctx.app.inject({ method: "OPTIONS", url: "/v1/me", headers: { origin: "https://evil.example", "access-control-request-method": "DELETE" } });
    expect(preflight.headers["access-control-allow-origin"]).toBeUndefined();
  });

  it("marks personal responses as not cacheable", async () => {
    for (const url of ["/v1/me", "/v1/me/export", "/v1/behaviour/goals", "/v1/premium/entitlement"]) {
      const response = await ctx.app.inject({ method: "GET", url, headers: { authorization: `Bearer ${b.token}` } });
      expect(response.headers["cache-control"], url).toMatch(/no-store/);
    }
  });
});

describe("webhook", () => {
  const send = (headers: Record<string, string>, payload: string) =>
    ctx.app.inject({ method: "POST", url: "/webhooks/clerk", headers: { "content-type": "application/json", ...headers }, payload });

  it("refuses unsigned and forged deliveries", async () => {
    const body = JSON.stringify({ type: "user.deleted", data: { id: a.clerkUserId, deleted: true } });
    expect((await send({}, body)).statusCode).toBeGreaterThanOrEqual(400);
    const id = "msg_1";
    const timestamp = `${Math.floor(Date.now() / 1000)}`;
    const forged = createHmac("sha256", "wrong-secret").update(`${id}.${timestamp}.${body}`).digest("base64");
    expect((await send({ "svix-id": id, "svix-timestamp": timestamp, "svix-signature": `v1,${forged}` }, body)).statusCode).toBeGreaterThanOrEqual(400);
    expect((await a.call("GET", "/v1/me")).status).toBe(200);
  });
});

describe("leaderboard privacy", () => {
  it("exposes only rank, points, display name and avatar", async () => {
    const board = await b.call("GET", "/v1/leaderboard?limit=50");
    const text = JSON.stringify(board.body);
    expect(text).not.toContain(a.userId);
    expect(text).not.toContain(a.clerkUserId);
    expect(text).not.toMatch(/user_[a-z0-9]{10,}/i);
  });

  it("keeps hidden users off the board for everyone else", async () => {
    await a.call("PATCH", "/v1/me/preferences", { leaderboardVisible: false });
    const board = await b.call("GET", "/v1/leaderboard?limit=100");
    expect(JSON.stringify(board.body)).not.toContain("Alice");
    await a.call("PATCH", "/v1/me/preferences", { leaderboardVisible: true });
  });
});

describe("reporting leaderboard names", () => {
  it("hides a reported name from the reporter at once and from everyone after three reports", async () => {
    const offender = await signIn(ctx, { displayName: "Rude Name" });
    const task = await offender.call("POST", "/v1/tasks", { title: "t", date: DAY });
    const instance = (await offender.call("GET", `/v1/task-instances?from=${DAY}&to=${DAY}`)).body.items.find((x: { taskId: string }) => x.taskId === task.body.id);
    await offender.call("POST", `/v1/task-instances/${instance.id}/complete`, {});
    const entryOf = async (user: User) =>
      (await user.call("GET", "/v1/leaderboard?limit=100")).body.entries.find((e: { displayName: string; entryId: string; nameHidden: boolean }) => e.entryId === target);
    const board = await b.call("GET", "/v1/leaderboard?limit=100");
    const target = board.body.entries.find((e: { displayName: string }) => e.displayName === "Rude Name").entryId as string;
    expect(target).toMatch(/^[0-9a-f-]{36}$/);
    expect(target).not.toBe(offender.userId);

    expect((await offender.call("POST", "/v1/leaderboard/reports", { entryId: target, reason: "spam" })).status).toBe(400);
    expect((await b.call("POST", "/v1/leaderboard/reports", { entryId: target, reason: "offensive" })).status).toBe(204);
    expect((await entryOf(b)).displayName).toBe("Ascend member");
    expect((await entryOf(a)).displayName).toBe("Rude Name");

    const c = await signIn(ctx);
    const d = await signIn(ctx);
    await c.call("POST", "/v1/leaderboard/reports", { entryId: target, reason: "offensive" });
    // Reporting twice counts once.
    await b.call("POST", "/v1/leaderboard/reports", { entryId: target, reason: "offensive" });
    expect((await entryOf(a)).displayName).toBe("Rude Name");
    await d.call("POST", "/v1/leaderboard/reports", { entryId: target, reason: "offensive" });
    expect((await entryOf(a)).displayName).toBe("Ascend member");
    // The owner still sees their own name, and changing it starts over.
    expect((await entryOf(offender)).displayName).toBe("Rude Name");
    await offender.call("PATCH", "/v1/me/profile", { displayName: "Kind Name" });
    expect((await entryOf(a)).displayName).toBe("Kind Name");
  });

  it("keeps who reported whom private and refuses unknown entries", async () => {
    await expect(ctx.db.api.query("SELECT * FROM leaderboard_name_reports")).resolves.toMatchObject({ rowCount: 0 });
    expect((await b.call("POST", "/v1/leaderboard/reports", { entryId: randomUUID(), reason: "spam" })).status).toBe(404);
    expect((await b.call("POST", "/v1/leaderboard/reports", { entryId: owned.task, reason: "spam" })).status).toBe(404);
    expect((await b.call("POST", "/v1/leaderboard/reports", { entryId: randomUUID(), reason: "spam", reporterId: a.userId })).status).toBe(400);
  });
});

describe("public pages", () => {
  it("serves the privacy policy and account deletion pages without sign-in", async () => {
    for (const url of ["/privacy", "/delete-account"]) {
      const response = await ctx.app.inject({ method: "GET", url });
      expect(response.statusCode, url).toBe(200);
      expect(response.headers["content-type"]).toMatch(/text\/html/);
      expect(response.body).toContain("Ascend");
      expect(response.body).not.toMatch(/<script/i);
    }
    expect((await ctx.app.inject({ method: "GET", url: "/privacy" })).body).toContain("Anthropic");
    expect((await ctx.app.inject({ method: "GET", url: "/delete-account" })).body).toContain("Delete my account");
  });
});

describe("display names", () => {
  it("refuses control and bidirectional override characters", async () => {
    for (const displayName of ["Bob‮evil", "a\u0000b", "line\nbreak", "zero​width"]) {
      expect((await b.call("PATCH", "/v1/me/profile", { displayName })).status, JSON.stringify(displayName)).toBe(400);
    }
  });
});

void newClerkId;
void signToken;
