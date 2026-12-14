import { createHash, randomBytes, randomUUID } from "node:crypto";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import pg from "pg";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { PlayApiError, type PlayDeveloperApi, type SubscriptionPurchaseV2 } from "../../src/billing/google-play.ts";
import type { PlayBilling } from "../../src/billing/service.ts";
import { provisionFounderCode, revokeFounderCode } from "../../src/premium/admin.ts";
import { AppError } from "../../src/http/errors.ts";
import { type TestContext, createTestApp, signIn } from "../helpers.ts";

/** Google Play, as far as the server can tell: purchases by token, and acknowledgements. */
class FakePlay implements PlayDeveloperApi {
  subs = new Map<string, SubscriptionPurchaseV2>();
  acks: string[] = [];
  gets = 0;
  down = false;

  async getSubscription(token: string) {
    this.gets += 1;
    if (this.down) throw new PlayApiError("unavailable", "Google Play answered 503", 503);
    const sub = this.subs.get(token);
    if (!sub) throw new PlayApiError("invalid", "Google Play answered 404", 404);
    return structuredClone(sub);
  }

  async acknowledge(subscriptionId: string, token: string) {
    if (this.down) throw new PlayApiError("unavailable", "Google Play answered 503", 503);
    expect(subscriptionId).toBe("ascend_premium");
    this.acks.push(token);
    const sub = this.subs.get(token);
    if (sub) sub.acknowledgementState = "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED";
  }
}

const fake = new FakePlay();
const play: PlayBilling = {
  api: fake,
  packageName: "app.ascend",
  subscriptionId: "ascend_premium",
  basePlans: { monthly: "monthly", yearly: "yearly" },
};
const PEPPER = randomBytes(32);
let ctx: TestContext;
let unconfigured: TestContext;
let dir: string;

beforeAll(async () => {
  ctx = await createTestApp({
    play,
    pushVerifier: async (authorization) => {
      if (authorization !== "Bearer good-push-token") throw new AppError("unauthenticated", "Invalid push token.");
    },
    config: { REDEMPTION_CODE_PEPPER: PEPPER.toString("base64") },
  });
  unconfigured = await createTestApp();
  dir = await mkdtemp(path.join(tmpdir(), "ascend-billing-"));
});
beforeEach(() => {
  ctx.clock.now = new Date("2026-12-14T12:00:00Z");
  fake.down = false;
});
afterAll(async () => {
  await rm(dir, { recursive: true, force: true });
  await ctx.close();
  await unconfigured.close();
});

type User = Awaited<ReturnType<typeof signIn>>;
const accountId = (user: User) => createHash("sha256").update(`ascend-play:${user.userId}`).digest("hex");
const days = (n: number) => new Date(ctx.clock.now.getTime() + n * 86_400_000).toISOString();

/** Adds a purchase to fake Google Play and returns its token. */
function buy(
  state: string,
  options: { owner?: User | null; plan?: string; expires?: string; product?: string; linked?: string; token?: string } = {},
) {
  const token = options.token ?? `tok_${randomUUID()}`;
  fake.subs.set(token, {
    subscriptionState: `SUBSCRIPTION_STATE_${state}`,
    acknowledgementState: "ACKNOWLEDGEMENT_STATE_PENDING",
    lineItems: [
      {
        productId: options.product ?? "ascend_premium",
        expiryTime: options.expires ?? days(30),
        autoRenewingPlan: { autoRenewEnabled: state === "ACTIVE" || state === "IN_GRACE_PERIOD" },
        offerDetails: { basePlanId: options.plan ?? "monthly" },
      },
    ],
    ...(options.owner ? { externalAccountIdentifiers: { obfuscatedExternalAccountId: accountId(options.owner) } } : {}),
    ...(options.linked ? { linkedPurchaseToken: options.linked } : {}),
  });
  return token;
}

function setState(token: string, state: string, expires?: string) {
  const sub = fake.subs.get(token)!;
  sub.subscriptionState = `SUBSCRIPTION_STATE_${state}`;
  if (expires) sub.lineItems![0]!.expiryTime = expires;
}

const verify = (user: User, token: string, productId = "ascend_premium") =>
  user.call("POST", "/v1/billing/google/verify", { purchaseToken: token, productId });
const premium = async (user: User) => (await user.call("GET", "/v1/premium/entitlement")).body;

async function playRows(userId: string) {
  return (await ctx.db.owner.query("SELECT * FROM play_subscriptions WHERE user_id = $1", [userId])).rows;
}
async function entitlementRows(userId: string) {
  return (await ctx.db.owner.query("SELECT type, source, status FROM premium_entitlements WHERE user_id = $1 ORDER BY created_at", [userId])).rows;
}

