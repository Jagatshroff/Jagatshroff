# Security audit, December 2026

This is an adversarial test of the API and the Android app, run from this
repository against a local build. Every finding below was reproduced first,
then fixed. Each fix is covered by a test, so a regression fails CI.

## How it was tested

We meant to use Strix, but its sandbox image could not be pulled in this build
environment, so it was not used. The same ground was covered by hand:

- **Attack suite:** `backend/test/integration/security.test.ts` holds 72 tests.
  They run against the real API with PostgreSQL and both database roles.
- **Code review:**
  - every route's authorization;
  - every dynamic SQL fragment;
  - the error handler;
  - the webhook and the founder code;
  - the Android manifest and its exported components.

### What the attack suite covers

| Area | What was tried |
| --- | --- |
| Broken object-level access (IDOR) | User B tries user A's records through 41 routes. Covers tasks, subtasks, task instances, habits and their logs and history, goals and milestones, routines, activities and their logs, Break the Cycle goals, triggers and logs, focus sessions and reflections. Also covers cross-user ids inside bodies: `goalId`, `triggerIds`, reorder lists. |
| Takeover by client id | Creating a record with an id that belongs to someone else. |
| Mass assignment | Extra fields such as `userId`, `points` and `status`. |
| Injection | SQL metacharacters in filters and bodies. NUL bytes. Prototype pollution (`__proto__`, `constructor`). |
| Malformed input | Wrong types, huge numbers, bad dates, malformed JSON, XML bodies, oversized bodies. None may return 500 or a stack trace. |
| Tokens | `alg: none`, HS256 key confusion, an embedded `jwk`, a tampered `sub`, odd headers, a token for a deleted account, floods of bad tokens. |
| Replay | Reusing an `Idempotency-Key` on another resource or by another user. |
| Webhooks | Forged and unsigned Clerk webhooks. |
| Leaderboard | Privacy of hidden users. Abuse of the new name reports. |
| Headers | Helmet defaults, CORS denial, caching of personal data. |
| Android | Exported components, intent extras, screenshots of sensitive screens. |

## Findings and fixes

| # | Finding | Severity | Fix |
| --- | --- | --- | --- |
| 1 | No limit on requests with invalid tokens, so tokens could be guessed or the verifier flooded. | Medium | Failed authentications are counted per IP. After `AUTH_FAILURES_PER_MINUTE` failures (default 30) the IP gets 429 for the rest of the minute. Counts live only in memory for one minute. |
| 2 | Personal API responses had no `Cache-Control`, so a shared cache could keep them. | Medium | Every `/v1` response is sent with `Cache-Control: no-store`. |
| 3 | Display names accepted bidi overrides, control characters and zero-width characters, which can spoof another name on the leaderboard. | Medium | One `displayName` schema rejects them, in onboarding and in profile edits. |
| 4 | An `Idempotency-Key` was scoped to the route template, so a key used on one task could replay its answer for another task. | Low | Keys are now scoped to the method and the concrete path. Reuse on a different resource returns 409. |
| 5 | A duplicate client id or a NUL byte reached PostgreSQL and came back as a 500. | Low | Known client-caused PostgreSQL errors map to 409 (duplicate) or 400 (bad value). Nothing internal is returned. |
| 6 | Oversized bodies and unsupported content types returned 400 instead of 413 and 415. | Low | The error handler keeps those status codes. |
| 7 | Deleting a log on someone else's habit or activity returned 204. No data changed, but it confirmed that the id existed. | Low | Ownership is checked first, and the route returns 404. |
| 8 | `MainActivity` is exported and followed any `route` extra. Another app could crash it or deep-link into any screen. | Low | Only `focus` and `today` are accepted. Anything else opens the normal start screen. Covered by `IntentSafetyTest`. |

## Hardening added alongside

- **Screenshot protection:**
  - Break the Cycle and Redeem Premium Code set `FLAG_SECURE`.
  - Their contents do not appear in screenshots or in the recent-apps preview.
- **Reporting leaderboard names:**
  - A person can report a name from the leaderboard.
  - The name is hidden from that person at once.
  - It is hidden from everyone once three people report the same name.
  - The owner still sees their own name, with a note saying it's hidden. Renaming clears the reports.
  - Reports are private to the reporter and are included in their data export.
- **Public pages:**
  - `GET /privacy` and `GET /delete-account` serve the privacy policy and the account deletion steps.
  - The pages have no scripts, and all dynamic text is escaped.

## Checked and found sound

- **Dynamic SQL:** only fixed column names from code are ever joined into SQL.
  Every value is a bound parameter.
- **Row-level security:** isolation holds even when a query leaves out its user
  filter. The API role has `NOBYPASSRLS`.
- **Founder code:**
  - The code is stored only as a peppered hash.
  - Wrong, used and revoked codes get the same answer.
  - Redemption is rate limited. Concurrent requests grant exactly one
    entitlement.
- **Secrets:** no secret is in the APK, the AAB or Git. The only Clerk value in
  the app is the publishable key.
- **Dependencies:** `npm audit` reports 0 vulnerabilities in the backend and 0
  in the Expo project's production dependencies.
  - The Expo project needed one override: `minimatch` 11.0.13, because
    `@expo/fingerprint` pinned a version with two advisories.

## Not covered

- A run on a deployed environment. TLS, the load balancer, WAF rules and real
  Clerk production settings were not tested.
- Dynamic testing of the app on a device, such as Frida or a proxy on the
  phone.
- The embedded Expo screen was built and packaged but not run, because there is
  no emulator in this environment. It makes no network requests of its own and
  only opens two public pages in a browser tab.
