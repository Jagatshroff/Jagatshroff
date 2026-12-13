import type { AppConfig } from "../config.ts";
import type { Client } from "../db/pool.ts";
import { addDays } from "../lib/time.ts";

export type Scope = "all_time";

export type IneligibleReason = "future_date" | "outside_window" | "daily_limit";

export interface Eligibility {
  points: number;
  reason: IneligibleReason | null;
}

/**
 * Pure reward rule. A completion earns POINTS_PER_TASK when its instance is
 * scheduled within [today - grace, today] and the user is under the daily cap.
 * The grace window lets completions made offline sync late without penalty.
 */
export function rewardFor(
  config: Pick<AppConfig, "POINTS_PER_TASK" | "MAX_REWARDED_TASKS_PER_DAY" | "COMPLETION_GRACE_DAYS">,
  scheduledDate: string,
  today: string,
  rewardedToday: number,
): Eligibility {
  if (scheduledDate > today) return { points: 0, reason: "future_date" };
  if (scheduledDate < addDays(today, -config.COMPLETION_GRACE_DAYS)) return { points: 0, reason: "outside_window" };
  if (rewardedToday >= config.MAX_REWARDED_TASKS_PER_DAY) return { points: 0, reason: "daily_limit" };
  return { points: config.POINTS_PER_TASK, reason: null };
}

/**
 * Competition ranking ("1224"): equal points share a rank and the next rank
 * skips. Input must be sorted by points descending.
 */
export function competitionRanks(sortedPoints: number[]): number[] {
  const ranks: number[] = [];
  sortedPoints.forEach((points, index) => {
    ranks.push(index > 0 && points === sortedPoints[index - 1] ? ranks[index - 1]! : index + 1);
  });
  return ranks;
}

/** Locks (creating if needed) the user's score row; serialises scoring per user. */
export async function lockScore(client: Client, userId: string, scope: Scope = "all_time"): Promise<number> {
  await client.query("INSERT INTO leaderboard_entries (scope, user_id) VALUES ($1, $2) ON CONFLICT DO NOTHING", [scope, userId]);
  const row = await client.query<{ points: number }>(
    "SELECT points FROM leaderboard_entries WHERE scope = $1 AND user_id = $2 FOR UPDATE",
    [scope, userId],
  );
  return row.rows[0]!.points;
}

export async function applyScoreEvent(
  client: Client,
  userId: string,
  event: { type: "task_completion" | "task_completion_reversal"; sourceId: string; points: number; localDate: string },
): Promise<number> {
  await client.query(
    `INSERT INTO leaderboard_score_events (user_id, event_type, source_id, points, local_date) VALUES ($1, $2, $3, $4, $5)`,
    [userId, event.type, event.sourceId, event.points, event.localDate],
  );
  const updated = await client.query<{ points: number }>(
    `UPDATE leaderboard_entries SET points = greatest(0, points + $3), updated_at = now(), first_reached_at = now()
      WHERE scope = $1 AND user_id = $2 RETURNING points`,
    ["all_time", userId, event.points],
  );
  return updated.rows[0]!.points;
}

/** Rank among visible players; a hidden player still learns their own position. */
export async function rankOf(client: Client, userId: string, points: number, scope: Scope = "all_time"): Promise<number> {
  const ahead = await client.query<{ ahead: number }>(
    "SELECT count(*) AS ahead FROM leaderboard_public WHERE scope = $1 AND points > $2 AND user_id <> $3",
    [scope, points, userId],
  );
  return ahead.rows[0]!.ahead + 1;
}

export async function rewardedToday(client: Client, userId: string, localDate: string): Promise<number> {
  const result = await client.query<{ n: number }>(
    `SELECT count(*) AS n FROM leaderboard_score_events e
       JOIN task_completions c ON c.id = e.source_id
      WHERE e.user_id = $1 AND e.event_type = 'task_completion' AND e.local_date = $2 AND c.revoked_at IS NULL`,
    [userId, localDate],
  );
  return result.rows[0]!.n;
}
