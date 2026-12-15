# Testing

## What's covered

### Backend (`backend/test`, Vitest): 247 tests in 17 files

- **Unit**: Google Play billing (17 tests: reading Google's purchase, mapping every subscription state, which states give access, refunded and replaced purchases staying ended, when to acknowledge, the service-account key and signed assertion, the Developer API client's URLs, token caching and error kinds, and the Pub/Sub push token check), founder code generation, normalisation and hashing (and that words like ADMIN or FOUNDER are refused), combining entitlements, recurrence and local-date maths, the rules planner and plan validation (sleep, commitments, overlaps), points rules, habit statistics (done / partial / skipped / missed), report insights and their confidence, field encryption.
- **Integration** (real PostgreSQL, both roles, migrations applied fresh):
  - `auth`: missing, malformed, expired, not-yet-valid, wrong-key, wrong-issuer and wrong-party tokens; pending sessions; non-user subjects; one internal user under concurrent first requests; no passwords or tokens stored; client-supplied user ids ignored.
  - `rls`: another user's records return 404 through every route; RLS still isolates when a query forgets its filter; writes on behalf of someone else fail; the API role can't change challenge definitions.
  - `points`: 10 points once per completion, client-sent points rejected, concurrent duplicate completions, `Idempotency-Key` replay, undo and redo, future-dated tasks, the daily cap, deleted tasks, tie ranks (1, 2, 2, 4) and hidden users.
  - `plan-flow`: resume, field-level validation, no plan before onboarding is complete, rules plan and approval, re-validated edits, an approved plan not overwritten by regeneration, and with the AI mocked: a valid proposal, invalid output (one repair attempt, then the rules plan) and the AI being unavailable.
  - `premium` (21 tests, founder code): only a hash is stored and the code file is `0600`; a second active code and overwriting an existing file are refused; redemption grants lifetime access that's still active in 2080; loose formatting is accepted; the same account redeeming twice is idempotent and another account is refused; wrong, revoked and used codes get identical answers; missing or forged tokens get 401 and a client `userId` is rejected; 12 concurrent requests from 6 accounts grant exactly one entitlement; the daily lockout and the HTTP rate limit; no pepper means 503 and no Premium; access survives a new session token; Play expiry or cancellation doesn't touch it and no Play rows are created; the guard trigger blocks stray updates; Play subscribers are unaffected; revoking ends access; the code never appears in logs, exports, the API role's reach, or the source of the API and app.
  - `security` (72 tests, the adversarial suite): another user's records through 41 routes, takeover by client id, mass assignment, SQL metacharacters and NUL bytes, prototype pollution, malformed and oversized bodies (never a 500), JWT attacks (`alg: none`, HS256 confusion, embedded `jwk`, tampered subject), the failed-auth limit, deleted-account tokens, idempotency-key reuse, forged webhooks, security headers and `no-store`, leaderboard privacy and name reports, the public privacy and deletion pages, and display names with hidden characters. Findings are in [SECURITY_AUDIT](SECURITY_AUDIT.md).
  - `billing` (30 tests, Google Play with a fake Google): unconfigured billing answers 503 and grants nothing; a verified purchase grants Premium and is acknowledged; six concurrent verifies of one token make one row and one entitlement; another account's purchase is refused (409) and the first account to claim an unbound purchase keeps it; pending grants nothing until a notification activates it; Google unreachable gives 503 and a retry works; unknown tokens give 422; a client `userId` is rejected; canceled keeps access until expiry; the stale refresh picks up a renewal; grace, hold, recovery, pause, refund (type 12) and voided purchases; paused and on-hold remove access even with a future expiry; an upgrade supersedes the old purchase; founder lifetime access survives all of it; restore counts each outcome, works from a second phone and reports nothing found; notifications need a valid push token, are de-duplicated, ask for redelivery on failure, and ignore other packages and test messages; the audit log holds no tokens; the API role can't read tokens or the audit tables.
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

### Android (`android/app/src/test`, JUnit + Robolectric): 111 tests in 13 classes, all passing (the two live runs below are skipped unless asked for)

