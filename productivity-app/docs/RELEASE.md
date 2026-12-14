# Release 0.1.0

Built on 14 December 2026 from this branch. Version name `0.1.0`, version code `1`, minimum Android 8.0 (API 26), target API 36.

## What was built

| File | Package | Signed | Points at | Use it for |
| --- | --- | --- | --- | --- |
| `ascend-0.1.0-debug.apk` | `app.ascend.debug` | debug key | API `http://10.0.2.2:8080/` (an emulator's view of your computer), Clerk development instance | Installing on an emulator with the API running locally (`docker compose up`) |
| `ascend-0.1.0-debug-usb.apk` | `app.ascend.debug` | debug key | API `http://localhost:8080/`, Clerk development instance | A real phone on USB: run the API on your computer, then `adb reverse tcp:8080 tcp:8080` (see [TESTING](TESTING.md#trying-a-debug-build-on-a-phone)) |
| `ascend-0.1.0-release-unsigned.apk` | `app.ascend` | no | `https://localhost/` (no server), Clerk development instance | Checking the release pipeline: R8 shrinking, resources, size. Not installable until signed |
| `ascend-0.1.0-release-unsigned.aab` | `app.ascend` | no | as above | The same, as a Play bundle |

The binaries are in `release/` locally and aren't committed. SHA-256 sums are in `release/SHA256SUMS`.

The release files are deliberately not a shippable release: Ascend has no hosted API or production Clerk instance yet, and a release signed with a key made in a build sandbox would lock the Play listing to a key nobody keeps. The build now refuses to make a release without an HTTPS API URL and a Clerk key.

## Checks run on these builds

- Backend: typecheck and 247 tests (17 files, including the 72-test security suite and 47 billing tests) pass against PostgreSQL 16.
- Android: 105 unit and Robolectric tests pass (the live end-to-end run is skipped unless asked for); lint has 0 errors.
- Google Play billing: added in this build and tested against fakes of Google Play and Google's Developer API, plus the live end-to-end run with billing switched off. No real purchase has been made; see [TESTING](TESTING.md#google-play-billing). The only permission it adds is `com.android.vending.BILLING`.
- Live end-to-end run (14 December, repeated after the redesign): the real app signed in to the Clerk development instance as a test user and used every feature against a local API. It passed; see [TESTING](TESTING.md#live-end-to-end-run).
- Design: these builds have the Stitch redesign (dark first, five tabs: Home, Planner, Habits, Focus, Profile). See [DESIGN_SYSTEM](DESIGN_SYSTEM.md).
- The release APK and AAB build with R8 and resource shrinking: APK 66 MB, AAB 35 MB, debug APK 159 MB. The bundled Inter and JetBrains Mono fonts add about 0.8 MB.
- Package names and versions checked with `aapt2`; the debug APK's signature verified with `apksigner`.
- The unpacked APKs and AAB were searched for Clerk secret keys, private keys, founder-code patterns and server variable names: none found. The only Clerk value inside is the publishable key, which is public by design.

### Why the builds grew

The 13 December builds were 3.7 MB (APK) and 8.1 MB (AAB). Embedding Expo for the About Ascend screen adds React Native and Hermes native libraries for four CPU types, about 10–17 MB each. Play delivers only the one a phone needs from the AAB, so a download is about 21 MB on a 64-bit ARM phone, against about 4 MB before. If that's too much for one screen, removing the `libs.ascend.expo` dependency, `AboutActivity` and its Settings button brings the size back.

## To make the real release

1. Deploy the API with the variables in [DEPLOYMENT](DEPLOYMENT.md), including `REDEMPTION_CODE_PEPPER`, `SUPPORT_EMAIL` and the `GOOGLE_PLAY_*` billing settings, run `npm run migrate` (migration 0006 adds the billing tables), then provision the founder code ([PREMIUM](PREMIUM.md)).
2. Create a Clerk production instance, register `app.ascend` with your upload key's SHA-256, and get its `pk_live_…` key.
3. Create an upload keystore and keep it in a password manager; put its details in `android/keystore.properties` (ignored by Git) or in CI secrets.
4. Build the Expo screen with the same API URL the app will use, then the app:
   ```bash
   ascend-expo/scripts/build-android.sh https://your-api.example/
   cd android
   ASCEND_API_BASE_URL=https://your-api.example/ \
   ASCEND_CLERK_PUBLISHABLE_KEY=pk_live_... \
   ./gradlew :app:bundleRelease
   ```
5. Upload `android/app/build/outputs/bundle/release/app-release.aab` to an internal testing track with Play App Signing. The first upload is what lets you create subscriptions in Play Console.
6. Create the `ascend_premium` subscription and its `monthly` and `yearly` base plans, connect real-time developer notifications, and give the API's service account access ([PREMIUM](PREMIUM.md#setting-it-up-in-google-cloud-and-play-console)).
7. Add license testers and run the purchase checklist in [TESTING](TESTING.md#google-play-billing) on real phones.
8. Fill in the Play Console forms and listing from [PLAY_STORE](PLAY_STORE.md) (the Data safety answers now include purchase history), and upload the graphics in `store/`.
9. Raise `versionCode` in `android/app/build.gradle.kts` for every upload after the first, then move from internal testing to closed testing and a staged production rollout. Nothing is published until you do this in Play Console.
