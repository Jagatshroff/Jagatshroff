import type { FastifyInstance } from "fastify";
import { z } from "zod";
import type { Client } from "../db/pool.ts";
import { type AppDeps, idParam, idempotent, parse, requireAuth, today, userTx } from "../http/context.ts";
import { AppError, notFound } from "../http/errors.ts";
import { DATE_PATTERN, TIME_PATTERN, addDays, daysBetween, hhmm, isValidDate } from "../lib/time.ts";
import { Frequency, type HabitLike, type LogLike, habitStats } from "./stats.ts";

const date = z.string().regex(DATE_PATTERN).refine(isValidDate, "Not a real date.");

const HabitFields = z.object({
  name: z.string().trim().min(1, "Name the habit.").max(80),
  description: z.string().trim().max(300).nullable().optional(),
  category: z.string().trim().min(1).max(40).default("general"),
  measurement: z.enum(["binary", "count", "duration"]),
  targetValue: z.number().positive().max(100_000).default(1),
  targetUnit: z.string().trim().max(20).nullable().optional(),
  frequency: Frequency,
  reminderTime: z.string().regex(TIME_PATTERN).nullable().optional(),
  startDate: date.optional(),
  endDate: date.nullable().optional(),
  goalId: z.uuid().nullable().optional(),
});

const CreateHabit = HabitFields.extend({ id: z.uuid().optional() });

interface HabitRow {
  id: string;
  goal_id: string | null;
  name: string;
  description: string | null;
  category: string;
  measurement: "binary" | "count" | "duration";
  target_value: number;
  target_unit: string | null;
  frequency: Frequency;
  reminder_time: string | null;
  start_date: string;
  end_date: string | null;
  status: "active" | "paused" | "archived";
}

function habitLike(row: HabitRow): HabitLike {
  return {
    measurement: row.measurement,
    targetValue: row.target_value,
    frequency: row.frequency,
    startDate: row.start_date,
    endDate: row.end_date,
  };
}

function toHabit(row: HabitRow) {
  return {
    id: row.id,
    goalId: row.goal_id,
    name: row.name,
    description: row.description,
    category: row.category,
    measurement: row.measurement,
    targetValue: row.target_value,
    targetUnit: row.target_unit,
    frequency: row.frequency,
    reminderTime: hhmm(row.reminder_time),
    startDate: row.start_date,
    endDate: row.end_date,
    status: row.status,
  };
}

async function loadHabit(client: Client, userId: string, id: string, lock = false): Promise<HabitRow> {
  const result = await client.query<HabitRow>(
    `SELECT * FROM habits WHERE id = $1 AND user_id = $2 ${lock ? "FOR UPDATE" : ""}`,
    [id, userId],
  );
  if (!result.rows[0]) throw notFound("Habit");
  return result.rows[0];
}

async function assertGoalOwned(client: Client, userId: string, goalId: string | null | undefined) {
  if (!goalId) return;
  const goal = await client.query("SELECT 1 FROM goals WHERE id = $1 AND user_id = $2", [goalId, userId]);
  if (goal.rowCount === 0) throw new AppError("validation_failed", "That goal doesn't exist.");
}

async function logsFor(client: Client, userId: string, habitIds: string[], from: string, to: string) {
  const logs = await client.query<{ habit_id: string; local_date: string; value: number; status: LogLike["status"] }>(
    `SELECT habit_id, local_date, value, status FROM habit_logs
      WHERE user_id = $1 AND habit_id = ANY($2::uuid[]) AND local_date BETWEEN $3 AND $4`,
    [userId, habitIds, from, to],
  );
  const byHabit = new Map<string, LogLike[]>();
  for (const log of logs.rows) {
    const list = byHabit.get(log.habit_id) ?? [];
    list.push({ date: log.local_date, value: log.value, status: log.status });
    byHabit.set(log.habit_id, list);
  }
  return byHabit;
}

