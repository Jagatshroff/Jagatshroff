import { describe, expect, it } from "vitest";
import { competitionRanks, rewardFor } from "../../src/leaderboard/scoring.ts";

const config = { POINTS_PER_TASK: 10, MAX_REWARDED_TASKS_PER_DAY: 30, COMPLETION_GRACE_DAYS: 2 };

describe("reward rule", () => {
  it("awards 10 points for a task scheduled today", () => {
    expect(rewardFor(config, "2026-12-13", "2026-12-13", 0)).toEqual({ points: 10, reason: null });
  });
  it("gives nothing for future tasks", () => {
    expect(rewardFor(config, "2026-12-14", "2026-12-13", 0)).toEqual({ points: 0, reason: "future_date" });
  });
  it("allows a short grace window for offline completions", () => {
    expect(rewardFor(config, "2026-12-11", "2026-12-13", 0).points).toBe(10);
    expect(rewardFor(config, "2026-12-10", "2026-12-13", 0)).toEqual({ points: 0, reason: "outside_window" });
  });
  it("stops rewarding after the daily cap", () => {
    expect(rewardFor(config, "2026-12-13", "2026-12-13", 29).points).toBe(10);
    expect(rewardFor(config, "2026-12-13", "2026-12-13", 30)).toEqual({ points: 0, reason: "daily_limit" });
  });
});

describe("competition ranking", () => {
  it("shares ranks on ties and skips the following ranks", () => {
    expect(competitionRanks([50, 40, 40, 30])).toEqual([1, 2, 2, 4]);
    expect(competitionRanks([10, 10, 10])).toEqual([1, 1, 1]);
    expect(competitionRanks([])).toEqual([]);
    expect(competitionRanks([0])).toEqual([1]);
  });
});
