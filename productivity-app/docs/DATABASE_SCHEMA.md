# Database schema

PostgreSQL 16. Migrations live in `database/migrations` and are applied in order by `npm run migrate` (as the owner role). Every table that holds user data has a `user_id` column, a foreign key to `users(id) ON DELETE CASCADE`, and a row-level security policy `user_id = app_current_user_id()`.

## Roles

| Role | Used by | Rights |
| --- | --- | --- |
| `app` | migrations, account purge, Clerk webhook | owns the schema; bypasses RLS as owner |
| `app_api` | the running API | `SELECT/INSERT/UPDATE/DELETE` on tables; `NOBYPASSRLS` |

`database/setup-roles.sql` creates `app_api`. Each API transaction sets `app.user_id` with `SET LOCAL`, so a query that forgot its `WHERE user_id = …` still can't see other people's rows.

## Tables

### Identity and settings
- **users**: `id`, `clerk_user_id` (unique, the only link to Clerk), `onboarding_status`, `deletion_requested_at`. No email, no password.
- **user_profiles**: display name, age range, IANA time zone, optional avatar URL.
- **user_preferences**: theme, reduce motion, reminder switches, quiet hours, `leaderboard_visible`.

### Onboarding
- **onboarding_sessions**: one per user; `current_step` and `version` for resume and conflict detection.
- **onboarding_responses**: one JSON row per section (`profile`, `sleep`, `commitments`, `goals`, `availability`, `activities`, `routine_style`, `challenges`, `notifications`), validated by zod before it's stored.
- **user_commitments**, **user_availability**, **user_goal_preferences**: normalised copies written when onboarding is completed. One primary goal per user (partial unique index).

### Plans, routines, tasks
- **plans**: `draft | active | archived`; `proposal` (JSON), `warnings`, `source` (`ai` or `rules`). At most one active plan per user (partial unique index).
- **routines**, **routine_activities** (start/end time, ISO days), **routine_activity_logs** (one per activity per local date: `completed | skipped`).
- **tasks**: the definition (title, priority `low|medium|high|critical`, category, recurrence JSON, optional plan link). Full-text index on title.
- **task_instances**: one row per scheduled date (`pending | completed | skipped | cancelled`), unique on `(task_id, scheduled_date)`; generated ahead within a horizon.
- **task_completions**: who completed which instance and when; at most one non-revoked completion per instance.
- **task_subtasks**.

### Habits and goals
- **habits**: measurement `binary | count | duration`, target, frequency JSON (`daily`, chosen `weekdays`, `times_per_week`), status `active | paused | archived`.
- **habit_logs**: one per habit per local date with value and `done | partial | skipped`.
- **goals**, **goal_milestones**, **goal_progress_entries** (history of numeric/percent updates).

### Focus
- **focus_sessions**: unique `(user_id, client_session_id)` for idempotent start; planned and credited seconds, status, blocked attempts, reflection.
- **focus_session_apps**: package names the person chose to block.
- **focus_session_events**: started, blocked_app (package name only), permission_lost, restored_after_restart, enforcement_failed, completed, ended_early.

### Break the Cycle (private)
- **behaviour_goals** (label encrypted), **behaviour_triggers** (label encrypted), **behaviour_logs** (`urge | resisted | lapse`, intensity, tool used, note encrypted). Encryption is AES-256-GCM with the user id as associated data. These tables are never read by reports, leaderboards, challenges or AI code.

### Points and leaderboard
- **leaderboard_score_events**: append-only ledger, unique on `(event_type, source_id)` so a completion can only award once and a reversal can only happen once.
- **leaderboard_entries**: running total per scope (`all_time`) with `first_reached_at` for a deterministic order among ties. Rank is computed as 1 + the number of users with more points (so ties share a rank: 1, 2, 2, 4).
- **leaderboard_name_reports** (migration 0005): one row per reporter and reported user, with the name as it was when reported and a reason (`offensive`, `impersonation`, `spam`, `other`). Row-level security shows each reporter only their own rows; a check stops self-reports. The `leaderboard_public` view hides a name and avatar once three reports match the current display name, so a rename clears them.
- **user_profiles.public_ref** (migration 0005): a random UUID that identifies a leaderboard row to other people, so internal user ids are never exposed.

### Challenges, notifications, plumbing
- **challenges** (seeded catalogue: metric, daily target, duration, required days), **challenge_participants**.
- **notifications** (in-app: `challenge_completed`, `milestone_due`).
- **idempotency_keys**: stored response per `(user_id, key)` for retried writes.
- **ai_usage**: requests and tokens per user per day, for caps.

### Premium
- **premium_entitlements**: `type` (`google_play_monthly | google_play_yearly | founder_lifetime`), `source` (`google_play | founder_code`), `status` (`active | expired | revoked`), `expires_at` (null only for founder lifetime), `redemption_code_id` (unique), `play_product_id`, `play_purchase_token_hash` (unique). At most one founder row per user. RLS: a user can read only their own rows; the API role can't write here at all. A trigger rejects changes to founder rows unless the transaction sets `ascend.founder_admin = on`.
- **redemption_codes**: `code_hash` (32-byte HMAC, unique), `status` (`available | redeemed | revoked`), who redeemed it and when. A partial unique index allows only one non-revoked founder code. The API role has no access.
- **premium_audit_events**: provisioned, redeem attempts (with outcome), revocations. The API role has no access.
- **play_subscriptions** (migration 0006): one row per Google Play purchase token. `purchase_token_hash` (SHA-256, unique), `purchase_token_enc` (AES-GCM, the user id as associated data), `product_id`, `base_plan_id`, `state` (`pending | active | in_grace_period | on_hold | paused | canceled | expired | pending_purchase_canceled | revoked | superseded`), `auto_renewing`, `expires_at`, `acknowledged`, `test_purchase`, `linked_token_hash`, `latest_order_id`, `last_verified_at`. RLS: a user reads only their own rows, and the API role can't read the token, order or link columns.
- **play_billing_events**: verify, restore, notification, acknowledge and refresh, with outcome, state and notification type. Token hashes only. The API role has no access.
- **play_notifications_seen**: Pub/Sub message ids already handled, so a redelivered notification is processed once.
- **users.play_account_id**: generated column, SHA-256 hex of `ascend-play:` and the user id. Sent to Google Play as `obfuscatedAccountId` and checked on every verification.
- **redeem_founder_code(bytea)**: `SECURITY DEFINER` function, the only way the API role can redeem. See [PREMIUM](PREMIUM.md).

Reports are computed when requested; no report snapshots are stored.