function push(notification: object, messageId = randomUUID(), authorization = "Bearer good-push-token") {
  return ctx.app.inject({
    method: "POST",
    url: "/v1/billing/google/notifications",
    headers: { authorization },
    payload: {
      message: { data: Buffer.from(JSON.stringify(notification)).toString("base64"), messageId },
      subscription: "projects/p/subscriptions/play-rtdn",
    },
  });
}
const subscriptionNotice = (token: string, type: number) => ({
  version: "1.0",
  packageName: "app.ascend",
  eventTimeMillis: String(Date.now()),
  subscriptionNotification: { version: "1.0", notificationType: type, purchaseToken: token },
});

describe("billing configuration", () => {
  it("gives the app the product, plans and the account's obfuscated id", async () => {
    const user = await signIn(ctx);
    const config = await user.call("GET", "/v1/billing/google/config");
    expect(config.status).toBe(200);
    expect(config.body).toEqual({
      available: true,
      productId: "ascend_premium",
      basePlans: { monthly: "monthly", yearly: "yearly" },
      obfuscatedAccountId: accountId(user),
    });
    expect(config.body.obfuscatedAccountId).toHaveLength(64);
  });

  it("without a service account, says purchases are unavailable and grants nothing", async () => {
    const user = await signIn(unconfigured);
    expect((await user.call("GET", "/v1/billing/google/config")).body.available).toBe(false);
    const token = buy("ACTIVE", { owner: user });
    const res = await user.call("POST", "/v1/billing/google/verify", { purchaseToken: token, productId: "ascend_premium" });
    expect(res.status).toBe(503);
    expect((await user.call("GET", "/v1/premium/entitlement")).body.hasPremium).toBe(false);
  });

  it("needs a signed-in user", async () => {
    const res = await ctx.app.inject({ method: "POST", url: "/v1/billing/google/verify", payload: { purchaseToken: "x", productId: "ascend_premium" } });
    expect(res.statusCode).toBe(401);
  });
});

describe("verifying a purchase", () => {
  it("grants Premium only after Google confirms it, and acknowledges it", async () => {
    const user = await signIn(ctx);
    const token = buy("ACTIVE", { owner: user, plan: "yearly", expires: days(365) });
    expect((await premium(user)).hasPremium).toBe(false);

    const res = await verify(user, token);
    expect(res.status).toBe(200);
    expect(res.body.outcome).toBe("active");
    expect(res.body.premium).toMatchObject({ hasPremium: true, entitlementType: "google_play_yearly", source: "google_play" });
    expect(res.body.premium.subscription).toMatchObject({ state: "active", basePlanId: "yearly", autoRenewing: true });
    expect(fake.acks).toContain(token);
    const [row] = await playRows(user.userId);
    expect(row.acknowledged).toBe(true);
    // The token is stored encrypted and hashed, never in the clear.
    expect(row.purchase_token_enc.toString("latin1")).not.toContain(token);
    expect(row.purchase_token_hash.equals(createHash("sha256").update(token).digest())).toBe(true);
  });

  it("counts a repeated or simultaneous verification once", async () => {
    const user = await signIn(ctx);
    const token = buy("ACTIVE", { owner: user });
    const results = await Promise.all(Array.from({ length: 6 }, () => verify(user, token)));
    expect(results.map((r) => r.status)).toEqual([200, 200, 200, 200, 200, 200]);
    expect(await entitlementRows(user.userId)).toEqual([{ type: "google_play_monthly", source: "google_play", status: "active" }]);
    expect(await playRows(user.userId)).toHaveLength(1);
  });

  it("refuses a purchase made for another Ascend account", async () => {
    const owner = await signIn(ctx);
    const other = await signIn(ctx);
    const token = buy("ACTIVE", { owner });
    const res = await verify(other, token);
    expect(res.status).toBe(409);
    expect(res.body.error.message).toMatch(/different Ascend account/);
    expect(await entitlementRows(other.userId)).toEqual([]);
    expect((await verify(owner, token)).body.outcome).toBe("active");
  });

  it("binds a purchase without an account id to its first claimant only", async () => {
    const first = await signIn(ctx);
    const second = await signIn(ctx);
    const token = buy("ACTIVE", { owner: null });
    expect((await verify(first, token)).body.outcome).toBe("active");
    expect((await verify(second, token)).status).toBe(409);
    expect((await premium(second)).hasPremium).toBe(false);
  });

  it("grants nothing for a pending purchase until it's paid", async () => {
    const user = await signIn(ctx);
    const token = buy("PENDING", { owner: user });
    const res = await verify(user, token);
    expect(res.body.outcome).toBe("pending");
    expect(res.body.premium.hasPremium).toBe(false);
    expect(res.body.premium.subscription.state).toBe("pending");
    expect(await entitlementRows(user.userId)).toEqual([]);
    expect(fake.acks).not.toContain(token);

    setState(token, "ACTIVE");
    expect((await push(subscriptionNotice(token, 4))).statusCode).toBe(204);
    expect((await premium(user)).hasPremium).toBe(true);
    expect(fake.acks).toContain(token);
  });

  it("answers 503 and grants nothing when Google can't be reached, then succeeds on retry", async () => {
    const user = await signIn(ctx);
    const token = buy("ACTIVE", { owner: user });
    fake.down = true;
    const res = await verify(user, token);
    expect(res.status).toBe(503);
    expect(res.body.error.message).toMatch(/try again/);
    expect(await entitlementRows(user.userId)).toEqual([]);
    fake.down = false;
    expect((await verify(user, token)).body.outcome).toBe("active");
  });

  it("rejects tokens Google doesn't know, and other products", async () => {
    const user = await signIn(ctx);
    expect((await verify(user, "made-up-token")).status).toBe(422);
    const token = buy("ACTIVE", { owner: user, product: "another_product" });
    expect((await verify(user, token)).status).toBe(422);
    expect((await verify(user, token, "another_product")).status).toBe(422);
    expect(await entitlementRows(user.userId)).toEqual([]);
  });

  it("rejects extra fields such as a user id", async () => {
    const user = await signIn(ctx);
    const res = await user.call("POST", "/v1/billing/google/verify", { purchaseToken: "x", productId: "ascend_premium", userId: randomUUID() });
    expect(res.status).toBe(400);
  });
});

