import type { FastifyInstance } from "fastify";
import { z } from "zod";
import type { Client } from "../db/pool.ts";
import { type AppDeps, idParam, parse, requireAuth, today, userTx } from "../http/context.ts";
import { AppError, notFound } from "../http/errors.ts";
import { DATE_PATTERN, TIME_PATTERN, addDays, dateRange, daysBetween, hhmm, isValidDate, isoDayOfWeek, toMinutes } from "../lib/time.ts";

const time = z.string().regex(TIME_PATTERN, "Use a time like 07:30.");
const date = z.string().regex(DATE_PATTERN).refine(isValidDate, "Not a real date.");
const days = z
  .array(z.number().int().min(1).max(7))
  .min(1, "Pick at least one day.")
  .max(7)
  .transform((value) => [...new Set(value)].sort((a, b) => a - b));

const ActivityInput = z
  .object({
    name: z.string().trim().min(1).max(80),
    description: z.string().trim().max(300).nullable().optional(),
    startTime: time,
    endTime: time,
    days,
  })
  .refine((a) => toMinutes(a.endTime) > toMinutes(a.startTime), { path: ["endTime"], message: "End after start." });

interface ActivityRow {
  id: string;
  routine_id: string;
  name: string;
  description: string | null;
  start_time: string;
  end_time: string;
  days: number[];
  position: number;
}

function toActivity(row: ActivityRow) {
  return {
    id: row.id,
    routineId: row.routine_id,
    name: row.name,
    description: row.description,
    startTime: hhmm(row.start_time),
    endTime: hhmm(row.end_time),
    durationMinutes: toMinutes(row.end_time.slice(0, 5)) - toMinutes(row.start_time.slice(0, 5)),
    days: row.days,
    position: row.position,
  };
}

/** Rejects an activity that would overlap another active activity on a shared day. */
async function assertNoClash(
  client: Client,
  userId: string,
  candidate: { startTime: string; endTime: string; days: number[] },
  ignoreId?: string,
) {
  const clash = await client.query<{ name: string; start_time: string; end_time: string }>(
    `SELECT a.name, a.start_time, a.end_time FROM routine_activities a JOIN routines r ON r.id = a.routine_id
      WHERE a.user_id = $1 AND r.archived_at IS NULL AND a.days && $2::smallint[]
        AND a.start_time < $4::time AND $3::time < a.end_time AND ($5::uuid IS NULL OR a.id <> $5)
      LIMIT 1`,
    [userId, candidate.days, candidate.startTime, candidate.endTime, ignoreId ?? null],
  );
  const row = clash.rows[0];
  if (row) {
    throw new AppError(
      "unprocessable",
      `This overlaps "${row.name}" (${hhmm(row.start_time)}–${hhmm(row.end_time)}). Change the time or days.`,
    );
  }
}

async function ownedRoutine(client: Client, userId: string, id: string) {
  const result = await client.query("SELECT id FROM routines WHERE id = $1 AND user_id = $2 AND archived_at IS NULL", [
    id,
    userId,
  ]);
  if (result.rowCount === 0) throw notFound("Routine");
}

