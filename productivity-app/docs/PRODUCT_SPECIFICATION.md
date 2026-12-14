# Product specification

Ascend helps a person plan days they can actually keep, show up for routines and habits, focus without their phone pulling them away, and change habits they want to break, privately.

**Who it's for:** students and working adults who already know what they want to do and keep losing the day to drift and distraction.

**Principles:** plans fit around sleep and real commitments; nothing changes without the person approving it; missing a day is information, not failure; private things stay private; the app is honest about what it can't enforce.

## Flows

### 1. Welcome and sign-in
Welcome screen → create account (email, password, emailed code) or sign in (password or emailed code) → password reset by code. Clerk handles every credential. A build without Clerk configured says so instead of showing a broken form.

### 2. Onboarding (sections A–I)
A Profile (name, age range, time zone) · B Sleep (usual wake and sleep times and days, a different pattern for other days, a sleep goal) · C Commitments (school, college, work, classes, tuition, appointments, with days and times) · D Goals (areas, one primary) · E Availability (minutes a day, preferred times of day, optionally different per day) · F Activities (studying, exercise and others, with duration and frequency) · G Routine style (how full the day should feel, short or long blocks) · H Challenges (what tends to get in the way) · I Reminders.

Progress shows throughout. Every answer is saved per section, so leaving and coming back resumes at the same step on any device. Optional sections can be skipped. A review lists every section with problems marked; tapping one edits it. "Generate my plan" is enabled when the review passes.

### 3. Plan generation and approval
The API builds a draft week. With an AI key configured it asks the model for a proposal in a fixed schema, then checks it against sleep, commitments, overlaps and the time available. If the proposal breaks a rule it asks for one repair; if that also fails, or the AI is unavailable or over its daily cap, it uses the deterministic rules planner. The draft says which planner made it.

The person sees routines, activities and tasks by day, with any conflicts explained in plain words ("Reading overlaps School on Monday 09:00–10:00"). They can change times and days, remove items, save, approve or regenerate (with a confirmation). Edits are validated again on save. Approving creates real routines, tasks and the goal. Generating a new plan never alters an approved one until the new one is approved.

### 4. Today
Greeting, next item up, today's routine activities (done / skip / undo), today's tasks, habits due, points and focus minutes, and links to goals and the weekly report. Works from the local cache when offline.

### 5. Tasks
Create, edit, duplicate, delete, reschedule ("move to…"), complete, undo, skip. Fields: title (≤140), description, priority (low, medium, high, critical), category, date, optional start time and estimate, repeat (daily, weekdays, chosen days). Filters by status and priority, search, date strip, and an overdue list. Created and completed offline; synced in order when back online, with idempotency keys so nothing doubles.

### 6. Routines
Morning/evening style routines with ordered timed activities. Log each activity done or skipped per day; add, edit, reorder, delete; completion rate over recent days.

### 7. Habits
Types: yes/no, count (e.g. 8 glasses), duration (e.g. 20 minutes). Frequency: daily, chosen weekdays, or N times a week. Log done, partial or skipped for today and up to 30 days back. Day states distinguish **skipped** (the person chose to rest) from **missed** (no log on a scheduled day); neither is shown as failure. Streaks, 30-day rate, pause, resume, archive. A seven-day streak strip shows the current run on the Habits screen and on each daily habit: each day of the week has its own shade, from a deep to a bright mint, then amber on the seventh day, labelled "First day" to "Full week"; later weeks are counted ("Second day of week 2").

### 8. Goals and milestones
Categories (academic, fitness, personal development, career, financial, creative, reading, skill, other). Measured by milestones, a number (e.g. 12 books) or a percentage. Progress history, milestones with due dates, linked tasks.

### 9. Focus
Presets 5, 10, 15, 20, 25, 30, 45, 60 and 90 minutes and a custom length; modes Standard, Deep, Task lock, Strict, Attention. Strict and Task lock pause chosen apps while the session runs. Survives the app being killed and the phone restarting. After a session: what happened (completed, ended early, enforcement problems, blocked attempts) and a 1–5 reflection. Seven-day focus chart. Full limits: [FOCUS_TIMER_LIMITATIONS](FOCUS_TIMER_LIMITATIONS.md).

### 10. Digital discipline
Screen time per app for today or the last seven days, read on the phone from Usage Access and never uploaded. Explains how to grant access when it's missing.

