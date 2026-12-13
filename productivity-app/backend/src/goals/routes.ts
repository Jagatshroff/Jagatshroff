import type { FastifyInstance } from "fastify";
import { z } from "zod";
import type { Client } from "../db/pool.ts";
import { type AppDeps, idParam, idempotent, parse, requireAuth, today, userTx } from "../http/context.ts";
import { AppError, notFound } from "../http/errors.ts";
import { DATE_PATTERN, isValidDate } from "../lib/time.ts";

const date = z.string().regex(DATE_PATTERN).refine(isValidDate, "Not a real date.");

export const GOAL_CATEGORIES = [
  "academic",
  "fitness",
  "personal_development",
  "career",
  "financial",
  "creative",
  "reading",
  "skill",
  "other",
] as const;

const GoalFields = z.object({
  name: z.string().trim().min(1, "Name the goal.").max(100),
  description: z.string().trim().max(1000).nullable().optional(),
  category: z.enum(GOAL_CATEGORIES),
  measurement: z.enum(["milestones", "numeric", "percent"]),
  targetValue: z.number().positive().max(1e9).nullable().optional(),
  unit: z.string().trim().max(20).nullable().optional(),
  deadline: date.nullable().optional(),
  priority: z.enum(["low", "medium", "high", "critical"]).default("medium"),
});

const CreateGoal = GoalFields.extend({
  id: z.uuid().optional(),
  milestones: z.array(z.object({ title: z.string().trim().min(1).max(100), targetDate: date.nullable().optional() })).max(20).optional(),
});

interface GoalRow {
  id: string;
  name: string;
  description: string | null;
  category: string;
  measurement: "milestones" | "numeric" | "percent";
  target_value: number | null;
  current_value: number;
  unit: string | null;
  deadline: string | null;
  priority: string;
  status: string;
  completed_at: Date | null;
  created_at: Date;
}

interface MilestoneRow {
  id: string;
  goal_id: string;
  title: string;
  target_date: string | null;
  position: number;
  completed_at: Date | null;
}

/** Progress in [0, 1], computed the same way for the list, detail and reports. */
export function goalProgress(goal: Pick<GoalRow, "measurement" | "target_value" | "current_value">, milestones: { completed_at: Date | null }[]) {
  if (goal.measurement === "milestones") {
    if (milestones.length === 0) return null;
    return milestones.filter((m) => m.completed_at).length / milestones.length;
  }
  if (!goal.target_value) return null;
  return Math.min(1, goal.current_value / goal.target_value);
}

function toGoal(row: GoalRow, milestones: MilestoneRow[], todayDate: string) {
  const progress = goalProgress(row, milestones);
  return {
    id: row.id,
    name: row.name,
    description: row.description,
    category: row.category,
    measurement: row.measurement,
    targetValue: row.target_value,
    currentValue: row.current_value,
    unit: row.unit,
    deadline: row.deadline,
    priority: row.priority,
    status: row.status,
    completedAt: row.completed_at,
    progress,
    overdue: row.status === "active" && row.deadline !== null && row.deadline < todayDate,
    milestones: milestones.map((m) => ({
      id: m.id,
      title: m.title,
      targetDate: m.target_date,
      position: m.position,
      completedAt: m.completed_at,
    })),
  };
}

async function loadGoal(client: Client, userId: string, id: string, lock = false) {
  const result = await client.query<GoalRow>(`SELECT * FROM goals WHERE id = $1 AND user_id = $2 ${lock ? "FOR UPDATE" : ""}`, [id, userId]);
  if (!result.rows[0]) throw notFound("Goal");
  return result.rows[0];
}

async function milestonesOf(client: Client, userId: string, goalIds: string[]) {
  const result = await client.query<MilestoneRow>(
    "SELECT * FROM goal_milestones WHERE user_id = $1 AND goal_id = ANY($2::uuid[]) ORDER BY position, created_at",
    [userId, goalIds],
  );
  return result.rows;
}

function checkMeasurement(measurement: GoalRow["measurement"], targetValue: number | null | undefined) {
  if (measurement !== "milestones" && !targetValue) {
    throw new AppError("validation_failed", "Set a target for a numeric or percent goal.", [{ path: "targetValue", message: "Required." }]);
  }
  if (measurement === "percent" && targetValue && targetValue > 100) {
    throw new AppError("validation_failed", "A percent target can't exceed 100.");
  }
}

