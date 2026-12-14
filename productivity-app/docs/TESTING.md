# Testing

## What's covered

### Backend (`backend/test`, Vitest): 199 tests in 15 files

- **Unit**: founder code generation, normalisation and hashing (and that words like ADMIN or FOUNDER are refused), combining entitlements, recurrence and local-date maths, the rules planner and plan validation (sleep, commitments, overlaps), points rules, habit statistics (done / partial / skipped / missed), report insights and their confidence, field encryption.
- **Integration** (real PostgreSQL, both roles, migrations applied fresh):
  - `auth`: missing, malformed, expired, not-yet-valid, wrong-key, wrong-issuer and wrong-party tokens; pending sessions; non-user subjects; one internal user under concurrent first requests; no passwords or tokens stored; client-supplied user ids ignored.
  - `rls`: another user's records return 404 through every route; RLS still isolates when a query forgets its filter; writes on behalf of someone else fail; the API role can't change challenge definitions.
  - `points`: 10 points once per completion, client-sent points rejected, concurrent duplicate completions, `Idempotency-Key` replay, undo and redo, future-dated tasks, the daily cap, deleted tasks, tie ranks (1, 2, 2, 4) and hidden users.
  - `plan-flow`: resume, field-level validation, no plan before onboarding is complete, rules plan and approval, re-validated edits, an approved plan not overwritten by regeneration, and with the AI mocked: a valid proposal, invalid output (one repair attempt, then the rules plan) and the AI being unavailable.
  - `premium` (21 tests, founder code): only a hash is stored and the code file is `0600`; a second active code and overwriting an existing file are refused; redemption grants lifetime access that's still active in 2080; loose formatting is accepted; the same account redeeming twice is idempotent and another account is refused; wrong, revoked and used codes get identical answers; missing or forged tokens get 401 and a client `userId` is rejected; 12 concurrent requests from 6 accounts grant exactly one entitlement; the daily lockout and the HTTP rate limit; no pepper means 503 and no Premium; access survives a new session token; Play expiry or cancellation doesn't touch it and no Play rows are created; the guard trigger blocks stray updates; Play subscribers are unaffected; revoking ends access; the code never appears in logs, exports, the API role's reach, or the source of the API and app.
  - `security` (72 tests, the adversarial suite): another user's records through 41 routes, takeover by client id, mass assignment, SQL metacharacters and NUL bytes, prototype pollution, malformed and oversized bodies (never a 500), JWT attacks (`alg: none`, HS256 confusion, embedded `jwk`, tampered subject), the failed-auth limit, deleted-account tokens, idempotency-key reuse, forged webhooks, security headers and `no-store`, leaderboard privacy and name reports, the public privacy and deletion pages, and display names with hidden characters. Findings are in [SECURITY_AUDIT](SECURITY_AUDIT.md).
  - `features`: Break the Cycle encryption at rest, deletion and exclusion from reports and leaderboards; focus sessions (idempotent start, time clamped to what the server saw, early 'completed' claims downgraded); habit logs, skipped vs missed and streaks; challenge progress; weekly report comparisons; export; account deletion (including when Clerk fails) and the signed webhook.

Task, routine and goal routes are covered by the RLS test (every route) and the plan flow, but don't yet have their own detailed tests.

```bash
cd backend
npm run typecheck
npm test        # needs TEST_DATABASE_OWNER_URL and TEST_DATABASE_URL, see backend/.env.example
```

### Backend load test

