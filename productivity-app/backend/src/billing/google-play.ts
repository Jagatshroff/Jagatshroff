import { createSign } from "node:crypto";

/**
 * A small client for the two Google Play Developer API calls the server needs:
 * reading a subscription purchase (purchases.subscriptionsv2.get) and acknowledging
 * it (purchases.subscriptions.acknowledge). It signs in as a service account with a
 * self-signed JWT (RFC 7523), so no Google SDK is needed. The service account key
 * stays on the server.
 */

export const ANDROID_PUBLISHER_SCOPE = "https://www.googleapis.com/auth/androidpublisher";
const API_BASE = "https://androidpublisher.googleapis.com/androidpublisher/v3";
const DEFAULT_TOKEN_URI = "https://oauth2.googleapis.com/token";
const TIMEOUT_MS = 10_000;

/** The fields of SubscriptionPurchaseV2 that the server uses. */
export interface SubscriptionPurchaseV2 {
  subscriptionState?: string;
  acknowledgementState?: string;
  linkedPurchaseToken?: string;
  latestOrderId?: string;
  startTime?: string;
  testPurchase?: object;
  externalAccountIdentifiers?: { obfuscatedExternalAccountId?: string; obfuscatedExternalProfileId?: string };
  lineItems?: Array<{
    productId?: string;
    expiryTime?: string;
    latestSuccessfulOrderId?: string;
    autoRenewingPlan?: { autoRenewEnabled?: boolean };
    offerDetails?: { basePlanId?: string; offerId?: string };
  }>;
}

export interface PlayDeveloperApi {
  getSubscription(purchaseToken: string): Promise<SubscriptionPurchaseV2>;
  acknowledge(subscriptionId: string, purchaseToken: string): Promise<void>;
}

/**
 * kind: "invalid" when Google says the token isn't a purchase of this app (4xx other
 * than auth and rate limits), "unavailable" for anything that might work on retry.
 */
export class PlayApiError extends Error {
  readonly kind: "invalid" | "unavailable";
  readonly status: number | undefined;

  constructor(kind: "invalid" | "unavailable", message: string, status?: number) {
    super(message);
    this.kind = kind;
    this.status = status;
  }
}

export interface ServiceAccount {
  client_email: string;
  private_key: string;
  private_key_id?: string;
  token_uri?: string;
}

/** Reads the key from GOOGLE_PLAY_SERVICE_ACCOUNT_JSON: raw JSON or base64 of it. */
export function parseServiceAccount(value: string): ServiceAccount {
  const text = value.trim().startsWith("{") ? value : Buffer.from(value, "base64").toString("utf8");
  let parsed: unknown;
  try {
    parsed = JSON.parse(text);
  } catch {
    throw new Error("GOOGLE_PLAY_SERVICE_ACCOUNT_JSON is not valid JSON (or base64 of JSON)");
  }
  const account = parsed as Partial<ServiceAccount>;
  if (typeof account.client_email !== "string" || typeof account.private_key !== "string") {
    throw new Error("GOOGLE_PLAY_SERVICE_ACCOUNT_JSON needs client_email and private_key");
  }
  return account as ServiceAccount;
}

const base64url = (input: Buffer | string) => Buffer.from(input).toString("base64url");

/** The signed assertion exchanged for an access token. */
export function signAssertion(account: ServiceAccount, nowSeconds: number): string {
  const header = { alg: "RS256", typ: "JWT", ...(account.private_key_id ? { kid: account.private_key_id } : {}) };
  const claims = {
    iss: account.client_email,
    scope: ANDROID_PUBLISHER_SCOPE,
    aud: account.token_uri ?? DEFAULT_TOKEN_URI,
    iat: nowSeconds,
    exp: nowSeconds + 3600,
  };
  const unsigned = `${base64url(JSON.stringify(header))}.${base64url(JSON.stringify(claims))}`;
  const signature = createSign("RSA-SHA256").update(unsigned).sign(account.private_key);
  return `${unsigned}.${base64url(signature)}`;
}

export interface PlayClientOptions {
  packageName: string;
  account: ServiceAccount;
  fetch?: typeof fetch;
  apiBase?: string;
  now?: () => Date;
}

export function createPlayDeveloperApi(options: PlayClientOptions): PlayDeveloperApi {
  const doFetch = options.fetch ?? fetch;
  const apiBase = options.apiBase ?? API_BASE;
  const now = options.now ?? (() => new Date());
  const pkg = encodeURIComponent(options.packageName);
  let cached: { token: string; expiresAt: number } | null = null;

  async function accessToken(): Promise<string> {
    const nowMs = now().getTime();
    if (cached && cached.expiresAt - 60_000 > nowMs) return cached.token;
    const assertion = signAssertion(options.account, Math.floor(nowMs / 1000));
    let response: Response;
    try {
      response = await doFetch(options.account.token_uri ?? DEFAULT_TOKEN_URI, {
        method: "POST",
        headers: { "content-type": "application/x-www-form-urlencoded" },
        body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion }).toString(),
        signal: AbortSignal.timeout(TIMEOUT_MS),
      });
    } catch (error) {
      throw new PlayApiError("unavailable", `Google sign-in failed: ${(error as Error).message}`);
    }
    if (!response.ok) {
      // A rejected service account is a configuration problem, not a bad purchase.
      throw new PlayApiError("unavailable", `Google sign-in was refused (${response.status})`, response.status);
    }
    const body = (await response.json()) as { access_token?: string; expires_in?: number };
    if (!body.access_token) throw new PlayApiError("unavailable", "Google sign-in returned no access token");
    cached = { token: body.access_token, expiresAt: nowMs + (body.expires_in ?? 3600) * 1000 };
    return cached.token;
  }

  async function call(method: "GET" | "POST", path: string, body?: object): Promise<Response> {
    const token = await accessToken();
    let response: Response;
    try {
      response = await doFetch(`${apiBase}${path}`, {
        method,
        headers: {
          authorization: `Bearer ${token}`,
          ...(body ? { "content-type": "application/json" } : {}),
        },
        ...(body ? { body: JSON.stringify(body) } : {}),
        signal: AbortSignal.timeout(TIMEOUT_MS),
      });
    } catch (error) {
      throw new PlayApiError("unavailable", `Google Play didn't answer: ${(error as Error).message}`);
    }
    if (response.status === 401) cached = null;
    if (response.ok) return response;
    const retryable = response.status === 401 || response.status === 403 || response.status === 429 || response.status >= 500;
    throw new PlayApiError(retryable ? "unavailable" : "invalid", `Google Play answered ${response.status}`, response.status);
  }

  return {
    async getSubscription(purchaseToken) {
      const response = await call("GET", `/applications/${pkg}/purchases/subscriptionsv2/tokens/${encodeURIComponent(purchaseToken)}`);
      return (await response.json()) as SubscriptionPurchaseV2;
    },
    async acknowledge(subscriptionId, purchaseToken) {
      await call(
        "POST",
        `/applications/${pkg}/purchases/subscriptions/${encodeURIComponent(subscriptionId)}/tokens/${encodeURIComponent(purchaseToken)}:acknowledge`,
        {},
      );
    },
  };
}
