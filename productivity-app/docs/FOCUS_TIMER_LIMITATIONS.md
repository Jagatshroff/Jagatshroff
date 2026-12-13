# Focus timer: what it can and can't do

Android doesn't let an ordinary app lock the phone. Groundwork uses only public APIs that the person grants, and it says plainly when one is missing. This page is the honest version of what "strict" means.

## How it works

- A session is written to disk (synchronously) the moment it starts. It keeps its own end time, so the countdown is right after the app is killed, the phone sleeps or the clock app is swiped away.
- A foreground service (`specialUse`, with a visible notification) checks once a second which app is in front, using **Usage Access** (`UsageStatsManager` activity events).
- If the front app is on the person's block list, Groundwork brings its own "Back to focus" screen forward. Launching a screen from the background needs **Display over other apps**; without it the attempt is recorded as `enforcement_failed` and the session continues as a timer.
- After a reboot or app update, a boot receiver restarts the service if a session is still running and records `restored_after_restart`. If it has already ended, it finishes it.
- Start, finish, reflection and events are queued and synced when the network is back. The server credits at most the planned time, at most the time the phone reports, and at most the time it saw pass since the start plus two minutes.

## Modes

| Mode | What happens |
| --- | --- |
| Standard / Deep | Timer only. Nothing is blocked. End at any time. |
| Attention | A timer for the attention exercises. Nothing is blocked. |
| Task lock | Blocks the chosen apps while one task is in focus. |
| Strict | Blocks the chosen apps. Ending early takes a 20-second wait and a second confirmation, so it isn't a reflex. |

An **emergency stop** is always on the session screen. It ends any session at once, with no wait. The block screen offers "Back to my session" (which leads there) and "Go to home screen".

## Never blocked

Groundwork itself, Settings, System UI, the home screen, every app that handles the dial action, the default phone and SMS apps, and known emergency packages. These are filtered out of the picker and ignored by the checker even if they were on an old list. Incoming calls aren't affected: the block screen only appears when a blocked app comes to the front.

## Limits to know about

- **It can be bypassed.** Someone can revoke Usage Access or the overlay permission, force-stop the app, uninstall it, or boot into safe mode. When a permission disappears during a session it's recorded (`permission_lost`) and shown; the session isn't quietly marked as fully enforced.
- **Detection isn't instant.** The check runs once a second, so a blocked app can be visible for about a second before the block screen covers it. Picture-in-picture windows and notifications of blocked apps aren't stopped.
- **Battery savers can delay it.** Some manufacturers stop foreground services aggressively. The service restarts when it can, but a heavily customised phone may miss a few seconds or more.
- **Split screen and freeform windows** are only checked by the front app reported to Usage Access.
- **No device administration, accessibility service, root, hidden APIs or VPN tricks** are used. A managed-device ("kiosk") mode would be stronger, but it needs an MDM-enrolled phone and isn't built.
- Everything above has been checked with unit tests and a build; it hasn't been run on a physical phone yet. See [TESTING](TESTING.md).
