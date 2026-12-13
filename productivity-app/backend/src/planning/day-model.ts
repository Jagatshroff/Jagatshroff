import type { CompleteAnswers } from "../onboarding/schema.ts";
import { fromMinutes, toMinutes } from "../lib/time.ts";

export interface Interval {
  start: number; // minutes since local midnight
  end: number;
}

export interface LabeledInterval extends Interval {
  label: string;
}

export const MORNING_BUFFER = 20; // time to get going after waking
export const WIND_DOWN = 30; // kept free before sleep
export const TRANSITION = 10; // gap kept around commitments

export const WINDOW_RANGES: Record<string, Interval> = {
  morning: { start: 5 * 60, end: 12 * 60 },
  afternoon: { start: 12 * 60, end: 17 * 60 },
  evening: { start: 17 * 60, end: 21 * 60 },
  night: { start: 21 * 60, end: 24 * 60 },
};

export interface DayModel {
  day: number; // ISO 1..7
  wake: number;
  /** End of the awake window. Plans never cross local midnight. */
  awakeEnd: number;
  sleepCrossesMidnight: boolean;
  commitments: LabeledInterval[];
  /** Commitments widened by travel and transition time, merged. */
  busy: Interval[];
  /** Plannable time: awake window minus buffers and busy time. */
  free: Interval[];
  budgetMinutes: number;
  preferredWindows: string[];
}

export function totalMinutes(intervals: Interval[]): number {
  return intervals.reduce((sum, interval) => sum + (interval.end - interval.start), 0);
}

export function overlaps(a: Interval, b: Interval): boolean {
  return a.start < b.end && b.start < a.end;
}

export function mergeIntervals(intervals: Interval[]): Interval[] {
  const sorted = [...intervals].filter((i) => i.end > i.start).sort((a, b) => a.start - b.start);
  const merged: Interval[] = [];
  for (const interval of sorted) {
    const last = merged[merged.length - 1];
    if (last && interval.start <= last.end) last.end = Math.max(last.end, interval.end);
    else merged.push({ ...interval });
  }
  return merged;
}

export function subtract(base: Interval, remove: Interval[]): Interval[] {
  let pieces: Interval[] = [{ ...base }];
  for (const cut of mergeIntervals(remove)) {
    const next: Interval[] = [];
    for (const piece of pieces) {
      if (!overlaps(piece, cut)) {
        next.push(piece);
        continue;
      }
      if (cut.start > piece.start) next.push({ start: piece.start, end: cut.start });
      if (cut.end < piece.end) next.push({ start: cut.end, end: piece.end });
    }
    pieces = next;
  }
  return pieces.filter((piece) => piece.end > piece.start);
}

export function intersect(a: Interval[], b: Interval[]): Interval[] {
  const out: Interval[] = [];
  for (const x of a) {
    for (const y of b) {
      const start = Math.max(x.start, y.start);
      const end = Math.min(x.end, y.end);
      if (end > start) out.push({ start, end });
    }
  }
  return mergeIntervals(out);
}

export function describe(interval: Interval): string {
  return `${fromMinutes(interval.start)}–${interval.end >= 1440 ? "24:00" : fromMinutes(interval.end)}`;
}

/** Builds the per-weekday planning model from validated onboarding answers. */
export function buildWeek(answers: CompleteAnswers): DayModel[] {
  const week: DayModel[] = [];
  for (let day = 1; day <= 7; day++) {
    const window = answers.sleep.usualDays.includes(day) ? answers.sleep.usual : (answers.sleep.alternate ?? answers.sleep.usual);
    const wake = toMinutes(window.wake);
    const sleep = toMinutes(window.sleep);
    const sleepCrossesMidnight = sleep <= wake;
    const awakeEnd = sleepCrossesMidnight ? 24 * 60 : sleep;

    const commitments: LabeledInterval[] = answers.commitments.items
      .filter((item) => item.days.includes(day))
      .map((item) => ({ start: toMinutes(item.start), end: toMinutes(item.end), label: item.name }));
    const busy = mergeIntervals(
      answers.commitments.items
        .filter((item) => item.days.includes(day))
        .map((item) => ({
          start: Math.max(0, toMinutes(item.start) - item.travelMinutes - TRANSITION),
          end: Math.min(24 * 60, toMinutes(item.end) + item.travelMinutes + TRANSITION),
        })),
    );
    const plannable: Interval = {
      start: Math.min(wake + MORNING_BUFFER, awakeEnd),
      end: Math.max(awakeEnd - (sleepCrossesMidnight ? 0 : WIND_DOWN), wake),
    };
    const free = subtract(plannable, busy).filter((interval) => interval.end - interval.start >= 10);
    const perDay = answers.availability.varies ? answers.availability.perDayMinutes?.[String(day) as "1"] : undefined;
    week.push({
      day,
      wake,
      awakeEnd,
      sleepCrossesMidnight,
      commitments,
      busy,
      free,
      budgetMinutes: perDay ?? answers.availability.dailyMinutes,
      preferredWindows: answers.availability.preferredWindows,
    });
  }
  return week;
}

/** Free time that falls inside the user's preferred windows. */
export function preferredFree(model: DayModel): Interval[] {
  const windows = model.preferredWindows.map((name) => WINDOW_RANGES[name]).filter((w): w is Interval => Boolean(w));
  return intersect(model.free, windows);
}
