# Play Store graphics

The screenshots show the real app screens, rendered from the Compose code with
sample data. The data is defined in
`android/app/src/test/java/app/ascend/StoreScreenshotsTest.kt`.

| Folder or file | Size | Play Console slot |
| --- | --- | --- |
| `phone/` | 1080 × 1920 | Phone screenshots (6) |
| `tablet-7/` | 1920 × 1080 | 7-inch tablet screenshots (4) |
| `tablet-10/` | 2560 × 1440 | 10-inch tablet screenshots (4) |
| `icon-512.png` | 512 × 512 | App icon |
| `feature-graphic.png` | 1024 × 500, no alpha | Feature graphic |

The icon is drawn from the app's adaptive launcher icon. Play applies its own
rounded mask, so the file is full-bleed.

## Rebuild

1. Render the screens.

   Run from `android/`:

   ```bash
   ./gradlew :app:testDebugUnitTest --tests app.ascend.StoreScreenshotsTest -Pascend.screenshots
   ```

2. Add the captions and frames.

   Run from `productivity-app/`:

   ```bash
   python3 store/compose.py android/app/build/screenshots
   ```

`compose.py` needs Pillow and the Inter font, from `/usr/share/fonts/opentype/inter`
(`fonts-inter` on Debian and Ubuntu).

Captions are written in `compose.py`. Keep them true to what the app does: Play
treats misleading screenshots as a policy issue (`GP-METADATA-SPAM`).
