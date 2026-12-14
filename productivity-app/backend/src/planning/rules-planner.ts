import type { Activity, CompleteAnswers } from "../onboarding/schema.ts";
import { fromMinutes } from "../lib/time.ts";
import { type DayModel, type Interval, intersect, preferredFree, subtract, totalMinutes } from "./day-model.ts";
import type { GeneratedPlan, PlanConflict, PlanProposal, ProposedActivity, ProposedTask } from "./proposal.ts";

export const RULES_PLANNER_VERSION = "rules-1.0";

/** Share of free time the planner may use. Plans never fill every free minute. */
const MAX_FILL = 0.75;

const SESSION_MINUTES = { flexible: 25, moderate: 40, structured: 50 } as const;
const BREAK_MINUTES = { flexible: 15, moderate: 10, structured: 10 } as const;
const STEP = { flexible: 5, moderate: 5, structured: 15 } as const;

const KEY_CATEGORY: Record<string, string> = {
  studying: "academics",
  exercise: "fitness",
  reading: "reading",
  skill: "skill_development",
  quiet_time: "personal_development",
  project: "creativity",
  custom: "other",
};

const DAY_NAMES = ["", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"];

function categoryOf(activity: Activity): string {
  return activity.goalCategory ?? KEY_CATEGORY[activity.key] ?? "other";
}

function roundUp(value: number, step: number): number {
  return Math.ceil(value / step) * step;
}

function roundDown(value: number, step: number): number {
  return Math.floor(value / step) * step;
}

interface Placement {
  activity: Activity;
  day: number;
  start: number;
  end: number;
  outsidePreferred: boolean;
}

/**
 * Finds the earliest start in `slots` where `length` minutes fit without
 * touching `occupied` (which already includes break padding).
 */
function findSlot(slots: Interval[], occupied: Interval[], length: number, step: number): Interval | null {
  for (const slot of slots) {
    for (const piece of subtract(slot, occupied)) {
      const start = roundUp(piece.start, step);
      if (start + length <= piece.end) return { start, end: start + length };
    }
  }
  return null;
}

/**
 * Deterministic planner. Always available (no network, no AI), and used as the
 * fallback whenever the AI planner is unavailable or produces an invalid plan.
 */
export function generateRulesPlan(answers: CompleteAnswers, week: DayModel[]): GeneratedPlan {
  const style = answers.routine_style.feel;
  const step = STEP[style];
  const breakMinutes = BREAK_MINUTES[style];
  const activities = answers.activities.selected;
  const primaryCategory = answers.goals.primary.category;
  const primaryIndex = Math.max(
    0,
    activities.findIndex((activity) => categoryOf(activity) === primaryCategory),
  );
  const primary = activities[primaryIndex]!;
  const others = activities.filter((_, index) => index !== primaryIndex);

  const conflicts: PlanConflict[] = [];
  const warnings: string[] = [];
  const placements: Placement[] = [];
  const weeklyCount = new Map<Activity, number>();

  for (const [dayIndex, model] of week.entries()) {
    const capacity = roundDown(Math.floor(totalMinutes(model.free) * MAX_FILL), 5);
    let budget = model.budgetMinutes;
    if (budget > capacity) {
      conflicts.push({
        day: model.day,
        requestedMinutes: budget,
        availableMinutes: totalMinutes(model.free),
        suggestedMinutes: capacity,
        reason:
          capacity === 0
            ? `${DAY_NAMES[model.day]} has no free time between your commitments, so nothing is scheduled.`
            : `${DAY_NAMES[model.day]} only has room for about ${capacity} minutes around your commitments, so the plan uses ${capacity} instead of ${budget}.`,
      });
      budget = capacity;
    }
    if (budget < 10) continue;

    const preferred = preferredFree(model);
    const fallbackSlots = subtract({ start: 0, end: 24 * 60 }, preferred);
    const otherSlots = intersect(model.free, fallbackSlots);
    const occupied: Interval[] = [];
    // Rotate the secondary activities across the week so each gets fair turns.
    const rotation = others.length > 0 ? model.day % others.length : 0;
    const queue = [primary, ...others.slice(rotation), ...others.slice(0, rotation)];
    const perDay = new Map<Activity, number>();

    let placedSomething = true;
    while (budget >= 10 && placedSomething) {
      placedSomething = false;
      for (const activity of queue) {
        if (budget < 10) break;
        const used = perDay.get(activity) ?? 0;
        const weekly = weeklyCount.get(activity) ?? 0;
        const perWeek = activity.sessionsPerWeek;
        // A set number of sessions a week is spread out: one a day at most, and the k-th
        // session no earlier than day k*7/n, so "3 a week" isn't three in a row on Monday.
        // A day without room pushes that session to the next day.
        const maxPerDay = perWeek !== undefined ? 1 : activity === primary && queue.length === 1 ? 3 : activity === primary ? 2 : 1;
        if (used >= maxPerDay) continue;
        if (perWeek !== undefined && (weekly >= perWeek || dayIndex < Math.floor((weekly * week.length) / perWeek))) continue;

        const wanted = activity.minutesPerSession ?? SESSION_MINUTES[style];
        const length = Math.min(wanted, roundDown(budget, 5));
        if (length < Math.min(15, wanted)) continue;

        let slot = findSlot(preferred, occupied, length, step);
        let outsidePreferred = false;
        if (!slot) {
          slot = findSlot(otherSlots, occupied, length, step);
          outsidePreferred = slot !== null;
        }
        if (!slot) continue;

        placements.push({ activity, day: model.day, start: slot.start, end: slot.end, outsidePreferred });
        occupied.push({ start: slot.start - breakMinutes, end: slot.end + breakMinutes });
        perDay.set(activity, used + 1);
        weeklyCount.set(activity, (weeklyCount.get(activity) ?? 0) + 1);
        budget -= length;
        placedSomething = true;
      }
    }
  }

  if (placements.some((placement) => placement.outsidePreferred)) {
    warnings.push("Some sessions are outside the times of day you prefer, because those times were already full. Review them before approving.");
  }
  const unplaced = activities.filter((activity) => !weeklyCount.has(activity));
  for (const activity of unplaced) {
    warnings.push(`"${activity.label}" didn't fit anywhere this week. Free up time or lower other activities to include it.`);
  }

  // Merge identical sessions across days into one weekly activity.
  const grouped = new Map<string, { placement: Placement; days: number[] }>();
  for (const placement of placements) {
    const key = `${placement.activity.label}|${placement.start}|${placement.end}`;
    const group = grouped.get(key);
    if (group) group.days.push(placement.day);
    else grouped.set(key, { placement, days: [placement.day] });
  }
  const sortedGroups = [...grouped.values()].sort(
    (a, b) => a.placement.start - b.placement.start || a.days[0]! - b.days[0]!,
  );

  const proposedActivities: ProposedActivity[] = [];
  const tasks: ProposedTask[] = [];
  sortedGroups.forEach((group, index) => {
    const { activity, start, end } = group.placement;
    const ref = `a${index + 1}`;
    const minutes = end - start;
    proposedActivities.push({
      ref,
      activityKey: activity.key,
      name: activity.label,
      description: describeActivity(activity, minutes),
      startTime: fromMinutes(start),
      endTime: fromMinutes(end),
      days: [...group.days].sort((a, b) => a - b),
      goalCategory: categoryOf(activity),
    });
    tasks.push(taskFor(activity, ref, minutes, activity === primary, answers.goals.primary.label));
  });

  const weeklyMinutes = new Map<string, number>();
  for (const placement of placements) {
    weeklyMinutes.set(
      placement.activity.label,
      (weeklyMinutes.get(placement.activity.label) ?? 0) + placement.end - placement.start,
    );
  }
  const totalPlanned = [...weeklyMinutes.values()].reduce((a, b) => a + b, 0);

  const proposal: PlanProposal = {
    title: `${answers.goals.primary.label} plan`,
    summary:
      totalPlanned === 0
        ? "Your week is currently full, so this plan has no sessions yet. Adjust your availability or commitments and generate again."
        : `${placements.length} ${placements.length === 1 ? "session" : "sessions"} a week, ${weeklyLabel(totalPlanned)} in all, built around your commitments, with ${answers.goals.primary.label.toLowerCase()} first. Sessions are ${style === "flexible" ? "short with generous breaks" : style === "moderate" ? "medium length with short breaks" : "longer, on a fixed rhythm"}.`,
    activities: proposedActivities,
    tasks,
    targets: [...weeklyMinutes.entries()].map(([label, minutes]) => ({
      label: `${label} time`,
      period: "week" as const,
      value: minutes,
      unit: "minutes",
    })),
    milestones:
      totalPlanned === 0
        ? []
        : [
            { title: `Finish a first full week of ${primary.label.toLowerCase()} sessions`, weekOffset: 1 },
            { title: `Review your ${answers.goals.primary.label.toLowerCase()} progress and adjust the plan`, weekOffset: 4 },
          ],
  };
  return { proposal, source: "rules", generatorVersion: RULES_PLANNER_VERSION, conflicts, warnings };
}

function describeActivity(activity: Activity, minutes: number): string {
  switch (activity.key) {
    case "studying":
      return `${minutes} minutes of focused study. Pick one topic before you start.`;
    case "exercise":
      return `${minutes} minutes of movement at a pace that suits you today.`;
    case "reading":
      return `${minutes} minutes of reading.`;
    case "skill":
      return `${minutes} minutes of deliberate practice on ${activity.label.toLowerCase()}.`;
    case "quiet_time":
      return `${minutes} minutes of quiet time away from screens.`;
    case "project":
      return `${minutes} minutes moving ${activity.label.toLowerCase()} forward.`;
    default:
      return `${minutes} minutes for ${activity.label.toLowerCase()}.`;
  }
}

function taskFor(activity: Activity, ref: string, minutes: number, isPrimary: boolean, goal: string): ProposedTask {
  const titles: Record<string, string> = {
    studying: `Study session: ${goal}`,
    exercise: activity.label.toLowerCase() === "exercise" ? `Exercise for ${minutes} minutes` : `Exercise: ${activity.label}`,
    reading: `Read for ${minutes} minutes`,
    skill: `Practise ${activity.label.toLowerCase()}`,
    quiet_time: "Quiet time",
    project: `Work on ${activity.label.toLowerCase()}`,
  };
  return {
    title: (titles[activity.key] ?? activity.label).slice(0, 140),
    description: isPrimary
      ? `Part of your top priority: ${goal}.`
      : `Scheduled ${activity.label.toLowerCase()} session.`,
    activityRef: ref,
    estimatedMinutes: minutes,
    priority: isPrimary ? "high" : "medium",
    category: categoryOf(activity),
  };
}

/** "1 h 30 min", "45 min", "2 h": a week's total in words people read at a glance. */
function weeklyLabel(minutes: number): string {
  const hours = Math.floor(minutes / 60);
  const rest = minutes % 60;
  if (hours === 0) return `${rest} min`;
  return rest === 0 ? `${hours} h` : `${hours} h ${rest} min`;
}