export function routineRoutes(app: FastifyInstance, deps: AppDeps) {
  app.get("/v1/routines", async (request) => {
    const auth = requireAuth(request);
    const query = parse(z.object({ date: date.optional() }), request.query);
    return userTx(deps, auth, async (client) => {
      const day = query.date ?? today(deps, auth);
      const routines = await client.query<{ id: string; name: string; description: string | null; position: number; plan_id: string | null }>(
        "SELECT id, name, description, position, plan_id FROM routines WHERE user_id = $1 AND archived_at IS NULL ORDER BY position, created_at",
        [auth.userId],
      );
      const activities = await client.query<ActivityRow & { log_status: string | null }>(
        `SELECT a.*, l.status AS log_status FROM routine_activities a
           LEFT JOIN routine_activity_logs l ON l.activity_id = a.id AND l.local_date = $2
          WHERE a.user_id = $1 ORDER BY a.start_time, a.position`,
        [auth.userId, day],
      );
      const weekday = isoDayOfWeek(day);
      return {
        date: day,
        routines: routines.rows.map((routine) => ({
          id: routine.id,
          name: routine.name,
          description: routine.description,
          position: routine.position,
          fromPlan: routine.plan_id !== null,
          activities: activities.rows
            .filter((a) => a.routine_id === routine.id)
            .map((a) => ({
              ...toActivity(a),
              scheduledOnDate: a.days.includes(weekday),
              statusOnDate: a.log_status ?? (a.days.includes(weekday) ? "pending" : "not_scheduled"),
            })),
        })),
      };
    });
  });

  app.post("/v1/routines", async (request, reply) => {
    const auth = requireAuth(request);
    const body = parse(z.object({ name: z.string().trim().min(1).max(80), description: z.string().trim().max(300).optional() }), request.body);
    return userTx(deps, auth, async (client) => {
      const inserted = await client.query(
        `INSERT INTO routines (user_id, name, description, position)
         VALUES ($1, $2, $3, (SELECT coalesce(max(position) + 1, 0) FROM routines WHERE user_id = $1)) RETURNING id, name, description, position`,
        [auth.userId, body.name, body.description ?? null],
      );
      reply.status(201);
      return { ...inserted.rows[0], activities: [] };
    });
  });

  app.patch("/v1/routines/:id", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const body = parse(z.object({ name: z.string().trim().min(1).max(80).optional(), description: z.string().trim().max(300).nullable().optional() }), request.body);
    return userTx(deps, auth, async (client) => {
      await ownedRoutine(client, auth.userId, id);
      const updated = await client.query(
        `UPDATE routines SET name = coalesce($3, name), description = CASE WHEN $4 THEN $5 ELSE description END, updated_at = now()
          WHERE id = $1 AND user_id = $2 RETURNING id, name, description, position`,
        [id, auth.userId, body.name ?? null, body.description !== undefined, body.description ?? null],
      );
      return updated.rows[0];
    });
  });

  app.delete("/v1/routines/:id", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    await userTx(deps, auth, async (client) => {
      await ownedRoutine(client, auth.userId, id);
      await client.query("UPDATE routines SET archived_at = now() WHERE id = $1 AND user_id = $2", [id, auth.userId]);
    });
    reply.status(204);
  });

  app.post("/v1/routines/:id/activities", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const body = parse(ActivityInput, request.body);
    return userTx(deps, auth, async (client) => {
      await ownedRoutine(client, auth.userId, id);
      await assertNoClash(client, auth.userId, body);
      const inserted = await client.query<ActivityRow>(
        `INSERT INTO routine_activities (routine_id, user_id, name, description, start_time, end_time, days, position)
         VALUES ($1, $2, $3, $4, $5, $6, $7, (SELECT coalesce(max(position) + 1, 0) FROM routine_activities WHERE routine_id = $1))
         RETURNING *`,
        [id, auth.userId, body.name, body.description ?? null, body.startTime, body.endTime, body.days],
      );
      reply.status(201);
      return toActivity(inserted.rows[0]!);
    });
  });

  app.patch("/v1/routine-activities/:id", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const patch = parse(
      z.object({
        name: z.string().trim().min(1).max(80).optional(),
        description: z.string().trim().max(300).nullable().optional(),
        startTime: time.optional(),
        endTime: time.optional(),
        days: days.optional(),
      }),
      request.body,
    );
    return userTx(deps, auth, async (client) => {
      const current = await client.query<ActivityRow>("SELECT * FROM routine_activities WHERE id = $1 AND user_id = $2 FOR UPDATE", [
        id,
        auth.userId,
      ]);
      const row = current.rows[0];
      if (!row) throw notFound("Activity");
      const next = {
        name: patch.name ?? row.name,
        description: patch.description !== undefined ? patch.description : row.description,
        startTime: patch.startTime ?? row.start_time.slice(0, 5),
        endTime: patch.endTime ?? row.end_time.slice(0, 5),
        days: patch.days ?? row.days,
      };
      parse(ActivityInput, next);
      await assertNoClash(client, auth.userId, next, id);
      const updated = await client.query<ActivityRow>(
        `UPDATE routine_activities SET name = $3, description = $4, start_time = $5, end_time = $6, days = $7, updated_at = now()
          WHERE id = $1 AND user_id = $2 RETURNING *`,
        [id, auth.userId, next.name, next.description, next.startTime, next.endTime, next.days],
      );
      return toActivity(updated.rows[0]!);
    });
  });

  app.delete("/v1/routine-activities/:id", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    await userTx(deps, auth, async (client) => {
      const deleted = await client.query("DELETE FROM routine_activities WHERE id = $1 AND user_id = $2", [id, auth.userId]);
      if (deleted.rowCount === 0) throw notFound("Activity");
    });
    reply.status(204);
  });

  app.post("/v1/routines/:id/reorder", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const body = parse(z.object({ activityIds: z.array(z.uuid()).min(1).max(100) }), request.body);
    return userTx(deps, auth, async (client) => {
      await ownedRoutine(client, auth.userId, id);
      const existing = await client.query<{ id: string }>("SELECT id FROM routine_activities WHERE routine_id = $1 AND user_id = $2", [
        id,
        auth.userId,
      ]);
      const ids = new Set(existing.rows.map((r) => r.id));
      if (body.activityIds.length !== ids.size || !body.activityIds.every((a) => ids.has(a))) {
        throw new AppError("validation_failed", "Send every activity of this routine exactly once.");
      }
      for (const [position, activityId] of body.activityIds.entries()) {
        await client.query("UPDATE routine_activities SET position = $2 WHERE id = $1", [activityId, position]);
      }
      return { ok: true };
    });
  });

  app.put("/v1/routine-activities/:id/logs/:date", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const day = parse(date, (request.params as { date: string }).date);
    const body = parse(z.object({ status: z.enum(["completed", "skipped"]) }), request.body);
    return userTx(deps, auth, async (client) => {
      const activity = await client.query<{ days: number[] }>("SELECT days FROM routine_activities WHERE id = $1 AND user_id = $2", [
        id,
        auth.userId,
      ]);
      if (!activity.rows[0]) throw notFound("Activity");
      if (day > today(deps, auth)) throw new AppError("validation_failed", "You can't log a future day.");
      if (!activity.rows[0].days.includes(isoDayOfWeek(day))) {
        throw new AppError("unprocessable", "This activity isn't scheduled on that day.");
      }
      await client.query(
        `INSERT INTO routine_activity_logs (activity_id, user_id, local_date, status) VALUES ($1, $2, $3, $4)
         ON CONFLICT (activity_id, local_date) DO UPDATE SET status = EXCLUDED.status, logged_at = now()`,
        [id, auth.userId, day, body.status],
      );
      return { activityId: id, date: day, status: body.status };
    });
  });

  app.delete("/v1/routine-activities/:id/logs/:date", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const day = parse(date, (request.params as { date: string }).date);
    await userTx(deps, auth, async (client) => {
      const activity = await client.query("SELECT 1 FROM routine_activities WHERE id = $1 AND user_id = $2", [id, auth.userId]);
      if (activity.rowCount === 0) throw notFound("Activity");
      await client.query("DELETE FROM routine_activity_logs WHERE activity_id = $1 AND user_id = $2 AND local_date = $3", [id, auth.userId, day]);
    });
    reply.status(204);
  });

  app.get("/v1/routines/stats", async (request) => {
    const auth = requireAuth(request);
    const query = parse(z.object({ from: date, to: date }), request.query);
    if (query.to < query.from || daysBetween(query.from, query.to) > 366) {
      throw new AppError("validation_failed", "Choose a range of at most one year.");
    }
    return userTx(deps, auth, async (client) => routineStats(client, auth.userId, query.from, query.to, today(deps, auth)));
  });
}

