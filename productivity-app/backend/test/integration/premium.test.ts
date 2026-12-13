import { randomBytes } from "node:crypto";
import { mkdtemp, readFile, readdir, rm, stat } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { PassThrough } from "node:stream";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { AdminError, founderCodeStatus, provisionFounderCode, revokeFounderCode } from "../../src/premium/admin.ts";
import { type TestContext, createTestApp, signIn, signToken } from "../helpers.ts";

const PEPPER = randomBytes(32);
const pepperB64 = PEPPER.toString("base64");
let ctx: TestContext;
let dir: string;

beforeAll(async () => {
  ctx = await createTestApp({ config: { REDEMPTION_CODE_PEPPER: pepperB64 } });
  dir = await mkdtemp(path.join(tmpdir(), "ascend-founder-"));
});
beforeEach(() => {
  ctx.clock.now = new Date("2026-12-13T12:00:00Z");
});
afterAll(async () => {
  await rm(dir, { recursive: true, force: true });
  await ctx.close();
});

/** Revokes whatever exists, provisions a new code the way an operator would, and reads it back. */
async function freshCode(): Promise<string> {
  await revokeFounderCode(ctx.db.owner);
  const file = path.join(dir, `code-${randomBytes(4).toString("hex")}.txt`);
  await provisionFounderCode(ctx.db.owner, PEPPER, file);
  const code = (await readFile(file, "utf8")).split("\n")[0]!;
  await rm(file);
  return code;
}

type User = Awaited<ReturnType<typeof signIn>>;
const redeem = (user: User, code: string) => user.call("POST", "/v1/premium/redeem", { code });
const entitlement = (user: User) => user.call("GET", "/v1/premium/entitlement");

async function addPlay(userId: string, type: "google_play_monthly" | "google_play_yearly", days: number, status = "active") {
  await ctx.db.owner.query(
    `INSERT INTO premium_entitlements (user_id, type, source, status, expires_at, play_product_id)
     VALUES ($1, $2, 'google_play', $3, now() + make_interval(days => $4), $2)`,
    [userId, type, status, days],
  );
}

describe("founder code provisioning", () => {
  it("stores only a hash and writes the code to a private file", async () => {
    await revokeFounderCode(ctx.db.owner);
    const file = path.join(dir, "provision.txt");
    const result = await provisionFounderCode(ctx.db.owner, PEPPER, file);
    const code = (await readFile(file, "utf8")).split("\n")[0]!;
    expect(code).toMatch(/^ASCEND-FOUNDER-/);
    expect((await stat(file)).mode & 0o777).toBe(0o600);
    const row = await ctx.db.owner.query("SELECT * FROM redemption_codes WHERE id = $1", [result.id]);
    expect(JSON.stringify(row.rows[0])).not.toContain(code.slice(15, 25));
    expect(row.rows[0].code_hash).toHaveLength(32);
    await rm(file);
  });

  it("refuses to create a second active founder code", async () => {
    await freshCode();
    await expect(provisionFounderCode(ctx.db.owner, PEPPER, path.join(dir, "second.txt"))).rejects.toBeInstanceOf(AdminError);
    expect(await readdir(dir)).not.toContain("second.txt");
    expect((await founderCodeStatus(ctx.db.owner)).filter((c) => c.status !== "revoked")).toHaveLength(1);
  });

  it("won't overwrite an existing file", async () => {
    await revokeFounderCode(ctx.db.owner);
    const file = path.join(dir, "exists.txt");
    await provisionFounderCode(ctx.db.owner, PEPPER, file);
    await revokeFounderCode(ctx.db.owner);
    await expect(provisionFounderCode(ctx.db.owner, PEPPER, file)).rejects.toThrow();
    // Nothing was committed for the failed attempt.
    expect((await founderCodeStatus(ctx.db.owner)).filter((c) => c.status === "available")).toHaveLength(0);
    await rm(file);
  });
});

