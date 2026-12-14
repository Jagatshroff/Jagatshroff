import type { Client } from "../db/pool.ts";

export type EntitlementType = "google_play_monthly" | "google_play_yearly" | "founder_lifetime";
export type EntitlementSource = "google_play" | "founder_code";
export type EntitlementStatus = "active" | "expired" | "revoked";

export interface EntitlementRow {
  type: EntitlementType;
  source: EntitlementSource;
  status: EntitlementStatus;
  expires_at: Date | null;
}

export interface PremiumStatus {
  hasPremium: boolean;
  entitlementType: EntitlementType | null;
  source: EntitlementSource | null;
  /** Null for lifetime access, or when there's no Premium. */
  expiresAt: string | null;
  checkedAt: string;
  /**
   * The account's most relevant Google Play subscription, for showing its state
   * (renewing, cancelled, payment problem, pending). Informational only: access is
   * decided by the fields above. Null when there is none.
   */
  subscription?: PlaySubscriptionSummary | null;
}

export interface PlaySubscriptionSummary {
  state: string;
  basePlanId: string;
  autoRenewing: boolean;
  expiresAt: string | null;
}

/**
 * Combines every entitlement a user holds into one answer. Founder lifetime wins
 * outright and never expires. A subscription counts only while it's active and
 * its expiry is still ahead, so a missed expiry event can't leave Premium on.
 */
export function combineEntitlements(rows: EntitlementRow[], now: Date): PremiumStatus {
  const checkedAt = now.toISOString();
  const lifetime = rows.find((row) => row.type === "founder_lifetime" && row.status === "active");
  if (lifetime) {
    return { hasPremium: true, entitlementType: "founder_lifetime", source: "founder_code", expiresAt: null, checkedAt };
  }
  const subscription = rows
    .filter((row) => row.source === "google_play" && row.status === "active" && row.expires_at && row.expires_at > now)
    .sort((a, b) => b.expires_at!.getTime() - a.expires_at!.getTime())[0];
  if (subscription) {
    return {
      hasPremium: true,
      entitlementType: subscription.type,
      source: "google_play",
      expiresAt: subscription.expires_at!.toISOString(),
      checkedAt,
    };
  }
  return { hasPremium: false, entitlementType: null, source: null, expiresAt: null, checkedAt };
}

/** Reads the caller's entitlements and Play subscription (RLS limits the rows to their own). */
export async function premiumStatus(client: Client, userId: string, now: Date): Promise<PremiumStatus> {
  const result = await client.query<EntitlementRow>(
    "SELECT type, source, status, expires_at FROM premium_entitlements WHERE user_id = $1",
    [userId],
  );
  // Prefer a subscription that still matters (giving access, or waiting on payment)
  // over one that has ended; then the most recently changed.
  const subscription = await client.query<{ state: string; base_plan_id: string; auto_renewing: boolean; expires_at: Date | null }>(
    `SELECT state, base_plan_id, auto_renewing, expires_at FROM play_subscriptions
      WHERE user_id = $1 AND state <> 'superseded'
      ORDER BY (state IN ('active', 'in_grace_period', 'canceled', 'on_hold', 'paused', 'pending')) DESC, updated_at DESC
      LIMIT 1`,
    [userId],
  );
  const row = subscription.rows[0];
  return {
    ...combineEntitlements(result.rows, now),
    subscription: row
      ? { state: row.state, basePlanId: row.base_plan_id, autoRenewing: row.auto_renewing, expiresAt: row.expires_at?.toISOString() ?? null }
      : null,
  };
}
