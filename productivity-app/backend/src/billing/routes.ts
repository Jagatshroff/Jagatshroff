import type { FastifyInstance } from "fastify";
import { z } from "zod";
import { type AppDeps, parse, requireAuth, userTx } from "../http/context.ts";
import { AppError } from "../http/errors.ts";
import { withOwner } from "../db/pool.ts";
import { premiumStatus } from "../premium/entitlements.ts";
import { PlayApiError } from "./google-play.ts";
import type { PushVerifier } from "./pubsub.ts";
import { type PlayBilling, type SyncDeps, type SyncResult, syncPurchase } from "./service.ts";

const Purchase = z.object({ purchaseToken: z.string().min(1).max(4096), productId: z.string().min(1).max(200) }).strict();
const VerifyBody = Purchase;
const RestoreBody = z.object({ purchases: z.array(Purchase).max(20) }).strict();

const UNAVAILABLE = "Google Play can't be reached to confirm purchases right now. Your purchase is safe with Google Play; try again in a moment.";
const NOT_CONFIGURED = "Purchases can't be confirmed right now. Nothing has been charged by Ascend; try again later.";
const OTHER_ACCOUNT = "This Google Play subscription belongs to a different Ascend account. Sign in with that account to use it.";
const INVALID = "Google Play couldn't confirm this purchase.";

function playOrThrow(deps: AppDeps): PlayBilling {
  if (!deps.play) throw new AppError("service_unavailable", NOT_CONFIGURED);
  return deps.play;
}

export function syncDeps(deps: AppDeps, play: PlayBilling): SyncDeps {
  return { db: deps.db, cipher: deps.cipher, play, now: deps.now };
}

/** What the app shows after a verify. */
function outcomeOf(result: SyncResult): "active" | "pending" | "inactive" | "other_account" | "invalid" | "unmatched" {
  if (result.kind !== "synced") return result.kind;
  if (result.entitled) return "active";
  return result.state === "pending" ? "pending" : "inactive";
}

/**
 * Google Play purchase endpoints. The account is always the verified Clerk user;
 * the app sends only purchase tokens, and access comes only from what Google says
 * about them.
 */
export function billingRoutes(app: FastifyInstance, deps: AppDeps) {
  /** What the app needs to start a purchase. Product ids and plans are public; prices come from Google Play. */
  app.get("/v1/billing/google/config", async (request) => {
    const auth = requireAuth(request);
    const account = await userTx(deps, auth, async (client) =>
      (await client.query<{ play_account_id: string }>("SELECT play_account_id FROM users WHERE id = $1", [auth.userId])).rows[0]!,
    );
    return {
      available: deps.play !== null && deps.play !== undefined,
      productId: deps.config.GOOGLE_PLAY_SUBSCRIPTION_ID,
      basePlans: { monthly: deps.config.GOOGLE_PLAY_BASE_PLAN_MONTHLY, yearly: deps.config.GOOGLE_PLAY_BASE_PLAN_YEARLY },
      obfuscatedAccountId: account.play_account_id,
    };
  });

  /** Confirms one purchase with Google, then answers with the account's Premium status. */
  app.post("/v1/billing/google/verify", { config: { rateLimit: { max: 20, timeWindow: "1 minute" } } }, async (request) => {
    const auth = requireAuth(request);
    const play = playOrThrow(deps);
    const body = parse(VerifyBody, request.body);
    if (body.productId !== play.subscriptionId) throw new AppError("unprocessable", INVALID);
    let result: SyncResult;
    try {
      result = await syncPurchase(syncDeps(deps, play), { purchaseToken: body.purchaseToken, source: "verify", callerUserId: auth.userId });
    } catch (error) {
      if (error instanceof PlayApiError) throw new AppError("service_unavailable", UNAVAILABLE);
      throw error;
    }
    if (result.kind === "other_account") throw new AppError("conflict", OTHER_ACCOUNT);
    if (result.kind === "invalid") throw new AppError("unprocessable", INVALID);
    const premium = await userTx(deps, auth, (client) => premiumStatus(client, auth.userId, deps.now()));
    return { outcome: outcomeOf(result), premium };
  });

  /**
   * Restore: the app sends every subscription purchase Google Play reports for the
   * phone's Play account. Each is confirmed with Google; only those that belong to
   * this account (or to no account yet) are restored.
   */
  app.post("/v1/billing/google/restore", { config: { rateLimit: { max: 10, timeWindow: "1 minute" } } }, async (request) => {
    const auth = requireAuth(request);
    const play = playOrThrow(deps);
    const body = parse(RestoreBody, request.body);
    const counts = { active: 0, pending: 0, inactive: 0, other_account: 0, invalid: 0, unmatched: 0 };
    let unreachable = 0;
    const ours = body.purchases.filter((purchase) => purchase.productId === play.subscriptionId);
    for (const purchase of ours) {
      try {
        const result = await syncPurchase(syncDeps(deps, play), { purchaseToken: purchase.purchaseToken, source: "restore", callerUserId: auth.userId });
        counts[outcomeOf(result)] += 1;
      } catch (error) {
        if (!(error instanceof PlayApiError)) throw error;
        unreachable += 1;
      }
    }
    if (ours.length > 0 && unreachable === ours.length) throw new AppError("service_unavailable", UNAVAILABLE);
    const premium = await userTx(deps, auth, (client) => premiumStatus(client, auth.userId, deps.now()));
    return {
      found: ours.length,
      restored: counts.active,
      pending: counts.pending,
      inactive: counts.inactive,
      otherAccount: counts.other_account,
      invalid: counts.invalid,
      unreachable,
      premium,
    };
  });
}

