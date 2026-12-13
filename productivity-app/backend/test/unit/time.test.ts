import { describe, expect, it } from "vitest";
import { addDays, daysBetween, endOfMonth, isValidDate, isValidTimeZone, isoDayOfWeek, localDate, startOfWeek, toMinutes } from "../../src/lib/time.ts";

describe("time helpers", () => {
  it("converts clock times to minutes", () => {
    expect(toMinutes("00:00")).toBe(0);
    expect(toMinutes("07:30")).toBe(450);
  });

  it("accepts IANA zones including aliases, and rejects offsets", () => {
    expect(isValidTimeZone("Asia/Kolkata")).toBe(true);
    expect(isValidTimeZone("America/Argentina/Buenos_Aires")).toBe(true);
    expect(isValidTimeZone("UTC")).toBe(true);
    expect(isValidTimeZone("+05:30")).toBe(false);
    expect(isValidTimeZone("Mars/Olympus")).toBe(false);
  });

  it("computes local dates in the user's zone, not the server's", () => {
    const instant = new Date("2026-03-01T20:30:00Z");
    expect(localDate(instant, "UTC")).toBe("2026-03-01");
    expect(localDate(instant, "Asia/Kolkata")).toBe("2026-03-02");
    expect(localDate(instant, "America/Los_Angeles")).toBe("2026-03-01");
  });

  it("handles calendar arithmetic across month, year and leap boundaries", () => {
    expect(addDays("2028-02-28", 1)).toBe("2028-02-29");
    expect(addDays("2026-12-31", 1)).toBe("2027-01-01");
    expect(daysBetween("2026-01-01", "2026-12-31")).toBe(364);
    expect(endOfMonth("2028-02-10")).toBe("2028-02-29");
    expect(isValidDate("2026-02-30")).toBe(false);
  });

  it("uses ISO weekdays with Monday as 1", () => {
    expect(isoDayOfWeek("2026-12-14")).toBe(1);
    expect(isoDayOfWeek("2026-12-13")).toBe(7);
    expect(startOfWeek("2026-12-13")).toBe("2026-12-07");
  });
});
