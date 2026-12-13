# Architecture

```
Android app ──HTTPS, Clerk session JWT──▶ Groundwork API (Fastify) ──▶ PostgreSQL (RLS)
     │                                          │
     └── Clerk Android SDK ◀──────────▶ Clerk    └──▶ Anthropic API (optional, plan drafts only)
```

## Principles

1. **The server decides anything that matters to other people or to trust**: points, ranks, completion eligibility, plan validity, focus time credited.
2. **Identity comes only from a verified token.** The API never accepts a user id from the client; every query runs as the verified user.
3. **Defence in depth for data isolation.** Route code filters by user, and PostgreSQL row-level security enforces the same rule for the runtime role.
4. **Honest features.** Where Android limits what an app can do (blocking apps, exact reminders), the app says so instead of pretending.

## Backend

- `src/app.ts` builds the Fastify app: helmet, CORS allow-list, rate limiting (global plus tighter limits on AI generation and export), JSON-only errors, request ids.
- `src/auth/clerk.ts` verifies Clerk session tokens with `@clerk/backend`'s `verifyToken` (JWKS via the secret key, or a PEM key for networkless verification). It requires `sub`, rejects pending sessions and checks `azp` against an allow-list when present (native tokens may have none).
- `src/http/context.ts` maps the Clerk user to an internal user row (created on first request), then `userTx` opens a transaction, runs `SET LOCAL app.user_id = …` and hands the route a client. RLS policies compare `user_id` to that setting.
- Two database roles: `app` owns the schema and runs migrations and account purges; `app_api` is the runtime role with `NOBYPASSRLS`.
- Features live in folders (`onboarding`, `planning`, `tasks`, `routines`, `habits`, `goals`, `focus`, `behaviour`, `challenges`, `leaderboard`, `reports`, `account`). Pure rules (scoring, recurrence, habit stats, report insights, plan validation) are separate from routes and unit tested.
- Writes that clients retry use an `Idempotency-Key` header or a client-generated UUID, so replays never double-apply.
- Plan generation: `planning/generate.ts` asks Claude (`claude-opus-5-5`, structured output parsed with zod, server-side fallbacks enabled) for a draft, validates it with the same checker used for edits, retries once with the problems listed, and otherwise uses the deterministic rules planner. Per-user daily request and token caps live in `ai_usage`. No database connection is held during the AI call.

## Android

Single `app` module with packages per feature. For this size of app a single module keeps builds simple; feature packages keep boundaries clear enough to split into modules later.

- `core/auth`: `AuthRepository` interface with a Clerk implementation; `SessionCleaner` wipes local data on sign-out.
- `core/network`: Retrofit API, DTOs, an OkHttp interceptor that attaches the Clerk session token, and an authenticator that refreshes it once on 401.
- `core/data`: Room cache of task occurrences plus an outbox of offline changes; `TaskRepository` is the single source of truth for task screens.
- `core/sync`: WorkManager worker that replays the outbox in order (stops at the first transient failure; drops changes the server permanently rejects).
- `focus/`: the focus engine (see below).
- `feature/*`: Compose screens with Hilt ViewModels exposing `StateFlow` UI state.
- `designsystem/`: theme (light and dark), components, inputs, charts.
- `navigation/`: a root state machine (signed out → onboarding → plan → app) and an adaptive shell (`NavigationSuiteScaffold`: bottom bar on phones, rail on tablets).

### Focus engine

`ActiveFocus` is an immutable record of the running session, saved synchronously to SharedPreferences on every change. `FocusService` (foreground service, type `specialUse`) checks once a second which app is in the foreground via `UsageStatsManager` and, if it's in the session's blocked list and not on the always-allowed list, shows `BlockActivity`. The service is sticky, and `BootReceiver` restarts it after a reboot or update. `FocusSyncWorker` sends start, finish and reflection to the API; each call is idempotent on the session's client id.

## Key decisions

| Decision | Why |
| --- | --- |
| Clerk for identity | Required. Passwords and MFA stay with Clerk; we store only the Clerk user id. |
| Fastify + plain SQL (`pg`) | Small surface, fast, explicit transactions for RLS. No ORM hiding the `SET LOCAL`. |
| Rules planner as the baseline | Plans must work without an AI key, when the AI fails, or when a user hits their cap. |
| Usage Access + overlay for app blocking | The only public, non-deceptive way for a normal app. Accessibility services and device admin are reserved for other purposes and policy-restricted. |
| Kotlin 2.4.21 | Hilt 2.61's metadata reader doesn't accept Kotlin 2.5 output yet. |
| compileSdk 37.2, targetSdk 36 | The current Compose BOM needs compileSdk 37.1+; targeting 36 until 37 behaviour changes are reviewed. |

## Scaling to 50,000 users

The load test (see TESTING) sustained ~740 requests/s on one Node process with a local database, p99 104 ms. A typical active user makes far fewer than one request per minute, so a few API instances behind a load balancer and a managed PostgreSQL with a connection pooler cover 50k registered users with headroom. Leaderboard ranks come from an indexed `leaderboard_entries` table, not from scanning events. Reports are computed on demand from indexed tables; if they become hot, cache per user per period.

## Risks

- **App blocking can be bypassed** by revoking Usage Access, force-stopping the app or uninstalling it. Documented and surfaced in the UI.
- **Clerk native API changes**: the Android SDK is young; keep it pinned and test upgrades.
- **AI costs**: capped per user per day; the rules planner is the fallback.
- **Clock manipulation** could inflate on-device focus time; the server credits at most the time it observed between start and finish.
