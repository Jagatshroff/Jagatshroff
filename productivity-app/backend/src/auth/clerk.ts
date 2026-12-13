import { verifyToken } from "@clerk/backend";
import { AppError, unauthenticated } from "../http/errors.ts";

export interface VerifiedSession {
  clerkUserId: string;
  sessionId: string | undefined;
  expiresAt: number;
}

export interface TokenVerifier {
  verify(token: string): Promise<VerifiedSession>;
}

export interface ClerkVerifierOptions {
  secretKey?: string | undefined;
  jwtKey?: string | undefined;
  authorizedParties: string[];
  issuer?: string | undefined;
}

/**
 * Verifies Clerk session tokens with the official @clerk/backend verifier:
 * signature (JWKS or PEM), exp/nbf with Clerk's clock-skew default and the
 * issuer when configured. We then require a `sub`, reject pending sessions
 * (`sts: pending`) and check `azp` ourselves: browser tokens carry the origin
 * in `azp`, which must be allow-listed, while native mobile session tokens may
 * carry no `azp` at all (the library would reject those outright).
 */
export function createClerkVerifier(options: ClerkVerifierOptions): TokenVerifier {
  return {
    async verify(token) {
      let claims: Record<string, unknown>;
      try {
        claims = (await verifyToken(token, {
          secretKey: options.secretKey,
          jwtKey: options.jwtKey,
          issuer: options.issuer,
        })) as unknown as Record<string, unknown>;
      } catch {
        // The library's message says why (expired, bad signature...). It is
        // not shown to clients, and tokens are never logged.
        throw unauthenticated("Your session has expired or is invalid. Sign in again.");
      }
      const azp = claims.azp;
      if (azp !== undefined && options.authorizedParties.length > 0 && !(typeof azp === "string" && options.authorizedParties.includes(azp))) {
        throw unauthenticated("Your session has expired or is invalid. Sign in again.");
      }
      const sub = claims.sub;
      if (typeof sub !== "string" || !sub.startsWith("user_")) {
        throw unauthenticated();
      }
      if (claims.sts === "pending") {
        throw new AppError("forbidden", "Finish setting up your account to continue.");
      }
      return {
        clerkUserId: sub,
        sessionId: typeof claims.sid === "string" ? claims.sid : undefined,
        expiresAt: typeof claims.exp === "number" ? claims.exp : 0,
      };
    },
  };
}

export function extractBearer(header: string | undefined): string {
  if (!header) throw unauthenticated();
  const match = /^Bearer\s+([A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]+)$/.exec(header.trim());
  if (!match?.[1]) throw unauthenticated();
  return match[1];
}
