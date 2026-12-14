# Play Store submission pack

This file has four parts: the compliance report, the answers for the Play
Console forms, the store listing text, and the graphics checklist.

The report follows the format and check ids of the store-guideline-checker
catalog. It is a pre-submission aid, not a promise of approval. Reviewers use
judgment and the policies change, so check the live Play policy pages before
you submit.

---

# Compliance Report — Ascend (`productivity-app/android`)

Framework: native Android (Kotlin, Jetpack Compose), with an embedded Expo
(React Native) screen.
Platforms: Android. Rule text: FALLBACK (the bundled catalog; live pages were
not fetched).

## Summary

| Severity | In the code | Console form |
| --- | --- | --- |
| Blocker | 0 | 2 |
| High | 0 | 2 |
| Medium | 0 | 0 |

Manual checks are listed in their own section below.

Submit-ready: **with fixes.** The fixes are Console forms and a deployed
backend, not code changes.

## Blockers

### [GP-PRIVACY-POLICY-URL] Privacy policy URL must be entered in Play Console

- **Rule:** User Data policy, Privacy policy.
- **Where:**
  - Play Console → App content → Privacy policy.
  - The policy page is served by `backend/src/public/pages.ts` at `GET /privacy`.
  - In the app, it is linked from the sign-in screen and from Settings.
- **Status:**
  - Fixed in code: the page exists and is linked in the app.
  - Still to do: enter `https://<your-api-host>/privacy` in Play Console.
- **Fix:** deploy the backend, open `/privacy` in a browser, then paste that URL
  into the Console.

### [GP-DATA-SAFETY-FORM] Data safety form must be filled in

- **Rule:** User Data policy, Data safety section.
- **Where:** Play Console → App content → Data safety.
- **Fix:** use the prepared answers in "Data safety answers" below. They match
  the manifest, the SDKs in the build, and the privacy policy.

## High

### [GP-ACCOUNT-DELETION] Deletion URL must be entered in Play Console

- **Rule:** User Data policy, Account deletion requirement.
- **Where:**
  - In the app: Profile → Settings → Account → Delete my account…
  - On the web: `GET /delete-account` (`backend/src/public/pages.ts`).
- **Status:**
  - Fixed in code: deletion works in the app and the web page describes it.
  - Still to do: enter `https://<your-api-host>/delete-account` in the Console.
- **Fix:**
  - Set `SUPPORT_EMAIL` on the server, so people who can no longer sign in have
    an email route.
  - Enter the URL under App content → Data deletion.

### [GP-FOREGROUND-SERVICE] Special-use foreground service needs its declaration

- **Rule:** Foreground service types policy (Android 14+).
- **Where:**
  - `AndroidManifest.xml`: `FocusService` uses `foregroundServiceType="specialUse"`.
  - The `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` is set to the `focus_service_purpose`
    string.
- **Fix:** in Play Console → App content → Foreground service permissions,
  choose "Special use" and paste:
  > Keeps a focus session that the user started running, shows the time left in
  > a notification, and pauses the apps the user chose to block until the
  > session ends. The user starts and can stop every session.

  Attach a short screen recording of starting a session.

## Medium

None:

- `GP-CLEARTEXT-TRAFFIC` passes. The main network security config denies
  cleartext. Only the debug build allows cleartext, and only to the emulator
  host.
- `GP-METADATA-SPAM` passes. The listing text below has no keyword lists.

## Checks that pass

- **GP-TARGET-API-LEVEL:** `targetSdk = 36`.
- **GP-HIGH-RISK-PERMISSION:**
  - There is no `QUERY_ALL_PACKAGES`, SMS, call log, location or all-files
    access.
  - App visibility uses a `<queries>` block for launcher apps only.
- **GP-PERMISSIONS-MINIMAL:** every permission has a feature and a comment in
  the manifest. See `ANDROID_PERMISSIONS.md`.
