import Anthropic from "@anthropic-ai/sdk";
import { betaZodOutputFormat } from "@anthropic-ai/sdk/helpers/beta/zod";
import type { CompleteAnswers } from "../onboarding/schema.ts";
import { type DayModel, describe, preferredFree } from "../planning/day-model.ts";
import { PlanProposal } from "../planning/proposal.ts";

export interface AiUsage {
  inputTokens: number;
  outputTokens: number;
}

export type AiResult = { ok: true; proposal: unknown; usage: AiUsage } | { ok: false; reason: string; usage: AiUsage };

export interface PlanAi {
  /** Proposes a plan. `problems` (from a previous attempt) asks for a corrected plan. */
  propose(answers: CompleteAnswers, week: DayModel[], baseline: PlanProposal, problems?: string[]): Promise<AiResult>;
}

const SYSTEM_PROMPT = `You design realistic weekly routines for a productivity app used by teenagers and adults.

You receive a person's real constraints as JSON: for each weekday, their waking window, fixed commitments (already including travel time), the free time that is left, the free time inside the times of day they prefer, and how many minutes per day they want to spend on personal goals. You also receive the activities they chose, their goals with one top priority, how structured they want the routine to feel, and a baseline plan made by a rules engine that already satisfies every constraint.

Return an improved plan in the required JSON format. Hard rules (a plan that breaks any of them is rejected automatically):
- Schedule only the activities the person chose; use each activity's "key" as activityKey.
- Every session must sit inside that day's free time (never overlapping a commitment, never outside the waking window, never crossing midnight).
- Sessions on the same day must not overlap. Leave breaks of at least 10 minutes between sessions.
- The total planned minutes on a day must not exceed that day's minutes for goals. Do not fill every free minute.
- Sessions last 10 to 240 minutes. Times are HH:MM in 24-hour format. Days are ISO weekday numbers (1 = Monday).
- Every task must reference an activity by its ref and must fit inside that session's length.
- Do not invent commitments, appointments, school, work or medical advice.

Make the plan specific and kind: clear session names, short practical descriptions, tasks that are concrete first steps toward the top priority, and modest targets. Prefer the person's preferred times of day. Keep the language plain and encouraging, without pressure or guilt.`;

function toPrompt(answers: CompleteAnswers, week: DayModel[], baseline: PlanProposal) {
  return {
    week: week.map((day) => ({
      isoDay: day.day,
      wakingWindow: describe({ start: day.wake, end: day.awakeEnd }),
      commitmentsIncludingTravel: day.busy.map(describe),
      freeTime: day.free.map(describe),
      freeTimeInPreferredWindows: preferredFree(day).map(describe),
      minutesForGoals: day.budgetMinutes,
    })),
    activities: answers.activities.selected.map((activity) => ({
      key: activity.key,
      label: activity.label,
      goalCategory: activity.goalCategory ?? null,
      minutesPerSession: activity.minutesPerSession ?? null,
      sessionsPerWeek: activity.sessionsPerWeek ?? null,
    })),
    goals: answers.goals.selected.map((goal) => goal.label),
    topPriority: answers.goals.primary.label,
    routineFeel: answers.routine_style.feel,
    blockStyle: answers.routine_style.blocks,
    preferredTimesOfDay: answers.availability.preferredWindows,
    baselinePlan: baseline,
  };
}

/**
 * Claude-backed planner. Only non-identifying scheduling data is sent: no
 * name, age, time zone, notes or Break the Cycle data. Output is constrained
 * by a JSON schema and then independently validated by validateProposal().
 */
export function createClaudePlanAi(options: { apiKey: string; model: string; timeoutMs: number }): PlanAi {
  const client = new Anthropic({ apiKey: options.apiKey, timeout: options.timeoutMs, maxRetries: 2 });
  return {
    async propose(answers, week, baseline, problems) {
      const usage: AiUsage = { inputTokens: 0, outputTokens: 0 };
      const content =
        `Constraints and baseline:\n${JSON.stringify(toPrompt(answers, week, baseline))}` +
        (problems && problems.length > 0
          ? `\n\nYour previous plan was rejected for these reasons. Return a corrected plan:\n- ${problems.join("\n- ")}`
          : "");
      try {
        const response = await client.beta.messages.parse({
          model: options.model,
          max_tokens: 16000,
          betas: ["server-side-fallback-2026-07-01"],
          fallbacks: "default",
          system: SYSTEM_PROMPT,
          output_config: { effort: "medium", format: betaZodOutputFormat(PlanProposal) },
          messages: [{ role: "user", content }],
        });
        usage.inputTokens = response.usage.input_tokens;
        usage.outputTokens = response.usage.output_tokens;
        if (response.stop_reason === "refusal") return { ok: false, reason: "refused", usage };
        if (response.stop_reason === "max_tokens") return { ok: false, reason: "truncated", usage };
        if (!response.parsed_output) return { ok: false, reason: "unparseable", usage };
        return { ok: true, proposal: response.parsed_output, usage };
      } catch (error) {
        if (error instanceof Anthropic.RateLimitError) return { ok: false, reason: "rate_limited", usage };
        if (error instanceof Anthropic.APIConnectionTimeoutError) return { ok: false, reason: "timeout", usage };
        if (error instanceof Anthropic.APIConnectionError) return { ok: false, reason: "network", usage };
        if (error instanceof Anthropic.APIError) return { ok: false, reason: `api_${error.status ?? "error"}`, usage };
        return { ok: false, reason: "invalid_output", usage };
      }
    },
  };
}