/** Scheduled vs completed routine activity-days, counting only days up to today. */
export async function routineStats(client: Client, userId: string, from: string, to: string, todayDate: string) {
  const end = to < todayDate ? to : todayDate;
  const activities = await client.query<{ id: string; days: number[]; created_at: Date }>(
    `SELECT a.id, a.days, a.created_at FROM routine_activities a JOIN routines r ON r.id = a.routine_id
      WHERE a.user_id = $1 AND (r.archived_at IS NULL OR r.archived_at::date >= $2)`,
    [userId, from],
  );
  const logs = await client.query<{ activity_id: string; local_date: string; status: string }>(
    "SELECT activity_id, local_date, status FROM routine_activity_logs WHERE user_id = $1 AND local_date BETWEEN $2 AND $3",
    [userId, from, end],
  );
  const logMap = new Map(logs.rows.map((l) => [`${l.activity_id}|${l.local_date}`, l.status]));
  const perDay: { date: string; scheduled: number; completed: number; skipped: number }[] = [];
  let scheduled = 0;
  let completed = 0;
  let skipped = 0;
  for (const day of end < from ? [] : dateRange(from, end)) {
    const weekday = isoDayOfWeek(day);
    const entry = { date: day, scheduled: 0, completed: 0, skipped: 0 };
    for (const activity of activities.rows) {
      const created = activity.created_at.toISOString().slice(0, 10);
      if (!activity.days.includes(weekday) || day < addDays(created, -1)) continue;
      const status = logMap.get(`${activity.id}|${day}`);
      if (status === "skipped") entry.skipped++;
      else {
        entry.scheduled++;
        if (status === "completed") entry.completed++;
      }
    }
    scheduled += entry.scheduled;
    completed += entry.completed;
    skipped += entry.skipped;
    perDay.push(entry);
  }
  return {
    from,
    to,
    scheduled,
    completed,
    skipped,
    missed: scheduled - completed,
    completionRate: scheduled === 0 ? null : completed / scheduled,
    perDay,
  };
}