- **GP-PLAY-BILLING:**
  - Premium is sold only through Google Play Billing (Play Billing Library
    9.2.1), as one auto-renewing subscription with monthly and yearly base
    plans. There's no other way to pay and no external payment link.
  - Prices, periods and currencies come from Google Play. The purchase screen
    states the price, the period, that it renews until cancelled, and that
    cancelling is done in Google Play. **Manage subscription** links to Google
    Play's subscriptions page.
  - The founder lifetime code is not a sale: it's a private code checked on the
    server, given by the owner, and no money changes hands.
  - Premium currently unlocks no feature, and the screen says so ("Every
    feature stays available to everyone"). Keep that sentence true: if Premium
    later unlocks features, update the screen and the listing together.
- **GP-ADS-FAMILIES:** no ad SDKs. The app is not aimed at children.
- **GP-MISLEADING-CLAIMS:** the listing describes only features that exist. The
  focus timer's limits are stated plainly in `FOCUS_TIMER_LIMITATIONS.md`.
- **User-generated content:**
  - The only shared content is leaderboard display names.
  - People can report a name. A name reported by three people is hidden from
    everyone, and it is hidden at once for the person who reported it.
  - Names with control, bidi or zero-width characters are rejected.

## Manual verification needed

- [ ] **Usage access** (`PACKAGE_USAGE_STATS`) is a special app access that the
      person grants in Settings.
  - Play may ask why the app needs it. Answer: "To see which app is in the
    foreground during a focus session the user started, so it can pause apps
    the user chose to block, and to show the user their own screen time."
- [ ] **Display over other apps** (`SYSTEM_ALERT_WINDOW`) is granted by the
      person in Settings. It is used only to show the focus screen over a
      blocked app during a session.
- [ ] **App access:** reviewers need to sign in.
  - Create a Clerk test user for review and enter its details under App content
    → App access.
  - That account is not created automatically; you create it.
- [ ] **Content rating:** complete the IARC questionnaire. Expected answers:
  - no violence, sexual content, gambling or controlled substances;
  - users can interact (a leaderboard with display names only, no chat);
  - no sharing of location.
- [ ] **Target audience:** 13 and over, matching the privacy policy. Do not opt
      into the Families program.
- [ ] **No crashes on a real device:** run the release build on at least one
      Android 14+ phone. Cover these flows:
  - sign in;
  - onboarding;
  - start and finish a focus session;
  - grant and revoke usage access;
  - delete the account.
- [ ] **News, health and financial declarations:** answer "No" to each.
- [ ] **Subscriptions** (Monetize → Subscriptions): create `ascend_premium`
      with auto-renewing base plans `monthly` and `yearly`, set prices for your
      countries, activate both, and add no offers or free trials. The ids must
      match the API's `GOOGLE_PLAY_*` settings (see `PREMIUM.md`).
- [ ] **Real-time developer notifications** (Monetize → Monetization setup):
      enter the Pub/Sub topic and send a test notification. Set up as in
      `PREMIUM.md`.
- [ ] **API access:** invite the API's service account under Users and
      permissions with View financial data and Manage orders and
      subscriptions.
- [ ] **License testers** (Settings → License testing): add the accounts that
      will test purchases on the internal track.
- [ ] **A real purchase on the internal testing track**, using the checklist in
      `TESTING.md` → Google Play billing, before any wider release.

## Notes

- **Rule text:** the live policy pages were not fetched from this environment,
  so the bundled catalog text was used.
- **Expo screen:** the embedded Expo screen (About Ascend) uses three modules:
  - `expo-application` (reads the app version);
  - `expo-web-browser` (opens the policy in a Custom Tab);
  - `expo-haptics`.

  None of them collect data, and the screen sends nothing.
- **Strix:** the Strix sandbox was not used. See `SECURITY_AUDIT.md` for the
  manual penetration test and its fixes.

---

# Data safety answers

**Does your app collect or share any of the required user data types?** Yes.

**Is all of the user data encrypted in transit?** Yes. The app uses HTTPS only
and does not allow cleartext in release builds.

**Do you provide a way for users to request that their data is deleted?** Yes:
in the app, and at `/delete-account`.

| Data type (Play category) | Collected | Shared | Optional | Purpose | Notes |
| --- | --- | --- | --- | --- | --- |
| Personal info → Email address | Yes | No | No | Account management | Held by Clerk, the sign-in provider. Passwords are never stored by Ascend. With Google or Apple sign-in, the address comes from that provider (Apple may give a relay address). |
| Personal info → Name | Yes | No | Yes | App functionality | Display name, shown on the leaderboard unless the person turns that off in Settings. |
| Personal info → User IDs | Yes | No | No | Account management, App functionality | Clerk user id. |
| App activity → Other user-generated content | Yes | No | No | App functionality | Tasks, routines, habits, goals, notes and reflections. |
| App activity → App interactions | Yes | No | No | App functionality | Focus sessions, habit logs and streaks. |
| App info and performance → Other (installed apps) | Yes | No | Yes | App functionality | Package names the person picks to block during focus. Only launcher apps are visible. |
| App activity → Other actions | Yes | No | Yes | App functionality | Break the Cycle entries, encrypted on the server. |
| Financial info → Purchase history | Yes | No | Yes | App functionality, Account management | Only for people who subscribe: the Google Play subscription's product, plan, state, expiry and order id, and the purchase token (encrypted). Used to give and check Premium. Payment details stay with Google Play. |

**Shared with third parties.** Choose "No" for every row. The services below act
for Ascend and are not "sharing" under Play's definition:

- Clerk (sign-in);
- Google Play, which processes payments and which the API asks about a
  purchase's state;
- the hosting provider;
- Anthropic, which receives schedule shape, activities, goals and preferred
  times only when the person turns on AI planning.

**Not collected:**

- location;
- contacts;
- photos;
- files;
- messages;
- health data;
- payment card or bank details (Google Play handles payment);
- device or advertising IDs;
- crash logs and diagnostics (no crash SDK is included).

---

# Store listing

**App name (max 30):** `Ascend: Focus & Habit Planner` (29 characters)

**Short description (max 80):**
`Plan your day, build streaks and block distracting apps while you focus.`
(72 characters)

**Full description (max 4000):**

```
Ascend helps you plan the day, build the habits you want and protect the time you set aside to focus.

PLAN THE DAY
• Answer a few questions and get a daily plan built around your own routine.
• Tasks, routines and goals in one Today view.
• Optional AI planning suggests a schedule; you can edit everything.

BUILD HABITS
• Track habits with a seven-day streak you can read at a glance.
• Reports compare each period with the one before, so you can see what is working.
• Challenges and a leaderboard keep you going. Leave the leaderboard at any time in Settings.

FOCUS
• Start a focus session and choose which apps to pause until it ends.
• Strict mode asks for a short wait before you end early. An emergency stop is always there.
• Calls, emergency calls and essential system functions are never blocked.

BREAK THE CYCLE
• Note the triggers behind a habit you want to change and log each time it happens.
• Entries are encrypted on our server and hidden from screenshots on your phone.

YOUR DATA
• No ads. No tracking. No analytics SDKs.
• Delete your account and all of its data from Settings at any time.
• Read the privacy policy from the sign-in screen or Settings.

Ascend needs two optional permissions for focus blocking: Usage access, to see which app is open during a session you started, and Display over other apps, to show the focus screen over a blocked app. You grant both in Android Settings and can remove them at any time.
```

**Category:** Productivity.
**Tags:** Productivity, Habit tracker, Planner.
**Contact email:** your support address (the same as `SUPPORT_EMAIL`).

---

# Graphics checklist

| Asset | Required size | File |
| --- | --- | --- |
| App icon | 512 × 512 PNG, 32-bit | `store/icon-512.png` |
| Feature graphic | 1024 × 500 PNG/JPG, no alpha | `store/feature-graphic.png` |
| Phone screenshots | 2–8, 9:16, min 1080 px on the short side | `store/phone/*.png` |
| 7-inch tablet screenshots | Optional, up to 8 | `store/tablet-7/*.png` |
| 10-inch tablet screenshots | Optional, up to 8 | `store/tablet-10/*.png` |

The screenshots are rendered from the real Compose screens with sample data.
See `store/README.md`.
