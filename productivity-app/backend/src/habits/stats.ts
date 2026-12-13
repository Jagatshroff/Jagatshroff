import { z } from "zod";
import { addDays, dateRange, isoDayOfWeek, startOfWeek } from "../lib/time.ts";

export const Frequency = z.discriminatedUnion("type", [
  z.object({ type: z.literal("daily") }),
  z.object({
    type: z.literal("weekdays"),
    days: z
      .array(z.number().int().min(1).max(7))
      .min(1)
      .max(7)
      .transform((d) => [...new Set(d)].sort((a, b) => a - b)),
  }),
  z.object({ type: z.literal("times_per_week"), count: z.number().int().min(1).max(7) }),
]);
export type Frequency = z.infer<typeof Frequency>;

export interface HabitLike {
  measurement: "binary" | "count" | "duration";
  targetValue: number;
  frequency: Frequency;
  startDate: string;
  endDate: string | null;
}

export interface LogLike {
  date: string;
  value: number;
  status: "done" | "partial" | "skipped";
}

export type DayState = "done" | "partial" | "skipped" | "missed" | "pending" | "not_scheduled";

export interface HabitStats {
  from: string;
  to: string;
  scheduled: number;
  done: number;
  partial: number;
  skipped: number;
  missed: number;
  /** done / (scheduled - skipped); null when nothing was due. */
  consistency: number | null;
  currentStreak: number;
  longestStreak: number;
  streakUnit: "day" | "week";
  days: { date: string; state: DayState; value: number }[];
}

function isDone(habit: HabitLike, log: LogLike | undefined): boolean {
  if (!log || log.status === "skipped") return false;
  if (habit.measurement === "binary") return log.status === "done";
  return log.value >= habit.targetValue || log.status === "done";
}

function activeOn(habit: HabitLike, date: string): boolean {
  return date >= habit.startDate && (habit.endDate === null || date <= habit.endDate);
}

/**
 * Habit statistics over [from, to] as of `today`. Intentionally skipped days
 * are excluded from consistency and never break a streak; today is "pending"
 * until logged, so an unlogged today never breaks a streak either. Streaks are
 * one measure among several and are never the only signal shown.
 */
export function habitStats(habit: HabitLike, logs: LogLike[], from: string, to: string, today: string): HabitStats {
  const byDate = new Map(logs.map((log) => [log.date, log]));
  const days: HabitStats["days"] = [];
  let scheduled = 0;
  let done = 0;
  let partial = 0;
  let skipped = 0;
  let missed = 0;

  if (habit.frequency.type === "times_per_week") {
    for (const date of dateRange(from, to)) {
      const log = byDate.get(date);
      const state: DayState = !activeOn(habit, date)
        ? "not_scheduled"
        : log?.status === "skipped"
          ? "skipped"
          : isDone(habit, log)
            ? "done"
            : log
              ? "partial"
              : "not_scheduled";
      days.push({ date, state, value: log?.value ?? 0 });
    }
    // Weekly target: count per ISO week.
    const weeks = new Map<string, { done: number; skipped: number; complete: boolean }>();
    for (const day of days) {
      const week = startOfWeek(day.date);
      const entry = weeks.get(week) ?? { done: 0, skipped: 0, complete: false };
      if (day.state === "done") entry.done++;
      if (day.state === "skipped") entry.skipped++;
      weeks.set(week, entry);
    }
    const target = habit.frequency.count;
    const weekKeys = [...weeks.keys()].sort();
    const currentWeek = startOfWeek(today);
    for (const key of weekKeys) {
      const entry = weeks.get(key)!;
      const required = Math.max(0, target - entry.skipped);
      entry.complete = entry.done >= required;
      if (key > currentWeek || addDays(key, 6) < habit.startDate) continue;
      if (key === currentWeek && !entry.complete) continue; // week still in progress
      scheduled++;
      if (entry.complete) done++;
      else missed++;
    }
    let longest = 0;
    let run = 0;
    for (const key of weekKeys) {
      if (key > currentWeek) break;
      const entry = weeks.get(key)!;
      if (entry.complete) {
        run++;
        longest = Math.max(longest, run);
      } else if (key !== currentWeek) run = 0;
    }
    return {
      from,
      to,
      scheduled,
      done,
      partial: days.filter((d) => d.state === "partial").length,
      skipped: days.filter((d) => d.state === "skipped").length,
      missed,
      consistency: scheduled === 0 ? null : done / scheduled,
      currentStreak: run,
      longestStreak: longest,
      streakUnit: "week",
      days,
    };
  }

  const due = (date: string) =>
    activeOn(habit, date) &&
    (habit.frequency.type === "daily" ||
      (habit.frequency.type === "weekdays" && habit.frequency.days.includes(isoDayOfWeek(date))));

  for (const date of dateRange(from, to)) {
    const log = byDate.get(date);
    let state: DayState;
    if (!due(date)) state = "not_scheduled";
    else if (log?.status === "skipped") state = "skipped";
    else if (isDone(habit, log)) state = "done";
    else if (date >= today) state = date === today && log ? "partial" : "pending";
    else state = log ? "partial" : "missed";
    days.push({ date, state, value: log?.value ?? 0 });
    if (state === "skipped") skipped++;
    if (state === "done" || state === "partial" || state === "missed") {
      scheduled++;
      if (state === "done") done++;
      if (state === "partial") partial++;
      if (state === "missed") missed++;
    }
  }

  // Streaks: walk back over due days; skipped and pending days are neutral.
  let longest = 0;
  let run = 0;
  for (const day of days) {
    if (day.state === "done") {
      run++;
      longest = Math.max(longest, run);
    } else if (day.state === "missed" || (day.state === "partial" && day.date < today)) {
      run = 0;
    }
  }
  let current = 0;
  for (let i = days.length - 1; i >= 0; i--) {
    const day = days[i]!;
    if (day.date > today) continue;
    if (day.state === "done") current++;
    else if (day.state === "skipped" || day.state === "not_scheduled" || day.state === "pending" || (day.state === "partial" && day.date === today)) continue;
    else break;
  }

  return {
    from,
    to,
    scheduled,
    done,
    partial,
    skipped,
    missed,
    consistency: scheduled === 0 ? null : done / scheduled,
    currentStreak: current,
    longestStreak: longest,
    streakUnit: "day",
    days,
  };
}