describe("subscription lifecycle", () => {
  it("keeps access after cancellation until the paid period ends", async () => {
    const user = await signIn(ctx);
    const token = buy("ACTIVE", { owner: user, expires: days(10) });
    await verify(user, token);
    setState(token, "CANCELED");
    fake.subs.get(token)!.lineItems![0]!.autoRenewingPlan = { autoRenewEnabled: false };
    await push(subscriptionNotice(token, 3));
    const during = await premium(user);
    expect(during.hasPremium).toBe(true);
    expect(during.subscription).toMatchObject({ state: "canceled", autoRenewing: false });

    setState(token, "EXPIRED");
    ctx.clock.now = new Date(ctx.clock.now.getTime() + 11 * 86_400_000);
    expect((await premium(user)).hasPremium).toBe(false);
  });

  it("re-checks with Google when the stored expiry passes, so a renewal isn't missed", async () => {
    const user = await signIn(ctx);
    const token = buy("ACTIVE", { owner: user, expires: days(30) });
    await verify(user, token);
    // Renewed at Google, but no notification arrived.
    setState(token, "ACTIVE", days(61));
    ctx.clock.now = new Date(ctx.clock.now.getTime() + 31 * 86_400_000);
    const after = await premium(user);
    expect(after.hasPremium).toBe(true);
    expect(new Date(after.expiresAt).getTime()).toBeGreaterThan(ctx.clock.now.getTime());
  });

  it("keeps access in the grace period, removes it on hold, and restores it on recovery", async () => {
    const user = await signIn(ctx);
    const token = buy("ACTIVE", { owner: user, expires: days(1) });
    await verify(user, token);

    setState(token, "IN_GRACE_PERIOD", days(7));
    await push(subscriptionNotice(token, 6));
    expect(await premium(user)).toMatchObject({ hasPremium: true, subscription: { state: "in_grace_period" } });

    setState(token, "ON_HOLD", days(-1));
    await push(subscriptionNotice(token, 5));
    expect(await premium(user)).toMatchObject({ hasPremium: false, subscription: { state: "on_hold" } });

    setState(token, "ACTIVE", days(30));
    await push(subscriptionNotice(token, 1));
    expect((await premium(user)).hasPremium).toBe(true);
  });

  it("removes access when paused", async () => {
    const user = await signIn(ctx);
    const token = buy("ACTIVE", { owner: user });
    await verify(user, token);
    // Even if Google's expiry date is still ahead, a paused or held subscription gives no access.
    setState(token, "PAUSED", days(20));
    await push(subscriptionNotice(token, 10));
    expect(await premium(user)).toMatchObject({ hasPremium: false, subscription: { state: "paused" } });
    setState(token, "ON_HOLD", days(20));
    await push(subscriptionNotice(token, 5));
    expect(await premium(user)).toMatchObject({ hasPremium: false, subscription: { state: "on_hold" } });
  });

  it("revokes access after a refund", async () => {
    const user = await signIn(ctx);
    const token = buy("ACTIVE", { owner: user });
    await verify(user, token);
    setState(token, "EXPIRED", days(-1));
    await push(subscriptionNotice(token, 12));
    expect(await premium(user)).toMatchObject({ hasPremium: false, subscription: { state: "revoked" } });
    expect(await entitlementRows(user.userId)).toEqual([{ type: "google_play_monthly", source: "google_play", status: "revoked" }]);
  });

  it("revokes on a voided-purchase notification too", async () => {
    const user = await signIn(ctx);
    const token = buy("ACTIVE", { owner: user });
    await verify(user, token);
    setState(token, "EXPIRED", days(-1));
    const res = await push({ version: "1.0", packageName: "app.ascend", voidedPurchaseNotification: { purchaseToken: token, orderId: "GPA.1", productType: 1, refundType: 1 } });
    expect(res.statusCode).toBe(204);
    expect((await premium(user)).subscription.state).toBe("revoked");
  });

  it("moves access to the new purchase when a subscription is replaced", async () => {
    const user = await signIn(ctx);
    const monthly = buy("ACTIVE", { owner: user, plan: "monthly" });
    await verify(user, monthly);
    setState(monthly, "EXPIRED", days(-1));
    const yearly = buy("ACTIVE", { owner: null, plan: "yearly", expires: days(365), linked: monthly });
    // Arrives by notification: the account comes from the replaced purchase.
    expect((await push(subscriptionNotice(yearly, 4))).statusCode).toBe(204);
    const status = await premium(user);
    expect(status).toMatchObject({ hasPremium: true, entitlementType: "google_play_yearly", subscription: { basePlanId: "yearly" } });
    const rows = await playRows(user.userId);
    expect(rows.find((r) => r.base_plan_id === "monthly").state).toBe("superseded");
    expect(await entitlementRows(user.userId)).toEqual([
      { type: "google_play_monthly", source: "google_play", status: "expired" },
      { type: "google_play_yearly", source: "google_play", status: "active" },
    ]);
  });

  it("never lets a subscription ending touch founder lifetime Premium", async () => {
    const user = await signIn(ctx);
    await revokeFounderCode(ctx.db.owner);
    const file = path.join(dir, "code.txt");
    await provisionFounderCode(ctx.db.owner, PEPPER, file);
    const code = (await readFile(file, "utf8")).split("\n")[0]!;
    expect((await user.call("POST", "/v1/premium/redeem", { code })).status).toBe(200);

    const token = buy("ACTIVE", { owner: user });
    await verify(user, token);
    setState(token, "EXPIRED", days(-1));
    await push(subscriptionNotice(token, 12));
    ctx.clock.now = new Date(ctx.clock.now.getTime() + 400 * 86_400_000);
    const status = await premium(user);
    expect(status).toMatchObject({ hasPremium: true, entitlementType: "founder_lifetime", expiresAt: null });
    expect(status.subscription.state).toBe("revoked");
    await revokeFounderCode(ctx.db.owner);
  });
});

