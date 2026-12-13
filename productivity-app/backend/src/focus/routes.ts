import type { FastifyInstance } from "fastify";
import { z } from "zod";
import type { Client } from "../db/pool.ts";
import { type AppDeps, idParam, parse, requireAuth, today, userTx } from "../http/context.ts";
import { AppError, notFound } from "../http/errors.ts";
import { DATE_PATTERN, addDays, dateRange, daysBetween, isValidDate } from "../lib/time.ts";

const date = z.string().regex(DATE_PATTERN).refine(isValidDate, "Not a real date.");
const instant = z.iso.datetime({ offset: true });
const PackageName = z.string().regex(/^[A-Za-z0-9_.]{1,255}$/);

export const FOCUS_MODES = ["standard", "deep", "task_lock", "strict", "attention"] as const;
const EVENT_TYPES = [
  "started",
  "blocked_app",
  "permission_lost",
  "restored_after_restart",
  "enforcement_failed",
  "completed",
  "ended_early",
] as const;

const Event = z.object({
  type: z.enum(EVENT_TYPES),
  occurredAt: instant,
  // Only the package name of a blocked app is recorded; never window content.
  packageName: PackageName.optional(),
});

const StartSession = z.object({
  clientSessionId: z.uuid(),
  mode: z.enum(FOCUS_MODES),
  enforcement: z.enum(["none", "usage_access", "accessibility", "managed_device"]).default("none"),
  plannedSeconds: z.number().int().min(60).max(43_200),
  startedAt: instant,
  taskInstanceId: z.uuid().nullable().optional(),
  blockedPackages: z.array(PackageName).max(200).default([]),
});

const FinishSession = z.object({
  status: z.enum(["completed", "ended_early", "enforcement_failed"]),
  endedAt: instant,
  blockedAttempts: z.number().int().min(0).max(100_000).default(0),
  reflection: z.number().int().min(1).max(5).nullable().optional(),
  events: z.array(Event).max(500).default([]),
});

interface SessionRow {
  id: string;
  client_session_id: string;
  mode: string;
  enforcement: string;
  planned_seconds: number;
  actual_seconds: number | null;
  started_at: Date;
  ended_at: Date | null;
  status: string;
  task_instance_id: string | null;
  blocked_attempts: number;
  reflection: number | null;
}

function toSession(row: SessionRow, packages: string[] = []) {
  return {
    id: row.id,
    clientSessionId: row.client_session_id,
    mode: row.mode,
    enforcement: row.enforcement,
    plannedSeconds: row.planned_seconds,
    actualSeconds: row.actual_seconds,
    startedAt: row.started_at,
    endedAt: row.ended_at,
    status: row.status,
    taskInstanceId: row.task_instance_id,
    blockedAttempts: row.blocked_attempts,
    reflection: row.reflection,
    blockedPackages: packages,
  };
}

/**
 * The focused time the server accepts: never more than planned, never more
 * than the wall-clock span the client reports, and never more than the time
 * the server itself has seen pass since the session started (plus a small
 * allowance for clock skew). The client cannot inflate focus minutes.
 */
export function acceptedSeconds(planned: number, startedAt: Date, endedAt: Date, serverNow: Date): number {
  const SKEW_MS = 120_000;
  const reported = Math.floor((endedAt.getTime() - startedAt.getTime()) / 1000);
  const observed = Math.floor((serverNow.getTime() - startedAt.getTime() + SKEW_MS) / 1000);
  return Math.max(0, Math.min(planned, reported, observed));
}

async function insertEvents(client: Client, userId: string, sessionId: string, events: z.infer<typeof Event>[]) {
  if (events.length === 0) return;
  await client.query(
    `INSERT INTO focus_session_events (session_id, user_id, type, occurred_at, detail)
     SELECT $1, $2, e.type, e.occurred_at, e.detail
       FROM unnest($3::text[], $4::timestamptz[], $5::jsonb[]) AS e(type, occurred_at, detail)`,
    [
      sessionId,
      userId,
      events.map((e) => e.type),
      events.map((e) => e.occurredAt),
      events.map((e) => JSON.stringify(e.packageName ? { packageName: e.packageName } : {})),
    ],
  );
}

