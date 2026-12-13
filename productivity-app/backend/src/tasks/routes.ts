import type { FastifyInstance } from "fastify";
import { z } from "zod";
import type { Client } from "../db/pool.ts";
import { type AppDeps, type AuthContext, idParam, idempotent, parse, requireAuth, today, userTx } from "../http/context.ts";
import { AppError, notFound } from "../http/errors.ts";
import { DATE_PATTERN, TIME_PATTERN, addDays, daysBetween, hhmm, isValidDate } from "../lib/time.ts";
import { applyScoreEvent, lockScore, rankOf, rewardFor, rewardedToday } from "../leaderboard/scoring.ts";
import { MAX_HORIZON_DAYS, Recurrence, materializeInstances, occurrences } from "./recurrence.ts";

const date = z.string().regex(DATE_PATTERN).refine(isValidDate, "Not a real date.");
const time = z.string().regex(TIME_PATTERN, "Use a time like 14:30.");
const Priority = z.enum(["low", "medium", "high", "critical"]);

const TaskFields = z.object({
  title: z.string().trim().min(1, "Add a title.").max(140),
  description: z.string().trim().max(2000).nullable().optional(),
  notes: z.string().trim().max(4000).nullable().optional(),
  category: z.string().trim().min(1).max(40).default("general"),
  priority: Priority.default("medium"),
  estimatedMinutes: z.number().int().min(1).max(720).nullable().optional(),
  date,
  startTime: time.nullable().optional(),
  dueTime: time.nullable().optional(),
  recurrence: Recurrence.optional(),
  reminderMinutesBefore: z.number().int().min(0).max(1440).nullable().optional(),
  goalId: z.uuid().nullable().optional(),
});

const CreateTask = TaskFields.extend({
  id: z.uuid().optional(), // client-generated for offline creation; makes create idempotent
  subtasks: z.array(z.object({ title: z.string().trim().min(1).max(140) })).max(30).optional(),
}).refine((t) => !t.startTime || !t.dueTime || t.dueTime >= t.startTime, {
  path: ["dueTime"],
  message: "The due time can't be before the start time.",
});

const UpdateTask = TaskFields.partial().extend({ expectedVersion: z.number().int().min(1) });

const ListQuery = z.object({
  from: date,
  to: date,
  status: z.enum(["pending", "completed", "skipped", "cancelled"]).optional(),
  q: z.string().trim().min(1).max(100).optional(),
  priority: Priority.optional(),
  category: z.string().max(40).optional(),
  limit: z.coerce.number().int().min(1).max(500).default(200),
  offset: z.coerce.number().int().min(0).max(100_000).default(0),
});

interface InstanceRow {
  id: string;
  task_id: string;
  scheduled_date: string;
  start_time: string | null;
  due_time: string | null;
  status: string;
  completed_at: Date | null;
  rescheduled_from: string | null;
  title: string;
  description: string | null;
  category: string;
  priority: string;
  estimated_minutes: number | null;
  recurring: boolean;
  routine_activity_id: string | null;
  goal_id: string | null;
  points_awarded: number | null;
  subtask_total: number;
  subtask_done: number;
}

const INSTANCE_SELECT = `
  SELECT ti.id, ti.task_id, ti.scheduled_date, ti.start_time, ti.due_time, ti.status, ti.completed_at, ti.rescheduled_from,
         t.title, t.description, t.category, t.priority, t.estimated_minutes, (t.recurrence IS NOT NULL) AS recurring,
         t.routine_activity_id, t.goal_id,
         (SELECT c.points_awarded FROM task_completions c WHERE c.task_instance_id = ti.id AND c.revoked_at IS NULL) AS points_awarded,
         (SELECT count(*) FROM task_subtasks s WHERE s.task_id = t.id) AS subtask_total,
         (SELECT count(*) FROM task_subtasks s WHERE s.task_id = t.id AND s.done) AS subtask_done
    FROM task_instances ti JOIN tasks t ON t.id = ti.task_id`;

function toInstance(row: InstanceRow) {
  return {
    id: row.id,
    taskId: row.task_id,
    date: row.scheduled_date,
    startTime: hhmm(row.start_time),
    dueTime: hhmm(row.due_time),
    status: row.status,
    completedAt: row.completed_at,
    rescheduledFrom: row.rescheduled_from,
    title: row.title,
    description: row.description,
    category: row.category,
    priority: row.priority,
    estimatedMinutes: row.estimated_minutes,
    recurring: row.recurring,
    routineActivityId: row.routine_activity_id,
    goalId: row.goal_id,
    pointsAwarded: row.points_awarded,
    subtasks: { total: row.subtask_total, done: row.subtask_done },
  };
}

