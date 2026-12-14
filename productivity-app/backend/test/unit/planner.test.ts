import { describe, expect, it } from "vitest";
import { reviewAnswers } from "../../src/onboarding/validate.ts";
import { buildWeek } from "../../src/planning/day-model.ts";
import { generateRulesPlan } from "../../src/planning/rules-planner.ts";
import { validateProposal } from "../../src/planning/validate-proposal.ts";
import { toMinutes } from "../../src/lib/time.ts";
import { studentAnswers } from "../fixtures/answers.ts";

describe("onboarding review", () => {
  it("accepts a complete, consistent questionnaire", () => {
    const review = reviewAnswers(studentAnswers());
    expect(review.ok).toBe(true);
    expect(review.missingSections).toEqual([]);
  });

  it("reports missing sections", () => {
    const { activities: _omit, ...partial } = studentAnswers();
    const review = reviewAnswers(partial);
    expect(review.ok).toBe(false);
    expect(review.missingSections).toContain("activities");
  });

  it("flags overlapping commitments", () => {
    const answers = studentAnswers();
    answers.commitments.items.push({ name: "Tuition", kind: "tuition", start: "14:00", end: "15:00", days: [1], travelMinutes: 0 });
    const review = reviewAnswers(answers);
    expect(review.ok).toBe(false);
    expect(review.errors.map((e) => e.message).join(" ")).toMatch(/overlap/i);
  });
});

describe("day model", () => {
  it("keeps commitments, travel and buffers out of free time", () => {
    const monday = buildWeek(studentAnswers()).find((d) => d.day === 1)!;
    const school = { start: toMinutes("08:00") - 30, end: toMinutes("14:30") + 30 };
    for (const free of monday.free) {
      expect(free.end <= school.start || free.start >= school.end).toBe(true);
      expect(free.start).toBeGreaterThanOrEqual(toMinutes("06:30"));
      expect(free.end).toBeLessThanOrEqual(toMinutes("22:30"));
    }
  });
});

describe("rules planner", () => {
  const answers = studentAnswers();
  const week = buildWeek(answers);
  const plan = generateRulesPlan(answers, week);

  it("produces a proposal that passes the same validator used for AI output", () => {
    expect(validateProposal(plan.proposal, answers, week)).toEqual([]);
    expect(plan.proposal.activities.length).toBeGreaterThan(0);
  });

  it("never schedules during school or after bedtime", () => {
    for (const activity of plan.proposal.activities) {
      const start = toMinutes(activity.startTime);
      const end = toMinutes(activity.endTime);
      for (const day of activity.days) {
        if (day <= 5) expect(end <= toMinutes("07:30") || start >= toMinutes("15:00")).toBe(true);
        expect(end).toBeLessThanOrEqual(toMinutes(day <= 5 ? "22:30" : "23:30"));
      }
    }
  });

  it("respects the daily time budget", () => {
    for (let day = 1; day <= 7; day++) {
      const minutes = plan.proposal.activities
        .filter((a) => a.days.includes(day))
        .reduce((sum, a) => sum + toMinutes(a.endTime) - toMinutes(a.startTime), 0);
      expect(minutes).toBeLessThanOrEqual(answers.availability.dailyMinutes + 10);
    }
  });

  it("gives the primary goal's activity the most time", () => {
    const minutesFor = (key: string) =>
      plan.proposal.activities
        .filter((a) => a.activityKey === key)
        .reduce((sum, a) => sum + (toMinutes(a.endTime) - toMinutes(a.startTime)) * a.days.length, 0);
    expect(minutesFor("studying")).toBeGreaterThan(minutesFor("exercise"));
    expect(minutesFor("studying")).toBeGreaterThan(minutesFor("reading"));
  });

  it("limits exercise to the requested sessions per week", () => {
    const sessions = plan.proposal.activities.filter((a) => a.activityKey === "exercise").reduce((n, a) => n + a.days.length, 0);
    expect(sessions).toBeLessThanOrEqual(3);
  });

  it("spreads a set number of sessions across the week instead of stacking them", () => {
    // One activity, three 30-minute sessions a week, plenty of free time every day.
    const answers = studentAnswers();
    answers.commitments.items = [];
    answers.goals = { selected: [{ category: "fitness", label: "Fitness" }], primary: { category: "fitness", label: "Fitness" } };
    answers.activities.selected = [{ key: "exercise", label: "Exercise", goalCategory: "fitness", minutesPerSession: 30, sessionsPerWeek: 3 }];
    const plan = generateRulesPlan(answers, buildWeek(answers));
    const days = plan.proposal.activities.flatMap((activity) => activity.days).sort();
    expect(days).toHaveLength(3);
    expect(new Set(days).size).toBe(3);
    // Not three days in a row at the start of the week.
    expect(days.at(-1)! - days[0]!).toBeGreaterThanOrEqual(4);
    expect(plan.proposal.tasks[0]!.title).toBe("Exercise for 30 minutes");
    expect(plan.proposal.summary).toMatch(/^3 sessions a week, 1 h 30 min in all/);
  });

  it("is deterministic", () => {
    expect(generateRulesPlan(answers, week).proposal).toEqual(plan.proposal);
  });

  it("explains when the time budget doesn't fit", () => {
    const tight = studentAnswers();
    tight.availability.dailyMinutes = 600;
    const result = generateRulesPlan(tight, buildWeek(tight));
    expect(result.conflicts.length + result.warnings.length).toBeGreaterThan(0);
    expect(validateProposal(result.proposal, tight, buildWeek(tight))).toEqual([]);
  });
});

describe("proposal validator", () => {
  const answers = studentAnswers();
  const week = buildWeek(answers);
  const base = generateRulesPlan(answers, week).proposal;

  it("rejects an activity that clashes with school", () => {
    const bad = structuredClone(base);
    bad.activities[0] = { ...bad.activities[0]!, startTime: "09:00", endTime: "10:00", days: [1] };
    expect(validateProposal(bad, answers, week).join(" ")).toMatch(/School|commitment/i);
  });

  it("rejects activities the user did not choose", () => {
    const bad = structuredClone(base);
    bad.activities[0] = { ...bad.activities[0]!, activityKey: "project" };
    expect(validateProposal(bad, answers, week).length).toBeGreaterThan(0);
  });

  it("rejects malformed output", () => {
    expect(validateProposal({ title: "x" }, answers, week).length).toBeGreaterThan(0);
  });
});
