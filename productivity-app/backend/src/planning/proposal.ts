import { z } from "zod";
import { TIME_PATTERN } from "../lib/time.ts";

/**
 * The structured plan proposal. Produced by the rules planner or the AI
 * planner, always checked by validateProposal() before it is stored, and only
 * turned into routines/tasks when the user approves it.
 */
export const ProposedActivity = z.object({
  ref: z.string().regex(/^a\d{1,3}$/).describe("Unique reference such as a1, a2"),
  activityKey: z.string().describe("Key of one of the user's selected activities"),
  name: z.string().min(1).max(80),
  description: z.string().min(1).max(300),
  startTime: z.string().regex(TIME_PATTERN).describe("Local start time HH:MM"),
  endTime: z.string().regex(TIME_PATTERN).describe("Local end time HH:MM, same day"),
  days: z.array(z.number().int().min(1).max(7)).min(1).max(7).describe("ISO weekdays, 1 = Monday"),
  goalCategory: z.string().max(40).nullable(),
});
export type ProposedActivity = z.infer<typeof ProposedActivity>;

export const ProposedTask = z.object({
  title: z.string().min(1).max(140),
  description: z.string().max(500),
  activityRef: z.string().describe("ref of the activity this task belongs to"),
  estimatedMinutes: z.number().int().min(5).max(240),
  priority: z.enum(["low", "medium", "high", "critical"]),
  category: z.string().min(1).max(40),
});
export type ProposedTask = z.infer<typeof ProposedTask>;

export const ProposedTarget = z.object({
  label: z.string().min(1).max(100),
  period: z.enum(["day", "week"]),
  value: z.number().min(1).max(10_000),
  unit: z.string().min(1).max(30),
});

export const ProposedMilestone = z.object({
  title: z.string().min(1).max(100),
  weekOffset: z.number().int().min(1).max(52).describe("Weeks after approval when this milestone is due"),
});

export const PlanProposal = z.object({
  title: z.string().min(1).max(100),
  summary: z.string().min(1).max(600),
  activities: z.array(ProposedActivity).max(40),
  tasks: z.array(ProposedTask).max(60),
  targets: z.array(ProposedTarget).max(10),
  milestones: z.array(ProposedMilestone).max(8),
});
export type PlanProposal = z.infer<typeof PlanProposal>;

export interface PlanConflict {
  day: number;
  requestedMinutes: number;
  availableMinutes: number;
  suggestedMinutes: number;
  reason: string;
}

export interface GeneratedPlan {
  proposal: PlanProposal;
  source: "ai" | "rules";
  generatorVersion: string;
  conflicts: PlanConflict[];
  warnings: string[];
}