export function focusRoutes(app: FastifyInstance, deps: AppDeps) {
  /** Idempotent on clientSessionId so the offline queue can retry safely. */
  app.post("/v1/focus-sessions", async (request, reply) => {
    const auth = requireAuth(request);
    const input = parse(StartSession, request.body);
    const startedAt = new Date(input.startedAt);
    const now = deps.now();
    if (startedAt.getTime() > now.getTime() + 5 * 60_000) throw new AppError("validation_failed", "The start time is in the future.");
    if (now.getTime() - startedAt.getTime() > 7 * 86_400_000) {
      throw new AppError("validation_failed", "Sessions older than a week can't be synced.");
    }
    return userTx(deps, auth, async (client) => {
      const existing = await client.query<SessionRow>(
        "SELECT * FROM focus_sessions WHERE user_id = $1 AND client_session_id = $2",
        [auth.userId, input.clientSessionId],
      );
      if (existing.rows[0]) return toSession(existing.rows[0], input.blockedPackages);
      if (input.taskInstanceId) {
        const owned = await client.query("SELECT 1 FROM task_instances WHERE id = $1 AND user_id = $2", [input.taskInstanceId, auth.userId]);
        if (owned.rowCount === 0) throw new AppError("validation_failed", "That task doesn't exist.");
      }
      if (input.mode === "task_lock" && !input.taskInstanceId) {
        throw new AppError("validation_failed", "Task Lock needs a task.");
      }
      const inserted = await client.query<SessionRow>(
        `INSERT INTO focus_sessions (user_id, client_session_id, mode, enforcement, planned_seconds, started_at, task_instance_id)
         VALUES ($1, $2, $3, $4, $5, $6, $7) RETURNING *`,
        [auth.userId, input.clientSessionId, input.mode, input.enforcement, input.plannedSeconds, startedAt, input.taskInstanceId ?? null],
      );
      const session = inserted.rows[0]!;
      const packages = [...new Set(input.blockedPackages)];
      if (packages.length > 0) {
        await client.query(
          "INSERT INTO focus_session_apps (session_id, user_id, package_name) SELECT $1, $2, unnest($3::text[])",
          [session.id, auth.userId, packages],
        );
      }
      await insertEvents(client, auth.userId, session.id, [{ type: "started", occurredAt: input.startedAt }]);
      reply.status(201);
      return toSession(session, packages);
    });
  });

  app.post("/v1/focus-sessions/:id/finish", async (request) => {
    const auth = requireAuth(request);
    const clientSessionId = idParam(request);
    const input = parse(FinishSession, request.body);
    return userTx(deps, auth, async (client) => {
      const current = await client.query<SessionRow>(
        "SELECT * FROM focus_sessions WHERE user_id = $1 AND client_session_id = $2 FOR UPDATE",
        [auth.userId, clientSessionId],
      );
      const row = current.rows[0];
      if (!row) throw notFound("Focus session");
      if (row.status !== "active") return toSession(row); // already finished: a retried request is a no-op
      const endedAt = new Date(input.endedAt);
      if (endedAt < row.started_at) throw new AppError("validation_failed", "The end time is before the start time.");
      const actual = acceptedSeconds(row.planned_seconds, row.started_at, endedAt, deps.now());
      // "Completed" is only accepted when the planned time actually elapsed.
      const status = input.status === "completed" && actual < row.planned_seconds - 5 ? "ended_early" : input.status;
      const updated = await client.query<SessionRow>(
        `UPDATE focus_sessions SET status = $3, ended_at = $4, actual_seconds = $5, blocked_attempts = $6, reflection = $7
          WHERE id = $1 AND user_id = $2 RETURNING *`,
        [row.id, auth.userId, status, endedAt, actual, input.blockedAttempts, input.reflection ?? null],
      );
      await insertEvents(client, auth.userId, row.id, input.events.filter((e) => e.type !== "started"));
      return toSession(updated.rows[0]!);
    });
  });

  app.patch("/v1/focus-sessions/:id/reflection", async (request) => {
    const auth = requireAuth(request);
    const clientSessionId = idParam(request);
    const body = parse(z.object({ reflection: z.number().int().min(1).max(5) }), request.body);
    return userTx(deps, auth, async (client) => {
      const updated = await client.query<SessionRow>(
        "UPDATE focus_sessions SET reflection = $3 WHERE user_id = $1 AND client_session_id = $2 RETURNING *",
        [auth.userId, clientSessionId, body.reflection],
      );
      if (!updated.rows[0]) throw notFound("Focus session");
      return toSession(updated.rows[0]);
    });
  });

  app.get("/v1/focus-sessions", async (request) => {
    const auth = requireAuth(request);
    const query = parse(
      z.object({ limit: z.coerce.number().int().min(1).max(100).default(30), before: instant.optional() }),
      request.query,
    );
    return userTx(deps, auth, async (client) => {
      const rows = await client.query<SessionRow>(
        `SELECT * FROM focus_sessions WHERE user_id = $1 AND ($2::timestamptz IS NULL OR started_at < $2)
          ORDER BY started_at DESC LIMIT $3`,
        [auth.userId, query.before ?? null, query.limit],
      );
      return { sessions: rows.rows.map((r) => toSession(r)) };
    });
  });

  app.get("/v1/focus/stats", async (request) => {
    const auth = requireAuth(request);
    const query = parse(z.object({ from: date.optional(), to: date.optional() }), request.query);
    const todayDate = today(deps, auth);
    const to = query.to ?? todayDate;
    const from = query.from ?? addDays(to, -6);
    if (to < from || daysBetween(from, to) > 366) throw new AppError("validation_failed", "Choose a range of at most one year.");
    return userTx(deps, auth, (client) => focusSummary(client, auth.userId, auth.timeZone, from, to));
  });
}

