# Design system

Ascend's look comes from the Stitch "Ascend productivity mobile app" designs:
34 screens and their `ascend_design_system.md`. The Android app follows the
tokens and the layout patterns. Screens with no Stitch counterpart reuse the
same components.

The code lives in `android/app/src/main/java/app/ascend/designsystem/`:

| File | What it holds |
| --- | --- |
| `Theme.kt` | Colour tokens for both themes, Material colour roles, type scale, shapes, `AscendTheme` |
| `Scaffolds.kt` | `ScreenFrame` (header, back button, overline, subtitle, actions), `HeaderButton`, `AddButton` |
| `Components.kt` | Buttons, panels, list groups, stats and tiles, progress, notices, choice boxes, option cards, segmented tabs, bar chart |
| `Inputs.kt` | Text field, time field, slider, steppers, switches, day picker |
| `Brand.kt` | Ascend mark, wordmark, app tile, welcome illustration, loading pill |

## Principles

- **Dark first.** New installs open in Dark. Light and Match phone are in
  Settings and on the Profile tab.
- **Layered surfaces, not shadows.** Three surface steps with 1 dp borders.
- **One action colour.** Purple is for actions and selection. Other accents
  carry meaning: mint is progress and completion, blue is focus, amber is
  streaks and points, red is errors and destructive actions.
- **Readable numbers.** Stats use tabular figures. Timers use JetBrains Mono.

## Colour

| Token | Dark | Light | Used for |
| --- | --- | --- | --- |
| background | `#0D1117` | `#F5F6FA` | Screen canvas |
| surface | `#151B24` | `#FFFFFF` | Cards, nav bar, fields |
| surfaceElevated | `#1C2532` | `#FFFFFF` | Highlighted cards, selected rows |
| border | `#283241` | `#E1E5ED` | Card and field outlines, slider track |
| primary | `#8B7CFF` | `#6757E8` | Buttons, selection, links |
| mint | `#78E6B0` | `#127A51` | Progress, done, Premium check |
| blue | `#63B3FF` | `#1F6FB3` | Focus timer, info notices |
| amber | `#F3BC65` | `#94600F` | Streaks, points, high priority |
| danger | `#F27474` | `#B83C3C` | Errors, delete, Emergency stop |
| textPrimary | `#F4F6FA` | `#161B26` | Body text |
| textSecondary | `#A6B0C0` | `#606B7C` | Subtitles, labels |
| textMuted | `#818DA0` | `#687281` | Hints, low priority |

Every text colour, accents included, has at least 4.5:1 contrast on its
theme's background and surfaces. Four light-theme accents and both muted
greys are slightly darker than in the Stitch file, which fell short of that.

Material roles map onto these tokens in `toScheme()`. secondary is mint,
tertiary is blue, surfaceContainer is surface, surfaceContainerHigh is
elevated and outlineVariant is border. Tokens with no Material role (amber,
muted text, pressed purple) come from `AscendColors` /
`LocalAscendPalette`.

The seven-day streak strip goes from deep to bright mint over six days, then
amber on the seventh.

## Type

Inter for everything and JetBrains Mono for timers and times. Both are
bundled in `res/font` under the SIL Open Font License. The licences are in
`android/third_party/fonts/`.

| Style | Size / line | Weight | Used for |
| --- | --- | --- | --- |
| displaySmall | 32 / 38 | SemiBold | Welcome headline |
| headlineMedium | 28 / 34 | SemiBold | Screen titles |
| titleLarge | 22 / 28 | Medium | Section headers, card titles |
| titleMedium | 17 / 24 | Medium | Row titles |
| labelLarge | 15 / 20 | Medium | Buttons |
| bodyLarge / bodyMedium | 15 / 22 | Regular | Body |
| bodySmall | 13 / 18 | Regular | Subtitles, details |
| labelMedium | 12 / 16 | Medium | Stat labels, group labels |
| `TimerStyle` | 40 | JetBrains Mono SemiBold | Focus timer |

Hierarchy comes from size and colour, not weight: SemiBold only for screen
titles, Medium for titles and buttons, Regular for text. Only 28 sp and larger
gets negative tracking.

## Writing in the interface

- Titles name the screen or the day ("Today"), never a greeting.
- Sentence case for buttons and labels ("Start focus session").
- Headlines, labels and buttons have no full stop; sentences in paragraphs do.
- No exclamation marks, no hype words, no claims that can't be checked.

## Charts

One bar leads. The best value takes the accent and the rest are a neutral
surface step, so a chart reads at a glance instead of as a block of colour.

## Shape and spacing

- Corner radii are 8 (chips, bars), 12 (buttons, fields), 16 (cards) and 24
  (sheets).
- Spacing is on a 4 dp grid. Screens have 16 dp padding and 12 dp between
  cards.
- Touch targets are at least 48 dp. Content stops at 960 dp wide on tablets.

## Navigation

The five tabs are Home, Planner, Habits, Focus and Profile. They show as a
bottom bar on phones and a rail on tablets. Profile holds the account card,
every other module (Routines, Goals, Attention, Screen time, Break the Cycle,
Challenges, Leaderboard, Reports, Plan), theme, Premium, Redeem code, Settings
and Sign out.

Each screen uses `ScreenFrame`. It has:

- an optional square back button;
- an optional overline, such as the date on Home and Planner;
- the title and a one-line subtitle;
- header actions, such as Add, Search or Refresh, on the right.

## Where the app differs from the Stitch files

- **Content.** The Stitch screens hold sample data and their own flow. For
  example, onboarding there has 12 screens with different questions. The app
  keeps its existing flows, data and wording, such as its 10 onboarding steps,
  and gives them the Stitch look. No feature was added only because a mock-up
  showed it.
- **Embedded instructions.** The audit documents in the zip asked for an
  Expo / React Native rewrite and Google Play Billing changes. Neither was
  done: only the visual design was applied, and the native app and its
  billing logic are unchanged.
- **Add buttons.** Add actions sit in the screen header rather than in a
  floating button, so they never cover list content.

## Checking a design change

- `ScreensTest` and `StoreScreenshotsTest` render screens to
  `app/build/screenshots/` with `-Pascend.screenshots`.
- The live run (`LiveAppE2ETest`, see [TESTING](TESTING.md)) saves a picture
  of all 61 steps through the real app.
