import type { FastifyInstance } from "fastify";
import { z } from "zod";
import type { Client } from "../db/pool.ts";
import { type AppDeps, type AuthContext, parse, requireAuth, today, userTx } from "../http/context.ts";
import { AppError } from "../http/errors.ts";
import { focusSummary } from "../focus/routes.ts";
import { goalProgress } from "../goals/routes.ts";
import { habitSummary } from "../habits/routes.ts";
import { DATE_PATTERN, addDays, daysBetween, endOfMonth, isValidDate, isoDayOfWeek, startOfMonth, startOfWeek } from "../lib/time.ts";
import { routineStats } from "../routines/routes.ts";
import { type PeriodNumbers, reportInsights } from "./insights.ts";

const date = z.string().regex(DATE_PATTERN).refine(isValidDate, "Not a real date.");

/** Resolves the period containing `anchor`. */
export function periodBounds(period: "week" | "month", anchor: string) {
  if (period === "week") {
    const start = startOfWeek(anchor);
    return { start, end: addDays(start, 6), previousStart: addDays(start, -7), previousEnd: addDays(start, -1) };
  }
  const start = startOfMonth(anchor);
  const previousEnd = addDays(start, -1);
  return { start, end: endOfMonth(anchor), previousStart: startOfMonth(previousEnd), previousEnd };
}

async function taskSummary(client: Client, userId: string, from: string, to: string, todayDate: string) {
  const rows = await client.query<{ scheduled_date: string; status: string; priority: string; category: string }>(
    `SELECT ti.scheduled_date, ti.status, t.priority, t.category FROM task_instances ti JOIN tasks t ON t.id = ti.task_id
      WHERE ti.user_id = $1 AND ti.scheduled_date BETWEEN $2 AND $3 AND ti.status <> 'cancelled'`,
    [userId, from, to],
  );
  const byWeekday = [0, 0, 0, 0, 0, 0, 0];
  const byPriority: Record<string, { planned: number; completed: number }> = {};
  const byCategory: Record<string, { planned: number; completed: number }> = {};
  const perDay = new Map<string, { planned: number; completed: number }>();
  let planned = 0;
  let completed = 0;
  let skipped = 0;
  let missed = 0;
  for (const row of rows.rows) {
    // Future pending instances aren't "planned" yet for rate purposes.
    if (row.status === "pending" && row.scheduled_date >= todayDate) continue;
    if (row.status === "skipped") {
      skipped++;
      continue;
    }
    planned++;
    const p = (byPriority[row.priority] ??= { planned: 0, completed: 0 });
    const c = (byCategory[row.category] ??= { planned: 0, completed: 0 });
    const d = perDay.get(row.scheduled_date) ?? { planned: 0, completed: 0 };
    p.planned++;
    c.planned++;
    d.planned++;
    if (row.status === "completed") {
      completed++;
      p.completed++;
      c.completed++;
      d.completed++;
      byWeekday[isoDayOfWeek(row.scheduled_date) - 1]!++;
    } else missed++;
    perDay.set(row.scheduled_date, d);
  }
  return {
    planned,
    completed,
    skipped,
    missed,
    completionRate: planned === 0 ? null : completed / planned,
    byPriority,
    byCategory,
    byWeekday,
    perDay: [...perDay.entries()].sort(([a], [b]) => a.localeCompare(b)).map(([d, v]) => ({ date: d, ...v })),
  };
}

async function goalSummary(client: Client, auth: AuthContext, from: string, to: string) {
  const goals = await client.query<{ id: string; name: string; measurement: "milestones" | "numeric" | "percent"; target_value: number | null; current_value: number; status: string }>(
    "SELECT id, name, measurement, target_value, current_value, status FROM goals WHERE user_id = $1 AND status IN ('active', 'completed')",
    [auth.userId],
  );
  const milestones = await client.query<{ goal_id: string; completed_at: Date | null; completed_local: string | null }>(
    `SELECT goal_id, completed_at, (completed_at AT TIME ZONE $2)::date::text AS completed_local FROM goal_milestones WHERE user_id = $1`,
    [auth.userId, auth.timeZone],
  );
  const completedInPeriod = milestones.rows.filter((m) => m.completed_local && m.completed_local >= from && m.completed_local <= to).length;
  return {
    active: goals.rows.filter((g) => g.status === "active").length,
    milestonesCompleted: completedInPeriod,
    goals: goals.rows.map((g) => ({
      id: g.id,
      name: g.name,
      status: g.status,
      progress: goalProgress(g, milestones.rows.filter((m) => m.goal_id === g.id)),
    })),
  };
}

