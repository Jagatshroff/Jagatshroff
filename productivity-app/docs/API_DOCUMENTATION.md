# API

Base URL: your deployment, e.g. `https://api.example.com`. All endpoints except `/health`, `/privacy`, `/delete-account` and `/webhooks/clerk` need `Authorization: Bearer <Clerk session token>`. Bodies and responses are JSON.

## Conventions

- **Errors**: `{"error": {"code": "...", "message": "...", "details": [{"path": "...", "message": "..."}]}}`. Codes: `unauthenticated` (401), `forbidden` (403), `not_found` (404), `conflict` (409), `validation_failed` (400), `unprocessable` (422), `rate_limited` (429), `payload_too_large` (413), `unsupported_media_type` (415), `internal` (500). Each error also carries a `requestId` to quote when reporting a problem. Messages are written to be shown to people.
- **Dates** are local calendar dates `YYYY-MM-DD` in the user's time zone; **times** are `HH:mm`; **instants** are ISO 8601 with offset.
- **Idempotency**: `POST /v1/tasks` and `POST /v1/task-instances/:id/complete` accept `Idempotency-Key`; creates also accept a client-generated `id`. Repeating a request returns the original result.
- **Idempotency keys** are scoped to the user, the method and the concrete path. Reusing a key on a different resource returns 409.
- **Caching**: every `/v1` response carries `Cache-Control: no-store`.
- **Rate limits**: a global per-user limit (`RATE_LIMIT_PER_MINUTE`), plus plan generation 10/hour, completions 60/minute, export 3/hour, account deletion 5/hour, name reports 30/hour. Requests with a missing or invalid token count against a per-IP limit (`AUTH_FAILURES_PER_MINUTE`, default 30); past it the IP gets 429 until the minute is up.

## Endpoints

### Account
| Method | Path | Notes |
| --- | --- | --- |
| GET | `/v1/me` | onboarding status, whether a plan is active, profile, preferences |
| PATCH | `/v1/me/profile` | display name, avatar URL, time zone |
| PATCH | `/v1/me/preferences` | theme, reduce motion, reminder switches, leaderboard visibility |
| GET | `/v1/me/export` | everything stored for the account, Break the Cycle text decrypted; `Cache-Control: no-store` |
| DELETE | `/v1/me` | deletes the Clerk user, then purges all rows |
| GET | `/v1/notifications` · POST `/v1/notifications/:id/read` | in-app notifications |
| POST | `/webhooks/clerk` | Svix-signed Clerk webhook; `user.deleted` purges the account |

### Onboarding and plans
| Method | Path | Notes |
| --- | --- | --- |
| GET | `/v1/onboarding` | saved answers, current step, version |
| PUT | `/v1/onboarding/sections/:section` | `{answers, currentStep?, expectedVersion?}`; validated per section |
| POST | `/v1/onboarding/review` | `{ok, missingSections, errors, warnings}` |
| POST | `/v1/onboarding/complete` | stores normalised answers |
| POST | `/v1/plans/generate` | creates a draft (replaces an earlier unapproved draft) |
| GET | `/v1/plans/current` · `/v1/plans/:id` | active and draft plan |
| PUT | `/v1/plans/:id/proposal` | edit a draft; rejected with reasons if it clashes with sleep or commitments |
| POST | `/v1/plans/:id/approve` | re-validates, archives the previous plan's generated items, creates routines and tasks |

### Tasks
| Method | Path | Notes |
| --- | --- | --- |
| GET | `/v1/task-instances?from&to&q&priority&status` | occurrences in a range (≤ 92 days) |
| GET | `/v1/task-instances/overdue` | pending occurrences from the last days |
| POST | `/v1/tasks` | create (optionally recurring, with subtasks) |
| GET/PATCH/DELETE | `/v1/tasks/:id` | PATCH needs `expectedVersion` (optimistic locking, 409 on conflict) |
| POST | `/v1/tasks/:id/duplicate` · `/v1/tasks/:id/subtasks` | |
| PATCH/DELETE | `/v1/subtasks/:id` | |
| POST | `/v1/task-instances/:id/complete` | `{completion: {pointsAwarded, ineligibleReason, alreadyCompleted}, score}` |
| POST | `/v1/task-instances/:id/uncomplete` · `/skip` · `/reschedule` | uncomplete reverses awarded points |