export function goalRoutes(app: FastifyInstance, deps: AppDeps) {
  app.get("/v1/goals", async (request) => {
    const auth = requireAuth(request);
    const query = parse(z.object({ status: z.enum(["active", "paused", "completed", "archived"]).optional() }), request.query);
    return userTx(deps, auth, async (client) => {
      const goals = await client.query<GoalRow>(
        `SELECT * FROM goals WHERE user_id = $1 AND ($2::text IS NULL AND status <> 'archived' OR status = $2)
          ORDER BY CASE priority WHEN 'critical' THEN 0 WHEN 'high' THEN 1 WHEN 'medium' THEN 2 ELSE 3 END, deadline NULLS LAST, created_at`,
        [auth.userId, query.status ?? null],
      );
      const milestones = await milestonesOf(client, auth.userId, goals.rows.map((g) => g.id));
      const todayDate = today(deps, auth);
      return {
        goals: goals.rows.map((g) => toGoal(g, milestones.filter((m) => m.goal_id === g.id), todayDate)),
      };
    });
  });

  app.post("/v1/goals", async (request, reply) => {
    const auth = requireAuth(request);
    const input = parse(CreateGoal, request.body);
    checkMeasurement(input.measurement, input.targetValue);
    return userTx(deps, auth, (client) =>
      idempotent(client, request, reply, auth, async () => {
        if (input.id) {
          const existing = await client.query<GoalRow>("SELECT * FROM goals WHERE id = $1 AND user_id = $2", [input.id, auth.userId]);
          if (existing.rows[0]) {
            const ms = await milestonesOf(client, auth.userId, [input.id]);
            return { status: 200, body: toGoal(existing.rows[0], ms, today(deps, auth)) };
          }
        }
        const inserted = await client.query<GoalRow>(
          `INSERT INTO goals (id, user_id, name, description, category, measurement, target_value, unit, deadline, priority)
           VALUES (coalesce($1, gen_random_uuid()), $2, $3, $4, $5, $6, $7, $8, $9, $10) RETURNING *`,
          [
            input.id ?? null,
            auth.userId,
            input.name,
            input.description ?? null,
            input.category,
            input.measurement,
            input.measurement === "milestones" ? null : input.targetValue,
            input.unit ?? null,
            input.deadline ?? null,
            input.priority,
          ],
        );
        const goal = inserted.rows[0]!;
        for (const [position, m] of (input.milestones ?? []).entries()) {
          await client.query(
            "INSERT INTO goal_milestones (goal_id, user_id, title, target_date, position) VALUES ($1, $2, $3, $4, $5)",
            [goal.id, auth.userId, m.title, m.targetDate ?? null, position],
          );
        }
        const ms = await milestonesOf(client, auth.userId, [goal.id]);
        return { status: 201, body: toGoal(goal, ms, today(deps, auth)) };
      }),
    );
  });

  app.get("/v1/goals/:id", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    return userTx(deps, auth, async (client) => {
      const goal = await loadGoal(client, auth.userId, id);
      const ms = await milestonesOf(client, auth.userId, [id]);
      const progress = await client.query<{ value: number; recorded_at: Date }>(
        "SELECT value, recorded_at FROM goal_progress_entries WHERE goal_id = $1 AND user_id = $2 ORDER BY recorded_at DESC LIMIT 100",
        [id, auth.userId],
      );
      const linked = await client.query<{ tasks: number; completed: number; habits: number }>(
        `SELECT (SELECT count(*) FROM tasks WHERE goal_id = $1 AND user_id = $2 AND archived_at IS NULL)::int AS tasks,
                (SELECT count(*) FROM task_instances ti JOIN tasks t ON t.id = ti.task_id
                  WHERE t.goal_id = $1 AND ti.user_id = $2 AND ti.status = 'completed')::int AS completed,
                (SELECT count(*) FROM habits WHERE goal_id = $1 AND user_id = $2 AND status <> 'archived')::int AS habits`,
        [id, auth.userId],
      );
      return {
        ...toGoal(goal, ms, today(deps, auth)),
        history: progress.rows.map((p) => ({ value: p.value, recordedAt: p.recorded_at })),
        linked: linked.rows[0],
      };
    });
  });

  app.patch("/v1/goals/:id", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const patch = parse(
      GoalFields.partial().extend({ status: z.enum(["active", "paused", "completed", "archived"]).optional() }),
      request.body,
    );
    return userTx(deps, auth, async (client) => {
      const row = await loadGoal(client, auth.userId, id, true);
      const measurement = patch.measurement ?? row.measurement;
      const targetValue = measurement === "milestones" ? null : patch.targetValue !== undefined ? patch.targetValue : row.target_value;
      checkMeasurement(measurement, targetValue);
      const status = patch.status ?? row.status;
      const updated = await client.query<GoalRow>(
        `UPDATE goals SET name = $3, description = $4, category = $5, measurement = $6, target_value = $7, unit = $8,
                deadline = $9, priority = $10, status = $11,
                completed_at = CASE WHEN $11 = 'completed' THEN coalesce(completed_at, now()) ELSE NULL END,
                updated_at = now()
          WHERE id = $1 AND user_id = $2 RETURNING *`,
        [
          id,
          auth.userId,
          patch.name ?? row.name,
          patch.description !== undefined ? patch.description : row.description,
          patch.category ?? row.category,
          measurement,
          targetValue,
          patch.unit !== undefined ? patch.unit : row.unit,
          patch.deadline !== undefined ? patch.deadline : row.deadline,
          patch.priority ?? row.priority,
          status,
        ],
      );
      const ms = await milestonesOf(client, auth.userId, [id]);
      return toGoal(updated.rows[0]!, ms, today(deps, auth));
    });
  });

  app.delete("/v1/goals/:id", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    await userTx(deps, auth, async (client) => {
      const deleted = await client.query("DELETE FROM goals WHERE id = $1 AND user_id = $2", [id, auth.userId]);
      if (deleted.rowCount === 0) throw notFound("Goal");
    });
    reply.status(204);
  });

  app.post("/v1/goals/:id/progress", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const body = parse(z.object({ value: z.number().min(0).max(1e9) }), request.body);
    return userTx(deps, auth, async (client) => {
      const goal = await loadGoal(client, auth.userId, id, true);
      if (goal.measurement === "milestones") {
        throw new AppError("unprocessable", "This goal is tracked by milestones. Complete a milestone instead.");
      }
      if (goal.measurement === "percent" && body.value > 100) throw new AppError("validation_failed", "Percent can't exceed 100.");
      await client.query("INSERT INTO goal_progress_entries (goal_id, user_id, value) VALUES ($1, $2, $3)", [id, auth.userId, body.value]);
      const updated = await client.query<GoalRow>(
        "UPDATE goals SET current_value = $3, updated_at = now() WHERE id = $1 AND user_id = $2 RETURNING *",
        [id, auth.userId, body.value],
      );
      const ms = await milestonesOf(client, auth.userId, [id]);
      reply.status(201);
      return toGoal(updated.rows[0]!, ms, today(deps, auth));
    });
  });

  app.post("/v1/goals/:id/milestones", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const body = parse(z.object({ title: z.string().trim().min(1).max(100), targetDate: date.nullable().optional() }), request.body);
    return userTx(deps, auth, async (client) => {
      await loadGoal(client, auth.userId, id);
      const count = await client.query<{ n: number }>("SELECT count(*)::int AS n FROM goal_milestones WHERE goal_id = $1", [id]);
      if ((count.rows[0]?.n ?? 0) >= 50) throw new AppError("unprocessable", "A goal can have at most 50 milestones.");
      const inserted = await client.query<MilestoneRow>(
        `INSERT INTO goal_milestones (goal_id, user_id, title, target_date, position)
         VALUES ($1, $2, $3, $4, (SELECT coalesce(max(position) + 1, 0) FROM goal_milestones WHERE goal_id = $1)) RETURNING *`,
        [id, auth.userId, body.title, body.targetDate ?? null],
      );
      reply.status(201);
      const m = inserted.rows[0]!;
      return { id: m.id, title: m.title, targetDate: m.target_date, position: m.position, completedAt: m.completed_at };
    });
  });

  app.patch("/v1/milestones/:id", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const body = parse(
      z.object({
        title: z.string().trim().min(1).max(100).optional(),
        targetDate: date.nullable().optional(),
        completed: z.boolean().optional(),
      }),
      request.body,
    );
    return userTx(deps, auth, async (client) => {
      const updated = await client.query<MilestoneRow>(
        `UPDATE goal_milestones SET title = coalesce($3, title),
                target_date = CASE WHEN $4 THEN $5::date ELSE target_date END,
                completed_at = CASE WHEN $6::boolean IS NULL THEN completed_at WHEN $6 THEN coalesce(completed_at, now()) ELSE NULL END
          WHERE id = $1 AND user_id = $2 RETURNING *`,
        [id, auth.userId, body.title ?? null, body.targetDate !== undefined, body.targetDate ?? null, body.completed ?? null],
      );
      const m = updated.rows[0];
      if (!m) throw notFound("Milestone");
      return { id: m.id, title: m.title, targetDate: m.target_date, position: m.position, completedAt: m.completed_at };
    });
  });

  app.delete("/v1/milestones/:id", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    await userTx(deps, auth, async (client) => {
      const deleted = await client.query("DELETE FROM goal_milestones WHERE id = $1 AND user_id = $2", [id, auth.userId]);
      if (deleted.rowCount === 0) throw notFound("Milestone");
    });
    reply.status(204);
  });
}
