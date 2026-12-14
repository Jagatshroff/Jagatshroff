# Ascend

A native Android app for planning realistic days, keeping routines and habits, focusing without distraction, and changing unwanted habits privately. It has a Node.js API backed by PostgreSQL, and uses Clerk for sign-in.


| Part | Where | Stack |
| --- | --- | --- |
| Android app | `android/` | Kotlin, Jetpack Compose, Material 3, Hilt, Room, DataStore, WorkManager, Retrofit, Clerk Android SDK |
| About screen | `ascend-expo/` | Expo SDK 58 and React Native, built as an Android library and embedded in the app (brownfield) |
| API | `backend/` | Node 22, TypeScript, Fastify 5, zod, `@clerk/backend`, Anthropic SDK (optional) |
| Database | `database/` | PostgreSQL 16 with row-level security |
| Docs | `docs/` | Everything below |

## What works today

- Sign up, sign in (password or email code), password reset and sign-out through Clerk. The app never stores passwords.
- A 9-section onboarding questionnaire (A–I) that saves each section, resumes where you left off and ends with a review page.
- Plan generation: a deterministic rules planner always works; when `ANTHROPIC_API_KEY` is set, Claude drafts the plan with structured output and every draft is validated against your sleep and commitments. You review, edit times and days, regenerate or approve. Approving never touches tasks you created yourself.
- Today dashboard, tasks (create, repeat, skip, reschedule, duplicate, delete, search, filter), routines, habits (yes/no, count, duration; daily, chosen days or N per week; pause, archive; skipped days never count as missed), goals with milestones or numeric targets.
- Offline: today's tasks are cached in Room; completions and new tasks made offline are queued with idempotency keys and synced by WorkManager.
- Points: 10 per eligible completed task, decided only by the server, idempotent, with an all-time leaderboard ranked 1, 2, 2, 4.
- Focus timer with presets (5–90 min) and custom length, Strict and Task-lock modes that pause chosen apps through Usage Access, survives the app being killed and the phone restarting. Calls, emergency, settings and the home screen are never blocked. See [FOCUS_TIMER_LIMITATIONS](docs/FOCUS_TIMER_LIMITATIONS.md).
- Screen-time view (on-device only), attention exercises, optional challenges, weekly/monthly reports with charts and rule-based insights labelled with their confidence.
- Break the Cycle: private urge/lapse logging with delay and breathing tools; free text is encrypted; excluded from every shared or aggregate feature; one-tap delete.
- Settings: theme, reminders, leaderboard visibility, data export (JSON), account deletion.
- Premium status from the server, and a one-time founder code that gives lifetime Premium, redeemed atomically on the API. See [PREMIUM](docs/PREMIUM.md).
- About Ascend (Settings → About Ascend) is a React Native screen built with Expo and embedded in the native app.
- Design: dark first, from the Stitch design system (purple accent, mint progress, Inter and JetBrains Mono). See [docs/DESIGN_SYSTEM.md](docs/DESIGN_SYSTEM.md).

What is not built yet is listed in [PRODUCT_SPECIFICATION](docs/PRODUCT_SPECIFICATION.md#not-yet-built).

## Run it locally

Backend (needs Node 22 and PostgreSQL 16, or Docker):

```bash
cp backend/.env.example backend/.env   # then fill in real values locally
```

```bash
POSTGRES_PASSWORD=choose-one APP_API_PASSWORD=choose-another docker compose up --build
```

Android (needs JDK 21 and the Android SDK with platform 37.2; the Expo step also needs Node 22 and JDK 17). Build the embedded Expo screen once, then the app:

```bash
ascend-expo/scripts/build-android.sh
```

```bash
cd android && ./gradlew :app:assembleDebug -Pascend.clerkPublishableKey=pk_test_your_key
```

The debug build talks to `http://10.0.2.2:8080/` (the emulator's view of your computer). Clerk setup is in [AUTHENTICATION](docs/AUTHENTICATION.md).

## Documentation

- [ARCHITECTURE](docs/ARCHITECTURE.md): how the pieces fit, decisions and risks
- [PRODUCT_SPECIFICATION](docs/PRODUCT_SPECIFICATION.md): features, rules and what's not built
- [PREMIUM](docs/PREMIUM.md): entitlements, the founder code, provisioning and the redeem API
- [DATABASE_SCHEMA](docs/DATABASE_SCHEMA.md)
- [API_DOCUMENTATION](docs/API_DOCUMENTATION.md)
- [AUTHENTICATION](docs/AUTHENTICATION.md)
- [SECURITY](docs/SECURITY.md)
- [ANDROID_PERMISSIONS](docs/ANDROID_PERMISSIONS.md)
- [FOCUS_TIMER_LIMITATIONS](docs/FOCUS_TIMER_LIMITATIONS.md)
- [SECURITY_AUDIT](docs/SECURITY_AUDIT.md): the December 2026 penetration test and its fixes
- [PLAY_STORE](docs/PLAY_STORE.md): compliance report, Play Console answers and listing text
- [TESTING](docs/TESTING.md)
- [DEPLOYMENT](docs/DEPLOYMENT.md)

Secrets never go in Git. `backend/.env.example` lists every variable with placeholder values only.