describe("founder code redemption", () => {
  it("redeems a valid code into permanent Premium bound to the account", async () => {
    const code = await freshCode();
    const user = await signIn(ctx);
    expect((await entitlement(user)).body.hasPremium).toBe(false);

    const res = await redeem(user, code);
    expect(res.status).toBe(200);
    expect(res.body).toMatchObject({
      success: true,
      alreadyActive: false,
      entitlement: { type: "founder_lifetime", status: "active", expiresAt: null },
      premium: { hasPremium: true, entitlementType: "founder_lifetime", source: "founder_code", expiresAt: null },
    });
    expect(JSON.stringify(res.body)).not.toContain(code);

    // Still Premium decades later.
    ctx.clock.now = new Date("2080-01-01T00:00:00Z");
    expect((await entitlement(user)).body).toMatchObject({ hasPremium: true, entitlementType: "founder_lifetime", expiresAt: null });

    const rows = await ctx.db.owner.query("SELECT status, redeemed_by_user_id FROM redemption_codes WHERE status <> 'revoked'");
    expect(rows.rows).toEqual([{ status: "redeemed", redeemed_by_user_id: user.userId }]);
  });

  it("accepts the code typed loosely (lower case, spaces, no prefix)", async () => {
    const code = await freshCode();
    const user = await signIn(ctx);
    const loose = code.replace("ASCEND-FOUNDER-", "").replaceAll("-", " ").toLowerCase();
    expect((await redeem(user, loose)).status).toBe(200);
  });

  it("is single use: a repeat by the same account is a no-op, another account is refused", async () => {
    const code = await freshCode();
    const founder = await signIn(ctx);
    const other = await signIn(ctx);
    expect((await redeem(founder, code)).status).toBe(200);

    const again = await redeem(founder, code);
    expect(again.status).toBe(200);
    expect(again.body.alreadyActive).toBe(true);

    const stolen = await redeem(other, code);
    expect(stolen.status).toBe(422);
    expect(stolen.body.error.message).toBe("That code can't be redeemed. Check it and try again.");
    expect((await entitlement(other)).body.hasPremium).toBe(false);
    const count = await ctx.db.owner.query("SELECT count(*)::int AS n FROM premium_entitlements WHERE type = 'founder_lifetime' AND user_id = $1", [founder.userId]);
    expect(count.rows[0].n).toBe(1);
  });

  it("gives invalid, revoked and already-used codes the same answer", async () => {
    const code = await freshCode();
    const user = await signIn(ctx);
    const invalid = await redeem(user, "ASCEND-FOUNDER-" + "ABCD-".repeat(7) + "ABCD");
    const malformed = await redeem(user, "FOUNDER");
    await revokeFounderCode(ctx.db.owner);
    const revoked = await redeem(user, code);
    for (const res of [invalid, malformed, revoked]) {
      expect(res.status).toBe(422);
      expect(res.body.error.message).toBe("That code can't be redeemed. Check it and try again.");
    }
    expect((await entitlement(user)).body.hasPremium).toBe(false);
  });

  it("rejects requests without a valid sign-in before looking at the code", async () => {
    const code = await freshCode();
    const none = await ctx.app.inject({ method: "POST", url: "/v1/premium/redeem", payload: { code } });
    expect(none.statusCode).toBe(401);
    const forged = await ctx.app.inject({
      method: "POST",
      url: "/v1/premium/redeem",
      headers: { authorization: "Bearer not-a-token" },
      payload: { code, userId: "someone-else" },
    });
    expect(forged.statusCode).toBe(401);
    expect((await founderCodeStatus(ctx.db.owner)).find((c) => c.status !== "revoked")!.status).toBe("available");
  });

  it("ignores a user id sent by the client", async () => {
    const code = await freshCode();
    const victim = await signIn(ctx);
    const caller = await signIn(ctx);
    const res = await caller.call("POST", "/v1/premium/redeem", { code, userId: victim.userId });
    // The body schema is strict: extra fields are refused outright.
    expect(res.status).toBe(422);
    expect((await entitlement(victim)).body.hasPremium).toBe(false);
    expect((await redeem(caller, code)).status).toBe(200);
    expect((await entitlement(victim)).body.hasPremium).toBe(false);
  });

  it("grants exactly one entitlement under simultaneous attempts", async () => {
    const code = await freshCode();
    const users = await Promise.all(Array.from({ length: 6 }, () => signIn(ctx)));
    const results = await Promise.all(users.flatMap((u) => [redeem(u, code), redeem(u, code)]));
    const winners = new Set(results.filter((r) => r.status === 200).map((r) => r.body.premium.entitlementType));
    expect(winners).toEqual(new Set(["founder_lifetime"]));
    const owners = await ctx.db.owner.query(
      "SELECT DISTINCT user_id FROM premium_entitlements WHERE type = 'founder_lifetime' AND redemption_code_id = (SELECT id FROM redemption_codes WHERE status = 'redeemed' ORDER BY redeemed_at DESC LIMIT 1)",
    );
    expect(owners.rows).toHaveLength(1);
    const successes = results.filter((r) => r.status === 200);
    // Only the winning account (possibly twice: its second call is the idempotent no-op).
    expect(successes.length).toBeGreaterThanOrEqual(1);
    expect(successes.length).toBeLessThanOrEqual(2);
  });

  it("locks an account out after ten failed attempts in a day", async () => {
    const lockCtx = await createTestApp({ config: { REDEMPTION_CODE_PEPPER: pepperB64 } });
    try {
      const code = await freshCode();
      const user = await signIn(lockCtx);
      const bad = "ASCEND-FOUNDER-" + "WXYZ-".repeat(7) + "WXYZ";
      // The HTTP limit is 5 per 15 minutes; reach the database lockout directly.
      for (let i = 0; i < 10; i += 1) {
        await lockCtx.db.owner.query(
          "INSERT INTO premium_audit_events (user_id, event, outcome) VALUES ($1, 'founder_code_redeem_attempt', 'invalid')",
          [user.userId],
        );
      }
      expect((await redeem(user, bad)).status).toBe(429);
      expect((await redeem(user, code)).status).toBe(429);
      expect((await entitlement(user)).body.hasPremium).toBe(false);
    } finally {
      await lockCtx.close();
    }
  });

  it("limits redemption requests per account", async () => {
    const user = await signIn(ctx);
    const statuses: number[] = [];
    for (let i = 0; i < 7; i += 1) statuses.push((await redeem(user, "nope")).status);
    expect(statuses.slice(0, 5).every((s) => s === 422)).toBe(true);
    expect(statuses.slice(5)).toEqual([429, 429]);
  });

  it("fails closed: no pepper means no redemption and no Premium", async () => {
    const closed = await createTestApp();
    try {
      const code = await freshCode();
      const user = await signIn(closed);
      expect((await redeem(user, code)).status).toBe(503);
      expect((await entitlement(user)).body.hasPremium).toBe(false);
    } finally {
      await closed.close();
    }
  });
});

