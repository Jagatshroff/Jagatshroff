import cors from "@fastify/cors";
import helmet from "@fastify/helmet";
import rateLimit from "@fastify/rate-limit";
import Fastify, { type FastifyInstance } from "fastify";
import { randomUUID } from "node:crypto";
import { premiumRoutes } from "./premium/routes.ts";
import { billingRoutes, playNotificationRoutes } from "./billing/routes.ts";
import { publicPages } from "./public/pages.ts";
import { accountRoutes, clerkWebhookRoutes } from "./account/routes.ts";
import { behaviourRoutes } from "./behaviour/routes.ts";
import { challengeRoutes } from "./challenges/routes.ts";
import { focusRoutes } from "./focus/routes.ts";
import { goalRoutes } from "./goals/routes.ts";
import { habitRoutes } from "./habits/routes.ts";
import { type AppDeps, authenticate } from "./http/context.ts";
import { errorHandler } from "./http/errors.ts";
import { leaderboardRoutes } from "./leaderboard/routes.ts";
import { onboardingRoutes } from "./onboarding/routes.ts";
import { planRoutes } from "./planning/routes.ts";
import { reportRoutes } from "./reports/routes.ts";
import { routineRoutes } from "./routines/routes.ts";
import { taskRoutes } from "./tasks/routes.ts";
import { meRoutes } from "./users/routes.ts";

export async function buildApp(deps: AppDeps): Promise<FastifyInstance> {
  const app = Fastify({
    logger:
      deps.config.LOG_LEVEL === "silent"
        ? false
        : {
            level: deps.config.LOG_LEVEL,
            ...(deps.logStream ? { stream: deps.logStream } : {}),
            // Request logs carry method, path and status only: never bodies, tokens or
            // query strings (a task search term is personal).
            redact: ["req.headers.authorization", "req.headers.cookie"],
            serializers: {
              req: (req: { method: string; url: string; id: string }) => ({
                id: req.id,
                method: req.method,
                url: req.url.split("?")[0],
              }),
            },
          },
    genReqId: () => randomUUID(),
    bodyLimit: 256 * 1024,
    trustProxy: deps.config.TRUST_PROXY,
  });

  app.setErrorHandler(errorHandler);
  app.setNotFoundHandler((request, reply) => {
    void reply.status(404).send({
      error: { code: "not_found", message: "No such endpoint.", details: [], requestId: request.id },
    });
  });
  await app.register(helmet, { global: true });
  await app.register(cors, { origin: deps.config.CORS_ORIGINS.length > 0 ? deps.config.CORS_ORIGINS : false });

  app.get("/health", async () => {
    await deps.db.api.query("SELECT 1");
    return { status: "ok" };
  });

  publicPages(app, deps);

  const signingSecret = deps.config.CLERK_WEBHOOK_SIGNING_SECRET;
  if (signingSecret) {
    await app.register(async (hooks) => clerkWebhookRoutes(hooks, deps, signingSecret));
  }
  const play = deps.play;
  const pushVerifier = deps.pushVerifier;
  if (play && pushVerifier) {
    await app.register(async (hooks) => playNotificationRoutes(hooks, deps, play, pushVerifier));
  }

  await app.register(async (api) => {
    api.decorateRequest("auth", null);
    api.addHook("onRequest", authenticate(deps));
    // Every API answer is someone's personal data: never let a proxy or the device cache it.
    api.addHook("onSend", async (_request, reply) => {
      if (!reply.hasHeader("cache-control")) reply.header("cache-control", "no-store");
    });
    await api.register(rateLimit, {
      hook: "preHandler",
      max: deps.config.RATE_LIMIT_PER_MINUTE,
      timeWindow: "1 minute",
      keyGenerator: (request) => request.auth?.userId ?? request.ip,
    });
    meRoutes(api, deps);
    onboardingRoutes(api, deps);
    planRoutes(api, deps);
    taskRoutes(api, deps);
    routineRoutes(api, deps);
    habitRoutes(api, deps);
    goalRoutes(api, deps);
    focusRoutes(api, deps);
    behaviourRoutes(api, deps);
    challengeRoutes(api, deps);
    leaderboardRoutes(api, deps);
    reportRoutes(api, deps);
    accountRoutes(api, deps);
    premiumRoutes(api, deps);
    billingRoutes(api, deps);
  });

  return app;
}
