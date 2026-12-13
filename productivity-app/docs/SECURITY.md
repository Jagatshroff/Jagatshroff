# Security

## Secrets

- No secret is in the app or in Git. The APK holds only the Clerk **publishable** key and the API URL, both public.
- Server secrets (`CLERK_SECRET_KEY`, `CLERK_WEBHOOK_SIGNING_SECRET`, database passwords, `FIELD_ENCRYPTION_KEY`, `ANTHROPIC_API_KEY`) come from environment variables. In production, inject them from the host's secret manager. `.env.example` files hold placeholder names only; `.env`, keystores and `local.properties` are ignored by Git.
- Signing keys for release builds aren't in the repository and aren't configured in Gradle; sign in CI with a secret store.

## Identity and authorisation

- Clerk owns passwords, codes and sessions. The database stores only the Clerk user id.
- Every API request is authenticated from the Clerk session token (see [AUTHENTICATION](AUTHENTICATION.md)). The user id comes only from the verified token; ids in bodies or paths are never trusted for identity.
- Every query is scoped by `user_id`, and PostgreSQL row-level security enforces the same rule underneath: the API connects as `app_api`, which doesn't own the tables and can't bypass RLS. A missing `WHERE` returns nothing instead of someone else's rows. Integration tests check that one user can't read, change or delete another's data.
- Points are awarded only by the server, inside the completion transaction, from server-side rules. The client can't send a score. Each completion can award once (unique ledger key) and an undo reverses exactly once.
- Focus minutes are capped by what the server saw pass (see [FOCUS_TIMER_LIMITATIONS](FOCUS_TIMER_LIMITATIONS.md)).

## Private data (Break the Cycle)

- Goal names, trigger names and notes are encrypted with AES-256-GCM before they reach the database, with the user id as associated data so a row can't be moved to another account and decrypted.
- These tables aren't read by reports, leaderboards, challenges, analytics or the AI planner. Nothing from them is logged.
- A person can delete one entry or everything in the section at once; deleting the account removes all of it.

## Data handling

- Request logs contain the method, path (no query string), status and timing. Bodies, tokens and cookies aren't logged.
- Export (`GET /v1/me/export`) returns everything stored, served with `Cache-Control: no-store`.
- Deleting the account deletes the Clerk user and every row. A Clerk `user.deleted` webhook (signature checked) does the same if the account is removed in Clerk.
- The Android app turns off backups, uses HTTPS only in release builds, keeps the Clerk session in the SDK's own storage, and clears its local database, sync queue and focus state on sign-out.
- App usage data from Usage Access stays on the phone. Only package names chosen for a focus block list are sent.

## Abuse limits

Global per-user rate limit, plus tighter limits on plan generation, completions, export and account deletion. Request bodies are capped at 256 KB. AI calls have per-user daily request and token caps, a timeout, and a rules-based fallback.

## Android rules

No root assumptions, hidden APIs, accessibility-service tricks, device administration, covert monitoring or deceptive overlays. The block screen says what it is and always leaves calls, emergency services, settings and the home screen reachable.

## Reporting

Report security issues privately to the maintainers rather than in a public issue.

## Known gaps

- Certificate pinning isn't set up (it needs the production certificate chain).
- The field-encryption key is a single key from the environment; key rotation and a KMS integration aren't built.
- No automated dependency or container scanning is configured yet.
