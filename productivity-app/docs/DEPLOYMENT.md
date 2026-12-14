# Deployment

## What runs where

| Piece | Runs as | Needs |
| --- | --- | --- |
| API | One stateless container (`backend/Dockerfile`), several replicas behind a load balancer | Node 22 runtime, environment variables below |
| Database | Managed PostgreSQL 16 | Two roles (`app` owner, `app_api` runtime), backups, point-in-time recovery |
| Auth | Clerk (hosted) | A production instance with the Android app registered |
| AI (optional) | Anthropic API, called only by the API | `ANTHROPIC_API_KEY` |
| Android | Google Play | A signed release build |

## Database

1. Create the database and the owner role `app` (your provider's admin tools).
2. Create the runtime role once, as an admin:
   ```bash
   psql "$ADMIN_URL" -v api_password="'<from your secret manager>'" -f database/setup-roles.sql
   ```
3. Apply migrations with the owner role, before or as part of a release:
   ```bash
   cd backend && DATABASE_OWNER_URL=... npm run migrate
   ```
   Migrations are plain SQL, applied in order and recorded in `schema_migrations`. They're written to be additive; take a backup before each release.
4. Point the API's `DATABASE_URL` at `app_api` and `DATABASE_OWNER_URL` at `app`. Use TLS connections (`?sslmode=require` or your provider's equivalent).

For many users, put a connection pooler (PgBouncer in transaction mode) in front of PostgreSQL. The API sets the user id with transaction-local `set_config(..., true)`, which is safe with transaction pooling.

## API

Build and push the image:

```bash
docker build -f backend/Dockerfile -t registry.example.com/ascend-api:$(git rev-parse --short HEAD) .
```

Environment (all from the secret manager; names in `backend/.env.example`): `NODE_ENV=production`, `DATABASE_URL`, `DATABASE_OWNER_URL`, `CLERK_SECRET_KEY` or `CLERK_JWT_KEY`, `CLERK_ISSUER`, `CLERK_WEBHOOK_SIGNING_SECRET`, `FIELD_ENCRYPTION_KEY`, `REDEMPTION_CODE_PEPPER`, optional `ANTHROPIC_API_KEY`, `TRUST_PROXY=true` behind a load balancer (needed so the per-IP limit on failed sign-ins sees real client addresses), `SUPPORT_EMAIL` (shown on the public account deletion page), the Google Play billing variables (`GOOGLE_PLAY_SERVICE_ACCOUNT_JSON` is a secret; the others are listed in [PREMIUM](PREMIUM.md#server-configuration)), optional `AUTH_FAILURES_PER_MINUTE` (default 30), and `CORS_ORIGINS` only if a browser client is added.

- Health check: `GET /health` (checks the database).
- `GET /privacy` and `GET /delete-account` are the public pages to enter in Play Console. Check both open over HTTPS after each deploy.
- The privacy policy promises logs are kept for at most 30 days and backups for at most 35. Set log retention and backup expiry to match.
- Logs are JSON on stdout. They contain no bodies, tokens or query strings.
- Set `MIGRATE_ON_START=false` in production and run migrations as a release step, so several replicas don't race.
- `FIELD_ENCRYPTION_KEY` must stay the same across replicas and releases; losing it makes Break the Cycle text and stored Play purchase tokens unreadable.
- Google Play notifications arrive at `POST /v1/billing/google/notifications`. It must be reachable from Google over HTTPS and isn't behind Clerk; it checks Google's own signed token instead.
- `REDEMPTION_CODE_PEPPER` must also never change once the founder code exists. Provision the code once after the first migration: `npm run founder-code -- provision --out <file>` (see [PREMIUM](PREMIUM.md)).

## Clerk

Use a production instance. Register `app.ascend` with the release signing certificate's SHA-256 under Native applications, and add the webhook endpoint `https://<api>/webhooks/clerk` for `user.deleted`. Details in [AUTHENTICATION](AUTHENTICATION.md).

## Android release

First build the embedded Expo screen (About Ascend) and publish it to `ascend-expo/build/maven`, where the app's Gradle build finds it. Pass the same API URL as the app, so the screen links to the right privacy and deletion pages. It needs Node 22+, JDK 17 and the Android SDK:

```bash
ascend-expo/scripts/build-android.sh https://api.example.com/
```

Then build the app:

```bash
cd android
ASCEND_API_BASE_URL=https://api.example.com/ \
ASCEND_CLERK_PUBLISHABLE_KEY=pk_live_... \
./gradlew :app:bundleRelease
```

Release builds allow HTTPS only. To sign locally, create `android/keystore.properties` (ignored by Git) with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`; without it the release APK and AAB are built unsigned, ready for signing in CI with the keystore from a secret store. Use Play App Signing with an upload key.

```bash
./gradlew :app:assembleRelease :app:bundleRelease   # app/build/outputs/apk/release, app/build/outputs/bundle/release
```

Before publishing, fill in Play's forms. [PLAY_STORE](PLAY_STORE.md) has the compliance report, ready answers for Data safety, the foreground service and permission declarations, content rating and app access, and the listing text. The screenshots, icon and feature graphic are in `store/`.

## Checklist for a release

1. `npm run typecheck && npm test` in `backend` (needs a test database); `ascend-expo/scripts/build-android.sh <api-url>`; then `./gradlew :app:testDebugUnitTest :app:lintDebug` in `android`.
2. Backup, then migrations. On the first release, provision the founder code.
3. Deploy the API; watch error rates and `/health`.
4. Roll the Android build out in stages on Play.