const PushBody = z.object({
  message: z.object({ data: z.string().max(64 * 1024), messageId: z.string().min(1).max(200) }).passthrough(),
  subscription: z.string().optional(),
}).passthrough();

const DeveloperNotification = z.object({
  packageName: z.string(),
  subscriptionNotification: z.object({ notificationType: z.number().int(), purchaseToken: z.string().min(1).max(4096) }).passthrough().optional(),
  voidedPurchaseNotification: z
    .object({ purchaseToken: z.string().min(1).max(4096), productType: z.number().int(), refundType: z.number().int().optional() })
    .passthrough()
    .optional(),
  testNotification: z.object({}).passthrough().optional(),
}).passthrough();

/** RTDN types: 12 SUBSCRIPTION_REVOKED. Voided purchases with productType 1 are subscriptions. */
const REVOKED = 12;
const PRODUCT_TYPE_SUBSCRIPTION = 1;

/**
 * Real-time developer notifications, pushed by Pub/Sub. A notification only says
 * that something changed; the server always re-reads the purchase from Google and
 * stores Google's answer. Answers 204 once handled (or deliberately ignored) and
 * 503 when Google can't be reached, so Pub/Sub delivers it again later.
 */
export function playNotificationRoutes(app: FastifyInstance, deps: AppDeps, play: PlayBilling, verify: PushVerifier) {
  app.post("/v1/billing/google/notifications", async (request, reply) => {
    await verify(request.headers.authorization);
    const push = PushBody.safeParse(request.body);
    if (!push.success) throw new AppError("validation_failed", "Not a Pub/Sub push message.");
    let parsed: unknown;
    try {
      parsed = JSON.parse(Buffer.from(push.data.message.data, "base64").toString("utf8"));
    } catch {
      return reply.status(204).send();
    }
    const notification = DeveloperNotification.safeParse(parsed);
    if (!notification.success || notification.data.packageName !== play.packageName) return reply.status(204).send();

    const { subscriptionNotification: sub, voidedPurchaseNotification: voided } = notification.data;
    const token = sub?.purchaseToken ?? (voided?.productType === PRODUCT_TYPE_SUBSCRIPTION ? voided.purchaseToken : undefined);
    if (!token) return reply.status(204).send(); // test notification, or not about a subscription

    const messageId = push.data.message.messageId;
    const fresh = await withOwner(deps.db.owner, async (client) =>
      (await client.query("INSERT INTO play_notifications_seen (message_id) VALUES ($1) ON CONFLICT DO NOTHING RETURNING message_id", [messageId])).rowCount === 1,
    );
    if (!fresh) return reply.status(204).send();

    try {
      await syncPurchase(syncDeps(deps, play), {
        purchaseToken: token,
        source: "notification",
        callerUserId: null,
        ...(sub ? { notificationType: sub.notificationType } : {}),
        revokedNotice: sub?.notificationType === REVOKED || voided !== undefined,
      });
    } catch (error) {
      // Forget the message so the redelivery is processed.
      await deps.db.owner.query("DELETE FROM play_notifications_seen WHERE message_id = $1", [messageId]);
      if (error instanceof PlayApiError) throw new AppError("service_unavailable", "Google Play unavailable; retry later.");
      throw error;
    }
    return reply.status(204).send();
  });
}
