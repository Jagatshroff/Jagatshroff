import { generateKeyPairSync } from "node:crypto";
import { SignJWT, createLocalJWKSet, exportJWK, generateKeyPair, importSPKI, jwtVerify } from "jose";
import { describe, expect, it } from "vitest";
import {
  ANDROID_PUBLISHER_SCOPE,
  PlayApiError,
  createPlayDeveloperApi,
  parseServiceAccount,
  signAssertion,
} from "../../src/billing/google-play.ts";
import { createPushVerifier } from "../../src/billing/pubsub.ts";
import {
  InvalidPurchase,
  entitlementStatus,
  grantsAccess,
  interpret,
  needsAcknowledgement,
  nextState,
} from "../../src/billing/state.ts";

const CONFIG = { subscriptionId: "ascend_premium", basePlans: { monthly: "monthly", yearly: "yearly" } };
const NOW = new Date("2026-12-14T12:00:00Z");

function purchase(state: string, overrides: Record<string, unknown> = {}) {
  return {
    subscriptionState: `SUBSCRIPTION_STATE_${state}`,
    acknowledgementState: "ACKNOWLEDGEMENT_STATE_PENDING",
    lineItems: [
      {
        productId: "ascend_premium",
        expiryTime: "2027-01-14T12:00:00Z",
        autoRenewingPlan: { autoRenewEnabled: true },
        offerDetails: { basePlanId: "monthly" },
        latestSuccessfulOrderId: "GPA.1234",
      },
    ],
    externalAccountIdentifiers: { obfuscatedExternalAccountId: "abc" },
    ...overrides,
  };
}

describe("reading Google's answer", () => {
  it("reads an active monthly subscription", () => {
    const info = interpret(purchase("ACTIVE"), CONFIG);
    expect(info).toMatchObject({
      plan: "monthly",
      state: "active",
      autoRenewing: true,
      acknowledged: false,
      obfuscatedAccountId: "abc",
      orderId: "GPA.1234",
      testPurchase: false,
    });
    expect(info.expiresAt?.toISOString()).toBe("2027-01-14T12:00:00.000Z");
  });

  it("maps every subscription state", () => {
    const states = ["PENDING", "ACTIVE", "IN_GRACE_PERIOD", "ON_HOLD", "PAUSED", "CANCELED", "EXPIRED", "PENDING_PURCHASE_CANCELED"];
    expect(states.map((s) => interpret(purchase(s), CONFIG).state)).toEqual([
      "pending", "active", "in_grace_period", "on_hold", "paused", "canceled", "expired", "pending_purchase_canceled",
    ]);
  });

  it("refuses another product, an unknown base plan, or an unknown state", () => {
    const other = purchase("ACTIVE", { lineItems: [{ productId: "something_else", offerDetails: { basePlanId: "monthly" } }] });
    expect(() => interpret(other, CONFIG)).toThrow(InvalidPurchase);
    const plan = purchase("ACTIVE", { lineItems: [{ productId: "ascend_premium", expiryTime: "2027-01-01T00:00:00Z", offerDetails: { basePlanId: "weekly" } }] });
    expect(() => interpret(plan, CONFIG)).toThrow(InvalidPurchase);
    expect(() => interpret(purchase("MADE_UP"), CONFIG)).toThrow(InvalidPurchase);
  });

  it("accepts a pending purchase that doesn't name its plan yet", () => {
    const pending = purchase("PENDING", { lineItems: [{ productId: "ascend_premium" }] });
    expect(interpret(pending, CONFIG)).toMatchObject({ state: "pending", plan: null, expiresAt: null });
  });

  it("notices test purchases and acknowledgement", () => {
    const info = interpret(purchase("ACTIVE", { testPurchase: {}, acknowledgementState: "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED" }), CONFIG);
    expect(info.testPurchase).toBe(true);
    expect(info.acknowledged).toBe(true);
    expect(needsAcknowledgement(info)).toBe(false);
  });
});

