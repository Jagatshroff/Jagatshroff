import type { FastifyInstance } from "fastify";
import type { Client } from "../db/pool.ts";
import { type AppDeps, type AuthContext, idParam, requireAuth, today, userTx } from "../http/context.ts";
import { AppError, notFound } from "../http/errors.ts";
import { addDays, dateRange, daysBetween } from "../lib/time.ts";

export type ChallengeMetric = "focus_minutes" | "habit_days" | "routine_days" | "task_days" | "reading_minutes";

interface ChallengeRow {
  id: string;
  slug: string;
  title: string;
  description: string;
  metric: ChallengeMetric;
  daily_target: number;
  duration_days: number;
  required_days: number;
}

interface ParticipantRow {
  challenge_id: string;
  starts_on: string;
  ends_on: string;
  status: "active" | "completed" | "left";
}

/** Per-local-date values of a metric, derived from the user's own records. */
export async function dailyMetric(
  client: Client,
  userId: string,
  timeZone: string,
  metric: ChallengeMetric,
  from: string,
  to: string,
): Promise<Map<string, number>> {
  const queries: Record<ChallengeMetric, { sql: string; params: unknown[] }> = {
    focus_minutes: {
      sql: `SELECT (started_at AT TIME ZONE $4)::date AS day, sum(coalesce(actual_seconds, 0)) / 60.0 AS value
              FROM focus_sessions WHERE user_id = $1 AND status <> 'active'
               AND started_at >= ($2::date::timestamp AT TIME ZONE $4) AND started_at < (($3::date + 1)::timestamp AT TIME ZONE $4)
             GROUP BY 1`,
      params: [userId, from, to, timeZone],
    },
    habit_days: {
      sql: `SELECT local_date AS day, count(*) AS value FROM habit_logs
             WHERE user_id = $1 AND status = 'done' AND local_date BETWEEN $2 AND $3 GROUP BY 1`,
      params: [userId, from, to],
    },
    routine_days: {
      sql: `SELECT local_date AS day, count(*) AS value FROM routine_activity_logs
             WHERE user_id = $1 AND status = 'completed' AND local_date BETWEEN $2 AND $3 GROUP BY 1`,
      params: [userId, from, to],
    },
    task_days: {
      sql: `SELECT scheduled_date AS day, count(*) AS value FROM task_instances
             WHERE user_id = $1 AND status = 'completed' AND scheduled_date BETWEEN $2 AND $3 GROUP BY 1`,
      params: [userId, from, to],
    },
    reading_minutes: {
      sql: `SELECT day, sum(value) AS value FROM (
              SELECT l.local_date AS day, l.value FROM habit_logs l JOIN habits h ON h.id = l.habit_id
               WHERE l.user_id = $1 AND h.measurement = 'duration' AND lower(h.category) = 'reading'
                 AND l.status <> 'skipped' AND l.local_date BETWEEN $2 AND $3
              UNION ALL
              SELECT (f.started_at AT TIME ZONE $4)::date, coalesce(f.actual_seconds, 0) / 60.0
                FROM focus_sessions f JOIN task_instances ti ON ti.id = f.task_instance_id JOIN tasks t ON t.id = ti.task_id
               WHERE f.user_id = $1 AND f.status <> 'active' AND lower(t.category) = 'reading'
                 AND f.started_at >= ($2::date::timestamp AT TIME ZONE $4) AND f.started_at < (($3::date + 1)::timestamp AT TIME ZONE $4)
            ) x GROUP BY day`,
      params: [userId, from, to, timeZone],
    },
  };
  const { sql, params } = queries[metric];
  const result = await client.query<{ day: string; value: number | string }>(sql, params);
  return new Map(result.rows.map((r) => [r.day, Number(r.value)]));
}

export interface ChallengeProgress {
  startsOn: string;
  endsOn: string;
  qualifyingDays: number;
  requiredDays: number;
  daysLeft: number;
  state: "in_progress" | "completed" | "not_reached" | "left";
  days: { date: string; value: number; qualifies: boolean }[];
}

/** Pure progress computation over a participation window, as of `today`. */
export function challengeProgress(
  challenge: Pick<ChallengeRow, "daily_target" | "required_days">,
  participant: ParticipantRow,
  values: Map<string, number>,
  todayDate: string,
): ChallengeProgress {
  const last = participant.ends_on < todayDate ? participant.ends_on : todayDate;
  const days = (last < participant.starts_on ? [] : dateRange(participant.starts_on, last)).map((date) => {
    const value = Math.round((values.get(date) ?? 0) * 10) / 10;
    return { date, value, qualifies: value >= challenge.daily_target };
  });
  const qualifyingDays = days.filter((d) => d.qualifies).length;
  const daysLeft = Math.max(0, daysBetween(todayDate, participant.ends_on));
  let state: ChallengeProgress["state"];
  if (participant.status === "left") state = "left";
  else if (qualifyingDays >= challenge.required_days || participant.status === "completed") state = "completed";
  else if (todayDate > participant.ends_on) state = "not_reached";
  else state = "in_progress";
  return {
    startsOn: participant.starts_on,
    endsOn: participant.ends_on,
    qualifyingDays,
    requiredDays: challenge.required_days,
    daysLeft,
    state,
    days,
  };
}

