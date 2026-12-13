import { describe, expect, it } from "vitest";
import { occurrences } from "../../src/tasks/recurrence.ts";

describe("recurrence", () => {
  it("returns a one-off task's date only inside the window", () => {
    expect(occurrences("2026-12-13", null, "2026-12-01", "2026-12-31")).toEqual(["2026-12-13"]);
    expect(occurrences("2026-12-13", null, "2026-12-14", "2026-12-31")).toEqual([]);
  });
  it("expands weekly recurrences on the chosen weekdays", () => {
    expect(occurrences("2026-12-07", { freq: "weekly", days: [1, 3] }, "2026-12-07", "2026-12-13")).toEqual(["2026-12-07", "2026-12-09"]);
  });
  it("honours the start date and until date", () => {
    expect(occurrences("2026-12-10", { freq: "daily", until: "2026-12-12" }, "2026-12-01", "2026-12-31")).toEqual([
      "2026-12-10",
      "2026-12-11",
      "2026-12-12",
    ]);
  });
});
