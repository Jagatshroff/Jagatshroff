import { createHash } from "node:crypto";
import { type Client, type Database, withOwner } from "../db/pool.ts";
import type { FieldCipher } from "../lib/crypto.ts";
import { PlayApiError, type PlayDeveloperApi } from "./google-play.ts";
import {
  InvalidPurchase,
  type Plan,
  type PlayProductConfig,
  type PlayState,
  entitlementStatus,
  grantsAccess,
  interpret,
  isLive,
  needsAcknowledgement,
  nextState,
} from "./state.ts";

/** Everything the server needs for Google Play billing. Null when not configured. */
export interface PlayBilling extends PlayProductConfig {
  api: PlayDeveloperApi;
  packageName: string;
}

export interface SyncDeps {
  db: Database;
  cipher: FieldCipher;
  play: PlayBilling;
  now: () => Date;
}

export type SyncSource = "verify" | "restore" | "notification" | "refresh";

export interface SyncInput {
  purchaseToken: string;
  source: SyncSource;
  /** The signed-in user asking, from the verified Clerk token. Null for notifications. */
  callerUserId: string | null;
  notificationType?: number;
  /** A REVOKED or voided-purchase notification: a refund withdrew access. */
  revokedNotice?: boolean;
}

export type SyncResult =
  | { kind: "synced"; userId: string; state: PlayState; plan: Plan | null; entitled: boolean }
  /** The purchase belongs to another Ascend account. Nothing changed. */
  | { kind: "other_account" }
  /** A notification for a purchase no account has claimed yet. The app claims it on verify or restore. */
  | { kind: "unmatched" }
  /** Google doesn't know this token, or it isn't this app's subscription. */
  | { kind: "invalid" };

export const tokenHash = (token: string) => createHash("sha256").update(token, "utf8").digest();

async function audit(
  client: Client,
  values: { userId: string | null; hash: Buffer | null; event: string; outcome: string; state?: string | null; notificationType?: number | undefined },
) {
  await client.query(
    `INSERT INTO play_billing_events (user_id, token_hash, event, outcome, state, notification_type)
     VALUES ($1, $2, $3, $4, $5, $6)`,
    [values.userId, values.hash, values.event, values.outcome, values.state ?? null, values.notificationType ?? null],
  );
}

/**
 * Asks Google about a purchase token and records the answer. Access is granted only
 * from Google's answer, never from what the app reports. The same token always maps
 * to one row and at most one entitlement, so repeated calls (duplicate callbacks,
 * retries, notifications) can't add access twice.
 *
 * Which account a purchase belongs to:
 *   1. the obfuscated account id the app set at checkout (Google returns it), else
 *   2. the account that already holds this token, else
 *   3. the account that held the token this one replaced (linkedPurchaseToken), else
 *   4. the signed-in caller, for a purchase made outside the app.
 * A caller can never claim a purchase that 1–3 assign to someone else.
 *
 * Throws PlayApiError("unavailable") when Google can't be reached: nothing is granted
 * or taken away, and the caller should retry.
 */