function toChallenge(row: ChallengeRow) {
  return {
    id: row.id,
    slug: row.slug,
    title: row.title,
    description: row.description,
    metric: row.metric,
    dailyTarget: row.daily_target,
    durationDays: row.duration_days,
    requiredDays: row.required_days,
  };
}

async function progressFor(client: Client, deps: AppDeps, auth: AuthContext, challenge: ChallengeRow, participant: ParticipantRow) {
  const todayDate = today(deps, auth);
  const values = await dailyMetric(client, auth.userId, auth.timeZone, challenge.metric, participant.starts_on, participant.ends_on);
  const progress = challengeProgress(challenge, participant, values, todayDate);
  if (progress.state === "completed" && participant.status === "active") {
    // Record completion once; the status change makes this idempotent.
    const updated = await client.query(
      "UPDATE challenge_participants SET status = 'completed' WHERE challenge_id = $1 AND user_id = $2 AND status = 'active'",
      [challenge.id, auth.userId],
    );
    if (updated.rowCount === 1) {
      await client.query("INSERT INTO notifications (user_id, kind, title, body) VALUES ($1, 'challenge_completed', $2, $3)", [
        auth.userId,
        "Challenge complete",
        `You finished "${challenge.title}".`,
      ]);
    }
  }
  return progress;
}

export function challengeRoutes(app: FastifyInstance, deps: AppDeps) {
  app.get("/v1/challenges", async (request) => {
    const auth = requireAuth(request);
    return userTx(deps, auth, async (client) => {
      const challenges = await client.query<ChallengeRow>("SELECT * FROM challenges WHERE active ORDER BY duration_days, title");
      const participants = await client.query<ParticipantRow>(
        "SELECT challenge_id, starts_on, ends_on, status FROM challenge_participants WHERE user_id = $1",
        [auth.userId],
      );
      const byChallenge = new Map(participants.rows.map((p) => [p.challenge_id, p]));
      const out = [];
      for (const challenge of challenges.rows) {
        const participant = byChallenge.get(challenge.id);
        out.push({
          ...toChallenge(challenge),
          progress: participant ? await progressFor(client, deps, auth, challenge, participant) : null,
        });
      }
      return { challenges: out };
    });
  });

  app.post("/v1/challenges/:id/join", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    return userTx(deps, auth, async (client) => {
      const found = await client.query<ChallengeRow>("SELECT * FROM challenges WHERE id = $1 AND active", [id]);
      const challenge = found.rows[0];
      if (!challenge) throw notFound("Challenge");
      const todayDate = today(deps, auth);
      const existing = await client.query<ParticipantRow>(
        "SELECT challenge_id, starts_on, ends_on, status FROM challenge_participants WHERE challenge_id = $1 AND user_id = $2 FOR UPDATE",
        [id, auth.userId],
      );
      const current = existing.rows[0];
      if (current && current.status === "active" && current.ends_on >= todayDate) {
        throw new AppError("conflict", "You're already taking part in this challenge.");
      }
      const endsOn = addDays(todayDate, challenge.duration_days - 1);
      const saved = await client.query<ParticipantRow>(
        `INSERT INTO challenge_participants (challenge_id, user_id, starts_on, ends_on) VALUES ($1, $2, $3, $4)
         ON CONFLICT (challenge_id, user_id) DO UPDATE SET starts_on = EXCLUDED.starts_on, ends_on = EXCLUDED.ends_on,
                status = 'active', joined_at = now()
         RETURNING challenge_id, starts_on, ends_on, status`,
        [id, auth.userId, todayDate, endsOn],
      );
      reply.status(201);
      return { ...toChallenge(challenge), progress: await progressFor(client, deps, auth, challenge, saved.rows[0]!) };
    });
  });

  app.post("/v1/challenges/:id/leave", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    await userTx(deps, auth, async (client) => {
      const updated = await client.query(
        "UPDATE challenge_participants SET status = 'left' WHERE challenge_id = $1 AND user_id = $2 AND status = 'active'",
        [id, auth.userId],
      );
      if (updated.rowCount === 0) throw notFound("Active challenge");
    });
    reply.status(204);
  });
}
