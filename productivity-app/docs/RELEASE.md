# Release 0.1.0

Built on 13 December 2026 from this branch. Version name `0.1.0`, version code `1`, minimum Android 8.0 (API 26), target API 36.

## What was built

| File | Package | Signed | Points at | Use it for |
| --- | --- | --- | --- | --- |
| `ascend-0.1.0-debug.apk` | `app.ascend.debug` | debug key | API `http://10.0.2.2:8080/` (an emulator's view of your computer), Clerk development instance | Installing on an emulator with the API running locally (`docker compose up`) |
| `ascend-0.1.0-release-unsigned.apk` | `app.ascend` | no | `https://localhost/` (no server), Clerk development instance | Checking the release pipeline: R8 shrinking, resources, size. Not installable until signed |
| `ascend-0.1.0-release-unsigned.aab` | `app.ascend` | no | as above | The same, as a Play bundle |

The binaries are in `release/` locally and aren't committed. SHA-256 sums are in `release/SHA256SUMS`.

The release files are deliberately not a shippable release: Ascend has no hosted API or production Clerk instance yet, and a release signed with a key made in a build sandbox would lock the Play listing to a key nobody keeps. The build now refuses to make a release without an HTTPS API URL and a Clerk key.

## Checks run on these builds

- Backend: typecheck and 127 tests (14 files) pass against PostgreSQL 16.
- Android: 55 unit and Robolectric tests pass; lint has 0 errors.
- The release APK and AAB build with R8 and resource shrinking (APK 3.7 MB, AAB 8.1 MB; debug APK 28 MB).
- Package names and versions checked with `aapt2`; the debug APK's signature verified with `apksigner`.
- The unpacked APKs and AAB were searched for Clerk secret keys, private keys, founder-code patterns and server variable names: none found. The only Clerk value inside is the publishable key, which is public by design.

## To make the real release

1. Deploy the API with the variables in [DEPLOYMENT](DEPLOYMENT.md), including `REDEMPTION_CODE_PEPPER`, then provision the founder code ([PREMIUM](PREMIUM.md)).
2. Create a Clerk production instance, register `app.ascend` with your upload key's SHA-256, and get its `pk_live_…` key.
3. Create an upload keystore and keep it in a password manager; put its details in `android/keystore.properties` (ignored by Git) or in CI secrets.
4. Build:
   ```bash
   cd android
   ASCEND_API_BASE_URL=https://your-api.example/ \
   ASCEND_CLERK_PUBLISHABLE_KEY=pk_live_... \
   ./gradlew :app:bundleRelease
   ```
5. Upload `app/build/outputs/bundle/release/app-release.aab` to an internal testing track with Play App Signing, and test on real phones before a staged rollout. The Play declarations needed are listed in [DEPLOYMENT](DEPLOYMENT.md#android-release).
