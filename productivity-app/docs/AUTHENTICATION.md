# Authentication

Clerk handles every credential. Ascend stores only the Clerk user id.

## How a request is authenticated

1. The Android app signs in with the Clerk Android SDK (`com.clerk:clerk-android-api`). Passwords and codes go straight to Clerk.
2. Before each API call the app asks the SDK for a short-lived session token (`Clerk.auth.getToken`) and sends it as `Authorization: Bearer …`. On a 401 it refreshes the token once and retries.
3. The API verifies it with `@clerk/backend`'s `verifyToken` (signature, expiry, not-before, optional issuer). It also requires the session-token header category Clerk issues, a `sub` that starts with `user_`, rejects `sts: pending`, and checks `azp` against `CLERK_AUTHORIZED_PARTIES` when the claim is present.
4. The `sub` is mapped to an internal user. Any user id in a body or URL is ignored for identity purposes.

Supported flows in the app: email + password sign-up with email code verification, password sign-in, email-code sign-in, password reset by email code, sign-out. Accounts with a second factor are told this build can't complete it yet (it doesn't fake it).

## Setting up Clerk

1. Create a Clerk application (Dashboard). Enable **Email** as an identifier, **Password** and **Email verification code**.
2. Under **Native applications**, enable the **Native API** and register the Android app: package `app.ascend` (and `app.ascend.debug` for debug builds) with the SHA-256 fingerprints of your signing keys (`./gradlew signingReport`).
3. Copy the **publishable key** (`pk_…`) into the Android build: `-Pascend.clerkPublishableKey=pk_…` or the `ASCEND_CLERK_PUBLISHABLE_KEY` environment variable. It is public by design.
4. Copy the **secret key** (`sk_…`) into the API's environment as `CLERK_SECRET_KEY` (or set `CLERK_JWT_KEY` to the PEM public key for networkless verification). Never put it in the app or in Git.
5. Optional: add a webhook endpoint `https://your-api/webhooks/clerk` for `user.deleted` and put its signing secret in `CLERK_WEBHOOK_SIGNING_SECRET`, so deleting a user in Clerk also deletes their data.

### The Ascend development instance

The Ascend application's development instance (`free-dragon-6857.clerk.accounts.dev`) is set up: email code and password sign-up (Clerk requires passwords of at least 15 characters there), the Native API on, and `app.ascend` and `app.ascend.debug` registered under Native applications (without fingerprints yet: add the SHA-256 of your debug and upload keys). Its publishable key is built into debug builds by default, so a debug APK can sign in to it. Release builds still need the key passed explicitly, and a production instance before launch.

The API still needs that instance's secret key in `CLERK_SECRET_KEY` (Dashboard → API keys, or `clerk env pull` after `clerk auth login`). It isn't in the repository.

A build without a publishable key shows a "sign-in isn't set up" screen instead of a broken form.

## Account deletion

`DELETE /v1/me` marks the account, deletes the Clerk user through the Backend API, and then purges all rows with the owner role. If Clerk can't be reached the request fails and nothing is deleted, so a person never ends up with a Clerk account pointing to missing data.