### Routines, habits, goals
| Method | Path |
| --- | --- |
| GET | `/v1/routines?date` · `/v1/routines/stats` |
| POST/PATCH/DELETE | `/v1/routines`, `/v1/routines/:id`, `/v1/routines/:id/activities`, `/v1/routines/:id/reorder`, `/v1/routine-activities/:id` |
| PUT/DELETE | `/v1/routine-activities/:id/logs/:date` (`completed` or `skipped`) |
| GET/POST | `/v1/habits` (today's state and 30-day stats included) |
| PATCH/DELETE | `/v1/habits/:id`; POST `/v1/habits/:id/pause|resume|archive` |
| PUT/DELETE | `/v1/habits/:id/logs/:date` (up to 30 days back, never future) · GET `/v1/habits/:id/history` |
| GET/POST | `/v1/goals`; GET/PATCH/DELETE `/v1/goals/:id`; POST `/v1/goals/:id/progress`, `/v1/goals/:id/milestones`; PATCH/DELETE `/v1/milestones/:id` |

### Focus
| Method | Path | Notes |
| --- | --- | --- |
| POST | `/v1/focus-sessions` | idempotent on `clientSessionId`; start may be up to 7 days old |
| POST | `/v1/focus-sessions/:clientSessionId/finish` | credited time = min(planned, reported, server-observed + 2 min) |
| PATCH | `/v1/focus-sessions/:clientSessionId/reflection` | 1–5 |
| GET | `/v1/focus-sessions` · `/v1/focus/stats?from&to` | |

### Break the Cycle
`GET/POST /v1/behaviour/goals`, `PATCH/DELETE /v1/behaviour/goals/:id`, `POST /v1/behaviour/goals/:id/triggers`, `DELETE /v1/behaviour/triggers/:id`, `GET/POST /v1/behaviour/goals/:id/logs`, `DELETE /v1/behaviour/logs/:id`, `GET /v1/behaviour/goals/:id/insights?days`, `DELETE /v1/behaviour` (deletes all of it).

### Premium
| Method | Path | Notes |
| --- | --- | --- |
| GET | `/v1/premium/entitlement` | `{hasPremium, entitlementType, source, expiresAt, checkedAt, subscription}`; `subscription` is `{state, basePlanId, autoRenewing, expiresAt}` or null; no-store. Re-checks stale Play subscriptions with Google first |
| POST | `/v1/premium/redeem` | `{code}`; 5 per 15 min; one generic 422 for any unusable code; 409 if already lifetime; 429 after 10 failures in 24 h; 503 if not configured. Details in [PREMIUM](PREMIUM.md) |
| GET | `/v1/billing/google/config` | `{available, productId, basePlans: {monthly, yearly}, obfuscatedAccountId}` |
| POST | `/v1/billing/google/verify` | `{purchaseToken, productId}` → `{outcome: active\|pending\|inactive, premium}`; 20 a minute; 409 another account's purchase, 422 unknown token, 503 Google unreachable or billing not configured |
| POST | `/v1/billing/google/restore` | `{purchases: [{purchaseToken, productId}]}` (≤ 20) → counts by outcome and `premium`; 10 a minute; 503 if Google couldn't be reached for any |
| POST | `/v1/billing/google/notifications` | Google Play RTDN via Pub/Sub push. No Clerk token: needs Google's signed push token. 204, or 503 to ask Pub/Sub to retry. Details in [PREMIUM](PREMIUM.md#google-play-subscriptions) |

### Social and reports
| Method | Path | Notes |
| --- | --- | --- |
| GET | `/v1/challenges` · POST `/v1/challenges/:id/join` · `/leave` | progress computed from logged data |
| GET | `/v1/leaderboard?limit&offset` | all-time; hidden users excluded; your own rank is returned once you have points (`me.rank` is null before your first point). Each entry has an opaque `entryId` and `nameHidden`; your own row also has `hiddenFromOthers` |
| POST | `/v1/leaderboard/reports` | body `{entryId, reason}`, reason one of `offensive`, `impersonation`, `spam`, `other`. 204 on success, 404 for an unknown entry, 400 for your own. The name is hidden from you at once, and from everyone after three reports of the same name |
| GET | `/v1/reports/week|month?date` | totals, comparisons (only when the previous period has data), insights with evidence and confidence |
| GET | `/v1/dashboard` | today's counts, focus minutes, points |
| GET | `/health` | liveness and database check |
| GET | `/privacy` | the privacy policy, as an HTML page (public, no scripts) |
| GET | `/delete-account` | how to delete an account, as an HTML page (public); shows `SUPPORT_EMAIL` when set |
