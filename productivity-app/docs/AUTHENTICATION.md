# Authentication

Clerk handles every credential. Ascend stores only the Clerk user id.

## How a request is authenticated

1. The Android app signs in with the Clerk Android SDK (`com.clerk:clerk-android-api`). Passwords and codes go straight to Clerk.
2. Before each API call the app asks the SDK for a short-lived session token (`Clerk.auth.getToken`) and sends it as `Authorization: Bearer …`. On a 401 it refreshes the token once and retries.
3. The API verifies it with `@clerk/backend`'s `verifyToken` (signature, expiry, not-before, optional issuer). It also requires the session-token header category Clerk issues, a `sub` that starts with `user_`, rejects `sts: pending`, and checks `azp` against `CLERK_AUTHORIZED_PARTIES` when the claim is present.
4. The `sub` is mapped to an internal user. Any user id in a body or URL is ignored for identity purposes.

Supported flows in the app: Continue with Google, Continue with Apple, email + password sign-up with email code verification, password sign-in, email-code sign-in, password reset by email code, sign-out. Accounts with a second factor are told this build can't complete it yet (it doesn't fake it).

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

### New devices (Client Trust)

The development instance asks for an emailed code when someone signs in with a password on a device Clerk hasn't seen: the sign-in comes back as `needs_client_trust` with `email_code` as the second factor. A fresh install is always such a device. The app sends the code and asks for it ("This is a new device for your account…"), then finishes the sign-in. Accounts whose only second factor is an authenticator app or SMS still get the "One more step" screen, which this version can't complete.

Before 14 December this case showed that "One more step" screen for every password sign-in on a new phone, which was the error seen after logging in.

### Signing out and straight back in

Clerk replaces its client in the background after a sign-out. A sign-in started before that finishes failed with "No sign in was found with id …", so every sign-in step now waits for a sign-out in progress to finish.

## Google and Apple sign-in

The sign-in and sign-up screens show **Continue with Google** and **Continue with Apple** above the email form. Each button appears only when that provider is switched on in Clerk: the app reads `Clerk.socialProviders` at runtime, so turning one off in the dashboard hides it without a new build.

- **Google** uses Google's own account picker (Credential Manager, "One Tap") when the Clerk instance has a Google One Tap client ID, and otherwise Google's page in a browser tab.
- **Apple** opens Apple's page in a browser tab. On Android this is the only way Apple supports.
- The browser tab returns to the app through `clerk://app.ascend.callback` (`clerk://app.ascend.debug.callback` for debug builds), handled by the Clerk SDK. Both are allowlisted in the instance's redirect URLs.
- One button covers sign-in and sign-up: a new Google or Apple account becomes a new Ascend account. If the provider doesn't share a first name (Apple can withhold it), the app asks for one. Tapping Continue under the privacy notice is the consent Clerk records.
- Closing the provider page just returns to the form with no error.
- The backend needs no change: a Google or Apple session is an ordinary Clerk session, verified the same way.

### Development instance

Google and Apple are on, using Clerk's shared development credentials, so they work in debug builds with no Google or Apple setup. The consent screen shows Clerk's name rather than Ascend's while those are used.

### Before launch (production instance)

Shared credentials don't exist in production. Set up each provider with your own credentials, in the Clerk Dashboard under **SSO connections**:

1. **Google**: in Google Cloud, create an OAuth client of type *Web application* with Clerk's authorized redirect URI (shown in the dashboard), and paste its client ID and secret into Clerk. For the native account picker, also create an *Android* OAuth client for package `app.ascend` with your upload and Play app-signing SHA-1 fingerprints, and set the web client ID as Clerk's Google One Tap client ID.
2. **Apple**: in the Apple Developer portal, create a Services ID with Clerk's return URL, a Sign in with Apple key, and enter the Services ID, Team ID, Key ID and key in Clerk. This needs a paid Apple Developer account.
3. Allowlist `clerk://app.ascend.callback` in the production instance's redirect URLs.

## Account deletion

`DELETE /v1/me` marks the account, deletes the Clerk user through the Backend API, and then purges all rows with the owner role. If Clerk can't be reached the request fails and nothing is deleted, so a person never ends up with a Clerk account pointing to missing data.