`npm run loadtest` starts the API in-process with a local signing key, creates users with a week of tasks each, and drives a read-heavy mix (dashboard, today's tasks, habits, leaderboard) plus task completions. It then checks that every user's points total matches their ledger.

Recorded on the 4-CPU development container, API and PostgreSQL on the same machine, 200 users, 50 connections, 15 seconds: **about 680–740 requests/s, p50 66–69 ms, p99 104–141 ms, 0 errors, 0 ledger mismatches** (two runs).

This shows one API process handles this mix with headroom. It doesn't prove 50,000 users: that needs a run against production-like infrastructure with realistic traffic. See the scaling notes in [ARCHITECTURE](ARCHITECTURE.md).

### Android (`android/app/src/test`, JUnit + Robolectric): 79 tests in 11 classes, all passing

- `FocusSessionTest`: remaining and elapsed time across restarts, finishing capped at the end time, saving and reading a session, blocked-attempt debounce, which packages are blocked, the strict early-exit wait, the clock format.
- `SyncAndAuthTest`: outbox retry/drop decisions (including 401), sign-in step handling.
- `FeatureLogicTest`: task filters and sorting, task and habit draft validation, completion and ineligible-points wording matching the API's reasons, report change text, reminder timing.
- `OnboardingTest` and `OnboardingViewModelTest`: section checks, encoding, resume, skip and save.
- `TaskDaoTest`: Room queries on an in-memory database.
- `PremiumTest`: Premium is unknown (so off) until the server answers, an offline check never turns it on, a known answer survives going offline and clears on sign-out, redemption success and the generic rejection, short input isn't sent, plain-language headlines, and the seven-day streak's day and week counting, labels and per-day shades.
- `SocialSignInTest`: Continue with Google and Continue with Apple appear only when Clerk has them on, in light and dark; a tap passes the right provider; closing the provider page shows no error; a new account without a name is asked for one (and an empty name isn't sent); provider errors are shown; only consent and a first name are filled in automatically.
- `IntentSafetyTest`: the launcher activity ignores routes outside its allow-list.
- `StoreScreenshotsTest`: renders Today, Habits, Focus, Reports, Goals, Leaderboard and Premium with their real view models over a mocked API, at phone and tablet sizes, and draws the launcher icon; these are the Play Store screenshots (see `store/README.md`).
- `ScreensTest`: renders the welcome screen at phone and tablet widths in light and dark, the seven-day streak in light and dark, and the Redeem Premium Code screen; can save PNGs for review.

```bash
cd android
./gradlew :app:testDebugUnitTest
./gradlew :app:testDebugUnitTest --tests '*ScreensTest' -Pascend.screenshots   # PNGs in app/build/screenshots
./gradlew :app:lintDebug
```

Lint: 0 errors. The remaining warnings are style suggestions (KTX helpers, parameter order), newer library versions, and `targetSdk` 36 being one below the newest platform.

### Local stack

`docker compose up --build` was run end to end: the database creates the API role, the API applies migrations, `/health` answers, and unauthenticated requests get 401. (Building inside the development sandbox needed its proxy passed into the build; a normal machine doesn't.)

## Not tested yet

Said plainly, so nobody relies on it by accident:

- The Android app hasn't been run on an emulator or a physical phone. It builds, passes unit tests and lint, and its main screens have been rendered with Robolectric.
- The embedded Expo screen (About Ascend) is built and packaged, but React Native can't start under Robolectric, so it has only been checked by the TypeScript compiler and by confirming the bundle is in the APK. Open it on a device before release.
- Founder redemption hasn't been tried end to end from the app against a deployed API. The API side is covered by the integration tests above; the app side by unit tests with a mocked API.
- Clerk sign-in hasn't been tried against a real Clerk instance from the app. Token verification on the API is tested with locally signed tokens in Clerk's format.
- The AI planner has only been tested with a mocked model. No request has been made to the live API.
- Focus blocking on real devices (and on manufacturer builds with aggressive battery savers) is untested.
- No UI tests drive full flows (onboarding to approved plan, focus session) on a device.
- Accessibility has been designed for (content descriptions, live regions, touch targets, font scaling, reduced motion) but not audited with TalkBack.

## Next tests to add

1. Instrumented tests on an emulator for onboarding → plan → today, and a strict focus session that survives `adb shell am kill`.
2. A TalkBack pass and Accessibility Scanner run.
3. A staging load test with real Clerk tokens and a managed PostgreSQL.
