import type { CompleteAnswers } from "../../src/onboarding/schema.ts";

/** A student with school on weekdays and evening study time. */
export function studentAnswers(): CompleteAnswers {
  return {
    profile: { displayName: "Asha", ageRange: "16-17", timeZone: "Asia/Kolkata" },
    sleep: { usual: { wake: "06:30", sleep: "22:30" }, usualDays: [1, 2, 3, 4, 5], alternate: { wake: "08:00", sleep: "23:30" }, sleepGoalHours: 8 },
    commitments: {
      items: [{ name: "School", kind: "school", start: "08:00", end: "14:30", days: [1, 2, 3, 4, 5], travelMinutes: 30 }],
    },
    goals: {
      selected: [
        { category: "academics", label: "Improve grades" },
        { category: "fitness", label: "Get fitter" },
        { category: "reading", label: "Read more" },
      ],
      primary: { category: "academics", label: "Improve grades" },
    },
    availability: { dailyMinutes: 120, preferredWindows: ["afternoon", "evening"], varies: false },
    activities: {
      selected: [
        { key: "studying", label: "Study", goalCategory: "academics" },
        { key: "exercise", label: "Exercise", goalCategory: "fitness", sessionsPerWeek: 3 },
        { key: "reading", label: "Reading", goalCategory: "reading" },
      ],
    },
    routine_style: { feel: "moderate", blocks: "mixed" },
  };
}
