import { describe, expect, it } from "vitest";
import { type BehaviourLog, behaviourInsights } from "../../src/behaviour/insights.ts";
import { challengeProgress } from "../../src/challenges/routes.ts";
import { acceptedSeconds } from "../../src/focus/routes.ts";
import { type PeriodNumbers, reportInsights } from "../../src/reports/insights.ts";

const log = (localDate: string, kind: BehaviourLog["kind"], extra: Partial<BehaviourLog> = {}): BehaviourLog => ({
  occurredAt: new Date(`${localDate}T22:00:00Z`),
  localDate,
  localHour: 22,
  kind,
  triggerKinds: [],
  toolUsed: null,
  ...extra,
});

describe("Break the Cycle insights", () => {
  it("withholds a resistance rate until there are enough outcomes", () => {
    const result = behaviourInsights([log("2026-12-10", "resisted")], "2026-12-01", "2026-12-13", "2026-12-01", "2026-12-13");
    expect(result.resistanceRate).toBeNull();
  });

  it("computes lapse-free runs and days since the last lapse", () => {
    const logs = [log("2026-12-05", "lapse"), log("2026-12-08", "lapse")];
    const result = behaviourInsights(logs, "2026-12-01", "2026-12-13", "2026-12-01", "2026-12-13");
    expect(result.daysSinceLastLapse).toBe(5);
    expect(result.longestLapseFreeDays).toBe(5);
    expect(result.messages.join(" ")).not.toMatch(/fail/i);
  });

  it("finds the most common trigger and the riskiest time", () => {
    const logs = Array.from({ length: 6 }, (_, i) => log(`2026-12-0${i + 1}`, "urge", { triggerKinds: ["boredom"] }));
    const result = behaviourInsights(logs, "2026-12-01", "2026-12-13", "2026-12-01", "2026-12-13");
    expect(result.topTriggers[0]).toEqual({ kind: "boredom", count: 6 });
    expect(result.riskiestTimeOfDay?.band).toBe("night");
  });
});

describe("focus time accepted from clients", () => {
  const start = new Date("2026-12-13T10:00:00Z");
  it("never exceeds the planned duration", () => {
    expect(acceptedSeconds(1500, start, new Date("2026-12-13T11:00:00Z"), new Date("2026-12-13T11:00:00Z"))).toBe(1500);
  });
  it("never exceeds the time the server has seen pass", () => {
    expect(acceptedSeconds(3600, start, new Date("2026-12-13T11:00:00Z"), new Date("2026-12-13T10:10:00Z"))).toBe(720);
  });
});

describe("challenge progress", () => {
  const challenge = { daily_target: 25, required_days: 5 };
  const participant = { challenge_id: "c", starts_on: "2026-12-07", ends_on: "2026-12-13", status: "active" as const };
  it("completes once enough days qualify", () => {
    const values = new Map(["2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11"].map((d) => [d, 30]));
    expect(challengeProgress(challenge, participant, values, "2026-12-11").state).toBe("completed");
  });
  it("reports not reached after the window ends", () => {
    const result = challengeProgress(challenge, participant, new Map([["2026-12-07", 30]]), "2026-12-15");
    expect(result.state).toBe("not_reached");
    expect(result.qualifyingDays).toBe(1);
  });
});

describe("report insights", () => {
  const base: PeriodNumbers = {
    days: 7,
    tasks: { planned: 20, completed: 16, completionRate: 0.8, byWeekday: [8, 2, 2, 1, 1, 1, 1] },
    routines: { scheduled: 14, completed: 7, completionRate: 0.5 },
    habits: { scheduled: 14, done: 10, consistency: 10 / 14 },
    focus: { sessions: 5, completed: 4, focusMinutes: 200, minutesByTimeOfDay: { morning: 150, afternoon: 50, evening: 0, night: 0 } },
    goals: { active: 1, milestonesCompleted: 0 },
  };

  it("only states comparisons backed by both periods", () => {
    const insights = reportInsights(base, null);
    expect(insights.some((i) => i.kind === "trend")).toBe(false);
    const previous = { ...base, tasks: { ...base.tasks, completionRate: 0.5 } };
    const withPrevious = reportInsights(base, previous);
    const trend = withPrevious.find((i) => i.kind === "trend")!;
    expect(trend.text).toContain("50%");
    expect(trend.text).toContain("80%");
  });

  it("names patterns with evidence and confidence", () => {
    const insights = reportInsights(base, null);
    const weekday = insights.find((i) => i.text.includes("Mondays"))!;
    expect(weekday.evidence).toBe("8 of 16 completed tasks");
    expect(weekday.confidence).toBe("low");
  });

  it("says when there's not enough data", () => {
    const empty: PeriodNumbers = {
      ...base,
      tasks: { planned: 0, completed: 0, completionRate: null, byWeekday: [0, 0, 0, 0, 0, 0, 0] },
      routines: { scheduled: 0, completed: 0, completionRate: null },
      habits: { scheduled: 0, done: 0, consistency: null },
      focus: { sessions: 0, completed: 0, focusMinutes: 0, minutesByTimeOfDay: {} },
    };
    expect(reportInsights(empty, null)).toHaveLength(1);
  });
});
