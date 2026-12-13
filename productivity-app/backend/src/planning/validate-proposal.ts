import type { CompleteAnswers } from "../onboarding/schema.ts";
import { toMinutes } from "../lib/time.ts";
import { type DayModel, describe, mergeIntervals, overlaps } from "./day-model.ts";
import { PlanProposal } from "./proposal.ts";

const DAY_NAMES = ["", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"];

/** Daily totals may exceed the requested time by at most this much. */
const BUDGET_TOLERANCE_MINUTES = 10;

/**
 * Checks a proposal against the schema and against the user's real
 * constraints. Returns human-readable problems; an empty list means the plan
 * may be stored. This runs on every plan, including AI output and user edits.
 */
export function validateProposal(candidate: unknown, answers: CompleteAnswers, week: DayModel[]): string[] {
  const parsed = PlanProposal.safeParse(candidate);
  if (!parsed.success) {
    return parsed.error.issues.map((issue) => `${issue.path.join(".") || "plan"}: ${issue.message}`);
  }
  const proposal = parsed.data;
  const problems: string[] = [];
  const allowedKeys = new Set(answers.activities.selected.map((activity) => activity.key));
  const refs = new Set<string>();
  const durations = new Map<string, number>();
  const byDay = new Map<number, { ref: string; name: string; start: number; end: number }[]>();

  for (const activity of proposal.activities) {
    if (refs.has(activity.ref)) problems.push(`Activity reference ${activity.ref} is used more than once.`);
    refs.add(activity.ref);
    if (!allowedKeys.has(activity.activityKey as never)) {
      problems.push(`"${activity.name}" is not one of the activities you chose.`);
    }
    const start = toMinutes(activity.startTime);
    const end = toMinutes(activity.endTime);
    const length = end - start;
    if (end <= start) {
      problems.push(`"${activity.name}" ends before it starts.`);
      continue;
    }
    if (length < 10 || length > 240) problems.push(`"${activity.name}" lasts ${length} minutes; sessions must be 10 to 240 minutes.`);
    durations.set(activity.ref, length);
    if (new Set(activity.days).size !== activity.days.length) problems.push(`"${activity.name}" lists a day twice.`);

    for (const day of activity.days) {
      const model = week[day - 1]!;
      const label = DAY_NAMES[day];
      if (start < model.wake || end > model.awakeEnd) {
        problems.push(`${label}: "${activity.name}" (${activity.startTime}–${activity.endTime}) is outside your waking hours.`);
      }
      const hardBusy = mergeIntervals(
        answers.commitments.items
          .filter((item) => item.days.includes(day))
          .map((item) => ({
            start: toMinutes(item.start) - item.travelMinutes,
            end: toMinutes(item.end) + item.travelMinutes,
          })),
      );
      for (const busy of hardBusy) {
        if (overlaps({ start, end }, busy)) {
          problems.push(`${label}: "${activity.name}" clashes with a fixed commitment (${describe(busy)}).`);
        }
      }
      const list = byDay.get(day) ?? [];
      list.push({ ref: activity.ref, name: activity.name, start, end });
      byDay.set(day, list);
    }
  }

  for (const [day, list] of byDay) {
    const sorted = [...list].sort((a, b) => a.start - b.start);
    for (let i = 1; i < sorted.length; i++) {
      if (sorted[i]!.start < sorted[i - 1]!.end) {
        problems.push(`${DAY_NAMES[day]}: "${sorted[i - 1]!.name}" and "${sorted[i]!.name}" overlap.`);
      }
    }
    const total = sorted.reduce((sum, item) => sum + item.end - item.start, 0);
    const budget = week[day - 1]!.budgetMinutes;
    if (total > budget + BUDGET_TOLERANCE_MINUTES) {
      problems.push(`${DAY_NAMES[day]}: ${total} minutes planned, but you have ${budget} minutes for your goals.`);
    }
  }

  proposal.tasks.forEach((task, index) => {
    const length = durations.get(task.activityRef);
    if (!refs.has(task.activityRef)) {
      problems.push(`Task ${index + 1} ("${task.title}") points to an activity that doesn't exist.`);
    } else if (length !== undefined && task.estimatedMinutes > length) {
      problems.push(`Task "${task.title}" needs ${task.estimatedMinutes} minutes but its session is ${length} minutes.`);
    }
  });

  return problems;
}