describe("persistence and Google Play coexistence", () => {
  it("follows the account to a new session or device", async () => {
    const code = await freshCode();
    const user = await signIn(ctx);
    expect((await redeem(user, code)).status).toBe(200);
    // A fresh sign-in (reinstall, another phone) is just a new token for the same Clerk user.
    const token = await signToken(user.clerkUserId);
    const res = await ctx.app.inject({ method: "GET", url: "/v1/premium/entitlement", headers: { authorization: `Bearer ${token}` } });
    expect(JSON.parse(res.body)).toMatchObject({ hasPremium: true, entitlementType: "founder_lifetime" });
  });

  it("survives a Google Play subscription expiring or being cancelled, and creates none itself", async () => {
    const code = await freshCode();
    const user = await signIn(ctx);
    expect((await redeem(user, code)).status).toBe(200);
    const play = await ctx.db.owner.query("SELECT count(*)::int AS n FROM premium_entitlements WHERE user_id = $1 AND source = 'google_play'", [user.userId]);
    expect(play.rows[0].n).toBe(0);

    await addPlay(user.userId, "google_play_monthly", 20);
    // Expiry and cancellation as subscription handling would record them.
    await ctx.db.owner.query("UPDATE premium_entitlements SET status = 'expired', expires_at = now() - interval '1 day' WHERE user_id = $1 AND source = 'google_play'", [user.userId]);
    expect((await entitlement(user)).body).toMatchObject({ hasPremium: true, entitlementType: "founder_lifetime" });
    await ctx.db.owner.query("UPDATE premium_entitlements SET status = 'revoked' WHERE user_id = $1 AND source = 'google_play'", [user.userId]);
    expect((await entitlement(user)).body).toMatchObject({ hasPremium: true, entitlementType: "founder_lifetime" });
  });

  it("refuses careless updates that would expire founder access", async () => {
    const code = await freshCode();
    const user = await signIn(ctx);
    expect((await redeem(user, code)).status).toBe(200);
    await expect(
      ctx.db.owner.query("UPDATE premium_entitlements SET status = 'expired' WHERE user_id = $1", [user.userId]),
    ).rejects.toThrow(/administrator/);
    expect((await entitlement(user)).body.entitlementType).toBe("founder_lifetime");
  });

  it("leaves paying subscribers working, and an existing subscription untouched by redemption", async () => {
    const subscriber = await signIn(ctx);
    await addPlay(subscriber.userId, "google_play_yearly", 300);
    expect((await entitlement(subscriber)).body).toMatchObject({ hasPremium: true, entitlementType: "google_play_yearly", source: "google_play" });

    const lapsed = await signIn(ctx);
    await addPlay(lapsed.userId, "google_play_monthly", -2);
    expect((await entitlement(lapsed)).body.hasPremium).toBe(false);

    const before = await ctx.db.owner.query("SELECT * FROM premium_entitlements WHERE user_id = $1", [subscriber.userId]);
    const code = await freshCode();
    expect((await redeem(subscriber, code)).status).toBe(200);
    const after = await ctx.db.owner.query("SELECT * FROM premium_entitlements WHERE user_id = $1 AND source = 'google_play'", [subscriber.userId]);
    expect(after.rows).toEqual(before.rows);
    expect((await entitlement(subscriber)).body.entitlementType).toBe("founder_lifetime");
  });

  it("revoking the code (admin only) ends the lifetime access it gave", async () => {
    const code = await freshCode();
    const user = await signIn(ctx);
    expect((await redeem(user, code)).status).toBe(200);
    expect((await revokeFounderCode(ctx.db.owner))?.entitlementRevoked).toBe(true);
    expect((await entitlement(user)).body.hasPremium).toBe(false);
  });
});