export function habitRoutes(app: FastifyInstance, deps: AppDeps) {
  app.get("/v1/habits", async (request) => {
    const auth = requireAuth(request);
    const query = parse(z.object({ includeArchived: z.enum(["true", "false"]).optional() }), request.query);
    return userTx(deps, auth, async (client) => {
      const day = today(deps, auth);
      const habits = await client.query<HabitRow>(
        `SELECT * FROM habits WHERE user_id = $1 AND ($2 OR status <> 'archived') ORDER BY status, created_at`,
        [auth.userId, query.includeArchived === "true"],
      );
      const from = addDays(day, -29);
      const logs = await logsFor(client, auth.userId, habits.rows.map((h) => h.id), from, day);
      return {
        date: day,
        habits: habits.rows.map((row) => {
          const stats = habitStats(habitLike(row), logs.get(row.id) ?? [], from, day, day);
          const todayLog = (logs.get(row.id) ?? []).find((l) => l.date === day) ?? null;
          return {
            ...toHabit(row),
            today: { state: stats.days.at(-1)?.state ?? "not_scheduled", log: todayLog },
            last30Days: {
              consistency: stats.consistency,
              done: stats.done,
              scheduled: stats.scheduled,
              skipped: stats.skipped,
              currentStreak: stats.currentStreak,
              longestStreak: stats.longestStreak,
              streakUnit: stats.streakUnit,
            },
          };
        }),
      };
    });
  });

  app.post("/v1/habits", async (request, reply) => {
    const auth = requireAuth(request);
    const input = parse(CreateHabit, request.body);
    return userTx(deps, auth, (client) =>
      idempotent(client, request, reply, auth, async () => {
        if (input.id) {
          const existing = await client.query<HabitRow>("SELECT * FROM habits WHERE id = $1 AND user_id = $2", [
            input.id,
            auth.userId,
          ]);
          if (existing.rows[0]) return { status: 200, body: toHabit(existing.rows[0]) };
        }
        await assertGoalOwned(client, auth.userId, input.goalId);
        const start = input.startDate ?? today(deps, auth);
        if (input.endDate && input.endDate < start) throw new AppError("validation_failed", "The end date is before the start date.");
        const target = input.measurement === "binary" ? 1 : input.targetValue;
        const inserted = await client.query<HabitRow>(
          `INSERT INTO habits (id, user_id, goal_id, name, description, category, measurement, target_value, target_unit,
                               frequency, reminder_time, start_date, end_date)
           VALUES (coalesce($1, gen_random_uuid()), $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13) RETURNING *`,
          [
            input.id ?? null,
            auth.userId,
            input.goalId ?? null,
            input.name,
            input.description ?? null,
            input.category,
            input.measurement,
            target,
            input.targetUnit ?? null,
            JSON.stringify(input.frequency),
            input.reminderTime ?? null,
            start,
            input.endDate ?? null,
          ],
        );
        return { status: 201, body: toHabit(inserted.rows[0]!) };
      }),
    );
  });

  app.patch("/v1/habits/:id", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const patch = parse(HabitFields.partial(), request.body);
    return userTx(deps, auth, async (client) => {
      const row = await loadHabit(client, auth.userId, id, true);
      await assertGoalOwned(client, auth.userId, patch.goalId);
      const measurement = patch.measurement ?? row.measurement;
      const next = {
        name: patch.name ?? row.name,
        description: patch.description !== undefined ? patch.description : row.description,
        category: patch.category ?? row.category,
        measurement,
        targetValue: measurement === "binary" ? 1 : (patch.targetValue ?? row.target_value),
        targetUnit: patch.targetUnit !== undefined ? patch.targetUnit : row.target_unit,
        frequency: patch.frequency ?? row.frequency,
        reminderTime: patch.reminderTime !== undefined ? patch.reminderTime : hhmm(row.reminder_time),
        startDate: patch.startDate ?? row.start_date,
        endDate: patch.endDate !== undefined ? patch.endDate : row.end_date,
        goalId: patch.goalId !== undefined ? patch.goalId : row.goal_id,
      };
      if (next.endDate && next.endDate < next.startDate) {
        throw new AppError("validation_failed", "The end date is before the start date.");
      }
      const updated = await client.query<HabitRow>(
        `UPDATE habits SET name = $3, description = $4, category = $5, measurement = $6, target_value = $7, target_unit = $8,
                frequency = $9, reminder_time = $10, start_date = $11, end_date = $12, goal_id = $13, updated_at = now()
          WHERE id = $1 AND user_id = $2 RETURNING *`,
        [
          id,
          auth.userId,
          next.name,
          next.description,
          next.category,
          next.measurement,
          next.targetValue,
          next.targetUnit,
          JSON.stringify(next.frequency),
          next.reminderTime,
          next.startDate,
          next.endDate,
          next.goalId,
        ],
      );
      return toHabit(updated.rows[0]!);
    });
  });

  for (const [action, status] of [
    ["pause", "paused"],
    ["resume", "active"],
    ["archive", "archived"],
  ] as const) {
    app.post(`/v1/habits/:id/${action}`, async (request) => {
      const auth = requireAuth(request);
      const id = idParam(request);
      return userTx(deps, auth, async (client) => {
        await loadHabit(client, auth.userId, id, true);
        const updated = await client.query<HabitRow>(
          "UPDATE habits SET status = $3, updated_at = now() WHERE id = $1 AND user_id = $2 RETURNING *",
          [id, auth.userId, status],
        );
        return toHabit(updated.rows[0]!);
      });
    });
  }

  app.delete("/v1/habits/:id", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    await userTx(deps, auth, async (client) => {
      const deleted = await client.query("DELETE FROM habits WHERE id = $1 AND user_id = $2", [id, auth.userId]);
      if (deleted.rowCount === 0) throw notFound("Habit");
    });
    reply.status(204);
  });

  app.put("/v1/habits/:id/logs/:date", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const day = parse(date, (request.params as { date: string }).date);
    const body = parse(
      z.object({ value: z.number().min(0).max(100_000).optional(), status: z.enum(["done", "partial", "skipped"]).optional() }),
      request.body,
    );
    return userTx(deps, auth, async (client) => {
      const habit = await loadHabit(client, auth.userId, id);
      if (habit.status === "archived") throw new AppError("conflict", "This habit is archived.");
      const todayDate = today(deps, auth);
      if (day > todayDate) throw new AppError("validation_failed", "You can't log a future day.");
      if (daysBetween(day, todayDate) > 30) throw new AppError("validation_failed", "Logs can be changed for the last 30 days.");
      if (day < habit.start_date) throw new AppError("validation_failed", "That's before this habit started.");
      let status = body.status;
      let value = body.value ?? 0;
      if (status === "skipped") value = 0;
      else if (habit.measurement === "binary") {
        status = status ?? "done";
        value = status === "done" ? 1 : 0;
      } else {
        if (body.value === undefined) throw new AppError("validation_failed", "Enter how much you did.");
        status = value >= habit.target_value ? "done" : "partial";
      }
      await client.query(
        `INSERT INTO habit_logs (habit_id, user_id, local_date, value, status) VALUES ($1, $2, $3, $4, $5)
         ON CONFLICT (habit_id, local_date) DO UPDATE SET value = EXCLUDED.value, status = EXCLUDED.status, logged_at = now()`,
        [id, auth.userId, day, value, status],
      );
      return { habitId: id, date: day, value, status };
    });
  });

  app.delete("/v1/habits/:id/logs/:date", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const day = parse(date, (request.params as { date: string }).date);
    await userTx(deps, auth, async (client) => {
      const habit = await client.query("SELECT 1 FROM habits WHERE id = $1 AND user_id = $2", [id, auth.userId]);
      if (habit.rowCount === 0) throw notFound("Habit");
      await client.query("DELETE FROM habit_logs WHERE habit_id = $1 AND user_id = $2 AND local_date = $3", [id, auth.userId, day]);
    });
    reply.status(204);
  });

  app.get("/v1/habits/:id/history", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const query = parse(z.object({ from: date.optional(), to: date.optional() }), request.query);
    return userTx(deps, auth, async (client) => {
      const habit = await loadHabit(client, auth.userId, id);
      const todayDate = today(deps, auth);
      const to = query.to ?? todayDate;
      const from = query.from ?? addDays(to, -89);
      if (to < from || daysBetween(from, to) > 366) throw new AppError("validation_failed", "Choose a range of at most one year.");
      const logs = await logsFor(client, auth.userId, [id], from, to);
      return { habit: toHabit(habit), stats: habitStats(habitLike(habit), logs.get(id) ?? [], from, to, todayDate) };
    });
  });
}

