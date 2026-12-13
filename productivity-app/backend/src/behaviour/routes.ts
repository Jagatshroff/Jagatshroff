import type { FastifyInstance } from "fastify";
import { z } from "zod";
import type { Client } from "../db/pool.ts";
import { type AppDeps, type AuthContext, idParam, parse, requireAuth, today, userTx } from "../http/context.ts";
import { AppError, notFound } from "../http/errors.ts";
import { DATE_PATTERN, addDays, daysBetween, isValidDate, localDate } from "../lib/time.ts";
import { type BehaviourLog, type Tool, behaviourInsights } from "./insights.ts";

/*
 * Break the Cycle. Everything here is private to the user: it is never joined
 * into leaderboards, challenges, analytics or AI prompts. Free text (labels,
 * notes) is encrypted before it reaches the database and is never logged.
 */

const date = z.string().regex(DATE_PATTERN).refine(isValidDate, "Not a real date.");
const TRIGGER_KINDS = ["boredom", "stress", "loneliness", "procrastination", "late_night", "specific_app", "situation", "other"] as const;
const TOOLS = ["delay_timer", "breathing", "alternative_activity", "goal_reminder", "reflection", "progress_review"] as const;

const Trigger = z.object({ kind: z.enum(TRIGGER_KINDS), label: z.string().trim().min(1).max(60).nullable().optional() });

const CreateGoal = z.object({
  label: z.string().trim().min(1, "Describe the habit in your own words.").max(80),
  approach: z.enum(["reduce", "stop"]),
  dailyLimit: z.number().int().min(0).max(100).nullable().optional(),
  startedOn: date.optional(),
  triggers: z.array(Trigger).max(15).default([]),
});

const CreateLog = z.object({
  id: z.uuid().optional(),
  kind: z.enum(["urge", "resisted", "lapse"]),
  occurredAt: z.iso.datetime({ offset: true }),
  intensity: z.number().int().min(1).max(5).nullable().optional(),
  triggerIds: z.array(z.uuid()).max(15).default([]),
  toolUsed: z.enum(TOOLS).nullable().optional(),
  note: z.string().trim().max(500).nullable().optional(),
});

interface GoalRow {
  id: string;
  label_ciphertext: Buffer;
  approach: "reduce" | "stop";
  daily_limit: number | null;
  started_on: string;
  status: string;
  created_at: Date;
}

interface TriggerRow {
  id: string;
  behaviour_goal_id: string;
  kind: string;
  label_ciphertext: Buffer | null;
}

interface LogRow {
  id: string;
  behaviour_goal_id: string;
  occurred_at: Date;
  local_date: string;
  kind: "urge" | "resisted" | "lapse";
  intensity: number | null;
  trigger_ids: string[];
  tool_used: Tool | null;
  note_ciphertext: Buffer | null;
}