describe("secrecy and database permissions", () => {
  it("never logs the code", async () => {
    const lines: string[] = [];
    const stream = new PassThrough();
    stream.on("data", (chunk: Buffer) => lines.push(chunk.toString()));
    const logged = await createTestApp({ config: { REDEMPTION_CODE_PEPPER: pepperB64, LOG_LEVEL: "info" }, logStream: stream });
    try {
      const code = await freshCode();
      const user = await signIn(logged);
      await redeem(user, "ASCEND-FOUNDER-" + "QQQQ-".repeat(7) + "QQQQ");
      await redeem(user, code);
      const all = lines.join("");
      expect(all).toContain("/v1/premium/redeem");
      expect(all).not.toContain(code.slice(15));
      expect(all).not.toContain("QQQQ");
    } finally {
      await logged.close();
    }
  });

  it("keeps codes and audit records away from the API role", async () => {
    await expect(ctx.db.api.query("SELECT * FROM redemption_codes")).rejects.toThrow(/permission denied/);
    await expect(ctx.db.api.query("SELECT * FROM premium_audit_events")).rejects.toThrow(/permission denied/);
    const user = await signIn(ctx);
    const client = await ctx.db.api.connect();
    try {
      await client.query("BEGIN");
      await client.query("SELECT set_config('app.user_id', $1, true)", [user.userId]);
      await expect(
        client.query(
          "INSERT INTO premium_entitlements (user_id, type, source, status, expires_at) VALUES ($1, 'google_play_yearly', 'google_play', 'active', now() + interval '1 year')",
          [user.userId],
        ),
      ).rejects.toThrow(/permission denied/);
    } finally {
      await client.query("ROLLBACK");
      client.release();
    }
    await expect(ctx.db.api.query("SELECT redeem_founder_code($1)", [Buffer.alloc(32)])).rejects.toThrow(/no authenticated user/);
  });

  it("doesn't put the code in the export, and isn't embedded in app or server source", async () => {
    const code = await freshCode();
    const user = await signIn(ctx);
    expect((await redeem(user, code)).status).toBe(200);
    const exported = await user.call("GET", "/v1/me/export");
    expect(exported.body.data.premium_entitlements).toHaveLength(1);
    expect(JSON.stringify(exported.body)).not.toContain(code.slice(15));

    const fullCode = /ASCEND-FOUNDER-(?:[0-9A-HJKMNP-TV-Z]{4}-){7}[0-9A-HJKMNP-TV-Z]{4}/;
    const roots = [path.resolve("src"), path.resolve("../android/app/src")];
    const offenders: string[] = [];
    const walk = async (folder: string): Promise<void> => {
      for (const entry of await readdir(folder, { withFileTypes: true })) {
        const full = path.join(folder, entry.name);
        if (entry.isDirectory()) await walk(full);
        else if (/\.(kt|kts|ts|xml|json|properties)$/.test(entry.name) && fullCode.test(await readFile(full, "utf8"))) offenders.push(full);
      }
    };
    for (const root of roots) await walk(root);
    expect(offenders).toEqual([]);
  });
});
