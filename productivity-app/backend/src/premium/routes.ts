import type { FastifyInstance } from "fastify";
import { z } from "zod";
import { type AppDeps, requireAuth, userTx } from "../http/context.ts";
import { AppError } from "../http/errors.ts";
import { decodePepper, hashCode, normalizeCode } from "./codes.ts";
import { premiumStatus } from "./entitlements.ts";
import { syncDeps } from "../billing/routes.ts";
import { refreshStale } from "../billing/service.ts";

const RedeemBody = z.object({ code: z.string().max(200) }).strict();

type Outcome =
  | "redeemed"
  | "already_redeemed_by_you"
  | "already_lifetime"
  | "invalid"
  | "revoked"
  | "redeemed_by_other"
  | "locked";

/**
 * One message for every code that can't be used. Saying "already redeemed" or
 * "revoked" would confirm that a guess matched a real code.
 */
const REJECTED = "That code can't be redeemed. Check it and try again.";

export function premiumRoutes(app: FastifyInstance, deps: AppDeps) {
  const pepper = decodePepper(deps.config.REDEMPTION_CODE_PEPPER);

  /** The caller's Premium access, from the server's records only. */
  app.get("/v1/premium/entitlement", async (request, reply) => {
    const auth = requireAuth(request);
    reply.header("cache-control", "no-store");
    // Catch up on subscription changes no notification told us about (bounded, never throws).
    if (deps.play) await refreshStale(syncDeps(deps, deps.play), auth.userId);
    return userTx(deps, auth, (client) => premiumStatus(client, auth.userId, deps.now()));
  });

  /**
   * Redeems a founder code for the signed-in account. The account comes only from
   * the verified Clerk token. Redemption and the lifetime entitlement are written
   * in one transaction by redeem_founder_code(), which locks the code row.
   * The code itself is never logged, stored or echoed back.
   */
  app.post(
    "/v1/premium/redeem",
    { config: { rateLimit: { max: 5, timeWindow: "15 minutes" } } },
    async (request, reply) => {
      const auth = requireAuth(request);
      reply.header("cache-control", "no-store");
      if (!pepper) throw new AppError("service_unavailable", "Code redemption isn't available right now.");
      const body = RedeemBody.safeParse(request.body);
      if (!body.success) throw new AppError("unprocessable", REJECTED);
      const normalized = normalizeCode(body.data.code);
      if (!normalized) throw new AppError("unprocessable", REJECTED);
      const codeHash = hashCode(normalized, pepper);

      const result = await userTx(deps, auth, async (client) => {
        const row = await client.query<{ outcome: Outcome }>("SELECT redeem_founder_code($1) AS outcome", [codeHash]);
        const outcome = row.rows[0]!.outcome;
        // Read back inside the same transaction, so the answer reflects the commit.
        const status = await premiumStatus(client, auth.userId, deps.now());
        return { outcome, status };
      });

      switch (result.outcome) {
        case "redeemed":
        case "already_redeemed_by_you":
          return {
            success: true,
            alreadyActive: result.outcome === "already_redeemed_by_you",
            entitlement: { type: "founder_lifetime", status: "active", expiresAt: null },
            premium: result.status,
          };
        case "already_lifetime":
          throw new AppError("conflict", "You already have lifetime Premium.");
        case "locked":
          throw new AppError("rate_limited", "Too many attempts. Try again tomorrow.");
        default:
          throw new AppError("unprocessable", REJECTED);
      }
    },
  );
}
