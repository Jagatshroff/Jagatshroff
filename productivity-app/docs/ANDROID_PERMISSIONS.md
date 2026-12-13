# Android permissions

Each permission is asked for only when a feature needs it, with a sentence saying why. Saying no never breaks the rest of the app.

| Permission | Why | When it's asked | Without it |
| --- | --- | --- | --- |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Talk to the API; wait for a connection before syncing | Install time | — |
| `POST_NOTIFICATIONS` (Android 13+) | Focus session notification, reminders, results | In onboarding's reminders step, and when a reminder is switched on in Settings | Focus sessions still run; no reminder or result notifications |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | Keep the focus session checker alive with a visible notification | Install time | — |
| `RECEIVE_BOOT_COMPLETED` | Resume a running focus session after a restart | Install time | — |
| `PACKAGE_USAGE_STATS` (Usage Access) | See which app is in front during a strict session, and show daily screen time in Digital discipline | Opened from Settings by the person, from the focus or discipline screen | Focus runs as a plain timer; screen-time view explains what's missing |
| `SYSTEM_ALERT_WINDOW` (Display over other apps) | Bring the "Back to focus" screen forward when a blocked app opens | Opened from Settings by the person, from the focus screen | Blocked-app attempts are recorded but not interrupted |

## Package visibility

The app doesn't request `QUERY_ALL_PACKAGES`. The manifest's `<queries>` lists only launcher activities (for the block-list picker), the home screen and the dial action (so they're never blocked). Usage data stays on the phone: only the package names the person chose to block, and the names of blocked apps opened during a session, are synced.

## Not used

Accessibility services, device administration, VPN, `READ_PHONE_STATE`, call logs, contacts, location, camera, microphone, or reading other apps' content.

## Backups

`allowBackup` is off and the backup and device-transfer rules exclude everything, so the session token cache and private notes aren't copied off the phone.
