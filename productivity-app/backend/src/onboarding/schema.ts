import { z } from "zod";
import { displayName } from "../lib/text.ts";
import { TIME_PATTERN, isValidTimeZone, toMinutes } from "../lib/time.ts";

export const SECTIONS = [
  "profile",
  "sleep",
  "commitments",
  "goals",
  "availability",
  "activities",
  "routine_style",
  "challenges",
  "notifications",
] as const;
export type Section = (typeof SECTIONS)[number];
export const REQUIRED_SECTIONS: Section[] = [
  "profile",
  "sleep",
  "commitments",
  "goals",
  "availability",
  "activities",
  "routine_style",
];

const time = z.string().regex(TIME_PATTERN, "Use a time like 07:30.");
const isoDay = z.number().int().min(1).max(7);
const days = z
  .array(isoDay)
  .min(1, "Pick at least one day.")
  .max(7)
  .transform((value) => [...new Set(value)].sort((a, b) => a - b));
const text = (max: number) => z.string().trim().min(1, "This can't be empty.").max(max);

export const GOAL_CATEGORIES = [
  "academics",
  "fitness",
  "personal_development",
  "reading",
  "skill_development",
  "career",
  "creativity",
  "productivity",
  "other",
] as const;
export const WINDOWS = ["morning", "afternoon", "evening", "night"] as const;
export const ACTIVITY_KEYS = ["studying", "exercise", "reading", "skill", "quiet_time", "project", "custom"] as const;
export const AGE_RANGES = ["13-15", "16-17", "18-24", "25-34", "35-44", "45-54", "55+"] as const;

export const ProfileAnswers = z.object({
  displayName: displayName,
  ageRange: z.enum(AGE_RANGES),
  timeZone: z.string().refine(isValidTimeZone, "Choose a valid time zone."),
  avatarUrl: z.url({ protocol: /^https$/ }).max(500).optional(),
});

const SleepWindow = z.object({ wake: time, sleep: time });

export const SleepAnswers = z
  .object({
    usual: SleepWindow,
    usualDays: days,
    alternate: SleepWindow.optional(),
    sleepGoalHours: z.number().min(4).max(12),
  })
  .superRefine((value, ctx) => {
    if (value.usualDays.length < 7 && !value.alternate) {
      ctx.addIssue({
        code: "custom",
        path: ["alternate"],
        message: "Tell us your wake and sleep times for the other days.",
      });
    }
    for (const [key, window] of [
      ["usual", value.usual],
      ["alternate", value.alternate],
    ] as const) {
      if (window && window.wake === window.sleep) {
        ctx.addIssue({ code: "custom", path: [key, "sleep"], message: "Wake and sleep times can't be the same." });
      }
    }
  });

export const COMMITMENT_KINDS = ["school", "work", "college", "class", "tuition", "appointment", "other"] as const;

export const Commitment = z
  .object({
    name: text(80),
    kind: z.enum(COMMITMENT_KINDS),
    start: time,
    end: time,
    days,
    location: z.string().trim().max(120).optional(),
    travelMinutes: z.number().int().min(0).max(240).default(0),
  })
  .refine((value) => toMinutes(value.end) > toMinutes(value.start), {
    path: ["end"],
    message: "The end time must be after the start time.",
  })
  .refine((value) => toMinutes(value.end) - toMinutes(value.start) >= 10, {
    path: ["end"],
    message: "A commitment must last at least 10 minutes.",
  });
export type Commitment = z.infer<typeof Commitment>;

export const CommitmentsAnswers = z.object({ items: z.array(Commitment).max(30) });

const GoalChoice = z.object({ category: z.enum(GOAL_CATEGORIES), label: text(80) });

export const GoalsAnswers = z
  .object({
    selected: z.array(GoalChoice).min(1, "Choose at least one area to improve.").max(12),
    primary: GoalChoice,
  })
  .superRefine((value, ctx) => {
    const keys = value.selected.map((goal) => `${goal.category}:${goal.label.toLowerCase()}`);
    if (new Set(keys).size !== keys.length) {
      ctx.addIssue({ code: "custom", path: ["selected"], message: "Each goal can only be added once." });
    }
    const primaryKey = `${value.primary.category}:${value.primary.label.toLowerCase()}`;
    if (!keys.includes(primaryKey)) {
      ctx.addIssue({ code: "custom", path: ["primary"], message: "Your top priority must be one of your selected goals." });
    }
  });

export const AvailabilityAnswers = z
  .object({
    dailyMinutes: z.number().int().min(10, "Plan at least 10 minutes a day.").max(720),
    preferredWindows: z.array(z.enum(WINDOWS)).min(1, "Choose at least one time of day."),
    varies: z.boolean(),
    perDayMinutes: z.record(z.enum(["1", "2", "3", "4", "5", "6", "7"]), z.number().int().min(0).max(720)).optional(),
  })
  .superRefine((value, ctx) => {
    if (value.varies && (!value.perDayMinutes || Object.keys(value.perDayMinutes).length === 0)) {
      ctx.addIssue({ code: "custom", path: ["perDayMinutes"], message: "Set your time for the days that differ." });
    }
  });

export const Activity = z.object({
  key: z.enum(ACTIVITY_KEYS),
  label: text(60),
  goalCategory: z.enum(GOAL_CATEGORIES).optional(),
  minutesPerSession: z.number().int().min(10).max(180).optional(),
  sessionsPerWeek: z.number().int().min(1).max(7).optional(),
});
export type Activity = z.infer<typeof Activity>;

export const ActivitiesAnswers = z
  .object({ selected: z.array(Activity).min(1, "Choose at least one activity.").max(10) })
  .refine((value) => new Set(value.selected.map((activity) => activity.label.toLowerCase())).size === value.selected.length, {
    path: ["selected"],
    message: "Each activity can only be added once.",
  });

export const RoutineStyleAnswers = z.object({
  feel: z.enum(["flexible", "moderate", "structured"]),
  blocks: z.enum(["fixed", "flexible", "mixed"]),
});

export const ChallengesAnswers = z.object({
  areas: z
    .array(z.enum(["consistency", "procrastination", "focus", "screen_time", "sleep_schedule", "exercise", "organisation"]))
    .max(7),
});

export const NotificationsAnswers = z.object({
  tasks: z.boolean(),
  routines: z.boolean(),
  habits: z.boolean(),
  focus: z.boolean(),
});

export const SECTION_SCHEMAS = {
  profile: ProfileAnswers,
  sleep: SleepAnswers,
  commitments: CommitmentsAnswers,
  goals: GoalsAnswers,
  availability: AvailabilityAnswers,
  activities: ActivitiesAnswers,
  routine_style: RoutineStyleAnswers,
  challenges: ChallengesAnswers,
  notifications: NotificationsAnswers,
} satisfies Record<Section, z.ZodType>;

export interface CompleteAnswers {
  profile: z.infer<typeof ProfileAnswers>;
  sleep: z.infer<typeof SleepAnswers>;
  commitments: z.infer<typeof CommitmentsAnswers>;
  goals: z.infer<typeof GoalsAnswers>;
  availability: z.infer<typeof AvailabilityAnswers>;
  activities: z.infer<typeof ActivitiesAnswers>;
  routine_style: z.infer<typeof RoutineStyleAnswers>;
  challenges?: z.infer<typeof ChallengesAnswers>;
  notifications?: z.infer<typeof NotificationsAnswers>;
}