describe("access rules", () => {
  const future = new Date("2027-01-01T00:00:00Z");
  const past = new Date("2026-12-01T00:00:00Z");

  it("grants access while active, in grace, or cancelled but not yet expired", () => {
    expect(grantsAccess("active", future, NOW)).toBe(true);
    expect(grantsAccess("in_grace_period", future, NOW)).toBe(true);
    expect(grantsAccess("canceled", future, NOW)).toBe(true);
  });

  it("never grants access after the expiry date, or on hold, paused, pending, expired or revoked", () => {
    expect(grantsAccess("active", past, NOW)).toBe(false);
    expect(grantsAccess("canceled", past, NOW)).toBe(false);
    for (const state of ["on_hold", "paused", "pending", "expired", "revoked", "superseded", "pending_purchase_canceled"] as const) {
      expect(grantsAccess(state, future, NOW)).toBe(false);
    }
    expect(grantsAccess("active", null, NOW)).toBe(false);
  });

  it("keeps a refund-revoked subscription revoked, and lets a renewal through", () => {
    expect(nextState("expired", "active", true)).toBe("revoked");
    expect(nextState("expired", "revoked", false)).toBe("revoked");
    expect(nextState("expired", "superseded", false)).toBe("superseded");
    expect(nextState("active", "revoked", false)).toBe("active");
    expect(nextState("on_hold", "active", false)).toBe("on_hold");
    expect(nextState("active", null, true)).toBe("active");
  });

  it("maps states to entitlement statuses", () => {
    expect(entitlementStatus("active")).toBe("active");
    expect(entitlementStatus("canceled")).toBe("active");
    expect(entitlementStatus("in_grace_period")).toBe("active");
    expect(entitlementStatus("on_hold")).toBe("expired");
    expect(entitlementStatus("revoked")).toBe("revoked");
  });

  it("acknowledges only paid purchases that aren't acknowledged yet", () => {
    expect(needsAcknowledgement(interpret(purchase("ACTIVE"), CONFIG))).toBe(true);
    expect(needsAcknowledgement(interpret(purchase("PENDING"), CONFIG))).toBe(false);
    expect(needsAcknowledgement(interpret(purchase("EXPIRED"), CONFIG))).toBe(false);
  });
});

describe("Google Play Developer API client", () => {
  const { privateKey, publicKey } = generateKeyPairSync("rsa", { modulusLength: 2048 });
  const account = {
    client_email: "billing@example-project.iam.gserviceaccount.com",
    private_key: privateKey.export({ type: "pkcs8", format: "pem" }).toString(),
    private_key_id: "key-1",
  };

  it("reads the service account from JSON or base64", () => {
    const json = JSON.stringify(account);
    expect(parseServiceAccount(json).client_email).toBe(account.client_email);
    expect(parseServiceAccount(Buffer.from(json).toString("base64")).client_email).toBe(account.client_email);
    expect(() => parseServiceAccount("{}")).toThrow(/client_email/);
    expect(() => parseServiceAccount("not json")).toThrow(/valid JSON/);
  });

  it("signs an RS256 assertion for the Android Publisher scope", async () => {
    const assertion = signAssertion(account, Math.floor(NOW.getTime() / 1000));
    const key = await importSPKI(publicKey.export({ type: "spki", format: "pem" }).toString(), "RS256");
    const { payload, protectedHeader } = await jwtVerify(assertion, key, { currentDate: NOW });
    expect(protectedHeader).toMatchObject({ alg: "RS256", kid: "key-1" });
    expect(payload).toMatchObject({ iss: account.client_email, scope: ANDROID_PUBLISHER_SCOPE, aud: "https://oauth2.googleapis.com/token" });
    expect(payload.exp! - payload.iat!).toBe(3600);
  });

  function fakeGoogle(api: (url: string, init: RequestInit) => Response) {
    const calls: Array<{ url: string; init: RequestInit }> = [];
    let tokens = 0;
    const doFetch = (async (input: string | URL, init: RequestInit = {}) => {
      const url = input.toString();
      calls.push({ url, init });
      if (url === "https://oauth2.googleapis.com/token") {
        tokens += 1;
        return Response.json({ access_token: `access-${tokens}`, expires_in: 3600 });
      }
      return api(url, init);
    }) as typeof fetch;
    return { calls, doFetch, tokenCount: () => tokens };
  }

  it("calls subscriptionsv2.get and acknowledge with a cached access token", async () => {
    const google = fakeGoogle((url) => (url.endsWith(":acknowledge") ? new Response(null, { status: 200 }) : Response.json(purchase("ACTIVE"))));
    const api = createPlayDeveloperApi({ packageName: "app.ascend", account, fetch: google.doFetch, now: () => NOW });
    const sub = await api.getSubscription("tok/en+1");
    expect(sub.subscriptionState).toBe("SUBSCRIPTION_STATE_ACTIVE");
    await api.acknowledge("ascend_premium", "tok/en+1");
    const [token, get, ack] = google.calls;
    expect(token!.init.body).toContain("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer");
    expect(get!.url).toBe("https://androidpublisher.googleapis.com/androidpublisher/v3/applications/app.ascend/purchases/subscriptionsv2/tokens/tok%2Fen%2B1");
    expect((get!.init.headers as Record<string, string>).authorization).toBe("Bearer access-1");
    expect(ack!.url).toBe(
      "https://androidpublisher.googleapis.com/androidpublisher/v3/applications/app.ascend/purchases/subscriptions/ascend_premium/tokens/tok%2Fen%2B1:acknowledge",
    );
    expect(ack!.init.method).toBe("POST");
    expect(google.tokenCount()).toBe(1);
  });

  it("calls a rejected token invalid, and server or auth trouble unavailable", async () => {
    for (const [status, kind] of [[400, "invalid"], [404, "invalid"], [410, "invalid"], [401, "unavailable"], [403, "unavailable"], [429, "unavailable"], [503, "unavailable"]] as const) {
      const google = fakeGoogle(() => new Response("{}", { status }));
      const api = createPlayDeveloperApi({ packageName: "app.ascend", account, fetch: google.doFetch, now: () => NOW });
      const error = await api.getSubscription("t").catch((e: unknown) => e);
      expect(error).toBeInstanceOf(PlayApiError);
      expect((error as PlayApiError).kind).toBe(kind);
    }
  });

  it("treats a network failure as unavailable", async () => {
    const api = createPlayDeveloperApi({
      packageName: "app.ascend",
      account,
      fetch: (async () => {
        throw new TypeError("fetch failed");
      }) as typeof fetch,
      now: () => NOW,
    });
    await expect(api.getSubscription("t")).rejects.toMatchObject({ kind: "unavailable" });
  });
});

