import { z } from "zod";
import type { Client } from "../db/pool.ts";
import { DATE_PATTERN, addDays, isoDayOfWeek } from "../lib/time.ts";

export const Recurrence = z
  .discriminatedUnion("freq", [
    z.object({ freq: z.literal("daily"), until: z.string().regex(DATE_PATTERN).optional() }),
    z.object({
      freq: z.literal("weekly"),
      days: z
        .array(z.number().int().min(1).max(7))
        .min(1)
        .max(7)
        .transform((days) => [...new Set(days)].sort((a, b) => a - b)),
      until: z.string().regex(DATE_PATTERN).optional(),
    }),
  ])
  .nullable();
export type Recurrence = z.infer<typeof Recurrence>;

/** How far ahead recurring instances are created. */
export const MATERIALIZE_DAYS = 14;
/** Hard ceiling for any read window, so a request can't create unbounded rows. */
export const MAX_HORIZON_DAYS = 120;

/** Dates in [from, to] on which a task with this recurrence occurs. */
export function occurrences(startDate: string, recurrence: Recurrence, from: string, to: string): string[] {
  if (!recurrence) return startDate >= from && startDate <= to ? [startDate] : [];
  const out: string[] = [];
  const first = from > startDate ? from : startDate;
  const last = recurrence.until && recurrence.until < to ? recurrence.until : to;
  for (let date = first; date <= last; date = addDays(date, 1)) {
    if (recurrence.freq === "daily" || recurrence.days.includes(isoDayOfWeek(date))) out.push(date);
  }
  return out;
}

/**
 * Ensures every active recurring task of the user has instances through
 * `through`. Idempotent: existing (task, date) pairs are left untouched, so
 * completions and reschedules on existing instances are preserved.
 */
export async function materializeInstances(client: Client, userId: string, through: string): Promise<void> {
  const tasks = await client.query<{
    id: string;
    start_date: string;
    start_time: string | null;
    due_time: string | null;
    recurrence: Recurrence;
    materialized_through: string | null;
  }>(
    `SELECT id, start_date, start_time, due_time, recurrence, materialized_through
       FROM tasks
      WHERE user_id = $1 AND archived_at IS NULL AND recurrence IS NOT NULL
        AND (materialized_through IS NULL OR materialized_through < $2)
      FOR UPDATE`,
    [userId, through],
  );
  for (const task of tasks.rows) {
    const from = task.materialized_through ? addDays(task.materialized_through, 1) : task.start_date;
    const dates = occurrences(task.start_date, task.recurrence, from, through);
    if (dates.length > 0) {
      await client.query(
        `INSERT INTO task_instances (task_id, user_id, scheduled_date, start_time, due_time)
         SELECT $1, $2, d, $4, $5 FROM unnest($3::date[]) AS d
         ON CONFLICT (task_id, scheduled_date) DO NOTHING`,
        [task.id, userId, dates, task.start_time, task.due_time],
      );
    }
    await client.query("UPDATE tasks SET materialized_through = $2 WHERE id = $1", [task.id, through]);
  }
}