/** Aggregate habit consistency for reports. */
export async function habitSummary(client: Client, userId: string, from: string, to: string, todayDate: string) {
  const habits = await client.query<HabitRow>(
    "SELECT * FROM habits WHERE user_id = $1 AND status <> 'archived' AND start_date <= $2",
    [userId, to],
  );
  const logs = await logsFor(client, userId, habits.rows.map((h) => h.id), from, to);
  const perHabit = habits.rows.map((row) => {
    const stats = habitStats(habitLike(row), logs.get(row.id) ?? [], from, to, todayDate);
    return { id: row.id, name: row.name, paused: row.status === "paused", ...stats, days: undefined };
  });
  const scheduled = perHabit.reduce((sum, h) => sum + (h.paused ? 0 : h.scheduled), 0);
  const done = perHabit.reduce((sum, h) => sum + (h.paused ? 0 : h.done), 0);
  const doneDates = new Set<string>();
  for (const list of logs.values()) for (const log of list) if (log.status === "done") doneDates.add(log.date);
  return {
    scheduled,
    done,
    consistency: scheduled === 0 ? null : done / scheduled,
    daysWithAHabitDone: doneDates.size,
    doneDates: [...doneDates].sort(),
    habits: perHabit.map(({ id, name, paused, consistency, done: d, scheduled: s, currentStreak, streakUnit }) => ({
      id,
      name,
      paused,
      consistency,
      done: d,
      scheduled: s,
      currentStreak,
      streakUnit,
    })),
  };
}
