import type { SubscriptionPurchaseV2 } from "./google-play.ts";

/**
 * Turns Google's answer about a subscription into what Ascend stores. Pure, so the
 * rules can be tested without Google or a database.
 *
 * Access rules (Google's subscription lifecycle guide):
 *   active           yes, until expiryTime
 *   in_grace_period  yes: Google extends expiryTime until the grace period ends
 *   canceled         yes, until expiryTime (auto-renew is off, the paid period runs out)
 *   on_hold, paused  no: payment failed past grace, or the person paused
 *   expired, revoked no
 *   pending          no: payment not completed yet
 */

export type PlayState =
  | "pending"
  | "active"
  | "in_grace_period"
  | "on_hold"
  | "paused"
  | "canceled"
  | "expired"
  | "pending_purchase_canceled"
  | "revoked"
  | "superseded";

export type Plan = "monthly" | "yearly";

export interface PlayProductConfig {
  subscriptionId: string;
  basePlans: Record<Plan, string>;
}

export interface PurchaseInfo {
  productId: string;
  basePlanId: string;
  plan: Plan | null;
  state: PlayState;
  expiresAt: Date | null;
  autoRenewing: boolean;
  acknowledged: boolean;
  testPurchase: boolean;
  linkedPurchaseToken: string | null;
  obfuscatedAccountId: string | null;
  orderId: string | null;
}

/** The purchase isn't for this app's subscription, or Google's answer is unusable. */
export class InvalidPurchase extends Error {}

const STATES: Record<string, PlayState> = {
  SUBSCRIPTION_STATE_PENDING: "pending",
  SUBSCRIPTION_STATE_ACTIVE: "active",
  SUBSCRIPTION_STATE_IN_GRACE_PERIOD: "in_grace_period",
  SUBSCRIPTION_STATE_ON_HOLD: "on_hold",
  SUBSCRIPTION_STATE_PAUSED: "paused",
  SUBSCRIPTION_STATE_CANCELED: "canceled",
  SUBSCRIPTION_STATE_EXPIRED: "expired",
  SUBSCRIPTION_STATE_PENDING_PURCHASE_CANCELED: "pending_purchase_canceled",
};

export function planFor(basePlanId: string, config: PlayProductConfig): Plan | null {
  if (basePlanId === config.basePlans.monthly) return "monthly";
  if (basePlanId === config.basePlans.yearly) return "yearly";
  return null;
}

export function interpret(purchase: SubscriptionPurchaseV2, config: PlayProductConfig): PurchaseInfo {
  const state = STATES[purchase.subscriptionState ?? ""];
  if (!state) throw new InvalidPurchase(`unknown subscription state ${purchase.subscriptionState ?? "(none)"}`);
  const item = (purchase.lineItems ?? []).find((line) => line.productId === config.subscriptionId);
  if (!item) throw new InvalidPurchase("not a purchase of this app's subscription");
  const basePlanId = item.offerDetails?.basePlanId ?? "";
  const plan = planFor(basePlanId, config);
  // A pending purchase may not name its plan yet; anything else must be one of ours.
  if (!plan && state !== "pending" && state !== "pending_purchase_canceled") {
    throw new InvalidPurchase("not one of this app's base plans");
  }
  const expiry = item.expiryTime ? new Date(item.expiryTime) : null;
  return {
    productId: config.subscriptionId,
    basePlanId: basePlanId || "unknown",
    plan,
    state,
    expiresAt: expiry && !Number.isNaN(expiry.getTime()) ? expiry : null,
    autoRenewing: item.autoRenewingPlan?.autoRenewEnabled === true,
    acknowledged: purchase.acknowledgementState === "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED",
    testPurchase: purchase.testPurchase !== undefined,
    linkedPurchaseToken: purchase.linkedPurchaseToken ?? null,
    obfuscatedAccountId: purchase.externalAccountIdentifiers?.obfuscatedExternalAccountId ?? null,
    orderId: item.latestSuccessfulOrderId ?? purchase.latestOrderId ?? null,
  };
}

/**
 * The state to store. A refund that withdrew access (a REVOKED or voided-purchase
 * notification) shows as expired at Google; it's kept as revoked so the app can say
 * so. Revoked and superseded never go back to a lesser state.
 */
export function nextState(google: PlayState, previous: PlayState | null, revokedNotice: boolean): PlayState {
  const grants = google === "active" || google === "in_grace_period" || google === "canceled";
  if (grants) return google;
  if (revokedNotice && google === "expired") return "revoked";
  if ((previous === "revoked" || previous === "superseded") && google === "expired") return previous;
  return google;
}

/** Whether a stored state gives Premium. The expiry date must also be in the future. */
export function grantsAccess(state: PlayState, expiresAt: Date | null, now: Date): boolean {
  return (state === "active" || state === "in_grace_period" || state === "canceled") && expiresAt !== null && expiresAt > now;
}

/** The premium_entitlements status for a stored state. */
export function entitlementStatus(state: PlayState): "active" | "expired" | "revoked" {
  if (state === "revoked") return "revoked";
  return state === "active" || state === "in_grace_period" || state === "canceled" ? "active" : "expired";
}

/** Google refunds a purchase that isn't acknowledged within three days. */
export function needsAcknowledgement(info: PurchaseInfo): boolean {
  return !info.acknowledged && (info.state === "active" || info.state === "in_grace_period" || info.state === "canceled");
}

/** States that may change without the person doing anything, worth re-checking with Google. */
export function isLive(state: PlayState): boolean {
  return ["pending", "active", "in_grace_period", "on_hold", "paused", "canceled"].includes(state);
}
