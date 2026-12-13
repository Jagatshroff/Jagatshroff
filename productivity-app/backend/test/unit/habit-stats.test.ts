import { describe, expect, it } from "vitest";
import { type HabitLike, habitStats } from "../../src/habits/stats.ts";

const daily: HabitLike = { measurement: "binary", targetValue: 1, frequency: { type: "daily" }, startDate: "2026-12-01", endDate: null };
const done = (date: string) => ({ date, value: 1, status: "done" as const });

describe("habit stats", () => {
  it("counts a streak and treats an unlogged today as pending, not missed", () => {
    const logs = ["2026-12-10", "2026-12-11", "2026-12-12"].map(done);
    const stats = habitStats(daily, logs, "2026-12-10", "2026-12-13", "2026-12-13");
    expect(stats.currentStreak).toBe(3);
    expect(stats.days.at(-1)!.state).toBe("pending");
    expect(stats.missed).toBe(0);
  });

  it("does not break a streak on an intentionally skipped day", () => {
    const logs = [done("2026-12-10"), { date: "2026-12-11", value: 0, status: "skipped" as const }, done("2026-12-12")];
    const stats = habitStats(daily, logs, "2026-12-10", "2026-12-12", "2026-12-12");
    expect(stats.currentStreak).toBe(2);
    expect(stats.skipped).toBe(1);
    expect(stats.consistency).toBe(1);
  });

  it("breaks the streak on a missed day and records it", () => {
    const logs = [done("2026-12-10"), done("2026-12-12")];
    const stats = habitStats(daily, logs, "2026-12-10", "2026-12-12", "2026-12-12");
    expect(stats.currentStreak).toBe(1);
    expect(stats.longestStreak).toBe(1);
    expect(stats.missed).toBe(1);
    expect(stats.consistency).toBeCloseTo(2 / 3);
  });

  it("only schedules the chosen weekdays", () => {
    const habit: HabitLike = { ...daily, frequency: { type: "weekdays", days: [1, 3, 5] } };
    // 2026-12-07 is a Monday
    const stats = habitStats(habit, [done("2026-12-07"), done("2026-12-09")], "2026-12-07", "2026-12-13", "2026-12-14");
    expect(stats.scheduled).toBe(3);
    expect(stats.done).toBe(2);
    expect(stats.missed).toBe(1);
  });

  it("measures count habits against the target", () => {
    const habit: HabitLike = { ...daily, measurement: "count", targetValue: 8 };
    const stats = habitStats(habit, [{ date: "2026-12-10", value: 5, status: "partial" }, { date: "2026-12-11", value: 8, status: "done" }], "2026-12-10", "2026-12-11", "2026-12-12");
    expect(stats.partial).toBe(1);
    expect(stats.done).toBe(1);
  });

  it("evaluates times-per-week habits by week", () => {
    const habit: HabitLike = { ...daily, startDate: "2026-11-30", frequency: { type: "times_per_week", count: 2 } };
    const logs = [done("2026-11-30"), done("2026-12-02"), done("2026-12-08")];
    const stats = habitStats(habit, logs, "2026-11-30", "2026-12-13", "2026-12-14");
    expect(stats.streakUnit).toBe("week");
    expect(stats.done).toBe(1);
    expect(stats.missed).toBe(1);
  });

  it("ignores days before the habit started", () => {
    const stats = habitStats({ ...daily, startDate: "2026-12-12" }, [], "2026-12-10", "2026-12-13", "2026-12-14");
    expect(stats.scheduled).toBe(2);
  });
});
