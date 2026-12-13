import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { AUTHORIZED_PARTY, type TestContext, createTestApp, newClerkId, otherKeys, signIn, signToken } from "../helpers.ts";

let ctx: TestContext;
beforeAll(async () => {
  ctx = await createTestApp();
});
afterAll(async () => ctx.close());

const get = (token?: string) =>
  ctx.app.inject({ method: "GET", url: "/v1/me", headers: token === undefined ? {} : { authorization: `Bearer ${token}` } });

describe("Clerk session verification", () => {
  it("rejects requests without a token", async () => {
    const response = await get();
    expect(response.statusCode).toBe(401);
    expect(response.json().error.code).toBe("unauthenticated");
  });

  it("rejects malformed tokens", async () => {
    expect((await get("not-a-jwt")).statusCode).toBe(401);
    expect((await ctx.app.inject({ method: "GET", url: "/v1/me", headers: { authorization: "Basic abc" } })).statusCode).toBe(401);
  });

  it("rejects expired tokens", async () => {
    const token = await signToken(newClerkId(), { expiresIn: -120 });
    expect((await get(token)).statusCode).toBe(401);
  });

  it("rejects tokens that aren't valid yet", async () => {
    const token = await signToken(newClerkId(), { notBefore: 600 });
    expect((await get(token)).statusCode).toBe(401);
  });

  it("rejects tokens signed by another key", async () => {
    const token = await signToken(newClerkId(), { key: otherKeys.privateKey });
    expect((await get(token)).statusCode).toBe(401);
  });

  it("rejects tokens from another issuer", async () => {
    const token = await signToken(newClerkId(), { issuer: "https://evil.example" });
    expect((await get(token)).statusCode).toBe(401);
  });

  it("rejects an unexpected authorized party", async () => {
    expect((await get(await signToken(newClerkId(), { azp: "https://evil.example" }))).statusCode).toBe(401);
    expect((await get(await signToken(newClerkId(), { azp: AUTHORIZED_PARTY }))).statusCode).toBe(200);
  });

  it("rejects pending sessions", async () => {
    const response = await get(await signToken(newClerkId(), { sts: "pending" }));
    expect(response.statusCode).toBe(403);
  });

  it("rejects subjects that aren't Clerk users", async () => {
    expect((await get(await signToken("org_123"))).statusCode).toBe(401);
  });

  it("creates the internal user on first contact and reuses it", async () => {
    const clerkUserId = newClerkId();
    const token = await signToken(clerkUserId);
    expect((await get(token)).statusCode).toBe(200);
    expect((await get(token)).statusCode).toBe(200);
    const rows = await ctx.db.owner.query("SELECT id FROM users WHERE clerk_user_id = $1", [clerkUserId]);
    expect(rows.rowCount).toBe(1);
  });

  it("creates exactly one user under concurrent first requests", async () => {
    const clerkUserId = newClerkId();
    const token = await signToken(clerkUserId);
    const responses = await Promise.all(Array.from({ length: 8 }, () => get(token)));
    expect(responses.every((r) => r.statusCode === 200)).toBe(true);
    const rows = await ctx.db.owner.query("SELECT id FROM users WHERE clerk_user_id = $1", [clerkUserId]);
    expect(rows.rowCount).toBe(1);
  });

  it("never stores passwords or tokens", async () => {
    const columns = await ctx.db.owner.query<{ column_name: string }>(
      "SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND column_name ~* '(password|secret|api_key|^token$|_token$)'",
    );
    expect(columns.rows.map((r) => r.column_name)).toEqual([]);
  });

  it("ignores user ids supplied by the client", async () => {
    const victim = await signIn(ctx);
    const attacker = await signIn(ctx);
    await victim.call("POST", "/v1/tasks", { title: "Victim task", date: "2026-12-13" });
    const response = await attacker.call("GET", `/v1/task-instances?from=2026-12-01&to=2026-12-31&userId=${victim.userId}`, undefined, {
      "x-user-id": victim.userId,
    });
    expect(response.status).toBe(200);
    expect(response.body.items).toHaveLength(0);
  });
});
