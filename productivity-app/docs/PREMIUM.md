# Premium and the founder lifetime code

Premium access is decided by the API, from rows in `premium_entitlements`. The app never decides it, never stores it on disk, and shows nothing as unlocked while it can't reach the server.

## Entitlement types

| Type | Source | Expires | Status |
| --- | --- | --- | --- |
| `google_play_monthly` | `google_play` | yes | `active`, `expired`, `revoked` |
| `google_play_yearly` | `google_play` | yes | `active`, `expired`, `revoked` |
| `founder_lifetime` | `founder_code` | never (`expires_at` is null) | `active`, `revoked` |

Combining them (`backend/src/premium/entitlements.ts`): an active founder entitlement always wins. Otherwise the latest active Play entitlement that hasn't passed its expiry date counts. A Play subscription expiring, being cancelled or refunded never touches a founder row, and redeeming a founder code never creates a Play purchase.

Google Play Billing (buying, and verifying purchases with the Play Developer API) isn't built yet. The table and the combining rules are ready for it; the app says plainly that paid plans are coming and charges nothing.

## The founder code

There is exactly one. It is:

- generated on the server by the admin command from 20 bytes of `crypto.randomBytes` (160 bits), shown as `ASCEND-FOUNDER-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX` in Crockford base32 (no I, L, O or U, so it reads aloud cleanly);
- stored only as HMAC-SHA256 of its normalised body, keyed with `REDEMPTION_CODE_PEPPER`. A database copy alone isn't enough to test guesses offline;
- written once to a file you name, with permissions `0600`, and never printed, logged, returned by the API, or put in the app or in Git;
- single use: it binds to the first account that redeems it.

Input is forgiving: case, spaces, hyphens, underscores and the `ASCEND-FOUNDER` prefix don't matter, and `O`/`I`/`L` are read as `0`/`1`/`1`.

### Provisioning (once, by the owner)

Run against the production database with the owner role, from a trusted machine:

```bash
cd backend
DATABASE_OWNER_URL=postgres://app:...@db/ascend \
REDEMPTION_CODE_PEPPER=... \
npm run founder-code -- provision --out ~/founder-code.txt
```

Then move the code into a password manager and delete the file. The command refuses to run if a non-revoked founder code already exists, or if the file already exists.

Other commands:

```bash
npm run founder-code -- status            # ids, status and dates; never the code
npm run founder-code -- revoke --confirm  # revokes the code and the lifetime access it gave
```

After a revoke, `provision` can create a new code. There is no API for creating codes.

### The pepper

`REDEMPTION_CODE_PEPPER` is 32 or more random bytes, base64 (`openssl rand -base64 32`). Keep it in the secret manager next to the other API secrets. It must be the same for provisioning and for the running API, and it must not change afterwards: a new pepper makes the stored hash unmatchable. Without it the API refuses redemption with a 503 and grants nothing.

## API

Both endpoints need a Clerk session token. The account is always the token's user; any `userId` in a body is rejected.

`GET /v1/premium/entitlement` (no-store):

```json
{ "hasPremium": true, "entitlementType": "founder_lifetime", "source": "founder_code", "expiresAt": null, "checkedAt": "2026-12-13T10:00:00.000Z" }
```

`POST /v1/premium/redeem` with `{ "code": "..." }`, at most 5 attempts per 15 minutes per account:

| Result | Status | Body |
| --- | --- | --- |
| Redeemed, or already redeemed by you | 200 | `{ success, alreadyActive, entitlement: { type: "founder_lifetime", status: "active", expiresAt: null }, premium }` |
| Wrong, revoked, or used by someone else | 422 | one message for all three: "That code can't be redeemed. Check it and try again." |
| You already have lifetime Premium | 409 | |
| 10 failed attempts in 24 hours | 429 | "Too many attempts. Try again tomorrow." |
| Pepper not configured | 503 | nothing is granted |
| No or invalid token | 401 | says nothing about codes |

## How redemption stays atomic

`redeem_founder_code(code_hash)` is a `SECURITY DEFINER` function owned by the owner role. In one transaction it checks the lockout, locks the code row (`FOR UPDATE`), marks it redeemed by the caller (from `app.user_id`, set from the verified token), inserts the lifetime entitlement and writes an audit row. Concurrent attempts queue on the row lock, so only one account can win. The test suite fires 12 simultaneous requests from 6 accounts and checks exactly one entitlement exists.

The API role can't read `redemption_codes` or `premium_audit_events`, can't insert, update or delete entitlements, and can only `SELECT` its own entitlement rows (row-level security). A trigger also blocks changes to founder rows unless an admin transaction sets `ascend.founder_admin = on`, so a careless `UPDATE` from a future Play sync can't expire lifetime access.

## In the app

Settings → Premium (also Profile → Ascend Premium) shows the server's answer: Ascend Free, Premium monthly or yearly with its date, or Lifetime Premium with a Founder label. **Redeem code** opens the **Redeem code** screen: a masked field (with a show toggle), no autocorrect, and a Redeem button that's enabled once something code-like is typed. The field is cleared the moment the code is sent, whatever the outcome. Success shows "Founder Lifetime Premium activated. Your Ascend Premium access is permanent." with a confirm haptic; a rejection shows the server's message with a reject haptic.

Status is fetched on launch, after sign-in, after a redemption and when the app returns to the foreground. It is held in memory only and cleared on sign-out. If a check fails, the last answer from the server is kept; if there never was one, the app shows Free.