/** Focus totals for [from, to] in the user's local dates. Shared with reports and challenges. */
export async function focusSummary(client: Client, userId: string, timeZone: string, from: string, to: string) {
  const rows = await client.query<{
    local_date: string;
    mode: string;
    status: string;
    actual_seconds: number | null;
    planned_seconds: number;
    blocked_attempts: number;
    hour: number;
  }>(
    `SELECT (started_at AT TIME ZONE $2)::date AS local_date, mode, status, actual_seconds, planned_seconds, blocked_attempts,
            extract(hour FROM started_at AT TIME ZONE $2)::int AS hour
       FROM focus_sessions
      WHERE user_id = $1 AND status <> 'active'
        AND started_at >= ($3::date::timestamp AT TIME ZONE $2) AND started_at < (($4::date + 1)::timestamp AT TIME ZONE $2)`,
    [userId, timeZone, from, to],
  );
  const perDay = new Map<string, number>();
  const byMode: Record<string, { sessions: number; minutes: number }> = {};
  const byHourBand: Record<string, number> = { morning: 0, afternoon: 0, evening: 0, night: 0 };
  let seconds = 0;
  let completed = 0;
  let endedEarly = 0;
  let enforcementFailed = 0;
  let blockedAttempts = 0;
  for (const row of rows.rows) {
    const s = row.actual_seconds ?? 0;
    seconds += s;
    perDay.set(row.local_date, (perDay.get(row.local_date) ?? 0) + s);
    const mode = (byMode[row.mode] ??= { sessions: 0, minutes: 0 });
    mode.sessions++;
    mode.minutes += s / 60;
    const band = row.hour < 5 ? "night" : row.hour < 12 ? "morning" : row.hour < 17 ? "afternoon" : row.hour < 21 ? "evening" : "night";
    byHourBand[band] = (byHourBand[band] ?? 0) + s / 60;
    if (row.status === "completed") completed++;
    else if (row.status === "ended_early") endedEarly++;
    else enforcementFailed++;
    blockedAttempts += row.blocked_attempts;
  }
  const sessions = rows.rows.length;
  return {
    from,
    to,
    sessions,
    completed,
    endedEarly,
    enforcementFailed,
    completionRate: sessions === 0 ? null : completed / sessions,
    focusMinutes: Math.round(seconds / 60),
    blockedAttempts,
    byMode: Object.fromEntries(Object.entries(byMode).map(([k, v]) => [k, { sessions: v.sessions, minutes: Math.round(v.minutes) }])),
    minutesByTimeOfDay: Object.fromEntries(Object.entries(byHourBand).map(([k, v]) => [k, Math.round(v)])),
    perDay: (to < from ? [] : dateRange(from, to)).map((d) => ({ date: d, minutes: Math.round((perDay.get(d) ?? 0) / 60) })),
  };
}