export function behaviourRoutes(app: FastifyInstance, deps: AppDeps) {
  const open = (auth: AuthContext, value: Buffer | null) => (value ? deps.cipher.decrypt(value, auth.userId) : null);
  const seal = (auth: AuthContext, value: string | null | undefined) => (value ? deps.cipher.encrypt(value, auth.userId) : null);

  const toTrigger = (auth: AuthContext, row: TriggerRow) => ({ id: row.id, kind: row.kind, label: open(auth, row.label_ciphertext) });
  const toGoal = (auth: AuthContext, row: GoalRow, triggers: TriggerRow[]) => ({
    id: row.id,
    label: open(auth, row.label_ciphertext),
    approach: row.approach,
    dailyLimit: row.daily_limit,
    startedOn: row.started_on,
    status: row.status,
    triggers: triggers.filter((t) => t.behaviour_goal_id === row.id).map((t) => toTrigger(auth, t)),
  });
  const toLog = (auth: AuthContext, row: LogRow) => ({
    id: row.id,
    goalId: row.behaviour_goal_id,
    occurredAt: row.occurred_at,
    localDate: row.local_date,
    kind: row.kind,
    intensity: row.intensity,
    triggerIds: row.trigger_ids,
    toolUsed: row.tool_used,
    note: open(auth, row.note_ciphertext),
  });

  async function loadGoal(client: Client, auth: AuthContext, id: string) {
    const result = await client.query<GoalRow>("SELECT * FROM behaviour_goals WHERE id = $1 AND user_id = $2", [id, auth.userId]);
    if (!result.rows[0]) throw notFound("Item");
    return result.rows[0];
  }

  async function triggersOf(client: Client, auth: AuthContext, goalIds: string[]) {
    const result = await client.query<TriggerRow>(
      "SELECT id, behaviour_goal_id, kind, label_ciphertext FROM behaviour_triggers WHERE user_id = $1 AND behaviour_goal_id = ANY($2::uuid[]) ORDER BY created_at",
      [auth.userId, goalIds],
    );
    return result.rows;
  }

  app.get("/v1/behaviour/goals", async (request) => {
    const auth = requireAuth(request);
    return userTx(deps, auth, async (client) => {
      const goals = await client.query<GoalRow>(
        "SELECT * FROM behaviour_goals WHERE user_id = $1 AND status <> 'archived' ORDER BY created_at",
        [auth.userId],
      );
      const triggers = await triggersOf(client, auth, goals.rows.map((g) => g.id));
      const todayDate = today(deps, auth);
      const counts = await client.query<{ behaviour_goal_id: string; kind: string; n: number }>(
        `SELECT behaviour_goal_id, kind, count(*)::int AS n FROM behaviour_logs
          WHERE user_id = $1 AND local_date = $2 GROUP BY behaviour_goal_id, kind`,
        [auth.userId, todayDate],
      );
      return {
        goals: goals.rows.map((g) => ({
          ...toGoal(auth, g, triggers),
          today: Object.fromEntries(counts.rows.filter((c) => c.behaviour_goal_id === g.id).map((c) => [c.kind, c.n])),
        })),
      };
    });
  });

  app.post("/v1/behaviour/goals", async (request, reply) => {
    const auth = requireAuth(request);
    const input = parse(CreateGoal, request.body);
    return userTx(deps, auth, async (client) => {
      const count = await client.query<{ n: number }>(
        "SELECT count(*)::int AS n FROM behaviour_goals WHERE user_id = $1 AND status <> 'archived'",
        [auth.userId],
      );
      if ((count.rows[0]?.n ?? 0) >= 10) throw new AppError("unprocessable", "You can track up to 10 at a time.");
      const inserted = await client.query<GoalRow>(
        `INSERT INTO behaviour_goals (user_id, label_ciphertext, approach, daily_limit, started_on)
         VALUES ($1, $2, $3, $4, $5) RETURNING *`,
        [auth.userId, seal(auth, input.label), input.approach, input.approach === "reduce" ? (input.dailyLimit ?? null) : null, input.startedOn ?? today(deps, auth)],
      );
      const goal = inserted.rows[0]!;
      for (const trigger of input.triggers) {
        await client.query(
          "INSERT INTO behaviour_triggers (user_id, behaviour_goal_id, kind, label_ciphertext) VALUES ($1, $2, $3, $4)",
          [auth.userId, goal.id, trigger.kind, seal(auth, trigger.label)],
        );
      }
      reply.status(201);
      return toGoal(auth, goal, await triggersOf(client, auth, [goal.id]));
    });
  });

  app.patch("/v1/behaviour/goals/:id", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const patch = parse(
      z.object({
        label: z.string().trim().min(1).max(80).optional(),
        approach: z.enum(["reduce", "stop"]).optional(),
        dailyLimit: z.number().int().min(0).max(100).nullable().optional(),
        status: z.enum(["active", "paused", "archived"]).optional(),
      }),
      request.body,
    );
    return userTx(deps, auth, async (client) => {
      const row = await loadGoal(client, auth, id);
      const approach = patch.approach ?? row.approach;
      const updated = await client.query<GoalRow>(
        `UPDATE behaviour_goals SET label_ciphertext = $3, approach = $4, daily_limit = $5, status = $6, updated_at = now()
          WHERE id = $1 AND user_id = $2 RETURNING *`,
        [
          id,
          auth.userId,
          patch.label ? seal(auth, patch.label) : row.label_ciphertext,
          approach,
          approach === "stop" ? null : patch.dailyLimit !== undefined ? patch.dailyLimit : row.daily_limit,
          patch.status ?? row.status,
        ],
      );
      return toGoal(auth, updated.rows[0]!, await triggersOf(client, auth, [id]));
    });
  });

  /** Permanently deletes the item with all its triggers and logs. */
  app.delete("/v1/behaviour/goals/:id", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    await userTx(deps, auth, async (client) => {
      const deleted = await client.query("DELETE FROM behaviour_goals WHERE id = $1 AND user_id = $2", [id, auth.userId]);
      if (deleted.rowCount === 0) throw notFound("Item");
    });
    reply.status(204);
  });

  /** Deletes every Break the Cycle record for this user. */
  app.delete("/v1/behaviour", async (request, reply) => {
    const auth = requireAuth(request);
    await userTx(deps, auth, (client) => client.query("DELETE FROM behaviour_goals WHERE user_id = $1", [auth.userId]));
    reply.status(204);
  });

  app.post("/v1/behaviour/goals/:id/triggers", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const input = parse(Trigger, request.body);
    return userTx(deps, auth, async (client) => {
      await loadGoal(client, auth, id);
      const inserted = await client.query<TriggerRow>(
        `INSERT INTO behaviour_triggers (user_id, behaviour_goal_id, kind, label_ciphertext) VALUES ($1, $2, $3, $4)
         RETURNING id, behaviour_goal_id, kind, label_ciphertext`,
        [auth.userId, id, input.kind, seal(auth, input.label)],
      );
      reply.status(201);
      return toTrigger(auth, inserted.rows[0]!);
    });
  });

  app.delete("/v1/behaviour/triggers/:id", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    await userTx(deps, auth, async (client) => {
      const deleted = await client.query("DELETE FROM behaviour_triggers WHERE id = $1 AND user_id = $2", [id, auth.userId]);
      if (deleted.rowCount === 0) throw notFound("Trigger");
    });
    reply.status(204);
  });

  app.post("/v1/behaviour/goals/:id/logs", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const input = parse(CreateLog, request.body);
    const occurredAt = new Date(input.occurredAt);
    if (occurredAt.getTime() > deps.now().getTime() + 5 * 60_000) {
      throw new AppError("validation_failed", "That time is in the future.");
    }
    return userTx(deps, auth, async (client) => {
      const goal = await loadGoal(client, auth, id);
      if (input.id) {
        const existing = await client.query<LogRow>("SELECT * FROM behaviour_logs WHERE id = $1 AND user_id = $2", [input.id, auth.userId]);
        if (existing.rows[0]) return toLog(auth, existing.rows[0]);
      }
      if (input.triggerIds.length > 0) {
        const owned = await client.query<{ n: number }>(
          "SELECT count(*)::int AS n FROM behaviour_triggers WHERE user_id = $1 AND behaviour_goal_id = $2 AND id = ANY($3::uuid[])",
          [auth.userId, goal.id, input.triggerIds],
        );
        if (owned.rows[0]?.n !== new Set(input.triggerIds).size) throw new AppError("validation_failed", "Unknown trigger.");
      }
      const inserted = await client.query<LogRow>(
        `INSERT INTO behaviour_logs (id, user_id, behaviour_goal_id, occurred_at, local_date, kind, intensity, trigger_ids, tool_used, note_ciphertext)
         VALUES (coalesce($1, gen_random_uuid()), $2, $3, $4, $5, $6, $7, $8, $9, $10) RETURNING *`,
        [
          input.id ?? null,
          auth.userId,
          goal.id,
          occurredAt,
          localDate(occurredAt, auth.timeZone),
          input.kind,
          input.intensity ?? null,
          [...new Set(input.triggerIds)],
          input.toolUsed ?? null,
          seal(auth, input.note),
        ],
      );
      reply.status(201);
      return toLog(auth, inserted.rows[0]!);
    });
  });

  app.get("/v1/behaviour/goals/:id/logs", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const query = parse(z.object({ from: date.optional(), to: date.optional() }), request.query);
    return userTx(deps, auth, async (client) => {
      await loadGoal(client, auth, id);
      const to = query.to ?? today(deps, auth);
      const from = query.from ?? addDays(to, -29);
      if (to < from || daysBetween(from, to) > 366) throw new AppError("validation_failed", "Choose a range of at most one year.");
      const logs = await client.query<LogRow>(
        `SELECT * FROM behaviour_logs WHERE user_id = $1 AND behaviour_goal_id = $2 AND local_date BETWEEN $3 AND $4
          ORDER BY occurred_at DESC LIMIT 500`,
        [auth.userId, id, from, to],
      );
      return { from, to, logs: logs.rows.map((l) => toLog(auth, l)) };
    });
  });

  app.delete("/v1/behaviour/logs/:id", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    await userTx(deps, auth, async (client) => {
      const deleted = await client.query("DELETE FROM behaviour_logs WHERE id = $1 AND user_id = $2", [id, auth.userId]);
      if (deleted.rowCount === 0) throw notFound("Log");
    });
    reply.status(204);
  });

  app.get("/v1/behaviour/goals/:id/insights", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const query = parse(z.object({ days: z.coerce.number().int().min(7).max(365).default(30) }), request.query);
    return userTx(deps, auth, async (client) => {
      const goal = await loadGoal(client, auth, id);
      const todayDate = today(deps, auth);
      const from = addDays(todayDate, -(query.days - 1));
      const triggers = await triggersOf(client, auth, [id]);
      const kindById = new Map(triggers.map((t) => [t.id, t.kind]));
      // All lapses (for streak maths) plus everything in the window.
      const logs = await client.query<LogRow & { local_hour: number }>(
        `SELECT *, extract(hour FROM occurred_at AT TIME ZONE $3)::int AS local_hour FROM behaviour_logs
          WHERE user_id = $1 AND behaviour_goal_id = $2 AND (local_date >= $4 OR kind = 'lapse')`,
        [auth.userId, id, auth.timeZone, from],
      );
      const mapped: BehaviourLog[] = logs.rows.map((l) => ({
        occurredAt: l.occurred_at,
        localDate: l.local_date,
        localHour: l.local_hour,
        kind: l.kind,
        triggerKinds: l.trigger_ids.map((t) => kindById.get(t)).filter((k): k is string => Boolean(k)),
        toolUsed: l.tool_used,
      }));
      return behaviourInsights(mapped, from, todayDate, goal.started_on, todayDate);
    });
  });
}