async function loadInstance(client: Client, userId: string, id: string) {
  const result = await client.query<InstanceRow>(`${INSTANCE_SELECT} WHERE ti.id = $1 AND ti.user_id = $2`, [id, userId]);
  if (!result.rows[0]) throw notFound("Task");
  return toInstance(result.rows[0]);
}

interface TaskRow {
  id: string;
  title: string;
  description: string | null;
  notes: string | null;
  category: string;
  priority: string;
  estimated_minutes: number | null;
  start_date: string;
  start_time: string | null;
  due_time: string | null;
  recurrence: Recurrence;
  reminder_minutes_before: number | null;
  goal_id: string | null;
  plan_id: string | null;
  routine_activity_id: string | null;
  version: number;
  archived_at: Date | null;
  created_at: Date;
  updated_at: Date;
}

function toTask(row: TaskRow) {
  return {
    id: row.id,
    title: row.title,
    description: row.description,
    notes: row.notes,
    category: row.category,
    priority: row.priority,
    estimatedMinutes: row.estimated_minutes,
    date: row.start_date,
    startTime: hhmm(row.start_time),
    dueTime: hhmm(row.due_time),
    recurrence: row.recurrence,
    reminderMinutesBefore: row.reminder_minutes_before,
    goalId: row.goal_id,
    planId: row.plan_id,
    routineActivityId: row.routine_activity_id,
    version: row.version,
    archived: row.archived_at !== null,
    createdAt: row.created_at,
    updatedAt: row.updated_at,
  };
}

async function loadTask(client: Client, userId: string, id: string, lock = false): Promise<TaskRow> {
  const result = await client.query<TaskRow>(
    `SELECT * FROM tasks WHERE id = $1 AND user_id = $2 ${lock ? "FOR UPDATE" : ""}`,
    [id, userId],
  );
  if (!result.rows[0]) throw notFound("Task");
  return result.rows[0];
}

async function assertGoalOwned(client: Client, userId: string, goalId: string | null | undefined) {
  if (!goalId) return;
  const result = await client.query("SELECT 1 FROM goals WHERE id = $1 AND user_id = $2", [goalId, userId]);
  if (result.rowCount === 0) throw notFound("Goal");
}

async function createTask(client: Client, deps: AppDeps, auth: AuthContext, input: z.infer<typeof CreateTask>) {
  if (input.id) {
    const existing = await client.query<TaskRow>("SELECT * FROM tasks WHERE id = $1 AND user_id = $2", [input.id, auth.userId]);
    // With RLS, another user's row is invisible here; the insert below would then
    // fail on the primary key, which we report as a conflict rather than leaking anything.
    if (existing.rows[0]) return { status: 200, task: toTask(existing.rows[0]) };
  }
  await assertGoalOwned(client, auth.userId, input.goalId);
  const now = today(deps, auth);
  if (input.date < addDays(now, -365) || input.date > addDays(now, 730)) {
    throw new AppError("validation_failed", "Choose a date within the next two years.", [{ path: "date", message: "Out of range." }]);
  }
  let inserted;
  try {
    inserted = await client.query<TaskRow>(
      `INSERT INTO tasks (id, user_id, goal_id, title, description, notes, category, priority, estimated_minutes, start_date,
                          start_time, due_time, recurrence, reminder_minutes_before)
       VALUES (coalesce($1, gen_random_uuid()), $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14) RETURNING *`,
      [
        input.id ?? null,
        auth.userId,
        input.goalId ?? null,
        input.title,
        input.description ?? null,
        input.notes ?? null,
        input.category,
        input.priority,
        input.estimatedMinutes ?? null,
        input.date,
        input.startTime ?? null,
        input.dueTime ?? null,
        input.recurrence ? JSON.stringify(input.recurrence) : null,
        input.reminderMinutesBefore ?? null,
      ],
    );
  } catch (error) {
    if ((error as { code?: string }).code === "23505") throw new AppError("conflict", "That task id is already in use.");
    throw error;
  }
  const task = inserted.rows[0]!;
  for (const [position, subtask] of (input.subtasks ?? []).entries()) {
    await client.query("INSERT INTO task_subtasks (task_id, user_id, title, position) VALUES ($1, $2, $3, $4)", [
      task.id,
      auth.userId,
      subtask.title,
      position,
    ]);
  }
  if (input.recurrence) {
    await materializeInstances(client, auth.userId, addDays(now > input.date ? now : input.date, 13));
  } else {
    await client.query(
      "INSERT INTO task_instances (task_id, user_id, scheduled_date, start_time, due_time) VALUES ($1, $2, $3, $4, $5)",
      [task.id, auth.userId, input.date, input.startTime ?? null, input.dueTime ?? null],
    );
  }
  return { status: 201, task: toTask(task) };
}

