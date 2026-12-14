import { type JWTVerifyGetKey, createRemoteJWKSet, jwtVerify } from "jose";
import { AppError } from "../http/errors.ts";

/**
 * Pub/Sub push with authentication sends `Authorization: Bearer <OIDC token>`, signed
 * by Google, whose audience is the one set on the push subscription and whose email
 * is the push subscription's service account. Anything else is refused.
 *
 * A forged notification couldn't grant anything anyway (every notification only
 * makes the server re-read the purchase from Google), but it would cost API calls.
 */
export type PushVerifier = (authorization: string | undefined) => Promise<void>;

const GOOGLE_CERTS = new URL("https://www.googleapis.com/oauth2/v3/certs");

export function createPushVerifier(options: { audience: string; serviceAccount: string; keys?: JWTVerifyGetKey }): PushVerifier {
  const keys = options.keys ?? createRemoteJWKSet(GOOGLE_CERTS);
  return async (authorization) => {
    const match = /^Bearer (\S+)$/.exec(authorization ?? "");
    if (!match) throw new AppError("unauthenticated", "Missing push token.");
    try {
      const { payload } = await jwtVerify(match[1]!, keys, {
        issuer: ["https://accounts.google.com", "accounts.google.com"],
        audience: options.audience,
        algorithms: ["RS256"],
      });
      if (payload.email !== options.serviceAccount || payload.email_verified !== true) throw new Error("wrong account");
    } catch {
      throw new AppError("unauthenticated", "Invalid push token.");
    }
  };
}
