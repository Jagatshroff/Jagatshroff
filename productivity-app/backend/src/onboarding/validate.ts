import type { ErrorDetail } from "../http/errors.ts";
import { buildWeek, describe, overlaps, totalMinutes } from "../planning/day-model.ts";
import { toMinutes } from "../lib/time.ts";
import { type CompleteAnswers, REQUIRED_SECTIONS, SECTION_SCHEMAS, type Section } from "./schema.ts";

const DAY_NAMES = ["", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"];

export interface ReviewResult {
  ok: boolean;
  missingSections: Section[];
  errors: ErrorDetail[];
  warnings: ErrorDetail[];
  answers: CompleteAnswers | null;
}

/**
 * Validates each saved section and then the answers as a whole. Errors block
 * plan generation; warnings are shown on the review screen but do not block.
 * Nothing is silently corrected.
 */
export function reviewAnswers(raw: Partial<Record<Section, unknown>>): ReviewResult {
  const errors: ErrorDetail[] = [];
  const warnings: ErrorDetail[] = [];
  const missingSections = REQUIRED_SECTIONS.filter((section) => raw[section] === undefined);
  const parsed: Partial<Record<Section, unknown>> = {};

  for (const [section, schema] of Object.entries(SECTION_SCHEMAS) as [Section, (typeof SECTION_SCHEMAS)[Section]][]) {
    if (raw[section] === undefined) continue;
    const result = schema.safeParse(raw[section]);
    if (result.success) parsed[section] = result.data;
    else {
      for (const issue of result.error.issues) {
        errors.push({ path: [section, ...issue.path.map(String)].join("."), message: issue.message });
      }
    }
  }
  if (missingSections.length > 0 || errors.length > 0) {
    return { ok: false, missingSections, errors, warnings, answers: null };
  }
  const answers = parsed as unknown as CompleteAnswers;

  // Overlapping or duplicate fixed commitments.
  const items = answers.commitments.items;
  for (let i = 0; i < items.length; i++) {
    for (let j = i + 1; j < items.length; j++) {
      const a = items[i]!;
      const b = items[j]!;
      const sharedDays = a.days.filter((day) => b.days.includes(day));
      if (sharedDays.length === 0) continue;
      const ia = { start: toMinutes(a.start), end: toMinutes(a.end) };
      const ib = { start: toMinutes(b.start), end: toMinutes(b.end) };
      if (a.name.toLowerCase() === b.name.toLowerCase() && ia.start === ib.start && ia.end === ib.end) {
        errors.push({ path: `commitments.items.${j}`, message: `"${b.name}" is listed twice.` });
      } else if (overlaps(ia, ib)) {
        errors.push({
          path: `commitments.items.${j}`,
          message: `"${b.name}" overlaps "${a.name}" on ${sharedDays.map((d) => DAY_NAMES[d]).join(", ")}.`,
        });
      }
    }
  }

  const week = buildWeek(answers);
  for (const day of week) {
    const awake = day.awakeEnd - day.wake;
    if (day.budgetMinutes > awake) {
      errors.push({
        path: "availability.dailyMinutes",
        message: `${DAY_NAMES[day.day]}: ${day.budgetMinutes} minutes is more than your whole waking day.`,
      });
      continue;
    }
    for (const commitment of day.commitments) {
      if (commitment.start < day.wake || commitment.end > day.awakeEnd) {
        warnings.push({
          path: "commitments",
          message: `${DAY_NAMES[day.day]}: "${commitment.label}" (${describe(commitment)}) is outside your waking hours.`,
        });
      }
    }
    const free = totalMinutes(day.free);
    if (day.budgetMinutes > free) {
      warnings.push({
        path: "availability",
        message: `${DAY_NAMES[day.day]}: you asked for ${day.budgetMinutes} minutes, but only about ${free} minutes are free around your commitments. The plan will suggest a smaller amount for that day.`,
      });
    }
  }

  // Sleep goal vs. the schedule the user described.
  for (const [label, window] of [
    ["usual", answers.sleep.usual],
    ["alternate", answers.sleep.alternate],
  ] as const) {
    if (!window) continue;
    const wake = toMinutes(window.wake);
    const sleep = toMinutes(window.sleep);
    const hours = (sleep < wake ? wake - sleep : 24 * 60 - sleep + wake) / 60;
    if (hours + 0.25 < answers.sleep.sleepGoalHours) {
      warnings.push({
        path: `sleep.${label}`,
        message: `This schedule allows about ${hours.toFixed(1)} hours of sleep, less than your ${answers.sleep.sleepGoalHours}-hour goal.`,
      });
    }
  }

  return { ok: errors.length === 0, missingSections, errors, warnings, answers: errors.length === 0 ? answers : null };
}
