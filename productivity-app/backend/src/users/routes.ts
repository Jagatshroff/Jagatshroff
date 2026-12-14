import type { FastifyInstance } from "fastify";
import { z } from "zod";
import { displayName } from "../lib/text.ts";
import { type AppDeps, parse, requireAuth, userTx } from "../http/context.ts";
import { AppError } from "../http/errors.ts";
import { TIME_PATTERN, hhmm, isValidTimeZone } from "../lib/time.ts";
import { AGE_RANGES } from "../onboarding/schema.ts";

const ProfilePatch = z.object({
  displayName: displayName.optional(),
  timeZone: z.string().refine(isValidTimeZone, "Choose a valid time zone.").optional(),
  avatarUrl: z.url({ protocol: /^https$/ }).max(500).nullable().optional(),
  ageRange: z.enum(AGE_RANGES).optional(),
});

const PreferencesPatch = z.object({
  theme: z.enum(["system", "light", "dark"]).optional(),
  reduceMotion: z.boolean().optional(),
  remindTasks: z.boolean().optional(),
  remindRoutines: z.boolean().optional(),
  remindHabits: z.boolean().optional(),
  remindFocusEnd: z.boolean().optional(),
  quietHoursStart: z.string().regex(TIME_PATTERN).nullable().optional(),
  quietHoursEnd: z.string().regex(TIME_PATTERN).nullable().optional(),
  leaderboardVisible: z.boolean().optional(),
});

interface PrefRow {
  theme: string;
  reduce_motion: boolean;
  remind_tasks: boolean;
  remind_routines: boolean;
  remind_habits: boolean;
  remind_focus_end: boolean;
  quiet_hours_start: string | null;
  quiet_hours_end: string | null;
  leaderboard_visible: boolean;
}

function toPreferences(row: PrefRow) {
  return {
    theme: row.theme,
    reduceMotion: row.reduce_motion,
    remindTasks: row.remind_tasks,
    remindRoutines: row.remind_routines,
    remindHabits: row.remind_habits,
    remindFocusEnd: row.remind_focus_end,
    quietHoursStart: hhmm(row.quiet_hours_start),
    quietHoursEnd: hhmm(row.quiet_hours_end),
    leaderboardVisible: row.leaderboard_visible,
  };
}

export function meRoutes(app: FastifyInstance, deps: AppDeps) {
  app.get("/v1/me", async (request) => {
    const auth = requireAuth(request);
    return userTx(deps, auth, async (client) => {
      const profile = await client.query<{
        display_name: string;
        avatar_url: string | null;
        time_zone: string;
        age_range: string | null;
      }>("SELECT display_name, avatar_url, time_zone, age_range FROM user_profiles WHERE user_id = $1", [auth.userId]);
      const prefs = await client.query<PrefRow>("SELECT * FROM user_preferences WHERE user_id = $1", [auth.userId]);
      const plan = await client.query("SELECT 1 FROM plans WHERE user_id = $1 AND status = 'active'", [auth.userId]);
      const p = profile.rows[0];
      return {
        onboardingStatus: auth.onboardingStatus,
        hasActivePlan: (plan.rowCount ?? 0) > 0,
        profile: p
          ? { displayName: p.display_name, avatarUrl: p.avatar_url, timeZone: p.time_zone, ageRange: p.age_range }
          : null,
        preferences: prefs.rows[0] ? toPreferences(prefs.rows[0]) : null,
      };
    });
  });

  app.patch("/v1/me/profile", async (request) => {
    const auth = requireAuth(request);
    const patch = parse(ProfilePatch, request.body);
    return userTx(deps, auth, async (client) => {
      const updated = await client.query(
        `UPDATE user_profiles SET display_name = coalesce($2, display_name), time_zone = coalesce($3, time_zone),
           avatar_url = CASE WHEN $4 THEN $5 ELSE avatar_url END, age_range = coalesce($6, age_range), updated_at = now()
         WHERE user_id = $1 RETURNING display_name, avatar_url, time_zone, age_range`,
        [
          auth.userId,
          patch.displayName ?? null,
          patch.timeZone ?? null,
          patch.avatarUrl !== undefined,
          patch.avatarUrl ?? null,
          patch.ageRange ?? null,
        ],
      );
      const row = updated.rows[0];
      if (!row) throw new AppError("conflict", "Complete the first onboarding step before editing your profile.");
      return { displayName: row.display_name, avatarUrl: row.avatar_url, timeZone: row.time_zone, ageRange: row.age_range };
    });
  });

  app.patch("/v1/me/preferences", async (request) => {
    const auth = requireAuth(request);
    const patch = parse(PreferencesPatch, request.body);
    const columns: Record<string, unknown> = {
      theme: patch.theme,
      reduce_motion: patch.reduceMotion,
      remind_tasks: patch.remindTasks,
      remind_routines: patch.remindRoutines,
      remind_habits: patch.remindHabits,
      remind_focus_end: patch.remindFocusEnd,
      quiet_hours_start: patch.quietHoursStart,
      quiet_hours_end: patch.quietHoursEnd,
      leaderboard_visible: patch.leaderboardVisible,
    };
    const entries = Object.entries(columns).filter(([, value]) => value !== undefined);
    return userTx(deps, auth, async (client) => {
      if (entries.length > 0) {
        const sets = entries.map(([column], index) => `${column} = $${index + 2}`).join(", ");
        await client.query(`UPDATE user_preferences SET ${sets}, updated_at = now() WHERE user_id = $1`, [
          auth.userId,
          ...entries.map(([, value]) => value),
        ]);
      }
      const prefs = await client.query<PrefRow>("SELECT * FROM user_preferences WHERE user_id = $1", [auth.userId]);
      return toPreferences(prefs.rows[0]!);
    });
  });
}