- `FocusSessionTest`: remaining and elapsed time across restarts, finishing capped at the end time, saving and reading a session, blocked-attempt debounce, which packages are blocked, the strict early-exit wait, the clock format.
- `SyncAndAuthTest`: outbox retry/drop decisions (including 401), sign-in step handling, the "can't reach the server" wording, and the test-build server address: it's normalised, bad addresses are refused, only requests to Ascend's own server are redirected (Clerk isn't), and a release build ignores any stored address.
- `FeatureLogicTest`: task filters and sorting, task and habit draft validation, completion and ineligible-points wording matching the API's reasons, report change text, reminder timing.
- `OnboardingTest` and `OnboardingViewModelTest`: section checks, encoding, resume, skip and save.
- `TaskDaoTest`: Room queries on an in-memory database.
- `PremiumTest`: Premium is unknown (so off) until the server answers, an offline check never turns it on, a known answer survives going offline and clears on sign-out, redemption success and the generic rejection, short input isn't sent, plain-language headlines, and the seven-day streak's day and week counting, labels and per-day shades.
- `BillingTest` (18 tests, Google Play replaced by `FakeBillingGateway`): plans and prices come from Google Play for the server's product; no plans when the server has no billing; a purchase counts only after the server confirms it, with the account's obfuscated id; a second tap doesn't open a second sheet; cancel, pending, Play errors and launch failures change nothing and are explained; an unreachable server keeps the purchase for **Try again**; a 503 is retryable; another account's purchase is refused; "already owned" restores instead; restore reports restored, none, another account, ended, offline, unavailable, pending and Play down; other products are ignored; launch resends only unacknowledged paid purchases; sign-out forgets the configuration; the status wording follows the server's state (lifetime wins); billing periods in words.
- `SocialSignInTest`: Continue with Google and Continue with Apple appear only when Clerk has them on, in light and dark; a tap passes the right provider; closing the provider page shows no error; a new account without a name is asked for one (and an empty name isn't sent); provider errors are shown; only consent and a first name are filled in automatically.
- `IntentSafetyTest`: the launcher activity ignores routes outside its allow-list.
- `LiveAppE2ETest`: the two live end-to-end runs described below. Skipped in normal runs.
- `StoreScreenshotsTest`: renders Today, Habits, Focus, Reports, Goals, Leaderboard and Premium with their real view models over a mocked API, at phone and tablet sizes, and draws the launcher icon; these are the Play Store screenshots (see `store/README.md`). Two more renders check the Premium screen for someone without Premium (plans with Google Play's prices, Subscribe, Restore) and for a yearly subscriber (renewal date, Manage subscription, no Subscribe); their `check-` images aren't for the store.
- `ScreensTest`: renders the welcome screen at phone and tablet widths in light and dark, the seven-day streak in light and dark, the Redeem Premium Code screen, and the "Can't reach the Ascend server" screen (with the address field in a test build, without it in a release build); can save PNGs for review.

```bash
cd android
./gradlew :app:testDebugUnitTest
./gradlew :app:testDebugUnitTest --tests '*ScreensTest' -Pascend.screenshots   # PNGs in app/build/screenshots
./gradlew :app:lintDebug
```

Lint: 0 errors. The remaining warnings are style suggestions (KTX helpers, parameter order), newer library versions, and `targetSdk` 36 being one below the newest platform.

### Live end-to-end run

`LiveAppE2ETest` runs the whole app with nothing mocked: the real `MainActivity`, Hilt graph, Room database and screens, the real Clerk SDK signing in to the Clerk development instance, and real API calls to a running backend. It works through the app the way a person would:

1. **Open and sign in.** It opens the app, chooses "I already have an account" and signs in with email and password. Clerk's new-device check then emails a code, which it enters.
2. **Onboarding and the first plan.** It fills in all nine onboarding sections, generates the first plan and approves it.
3. **Every screen.** It opens every tab and every screen under Profile, and checks none shows an error.
4. **Every feature:**
   - adds a task and completes it (+10 points);
   - adds a second task and moves it to tomorrow;
   - adds a habit and marks it done;
   - logs a routine activity (on the latest day this week that has one, since the plan only uses some weekdays);
   - ticks a goal milestone;
   - starts and ends a focus session;
   - joins a challenge;
   - sets up Break the Cycle and logs an urge;
   - redeems a founder code, then checks that Lifetime Premium shows and the code doesn't;
   - checks the points on the leaderboard and in the reports;
   - checks that Today picks up all of this.
5. **Settings and signing back in.** It taps Restore purchases (the test API has no Google Play credentials, so it checks the app says subscriptions aren't available), switches to the dark theme, exports the data and signs out. Then it signs back in on the same phone and checks the points and Premium are still there.

It needs three things:

- **A backend** with `CLERK_JWT_KEY` set to the development instance's public key (from `https://free-dragon-6857.clerk.accounts.dev/.well-known/jwks.json`) and `CLERK_ISSUER` set to that URL.
- **A Clerk test user** whose email contains `+clerk_test`. On a development instance such addresses take the code `424242` and get no real email.
- **A founder code** made with `npm run founder-code -- provision`.
- **Migrations applied** to the backend's database (`npm run migrate`). The first run after adding billing failed for exactly this reason: the database was missing the new migration.

The Premium step also checks that, with no Google Play credentials on the API, the Premium screen shows "Subscriptions aren't available right now" instead of plans.

Put them in a properties file outside the repository (`email=`, `password=`, `founder=` set to the code's first line) and run:

```bash
./gradlew :app:testDebugUnitTest --tests app.ascend.LiveAppE2ETest -Pascend.e2e=/path/outside/repo/e2e.properties -Pascend.apiBaseUrl=http://127.0.0.1:8080/
```

Add `-Pascend.screenshots` to save a picture of each step (61 of them, `e2e-01-welcome.png` to `e2e-61-ascend-premium.png`) in `app/build/screenshots/`. They are the quickest way to check the whole app after a design change.

**A phone that can't reach the built-in server.** A second test, `phoneThatCannotReachTheBuiltInServer`, replays what happens on a real phone with a debug build: the app is built with its default `http://10.0.2.2:8080/`, which doesn't exist outside the emulator. A new account signs in, the app shows "Can't reach the Ascend server" and explains why, refuses a malformed address, then takes the real one and goes on to onboarding, the first plan and Profile. It runs instead of the full run when you pass the address to type in:

```bash
./gradlew :app:testDebugUnitTest --tests app.ascend.LiveAppE2ETest -Pascend.e2e=/path/outside/repo/e2e.properties -Pascend.e2e.server=http://127.0.0.1:8080/
```

On 15 December both passed against a fresh database with no server errors.

On 14 December it passed in about three minutes, and again after Google Play billing was added. Getting it to pass found and fixed these bugs:

- **Password sign-in on a new phone** ended on a "two-step verification" dead end. This was the error seen after logging in. Clerk's new-device check is now handled.
- **Signing out and straight back in** failed with "No sign in was found".
- **The sign-in screen after signing out** reopened the old code-entry step.
- **Activities saved without their length and sessions a week**, although the steppers showed 30 min and 3 a week. The planner then filled the whole daily budget with back-to-back sessions every day. It now spreads "3 a week" across the week instead of stacking them on one day.
- **Planned task titles** read "Exercise: Exercise".
- **Today didn't refresh** after changes made elsewhere, and said "No tasks today" while it was still loading.
- **The leaderboard** showed "#1 of 0" before any points.
- **The "New task", "New habit", "New goal" and "New routine" buttons** had no label for TalkBack.
- **On a Tuesday** the run failed: the plan puts exercise on Monday, Wednesday and Friday, so there was no planned task or routine to act on. The app was right; the test now adds its own task and logs the routine on an earlier day.
- **"Moved to 2026-12-16."** showed a raw date after moving a task. It now says "Moved to tomorrow." or "Moved to Wed 16 Dec.".
- **Wording:** the plan summary contradicted the free-time line, the review page showed raw keys ("moderate, mixed blocks"), and a few counts read "1 days" or "time(s)".

### Google Play billing

What's been run: the backend tests above against a fake Google, the Android tests against a fake Google Play, and the live end-to-end run against an API with no Play credentials (the Premium screen says subscriptions aren't available, and Restore in Settings says the same). **No real purchase has been made.** That needs Play Console, which this environment doesn't have.

To test real purchases:

1. Configure the server and Play Console as in [PREMIUM](PREMIUM.md#setting-it-up-in-google-cloud-and-play-console).
2. Build a signed release (`app.ascend`) and upload it to an internal testing track. Debug builds (`app.ascend.debug`) can't buy.
3. In Play Console → Settings → License testing, add the testers' Google accounts. Their subscriptions renew every few minutes and aren't charged.
4. Install from the testing track's opt-in link and check:
   - plans show the prices set in Play Console;
   - buying monthly grants Premium, and `play_billing_events` shows `verify` and `acknowledge` rows;
   - cancelling in Google Play shows "Canceled. Premium stays on until …" after the next notification, and Premium ends at expiry;
   - a declined test card ("always declines") produces grace and then hold, and the screen asks for a new payment method;
   - a slow test card ("approves after a delay") shows pending, then Premium;
   - Restore on a second phone signed in to the same Ascend account;
   - signing in to a different Ascend account on the same phone and tapping Restore says the subscription belongs to another account;
   - refunding the order in Play Console → Order management ends Premium;
   - a founder account that subscribes keeps lifetime access after the subscription expires.

### Trying a debug build on a phone

A debug build talks to `http://10.0.2.2:8080/`, which only exists inside the Android emulator, where it means "the computer running the emulator". On a real phone, sign-in works, because Clerk is on the internet, but the app then can't reach the Ascend API, so onboarding and everything after it can't load. The app shows "Can't reach the Ascend server" with **Try again** and **Sign out**. In a debug build that screen also has a **Server address** field, so you can point the installed app at another server without rebuilding. To use a phone, pick one:

- **Wi-Fi, no rebuild.** Run the backend on a computer (`docker compose up --build`, or `npm run dev` in `backend/`; it listens on all addresses, port 8080). Put the phone on the same Wi-Fi, find the computer's local address (for example `192.168.1.20`; `ipconfig` on Windows, `ipconfig getifaddr en0` on a Mac, `hostname -I` on Linux), and on the phone type `http://192.168.1.20:8080` into **Server address** and tap **Use this address**. The firewall on the computer has to allow port 8080. The address is remembered until you clear the field.
- **USB.** Connect the phone, run `adb reverse tcp:8080 tcp:8080`, and enter `http://localhost:8080` in the same field (or build with `-Pascend.apiBaseUrl=http://localhost:8080/`).
- **A deployed API.** Deploy the backend over HTTPS (see [DEPLOYMENT](DEPLOYMENT.md)) and build with `-Pascend.apiBaseUrl=https://your-api/`, or type its address into the field.

Debug builds allow plain HTTP so the Wi-Fi option works. Release builds don't: they use HTTPS only, have no address field and ignore any stored address.

### Local stack

`docker compose up --build` was run end to end: the database creates the API role, the API applies migrations, `/health` answers, and unauthenticated requests get 401. (Building inside the development sandbox needed its proxy passed into the build; a normal machine doesn't.)

## Not tested yet

Said plainly, so nobody relies on it by accident:

- The Android app hasn't been run on an emulator or a physical phone (this environment has no hardware virtualisation). It builds, passes unit tests and lint, and the whole app has been driven end to end in Robolectric against the real Clerk instance and API.
- The embedded Expo screen (About Ascend) is built and packaged, but React Native can't start under Robolectric, so it has only been checked by the TypeScript compiler and by confirming the bundle is in the APK. Open it on a device before release.
- Founder redemption and Clerk sign-in have been run end to end from the app against the Clerk development instance and a local API (the live run above), but not against a deployed API or a production Clerk instance.
- Google and Apple sign-in open a browser or Google's account picker, which the live run can't drive, so they're covered by unit tests only.
- Google Play billing has never handled a real purchase: Google's Developer API and Pub/Sub were replaced by fakes in every test. The REST paths and token claims used are listed in [PREMIUM](PREMIUM.md#what-wasnt-verified-from-here).
- The AI planner has only been tested with a mocked model. No request has been made to the live API.
- Focus blocking on real devices (and on manufacturer builds with aggressive battery savers) is untested.
- The live run drives full flows in Robolectric, not on a device: a real phone may still differ (system dialogs, battery savers, notification permission).
- Accessibility has been designed for (content descriptions, live regions, touch targets, font scaling, reduced motion) but not audited with TalkBack.

## Next tests to add

1. Instrumented tests on an emulator for onboarding → plan → today, and a strict focus session that survives `adb shell am kill`.
2. A TalkBack pass and Accessibility Scanner run.
3. A staging load test with real Clerk tokens and a managed PostgreSQL.