describe("Pub/Sub push tokens", () => {
  const audience = "https://api.example.test/v1/billing/google/notifications";
  const email = "rtdn-push@example-project.iam.gserviceaccount.com";

  async function setup() {
    const google = await generateKeyPair("RS256", { extractable: true });
    const other = await generateKeyPair("RS256", { extractable: true });
    const jwk = { ...(await exportJWK(google.publicKey)), kid: "g1", alg: "RS256" };
    const verify = createPushVerifier({ audience, serviceAccount: email, keys: createLocalJWKSet({ keys: [jwk] }) });
    const sign = (claims: Record<string, unknown>, key = google.privateKey, iss = "https://accounts.google.com", aud = audience) =>
      new SignJWT(claims).setProtectedHeader({ alg: "RS256", kid: "g1" }).setIssuer(iss).setAudience(aud).setIssuedAt().setExpirationTime("5m").sign(key);
    return { verify, sign, other };
  }

  it("accepts Google's token for the configured audience and account", async () => {
    const { verify, sign } = await setup();
    await expect(verify(`Bearer ${await sign({ email, email_verified: true })}`)).resolves.toBeUndefined();
  });

  it("refuses a missing, foreign, mis-addressed or wrong-account token", async () => {
    const { verify, sign, other } = await setup();
    await expect(verify(undefined)).rejects.toMatchObject({ code: "unauthenticated" });
    await expect(verify(`Bearer ${await sign({ email, email_verified: true }, other.privateKey)}`)).rejects.toMatchObject({ code: "unauthenticated" });
    await expect(verify(`Bearer ${await sign({ email, email_verified: true }, undefined, "https://evil.example")}`)).rejects.toMatchObject({ code: "unauthenticated" });
    await expect(verify(`Bearer ${await sign({ email, email_verified: true }, undefined, undefined, "https://other")}`)).rejects.toMatchObject({ code: "unauthenticated" });
    await expect(verify(`Bearer ${await sign({ email: "someone@else.test", email_verified: true })}`)).rejects.toMatchObject({ code: "unauthenticated" });
    await expect(verify(`Bearer ${await sign({ email, email_verified: false })}`)).rejects.toMatchObject({ code: "unauthenticated" });
  });
});
