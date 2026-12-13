import type { FastifyInstance } from "fastify";
import { z } from "zod";
import type { Client } from "../db/pool.ts";
import { type AppDeps, parse, requireAuth, userTx } from "../http/context.ts";
import { AppError } from "../http/errors.ts";
import { buildWeek } from "../planning/day-model.ts";
import { SECTIONS, SECTION_SCHEMAS, type Section } from "./schema.ts";
import { reviewAnswers } from "./validate.ts";

const SaveBody = z.object({
  answers: z.unknown(),
  currentStep: z.enum(SECTIONS).or(z.literal("review")).optional(),
  expectedVersion: z.number().int().min(1).optional(),
});

async function ensureSession(client: Client, userId: string) {
  const result = await client.query<{ id: string; current_step: string; version: number; completed_at: Date | null }>(
    `INSERT INTO onboarding_sessions (user_id) VALUES ($1)
     ON CONFLICT (user_id) DO UPDATE SET user_id = EXCLUDED.user_id
     RETURNING id, current_step, version, completed_at`,
    [userId],
  );
  return result.rows[0]!;
}

export async function loadAnswers(client: Client, userId: string): Promise<Partial<Record<Section, unknown>>> {
  const rows = await client.query<{ section: Section; answers: unknown }>(
    "SELECT section, answers FROM onboarding_responses WHERE user_id = $1",
    [userId],
  );
  return Object.fromEntries(rows.rows.map((row) => [row.section, row.answers]));
}