export async function syncPurchase(deps: SyncDeps, input: SyncInput): Promise<SyncResult> {
  const hash = tokenHash(input.purchaseToken);
  let info;
  try {
    info = interpret(await deps.play.api.getSubscription(input.purchaseToken), deps.play);
  } catch (error) {
    if (error instanceof InvalidPurchase || (error instanceof PlayApiError && error.kind === "invalid")) {
      await withOwner(deps.db.owner, async (client) => {
        await audit(client, { userId: input.callerUserId, hash, event: input.source, outcome: "invalid", notificationType: input.notificationType });
        await client.query("UPDATE play_subscriptions SET last_verified_at = $2 WHERE purchase_token_hash = $1", [hash, deps.now()]);
      });
      return { kind: "invalid" };
    }
    throw error;
  }

  const now = deps.now();
  const result = await withOwner(deps.db.owner, async (client): Promise<SyncResult> => {
    // One sync per token at a time; a second waits and then sees the first's row.
    await client.query("SELECT pg_advisory_xact_lock(hashtextextended($1, 8))", [hash.toString("hex")]);
    const existing = (
      await client.query<{ user_id: string; state: PlayState }>(
        "SELECT user_id, state FROM play_subscriptions WHERE purchase_token_hash = $1",
        [hash],
      )
    ).rows[0];
    const linkedHash = info.linkedPurchaseToken ? tokenHash(info.linkedPurchaseToken) : null;

    let assigned: string | null = null;
    if (info.obfuscatedAccountId) {
      const row = await client.query<{ id: string }>("SELECT id FROM users WHERE play_account_id = $1", [info.obfuscatedAccountId]);
      assigned = row.rows[0]?.id ?? null;
    }
    if (existing) {
      if (assigned && assigned !== existing.user_id) {
        // Shouldn't happen: keep the first binding and record it.
        await audit(client, { userId: existing.user_id, hash, event: input.source, outcome: "account_mismatch", notificationType: input.notificationType });
        return { kind: "other_account" };
      }
      assigned = existing.user_id;
    }
    if (!assigned && linkedHash) {
      const row = await client.query<{ user_id: string }>("SELECT user_id FROM play_subscriptions WHERE purchase_token_hash = $1", [linkedHash]);
      assigned = row.rows[0]?.user_id ?? null;
    }
    if (input.callerUserId) {
      if (assigned && assigned !== input.callerUserId) {
        await audit(client, { userId: input.callerUserId, hash, event: input.source, outcome: "other_account", notificationType: input.notificationType });
        return { kind: "other_account" };
      }
      assigned = input.callerUserId;
    }
    if (!assigned) {
      await audit(client, { userId: null, hash, event: input.source, outcome: "unmatched", state: info.state, notificationType: input.notificationType });
      return { kind: "unmatched" };
    }
    const userId = assigned;

    const state = nextState(info.state, existing?.state ?? null, input.revokedNotice === true);
    await client.query(
      `INSERT INTO play_subscriptions
         (user_id, purchase_token_hash, purchase_token_enc, product_id, base_plan_id, state, auto_renewing,
          expires_at, acknowledged, test_purchase, linked_token_hash, latest_order_id, last_verified_at)
       VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13)
       ON CONFLICT (purchase_token_hash) DO UPDATE SET
         product_id = EXCLUDED.product_id, base_plan_id = EXCLUDED.base_plan_id, state = EXCLUDED.state,
         auto_renewing = EXCLUDED.auto_renewing, expires_at = EXCLUDED.expires_at,
         acknowledged = play_subscriptions.acknowledged OR EXCLUDED.acknowledged,
         test_purchase = EXCLUDED.test_purchase, linked_token_hash = EXCLUDED.linked_token_hash,
         latest_order_id = EXCLUDED.latest_order_id, last_verified_at = EXCLUDED.last_verified_at,
         updated_at = now()
       WHERE play_subscriptions.user_id = EXCLUDED.user_id`,
      [
        userId, hash, deps.cipher.encrypt(input.purchaseToken, userId), info.productId, info.basePlanId, state,
        info.autoRenewing, info.expiresAt, info.acknowledged, info.testPurchase, linkedHash, info.orderId, now,
      ],
    );

    // The entitlement. Pending purchases get none until Google says they're paid.
    if (info.plan && info.expiresAt && state !== "pending" && state !== "pending_purchase_canceled") {
      await client.query(
        `INSERT INTO premium_entitlements (user_id, type, source, status, expires_at, play_product_id, play_purchase_token_hash)
         VALUES ($1, $2, 'google_play', $3, $4, $5, $6)
         ON CONFLICT (play_purchase_token_hash) DO UPDATE SET
           type = EXCLUDED.type, status = EXCLUDED.status, expires_at = EXCLUDED.expires_at, play_product_id = EXCLUDED.play_product_id
         WHERE premium_entitlements.user_id = EXCLUDED.user_id AND premium_entitlements.source = 'google_play'`,
        [userId, info.plan === "yearly" ? "google_play_yearly" : "google_play_monthly", entitlementStatus(state), info.expiresAt, info.productId, hash],
      );
    } else {
      await client.query(
        "UPDATE premium_entitlements SET status = 'expired' WHERE play_purchase_token_hash = $1 AND source = 'google_play' AND status = 'active'",
        [hash],
      );
    }

    // An upgrade, downgrade or resubscription replaced an older purchase of the same account.
    if (linkedHash) {
      await client.query(
        "UPDATE play_subscriptions SET state = 'superseded', updated_at = now() WHERE purchase_token_hash = $1 AND user_id = $2 AND state <> 'revoked'",
        [linkedHash, userId],
      );
      await client.query(
        "UPDATE premium_entitlements SET status = 'expired' WHERE play_purchase_token_hash = $1 AND user_id = $2 AND source = 'google_play' AND status = 'active'",
        [linkedHash, userId],
      );
    }

    const entitled = grantsAccess(state, info.expiresAt, now);
    await audit(client, {
      userId, hash, event: input.source,
      outcome: entitled ? "entitled" : state === "pending" ? "pending" : "not_entitled",
      state, notificationType: input.notificationType,
    });
    return { kind: "synced", userId, state, plan: info.plan, entitled };
  });

  // Acknowledge after the entitlement is committed. If it fails, the next verify,
  // restore, notification or refresh tries again, well inside Google's three days.
  if (result.kind === "synced" && needsAcknowledgement(info)) {
    let outcome = "ok";
    try {
      await deps.play.api.acknowledge(deps.play.subscriptionId, input.purchaseToken);
    } catch (error) {
      outcome = error instanceof PlayApiError ? `failed_${error.status ?? error.kind}` : "failed";
    }
    await withOwner(deps.db.owner, async (client) => {
      if (outcome === "ok") await client.query("UPDATE play_subscriptions SET acknowledged = true WHERE purchase_token_hash = $1", [hash]);
      await audit(client, { userId: result.userId, hash, event: "acknowledge", outcome });
    });
  }
  return result;
}

/**
 * Re-checks the caller's subscriptions whose state could have changed without a
 * notification reaching us (a renewal past the stored expiry, a grace period or hold
 * ending, a pending payment). At most three, each at most every five minutes, so
 * reading the entitlement stays cheap. Errors are swallowed: the stored state stands.
 */
export async function refreshStale(deps: SyncDeps, userId: string): Promise<void> {
  const now = deps.now();
  const rows = await deps.db.owner.query<{ purchase_token_enc: Buffer; state: PlayState; expires_at: Date | null }>(
    `SELECT purchase_token_enc, state, expires_at FROM play_subscriptions
      WHERE user_id = $1 AND last_verified_at < $2::timestamptz - interval '5 minutes'
        AND state IN ('pending', 'active', 'in_grace_period', 'on_hold', 'paused', 'canceled')
        AND (state IN ('pending', 'in_grace_period', 'on_hold', 'paused') OR expires_at IS NULL OR expires_at <= $2)
      ORDER BY updated_at DESC LIMIT 3`,
    [userId, now],
  );
  for (const row of rows.rows) {
    if (!isLive(row.state)) continue;
    try {
      const token = deps.cipher.decrypt(row.purchase_token_enc, userId);
      await syncPurchase(deps, { purchaseToken: token, source: "refresh", callerUserId: userId });
    } catch {
      // Google unreachable or similar: keep what we have and try on a later read.
    }
  }
}
