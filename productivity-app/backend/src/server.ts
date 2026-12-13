import { createClerkClient } from "@clerk/backend";
import { createClaudePlanAi } from "./ai/planner-ai.ts";
import { buildApp } from "./app.ts";
import { createClerkVerifier } from "./auth/clerk.ts";
import { loadConfig } from "./config.ts";
import { migrate } from "./db/migrate.ts";
import { createDatabase } from "./db/pool.ts";
import { FieldCipher } from "./lib/crypto.ts";

const config = loadConfig();
const db = createDatabase(config.DATABASE_URL, config.DATABASE_OWNER_URL, config.DATABASE_POOL_MAX);

if (process.env.MIGRATE_ON_START === "true") {
  await migrate(config.DATABASE_OWNER_URL);
}

const app = await buildApp({
  config,
  db,
  verifier: createClerkVerifier({
    secretKey: config.CLERK_SECRET_KEY,
    jwtKey: config.CLERK_JWT_KEY,
    authorizedParties: config.CLERK_AUTHORIZED_PARTIES,
    issuer: config.CLERK_ISSUER,
  }),
  cipher: new FieldCipher(config.FIELD_ENCRYPTION_KEY),
  planAi: config.ANTHROPIC_API_KEY
    ? createClaudePlanAi({ apiKey: config.ANTHROPIC_API_KEY, model: config.AI_MODEL, timeoutMs: config.AI_TIMEOUT_MS })
    : null,
  identity: config.CLERK_SECRET_KEY
    ? (() => {
        const clerk = createClerkClient({ secretKey: config.CLERK_SECRET_KEY });
        return {
          deleteUser: async (clerkUserId: string) => {
            await clerk.users.deleteUser(clerkUserId);
          },
        };
      })()
    : null,
  now: () => new Date(),
});

const shutdown = async (signal: string) => {
  app.log.info({ signal }, "shutting down");
  await app.close();
  await db.close();
  process.exit(0);
};
process.on("SIGTERM", () => void shutdown("SIGTERM"));
process.on("SIGINT", () => void shutdown("SIGINT"));

await app.listen({ port: config.PORT, host: config.HOST });