### 11. Break the Cycle (private)
For a habit someone wants to reduce or stop (their own words: "late-night scrolling"). Name triggers (boredom, stress, loneliness, procrastination, late night, a specific app, a situation, other). When an urge comes: log it, pick a tool (10-minute delay timer, guided breathing, an alternative activity, a reminder of the goal, a reflection prompt, a look at progress), then record whether it passed or a lapse happened, without judgement. Patterns by trigger and time of day, labelled with how much data they rest on. Encrypted at rest, never in reports, leaderboards, challenges or AI prompts, deletable entry by entry or all at once. It makes no medical claims and points to professional help for anything more than everyday habits.

### 12. Attention training
Short exercises that run on the phone only: anchor practice (notice drift, come back), slow breathing, and "one thing" (single-task with the focus timer).

### 13. Challenges (optional)
A small catalogue: Seven days of reading, Two steady weeks (habits), Daily focus, Routine week, Ten productive days. Join or leave; progress is computed from real logged activity, never self-reported; a notification when completed.

### 14. Leaderboard
10 points per completed task that's eligible: completed on or within two days after its date, not dated in the future, up to 30 rewarded tasks a day. The server decides and records each award once; undo reverses it. All-time ranking with shared ranks for ties (1, 2, 2, 4). People can hide themselves; only display name and points are shown. When a completion earns nothing, the app says why.

### 15. Reports
Weekly and monthly: task, routine and habit completion, focus minutes and sessions, points, best weekday, and changes from the previous period (only when that period has data). Insights are computed from the numbers, each with its evidence and a confidence level that's lower with little data. They describe patterns; they don't diagnose.

### 16. Settings
Theme (match phone, light, dark), reminder switches, leaderboard visibility, reduce motion, export my data (JSON file), sign out (warns if unsynced changes would be lost), delete account (type DELETE to confirm).

### 17. Premium
Settings → Premium (also Profile → Ascend Premium) shows the plan the server reports: Ascend Free, Premium monthly or yearly, or Lifetime Premium. **Redeem code** takes the single founder code, which gives that one account permanent Premium. Nothing is locked behind Premium yet, and no paid plan is sold in this version. See [PREMIUM](PREMIUM.md).

## Design

Dark first, from the Stitch design system in [DESIGN_SYSTEM](DESIGN_SYSTEM.md): a deep navy canvas with layered surfaces, one purple accent for actions, mint for progress and completion, blue for focus and amber for streaks and points. Inter for text, JetBrains Mono for timers, a 4-point grid and 48 dp touch targets. Light and Match phone are in Settings. The five tabs are Home, Planner, Habits, Focus and Profile. Buttons scale slightly when pressed and give a light haptic tick; confirmations and rejections have their own haptics; motion is spring-based and turns off with Reduce motion.

## Rules worth knowing

| Rule | Value |
| --- | --- |
| Points per eligible task | 10 (`POINTS_PER_TASK`) |
| Rewarded tasks per day | 30 (`MAX_REWARDED_TASKS_PER_DAY`) |
| Late completion window | 2 days (`COMPLETION_GRACE_DAYS`) |
| AI plan requests per user per day | 6 (`AI_DAILY_REQUESTS_PER_USER`), then rules planner |
| Strict early-exit wait | 20 seconds, plus an emergency stop with no wait |
| Habit back-fill | Up to 30 days, never future days |
| Focus credit | Never more than planned, reported, or what the server saw pass + 2 min |
| Code redemption | 5 tries per 15 minutes; locked for the day after 10 failures |

## Not yet built

Kept honest so it can be planned, not discovered:

- **Google Play Billing**: monthly and yearly Premium can't be bought yet. The entitlement model is ready; purchase flow and server-side verification with the Play Developer API aren't built.
- **Subtasks** exist in the API but the Android app doesn't show them yet.
- **Habit reminders** aren't sent (the setting is saved for when they are). Task and routine reminders are inexact (WorkManager) and are scheduled when Today loads.
- **In-app notifications** (challenge completed, milestone due) are stored by the API but there's no inbox screen in the app.
- **Second-factor sign-in** (Clerk MFA) isn't supported in the app; such accounts are told so.
- **AI narrative in reports**: insights are rules-based. The AI is used only for plan generation.
- **Weekly or monthly leaderboards**: only all-time.
- **Managed-device focus mode** (kiosk / MDM) for stronger blocking.
- **Home-screen widgets, Wear OS, iOS and web clients.**
- **Localisation**: English only.
- **Running on a real device**: see [TESTING](TESTING.md) for what has and hasn't been verified.