export function onboardingRoutes(app: FastifyInstance, deps: AppDeps) {
  app.get("/v1/onboarding", async (request) => {
    const auth = requireAuth(request);
    return userTx(deps, auth, async (client) => {
      const session = await ensureSession(client, auth.userId);
      const answers = await loadAnswers(client, auth.userId);
      return {
        status: auth.onboardingStatus,
        currentStep: session.current_step,
        version: session.version,
        completedAt: session.completed_at,
        answers,
      };
    });
  });

  app.put("/v1/onboarding/sections/:section", async (request) => {
    const auth = requireAuth(request);
    const section = (request.params as { section: string }).section;
    if (!(SECTIONS as readonly string[]).includes(section)) throw new AppError("not_found", "Unknown onboarding section.");
    const body = parse(SaveBody, request.body);
    const schema = SECTION_SCHEMAS[section as Section];
    const result = schema.safeParse(body.answers);
    if (!result.success) {
      throw new AppError(
        "validation_failed",
        "Some answers need attention.",
        result.error.issues.map((issue) => ({ path: issue.path.map(String).join("."), message: issue.message })),
      );
    }
    const answers = result.data;
    return userTx(deps, auth, async (client) => {
      const session = await ensureSession(client, auth.userId);
      if (body.expectedVersion !== undefined && body.expectedVersion !== session.version) {
        throw new AppError("conflict", "Your answers were changed on another device. Reload to continue.");
      }
      await client.query(
        `INSERT INTO onboarding_responses (session_id, user_id, section, answers) VALUES ($1, $2, $3, $4)
         ON CONFLICT (session_id, section) DO UPDATE SET answers = EXCLUDED.answers, updated_at = now()`,
        [session.id, auth.userId, section, JSON.stringify(answers)],
      );
      const updated = await client.query<{ version: number; current_step: string }>(
        `UPDATE onboarding_sessions SET version = version + 1, current_step = coalesce($2, current_step), updated_at = now()
         WHERE id = $1 RETURNING version, current_step`,
        [session.id, body.currentStep ?? null],
      );
      if (section === "profile") {
        const profile = answers as { displayName: string; ageRange: string; timeZone: string; avatarUrl?: string };
        await client.query(
          `INSERT INTO user_profiles (user_id, display_name, age_range, time_zone, avatar_url) VALUES ($1, $2, $3, $4, $5)
           ON CONFLICT (user_id) DO UPDATE SET display_name = EXCLUDED.display_name, age_range = EXCLUDED.age_range,
             time_zone = EXCLUDED.time_zone, avatar_url = EXCLUDED.avatar_url, updated_at = now()`,
          [auth.userId, profile.displayName, profile.ageRange, profile.timeZone, profile.avatarUrl ?? null],
        );
      }
      await client.query(
        "UPDATE users SET onboarding_status = 'in_progress', updated_at = now() WHERE id = $1 AND onboarding_status = 'not_started'",
        [auth.userId],
      );
      return { section, answers, version: updated.rows[0]!.version, currentStep: updated.rows[0]!.current_step };
    });
  });

  app.post("/v1/onboarding/review", async (request) => {
    const auth = requireAuth(request);
    return userTx(deps, auth, async (client) => {
      const review = reviewAnswers(await loadAnswers(client, auth.userId));
      return { ok: review.ok, missingSections: review.missingSections, errors: review.errors, warnings: review.warnings };
    });
  });

  app.post("/v1/onboarding/complete", async (request) => {
    const auth = requireAuth(request);
    return userTx(deps, auth, async (client) => {
      const review = reviewAnswers(await loadAnswers(client, auth.userId));
      if (!review.ok || !review.answers) {
        throw new AppError(
          "unprocessable",
          review.missingSections.length > 0 ? "Some sections are not finished yet." : "Some answers need attention.",
          [...review.missingSections.map((s) => ({ path: s, message: "Not answered yet." })), ...review.errors],
        );
      }
      const answers = review.answers;
      const week = buildWeek(answers);

      await client.query("DELETE FROM user_commitments WHERE user_id = $1", [auth.userId]);
      for (const item of answers.commitments.items) {
        await client.query(
          `INSERT INTO user_commitments (user_id, name, kind, start_time, end_time, days, location, travel_minutes)
           VALUES ($1, $2, $3, $4, $5, $6, $7, $8)`,
          [auth.userId, item.name, item.kind, item.start, item.end, item.days, item.location ?? null, item.travelMinutes],
        );
      }
      await client.query("DELETE FROM user_availability WHERE user_id = $1", [auth.userId]);
      for (const day of week) {
        const window = answers.sleep.usualDays.includes(day.day) ? answers.sleep.usual : (answers.sleep.alternate ?? answers.sleep.usual);
        await client.query(
          `INSERT INTO user_availability (user_id, day_of_week, wake_time, sleep_time, goal_minutes, preferred_windows)
           VALUES ($1, $2, $3, $4, $5, $6)`,
          [auth.userId, day.day, window.wake, window.sleep, day.budgetMinutes, answers.availability.preferredWindows],
        );
      }
      await client.query("DELETE FROM user_goal_preferences WHERE user_id = $1", [auth.userId]);
      for (const goal of answers.goals.selected) {
        const isPrimary =
          goal.category === answers.goals.primary.category &&
          goal.label.toLowerCase() === answers.goals.primary.label.toLowerCase();
        await client.query(
          "INSERT INTO user_goal_preferences (user_id, category, label, is_primary) VALUES ($1, $2, $3, $4)",
          [auth.userId, goal.category, goal.label, isPrimary],
        );
      }
      const notify = answers.notifications;
      if (notify) {
        await client.query(
          `UPDATE user_preferences SET remind_tasks = $2, remind_routines = $3, remind_habits = $4, remind_focus_end = $5, updated_at = now()
           WHERE user_id = $1`,
          [auth.userId, notify.tasks, notify.routines, notify.habits, notify.focus],
        );
      }
      await client.query(
        "UPDATE onboarding_sessions SET completed_at = now(), current_step = 'review', updated_at = now() WHERE user_id = $1",
        [auth.userId],
      );
      await client.query("UPDATE users SET onboarding_status = 'completed', updated_at = now() WHERE id = $1", [auth.userId]);
      return { status: "completed", warnings: review.warnings };
    });
  });
}
