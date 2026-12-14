import { z } from "zod";

const csv = z
  .string()
  .default("")
  .transform((value) =>
    value
      .split(",")
      .map((item) => item.trim())
      .filter((item) => item.length > 0),
  );

const EnvSchema = z.object({
  NODE_ENV: z.enum(["development", "test", "production"]).default("development"),
  PORT: z.coerce.number().int().min(1).max(65535).default(8080),
  HOST: z.string().default("0.0.0.0"),
  LOG_LEVEL: z.enum(["fatal", "error", "warn", "info", "debug", "trace", "silent"]).default("info"),

  // Runtime connection: a non-owner role so row-level security applies.
  DATABASE_URL: z.string().min(1),
  // Owner connection: migrations and privileged background jobs (account deletion).
  DATABASE_OWNER_URL: z.string().min(1),
  DATABASE_POOL_MAX: z.coerce.number().int().min(1).max(200).default(20),

  // Clerk. Either the secret key (JWKS fetched from the Backend API and cached)
  // or a PEM public key for networkless verification must be present.
  CLERK_SECRET_KEY: z.string().optional(),
  CLERK_JWT_KEY: z.string().optional(),
  // Allowed `azp` values. Native Android session tokens may omit azp; when they
  // carry one, it must be listed here.
  CLERK_AUTHORIZED_PARTIES: csv,
  // Optional exact issuer check, e.g. https://your-instance.clerk.accounts.dev
  CLERK_ISSUER: z.string().optional(),
  // Svix signing secret for the Clerk webhook endpoint (user.deleted sync).
  CLERK_WEBHOOK_SIGNING_SECRET: z.string().optional(),

  // 32-byte key, base64, for AES-256-GCM encryption of Break the Cycle free text.
  FIELD_ENCRYPTION_KEY: z
    .string()
    .refine((value) => Buffer.from(value, "base64").length === 32, "must be 32 bytes, base64-encoded"),

  // Server-side pepper for hashing redemption codes (base64, 32+ bytes). Without
  // it, code redemption is switched off (503); it never grants access by default.
  REDEMPTION_CODE_PEPPER: z
    .string()
    .optional()
    .refine((value) => value === undefined || Buffer.from(value, "base64").length >= 32, "must be at least 32 bytes, base64-encoded"),

  // Google Play Billing. Without a service account, purchases can't be verified, so
  // the billing endpoints answer 503 and grant nothing.
  GOOGLE_PLAY_PACKAGE_NAME: z.string().regex(/^[a-zA-Z][\w.]*$/).default("app.ascend"),
  // The service account's JSON key, raw or base64-encoded. Server-only: never in the app.
  GOOGLE_PLAY_SERVICE_ACCOUNT_JSON: z.preprocess((value) => (value === "" ? undefined : value), z.string().optional()),
  GOOGLE_PLAY_SUBSCRIPTION_ID: z.string().min(1).default("ascend_premium"),
  GOOGLE_PLAY_BASE_PLAN_MONTHLY: z.string().min(1).default("monthly"),
  GOOGLE_PLAY_BASE_PLAN_YEARLY: z.string().min(1).default("yearly"),
  // Real-time developer notifications (Pub/Sub push). The endpoint is served only
  // when both are set: the push subscription's OIDC audience and its service account.
  GOOGLE_PLAY_RTDN_AUDIENCE: z.preprocess((value) => (value === "" ? undefined : value), z.string().optional()),
  GOOGLE_PLAY_RTDN_SERVICE_ACCOUNT: z.preprocess((value) => (value === "" ? undefined : value), z.email().optional()),

  // AI. When ANTHROPIC_API_KEY is unset the rules-based planner is used.
  ANTHROPIC_API_KEY: z.string().optional(),
  AI_MODEL: z.string().default("claude-opus-5-5"),
  AI_TIMEOUT_MS: z.coerce.number().int().min(5_000).max(300_000).default(90_000),
  AI_DAILY_REQUESTS_PER_USER: z.coerce.number().int().min(0).max(100).default(6),
  AI_DAILY_OUTPUT_TOKENS_PER_USER: z.coerce.number().int().min(0).default(60_000),

  // Scoring
  POINTS_PER_TASK: z.coerce.number().int().min(0).max(1000).default(10),
  MAX_REWARDED_TASKS_PER_DAY: z.coerce.number().int().min(1).max(500).default(30),
  COMPLETION_GRACE_DAYS: z.coerce.number().int().min(0).max(7).default(2),

  // HTTP
  CORS_ORIGINS: csv,
  RATE_LIMIT_PER_MINUTE: z.coerce.number().int().min(1).default(240),
  // Failed sign-ins (missing, forged or expired tokens) per client address per minute.
  // Shown on the public privacy and account-deletion pages. Set before publishing.
  SUPPORT_EMAIL: z.preprocess((value) => (value === "" ? undefined : value), z.email().optional()),
  AUTH_FAILURES_PER_MINUTE: z.coerce.number().int().min(1).default(30),
  TRUST_PROXY: z
    .enum(["true", "false"])
    .default("false")
    .transform((value) => value === "true"),
});

export type AppConfig = z.infer<typeof EnvSchema>;

export function loadConfig(env: NodeJS.ProcessEnv = process.env): AppConfig {
  const parsed = EnvSchema.safeParse(env);
  if (!parsed.success) {
    const issues = parsed.error.issues.map((issue) => `${issue.path.join(".")}: ${issue.message}`);
    throw new Error(`Invalid configuration:\n  ${issues.join("\n  ")}`);
  }
  const config = parsed.data;
  if (!config.CLERK_SECRET_KEY && !config.CLERK_JWT_KEY) {
    throw new Error("Invalid configuration: set CLERK_SECRET_KEY or CLERK_JWT_KEY");
  }
  return config;
}