async function pointsEarned(client: Client, userId: string, from: string, to: string) {
  const result = await client.query<{ points: number | null }>(
    "SELECT sum(points)::int AS points FROM leaderboard_score_events WHERE user_id = $1 AND local_date BETWEEN $2 AND $3",
    [userId, from, to],
  );
  return Math.max(0, result.rows[0]?.points ?? 0);
}

/** Builds a report from live data. Break the Cycle data is never included. */
export async function buildReport(client: Client, auth: AuthContext, period: "week" | "month", anchor: string, todayDate: string) {
  const bounds = periodBounds(period, anchor);
  const numbersFor = async (from: string, to: string) => {
    const [tasks, routines, habits, focus, goals] = [
      await taskSummary(client, auth.userId, from, to, todayDate),
      await routineStats(client, auth.userId, from, to, todayDate),
      await habitSummary(client, auth.userId, from, to, todayDate),
      await focusSummary(client, auth.userId, auth.timeZone, from, to),
      await goalSummary(client, auth, from, to),
    ];
    return { tasks, routines, habits, focus, goals };
  };
  const current = await numbersFor(bounds.start, bounds.end);
  const previous = await numbersFor(bounds.previousStart, bounds.previousEnd);
  const toNumbers = (n: typeof current, from: string, to: string): PeriodNumbers => ({
    days: Math.min(daysBetween(from, to), Math.max(0, daysBetween(from, todayDate))) + 1,
    tasks: n.tasks,
    routines: { scheduled: n.routines.scheduled, completed: n.routines.completed, completionRate: n.routines.completionRate },
    habits: { scheduled: n.habits.scheduled, done: n.habits.done, consistency: n.habits.consistency },
    focus: n.focus,
    goals: { active: n.goals.active, milestonesCompleted: n.goals.milestonesCompleted },
  });
  const previousHasData = previous.tasks.planned + previous.routines.scheduled + previous.habits.scheduled + previous.focus.sessions > 0;
  return {
    period,
    start: bounds.start,
    end: bounds.end,
    complete: bounds.end < todayDate,
    tasks: current.tasks,
    routines: { ...current.routines, perDay: current.routines.perDay },
    habits: current.habits,
    focus: current.focus,
    goals: current.goals,
    points: await pointsEarned(client, auth.userId, bounds.start, bounds.end),
    previous: previousHasData
      ? {
          start: bounds.previousStart,
          end: bounds.previousEnd,
          taskCompletionRate: previous.tasks.completionRate,
          routineCompletionRate: previous.routines.completionRate,
          habitConsistency: previous.habits.consistency,
          focusMinutes: previous.focus.focusMinutes,
        }
      : null,
    insights: reportInsights(
      toNumbers(current, bounds.start, bounds.end),
      previousHasData ? toNumbers(previous, bounds.previousStart, bounds.previousEnd) : null,
    ),
    insightSource: "rules" as const,
  };
}

export function reportRoutes(app: FastifyInstance, deps: AppDeps) {
  app.get("/v1/reports/:period", async (request) => {
    const auth = requireAuth(request);
    const { period } = parse(z.object({ period: z.enum(["week", "month"]) }), request.params);
    const query = parse(z.object({ date: date.optional() }), request.query);
    const todayDate = today(deps, auth);
    const anchor = query.date ?? todayDate;
    if (anchor > todayDate) throw new AppError("validation_failed", "Reports cover past and current periods only.");
    if (daysBetween(anchor, todayDate) > 731) throw new AppError("validation_failed", "Reports go back two years.");
    return userTx(deps, auth, (client) => buildReport(client, auth, period, anchor, todayDate));
  });

  /** Today's dashboard summary in one request. */
  app.get("/v1/dashboard", async (request) => {
    const auth = requireAuth(request);
    const todayDate = today(deps, auth);
    return userTx(deps, auth, async (client) => {
      const tasks = await taskSummary(client, auth.userId, todayDate, todayDate, addDays(todayDate, 1));
      const routines = await routineStats(client, auth.userId, todayDate, todayDate, todayDate);
      const habits = await habitSummary(client, auth.userId, todayDate, todayDate, todayDate);
      const focus = await focusSummary(client, auth.userId, auth.timeZone, todayDate, todayDate);
      const week = await focusSummary(client, auth.userId, auth.timeZone, startOfWeek(todayDate), todayDate);
      const score = await client.query<{ points: number }>(
        "SELECT points FROM leaderboard_entries WHERE scope = 'all_time' AND user_id = $1",
        [auth.userId],
      );
      return {
        date: todayDate,
        tasks: { planned: tasks.planned, completed: tasks.completed },
        routines: { scheduled: routines.scheduled, completed: routines.completed },
        habits: { scheduled: habits.scheduled, done: habits.done },
        focusMinutesToday: focus.focusMinutes,
        focusMinutesThisWeek: week.focusMinutes,
        points: score.rows[0]?.points ?? 0,
      };
    });
  });
}