describe("restoring purchases", () => {
  it("restores this account's purchases and reports the rest", async () => {
    const user = await signIn(ctx);
    const other = await signIn(ctx);
    const mine = buy("ACTIVE", { owner: user });
    const theirs = buy("ACTIVE", { owner: other });
    const res = await user.call("POST", "/v1/billing/google/restore", {
      purchases: [
        { purchaseToken: mine, productId: "ascend_premium" },
        { purchaseToken: theirs, productId: "ascend_premium" },
        { purchaseToken: "unknown", productId: "ascend_premium" },
        { purchaseToken: "elsewhere", productId: "some_other_app_product" },
      ],
    });
    expect(res.status).toBe(200);
    expect(res.body).toMatchObject({ found: 3, restored: 1, otherAccount: 1, invalid: 1, unreachable: 0 });
    expect(res.body.premium.hasPremium).toBe(true);
    expect((await premium(other)).hasPremium).toBe(false);
  });

  it("restores on a second phone or after reinstalling, without a second entitlement", async () => {
    const user = await signIn(ctx);
    const token = buy("ACTIVE", { owner: user });
    await verify(user, token);
    const again = await user.call("POST", "/v1/billing/google/restore", { purchases: [{ purchaseToken: token, productId: "ascend_premium" }] });
    expect(again.body).toMatchObject({ found: 1, restored: 1 });
    expect(await entitlementRows(user.userId)).toHaveLength(1);
  });

  it("says when there's nothing to restore", async () => {
    const user = await signIn(ctx);
    const res = await user.call("POST", "/v1/billing/google/restore", { purchases: [] });
    expect(res.body).toMatchObject({ found: 0, restored: 0 });
    expect(res.body.premium.hasPremium).toBe(false);
  });

  it("answers 503 when Google can't be reached for any of them", async () => {
    const user = await signIn(ctx);
    const token = buy("ACTIVE", { owner: user });
    fake.down = true;
    const res = await user.call("POST", "/v1/billing/google/restore", { purchases: [{ purchaseToken: token, productId: "ascend_premium" }] });
    expect(res.status).toBe(503);
  });
});