export function taskRoutes(app: FastifyInstance, deps: AppDeps) {
  app.get("/v1/task-instances", async (request) => {
    const auth = requireAuth(request);
    const query = parse(ListQuery, request.query);
    if (query.to < query.from) throw new AppError("validation_failed", "`to` must not be before `from`.");
    if (daysBetween(query.from, query.to) > 92) throw new AppError("validation_failed", "Request at most 92 days at a time.");
    return userTx(deps, auth, async (client) => {
      const horizon = addDays(today(deps, auth), MAX_HORIZON_DAYS);
      await materializeInstances(client, auth.userId, query.to < horizon ? query.to : horizon);
      const params: unknown[] = [auth.userId, query.from, query.to];
      const filters: string[] = [];
      if (query.status) filters.push(`ti.status = $${params.push(query.status)}`);
      if (query.priority) filters.push(`t.priority = $${params.push(query.priority)}`);
      if (query.category) filters.push(`t.category = $${params.push(query.category)}`);
      if (query.q) filters.push(`t.title ILIKE '%' || $${params.push(query.q.replace(/[%_\\]/g, "\\$&"))} || '%'`);
      if (!query.status) filters.push("ti.status <> 'cancelled'");
      const sql = `${INSTANCE_SELECT}
        WHERE ti.user_id = $1 AND ti.scheduled_date BETWEEN $2 AND $3 AND t.archived_at IS NULL
          ${filters.map((f) => `AND ${f}`).join(" ")}
        ORDER BY ti.scheduled_date, ti.start_time NULLS LAST,
          CASE t.priority WHEN 'critical' THEN 0 WHEN 'high' THEN 1 WHEN 'medium' THEN 2 ELSE 3 END, t.title, ti.id
        LIMIT $${params.push(query.limit)} OFFSET $${params.push(query.offset)}`;
      const result = await client.query<InstanceRow>(sql, params);
      return { items: result.rows.map(toInstance), limit: query.limit, offset: query.offset };
    });
  });

  app.get("/v1/task-instances/overdue", async (request) => {
    const auth = requireAuth(request);
    return userTx(deps, auth, async (client) => {
      const result = await client.query<InstanceRow>(
        `${INSTANCE_SELECT} WHERE ti.user_id = $1 AND ti.status = 'pending' AND ti.scheduled_date < $2
           AND ti.scheduled_date >= $3 AND t.archived_at IS NULL
         ORDER BY ti.scheduled_date DESC, ti.id LIMIT 100`,
        [auth.userId, today(deps, auth), addDays(today(deps, auth), -30)],
      );
      return { items: result.rows.map(toInstance) };
    });
  });

  app.post("/v1/tasks", async (request, reply) => {
    const auth = requireAuth(request);
    const input = parse(CreateTask, request.body);
    return userTx(deps, auth, (client) =>
      idempotent(client, request, reply, auth, async () => {
        const created = await createTask(client, deps, auth, input);
        return { status: created.status, body: created.task };
      }),
    );
  });

  app.get("/v1/tasks/:id", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    return userTx(deps, auth, async (client) => {
      const task = await loadTask(client, auth.userId, id);
      const subtasks = await client.query(
        "SELECT id, title, done, position FROM task_subtasks WHERE task_id = $1 AND user_id = $2 ORDER BY position, created_at",
        [id, auth.userId],
      );
      const history = await client.query<InstanceRow>(
        `${INSTANCE_SELECT} WHERE ti.task_id = $1 AND ti.user_id = $2 ORDER BY ti.scheduled_date DESC LIMIT 60`,
        [id, auth.userId],
      );
      return { ...toTask(task), subtasks: subtasks.rows, history: history.rows.map(toInstance) };
    });
  });

  app.patch("/v1/tasks/:id", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const input = parse(UpdateTask, request.body);
    return userTx(deps, auth, async (client) => {
      const task = await loadTask(client, auth.userId, id, true);
      if (task.archived_at) throw new AppError("conflict", "This task was deleted.");
      if (task.version !== input.expectedVersion) {
        throw new AppError("conflict", "This task changed on another device. Reload it and try again.");
      }
      await assertGoalOwned(client, auth.userId, input.goalId);
      const next = {
        title: input.title ?? task.title,
        description: input.description !== undefined ? input.description : task.description,
        notes: input.notes !== undefined ? input.notes : task.notes,
        category: input.category ?? task.category,
        priority: input.priority ?? task.priority,
        estimated_minutes: input.estimatedMinutes !== undefined ? input.estimatedMinutes : task.estimated_minutes,
        start_date: input.date ?? task.start_date,
        start_time: input.startTime !== undefined ? input.startTime : hhmm(task.start_time),
        due_time: input.dueTime !== undefined ? input.dueTime : hhmm(task.due_time),
        recurrence: input.recurrence !== undefined ? input.recurrence : task.recurrence,
        reminder: input.reminderMinutesBefore !== undefined ? input.reminderMinutesBefore : task.reminder_minutes_before,
        goal_id: input.goalId !== undefined ? input.goalId : task.goal_id,
      };
      if (next.start_time && next.due_time && next.due_time < next.start_time) {
        throw new AppError("validation_failed", "The due time can't be before the start time.", [{ path: "dueTime", message: "Too early." }]);
      }
      const updated = await client.query<TaskRow>(
        `UPDATE tasks SET title = $3, description = $4, notes = $5, category = $6, priority = $7, estimated_minutes = $8,
           start_date = $9, start_time = $10, due_time = $11, recurrence = $12, reminder_minutes_before = $13, goal_id = $14,
           materialized_through = CASE WHEN $15 THEN NULL ELSE materialized_through END,
           version = version + 1, updated_at = now()
         WHERE id = $1 AND user_id = $2 RETURNING *`,
        [
          id,
          auth.userId,
          next.title,
          next.description,
          next.notes,
          next.category,
          next.priority,
          next.estimated_minutes,
          next.start_date,
          next.start_time,
          next.due_time,
          next.recurrence ? JSON.stringify(next.recurrence) : null,
          next.reminder,
          next.goal_id,
          input.recurrence !== undefined || input.date !== undefined,
        ],
      );
      const now = today(deps, auth);
      if (input.recurrence !== undefined || input.date !== undefined) {
        // Schedule changed: drop future untouched instances that no longer match, keep history.
        const pending = await client.query<{ id: string; scheduled_date: string }>(
          "SELECT id, scheduled_date FROM task_instances WHERE task_id = $1 AND status = 'pending' AND scheduled_date >= $2",
          [id, now],
        );
        const horizon = addDays(now, MAX_HORIZON_DAYS);
        const valid = new Set(occurrences(next.start_date, next.recurrence, now, horizon));
        const stale = pending.rows.filter((row) => !valid.has(row.scheduled_date)).map((row) => row.id);
        if (stale.length > 0) await client.query("DELETE FROM task_instances WHERE id = ANY($1::uuid[])", [stale]);
        if (!next.recurrence) {
          await client.query(
            `INSERT INTO task_instances (task_id, user_id, scheduled_date, start_time, due_time) VALUES ($1, $2, $3, $4, $5)
             ON CONFLICT (task_id, scheduled_date) DO NOTHING`,
            [id, auth.userId, next.start_date, next.start_time, next.due_time],
          );
        } else {
          await materializeInstances(client, auth.userId, addDays(now, 13));
        }
      }
      if (input.startTime !== undefined || input.dueTime !== undefined) {
        await client.query(
          `UPDATE task_instances SET start_time = $3, due_time = $4, updated_at = now()
            WHERE task_id = $1 AND user_id = $2 AND status = 'pending' AND scheduled_date >= $5 AND rescheduled_from IS NULL`,
          [id, auth.userId, next.start_time, next.due_time, now],
        );
      }
      return toTask(updated.rows[0]!);
    });
  });

  app.delete("/v1/tasks/:id", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    await userTx(deps, auth, async (client) => {
      const task = await loadTask(client, auth.userId, id, true);
      if (task.archived_at) return;
      await client.query("UPDATE tasks SET archived_at = now(), updated_at = now(), version = version + 1 WHERE id = $1", [id]);
      // Completed history (and points already earned) stay; unfinished instances are cancelled.
      await client.query(
        "UPDATE task_instances SET status = 'cancelled', updated_at = now() WHERE task_id = $1 AND status = 'pending'",
        [id],
      );
    });
    reply.status(204);
  });

  app.post("/v1/tasks/:id/duplicate", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    return userTx(deps, auth, async (client) => {
      const source = await loadTask(client, auth.userId, id);
      const subtasks = await client.query<{ title: string }>(
        "SELECT title FROM task_subtasks WHERE task_id = $1 ORDER BY position",
        [id],
      );
      const created = await createTask(client, deps, auth, {
        title: `${source.title} (copy)`.slice(0, 140),
        description: source.description,
        notes: source.notes,
        category: source.category,
        priority: source.priority as "medium",
        estimatedMinutes: source.estimated_minutes,
        date: source.start_date < today(deps, auth) ? today(deps, auth) : source.start_date,
        startTime: hhmm(source.start_time),
        dueTime: hhmm(source.due_time),
        recurrence: source.recurrence,
        reminderMinutesBefore: source.reminder_minutes_before,
        goalId: source.goal_id,
        subtasks: subtasks.rows,
      });
      reply.status(201);
      return created.task;
    });
  });

  app.post("/v1/task-instances/:id/reschedule", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const body = parse(z.object({ date, startTime: time.nullable().optional() }), request.body);
    return userTx(deps, auth, async (client) => {
      const current = await client.query<{ task_id: string; scheduled_date: string; status: string; rescheduled_from: string | null }>(
        "SELECT task_id, scheduled_date, status, rescheduled_from FROM task_instances WHERE id = $1 AND user_id = $2 FOR UPDATE",
        [id, auth.userId],
      );
      const row = current.rows[0];
      if (!row) throw notFound("Task");
      if (row.status !== "pending") throw new AppError("conflict", "Only unfinished tasks can be rescheduled.");
      if (body.date < today(deps, auth)) throw new AppError("validation_failed", "Choose today or a later date.");
      try {
        await client.query(
          `UPDATE task_instances SET scheduled_date = $3, start_time = coalesce($4, start_time),
             rescheduled_from = coalesce(rescheduled_from, scheduled_date), updated_at = now()
           WHERE id = $1 AND user_id = $2`,
          [id, auth.userId, body.date, body.startTime ?? null],
        );
      } catch (error) {
        if ((error as { code?: string }).code === "23505") {
          throw new AppError("conflict", "This repeating task already has an occurrence on that day.");
        }
        throw error;
      }
      return loadInstance(client, auth.userId, id);
    });
  });

  app.post("/v1/task-instances/:id/skip", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    return userTx(deps, auth, async (client) => {
      const updated = await client.query(
        "UPDATE task_instances SET status = 'skipped', updated_at = now() WHERE id = $1 AND user_id = $2 AND status = 'pending'",
        [id, auth.userId],
      );
      if (updated.rowCount === 0) {
        await loadInstance(client, auth.userId, id);
        throw new AppError("conflict", "Only unfinished tasks can be skipped.");
      }
      return loadInstance(client, auth.userId, id);
    });
  });

  /**
   * The authoritative completion workflow. Points are decided here and only
   * here; the request body cannot carry a points value.
   */
  app.post("/v1/task-instances/:id/complete", { config: { rateLimit: { max: 60, timeWindow: "1 minute" } } }, async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const body = parse(
      z.object({ clientCompletedAt: z.iso.datetime({ offset: true }).optional() }).strict(),
      request.body ?? {},
    );
    return userTx(deps, auth, (client) =>
      idempotent(client, request, reply, auth, async () => {
        const locked = await client.query<{
          id: string;
          scheduled_date: string;
          status: string;
          task_archived: boolean;
        }>(
          `SELECT ti.id, ti.scheduled_date, ti.status, (t.archived_at IS NOT NULL) AS task_archived
             FROM task_instances ti JOIN tasks t ON t.id = ti.task_id
            WHERE ti.id = $1 AND ti.user_id = $2 FOR UPDATE OF ti`,
          [id, auth.userId],
        );
        const instance = locked.rows[0];
        if (!instance) throw notFound("Task");
        if (instance.task_archived || instance.status === "cancelled") {
          throw new AppError("conflict", "This task was deleted, so it can't be completed.");
        }

        const localToday = today(deps, auth);
        const existing = await client.query<{ id: string; points_awarded: number; ineligible_reason: string | null }>(
          "SELECT id, points_awarded, ineligible_reason FROM task_completions WHERE task_instance_id = $1 AND revoked_at IS NULL",
          [id],
        );
        let points = await lockScore(client, auth.userId);
        let completion = existing.rows[0];
        let alreadyCompleted = true;
        if (!completion) {
          alreadyCompleted = false;
          const eligibility = rewardFor(
            deps.config,
            instance.scheduled_date,
            localToday,
            await rewardedToday(client, auth.userId, localToday),
          );
          const inserted = await client.query<{ id: string; points_awarded: number; ineligible_reason: string | null }>(
            `INSERT INTO task_completions (task_instance_id, user_id, client_completed_at, points_awarded, ineligible_reason)
             VALUES ($1, $2, $3, $4, $5) RETURNING id, points_awarded, ineligible_reason`,
            [id, auth.userId, body.clientCompletedAt ?? null, eligibility.points, eligibility.reason],
          );
          completion = inserted.rows[0]!;
          await client.query(
            "UPDATE task_instances SET status = 'completed', completed_at = now(), updated_at = now() WHERE id = $1",
            [id],
          );
          if (eligibility.points > 0) {
            points = await applyScoreEvent(client, auth.userId, {
              type: "task_completion",
              sourceId: completion.id,
              points: eligibility.points,
              localDate: localToday,
            });
          }
        }
        const rank = await rankOf(client, auth.userId, points);
        return {
          status: alreadyCompleted ? 200 : 201,
          body: {
            instance: await loadInstance(client, auth.userId, id),
            completion: {
              id: completion.id,
              pointsAwarded: completion.points_awarded,
              ineligibleReason: completion.ineligible_reason,
              alreadyCompleted,
            },
            score: { scope: "all_time", points, rank },
          },
        };
      }),
    );
  });

  app.post("/v1/task-instances/:id/uncomplete", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    return userTx(deps, auth, async (client) => {
      const instance = await client.query<{ status: string }>(
        "SELECT status FROM task_instances WHERE id = $1 AND user_id = $2 FOR UPDATE",
        [id, auth.userId],
      );
      if (!instance.rows[0]) throw notFound("Task");
      let points = await lockScore(client, auth.userId);
      const revoked = await client.query<{ id: string; points_awarded: number }>(
        `UPDATE task_completions SET revoked_at = now() WHERE task_instance_id = $1 AND revoked_at IS NULL
         RETURNING id, points_awarded`,
        [id],
      );
      const completion = revoked.rows[0];
      if (completion) {
        await client.query(
          "UPDATE task_instances SET status = 'pending', completed_at = NULL, updated_at = now() WHERE id = $1",
          [id],
        );
        if (completion.points_awarded > 0) {
          points = await applyScoreEvent(client, auth.userId, {
            type: "task_completion_reversal",
            sourceId: completion.id,
            points: -completion.points_awarded,
            localDate: today(deps, auth),
          });
        }
      }
      return {
        instance: await loadInstance(client, auth.userId, id),
        score: { scope: "all_time", points, rank: await rankOf(client, auth.userId, points) },
      };
    });
  });

  // Subtasks
  app.post("/v1/tasks/:id/subtasks", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const body = parse(z.object({ title: z.string().trim().min(1).max(140) }), request.body);
    return userTx(deps, auth, async (client) => {
      await loadTask(client, auth.userId, id);
      const count = await client.query<{ n: number }>("SELECT count(*) AS n FROM task_subtasks WHERE task_id = $1", [id]);
      if (count.rows[0]!.n >= 50) throw new AppError("unprocessable", "A task can have at most 50 subtasks.");
      const inserted = await client.query(
        "INSERT INTO task_subtasks (task_id, user_id, title, position) VALUES ($1, $2, $3, $4) RETURNING id, title, done, position",
        [id, auth.userId, body.title, count.rows[0]!.n],
      );
      reply.status(201);
      return inserted.rows[0];
    });
  });

  app.patch("/v1/subtasks/:id", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const body = parse(
      z.object({ title: z.string().trim().min(1).max(140).optional(), done: z.boolean().optional() }),
      request.body,
    );
    return userTx(deps, auth, async (client) => {
      const updated = await client.query(
        `UPDATE task_subtasks SET title = coalesce($3, title), done = coalesce($4, done)
          WHERE id = $1 AND user_id = $2 RETURNING id, title, done, position`,
        [id, auth.userId, body.title ?? null, body.done ?? null],
      );
      if (!updated.rows[0]) throw notFound("Subtask");
      return updated.rows[0];
    });
  });

  app.delete("/v1/subtasks/:id", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    await userTx(deps, auth, async (client) => {
      const deleted = await client.query("DELETE FROM task_subtasks WHERE id = $1 AND user_id = $2", [id, auth.userId]);
      if (deleted.rowCount === 0) throw notFound("Subtask");
    });
    reply.status(204);
  });
}