describe("real-time developer notifications", () => {
  it("requires the Pub/Sub push token", async () => {
    const res = await push(subscriptionNotice("x", 2), randomUUID(), "Bearer forged");
    expect(res.statusCode).toBe(401);
  });

  it("processes each Pub/Sub message once", async () => {
    const user = await signIn(ctx);
    const token = buy("ACTIVE", { owner: user });
    await verify(user, token);
    const before = fake.gets;
    const id = randomUUID();
    expect((await push(subscriptionNotice(token, 2), id)).statusCode).toBe(204);
    expect((await push(subscriptionNotice(token, 2), id)).statusCode).toBe(204);
    expect(fake.gets).toBe(before + 1);
  });

  it("asks Pub/Sub to retry when Google is down, and then processes the redelivery", async () => {
    const user = await signIn(ctx);
    const token = buy("ACTIVE", { owner: user });
    await verify(user, token);
    setState(token, "ON_HOLD", days(-1));
    fake.down = true;
    const id = randomUUID();
    expect((await push(subscriptionNotice(token, 5), id)).statusCode).toBe(503);
    fake.down = false;
    expect((await push(subscriptionNotice(token, 5), id)).statusCode).toBe(204);
    expect((await premium(user)).hasPremium).toBe(false);
  });

  it("records a purchase for a known account even before the app verifies it", async () => {
    const user = await signIn(ctx);
    const token = buy("ACTIVE", { owner: user });
    expect((await push(subscriptionNotice(token, 4))).statusCode).toBe(204);
    expect((await premium(user)).hasPremium).toBe(true);
  });

  it("stores nothing for a purchase no account has claimed, and ignores other apps and test messages", async () => {
    const token = buy("ACTIVE", { owner: null });
    expect((await push(subscriptionNotice(token, 4))).statusCode).toBe(204);
    expect((await ctx.db.owner.query("SELECT 1 FROM play_subscriptions WHERE purchase_token_hash = $1", [createHash("sha256").update(token).digest()])).rowCount).toBe(0);
    expect((await push({ ...subscriptionNotice(token, 4), packageName: "com.other.app" })).statusCode).toBe(204);
    expect((await push({ version: "1.0", packageName: "app.ascend", testNotification: { version: "1.0" } })).statusCode).toBe(204);
  });
});

describe("storage and access control", () => {
  it("keeps purchase tokens out of the audit log", async () => {
    const user = await signIn(ctx);
    const token = buy("ACTIVE", { owner: user });
    await verify(user, token);
    const events = await ctx.db.owner.query("SELECT * FROM play_billing_events WHERE user_id = $1", [user.userId]);
    expect(events.rows.map((e) => e.event).sort()).toEqual(["acknowledge", "verify"]);
    expect(JSON.stringify(events.rows)).not.toContain(token);
  });

  it("lets the API role read its own subscription but not the token, and write nothing", async () => {
    const user = await signIn(ctx);
    await verify(user, buy("ACTIVE", { owner: user }));
    const client = new pg.Client({ connectionString: process.env.TEST_DATABASE_URL });
    await client.connect();
    try {
      await client.query("BEGIN");
      await client.query("SELECT set_config('app.user_id', $1, true)", [user.userId]);
      expect((await client.query("SELECT state FROM play_subscriptions")).rows).toEqual([{ state: "active" }]);
      for (const statement of [
        "SELECT purchase_token_enc FROM play_subscriptions",
        "UPDATE play_subscriptions SET state = 'active'",
        "INSERT INTO premium_entitlements (user_id, type, source, status, expires_at) VALUES (app_current_user_id(), 'google_play_yearly', 'google_play', 'active', now() + interval '1 year')",
        "SELECT * FROM play_billing_events",
      ]) {
        await client.query("SAVEPOINT s");
        await expect(client.query(statement)).rejects.toThrow(/permission denied/);
        await client.query("ROLLBACK TO SAVEPOINT s");
      }
      await client.query("ROLLBACK");
    } finally {
      await client.end();
    }
  });
});
