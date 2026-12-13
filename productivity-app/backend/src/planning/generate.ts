import type { PlanAi, AiUsage } from "../ai/planner-ai.ts";
import type { CompleteAnswers } from "../onboarding/schema.ts";
import type { DayModel } from "./day-model.ts";
import type { GeneratedPlan, PlanProposal } from "./proposal.ts";
import { generateRulesPlan } from "./rules-planner.ts";
import { validateProposal } from "./validate-proposal.ts";

export const AI_PLANNER_VERSION = "ai-1.0";

export interface GenerationOutcome {
  plan: GeneratedPlan;
  usage: AiUsage;
  aiAttempts: number;
  aiFailure: string | null;
}

/**
 * Rules plan first (always valid, always available). If AI is enabled and the
 * user is within quota, ask the AI to improve it; validate the result, allow
 * one repair round, and fall back to the rules plan if it still fails.
 * Unchecked AI output never leaves this function.
 */
export async function generatePlan(
  answers: CompleteAnswers,
  week: DayModel[],
  ai: PlanAi | null,
  aiAllowed: boolean,
): Promise<GenerationOutcome> {
  const baseline = generateRulesPlan(answers, week);
  const usage: AiUsage = { inputTokens: 0, outputTokens: 0 };
  const baselineProblems = validateProposal(baseline.proposal, answers, week);
  if (baselineProblems.length > 0) {
    // A rules plan that fails validation is a bug; surface it rather than store it.
    throw new Error(`rules planner produced an invalid plan: ${baselineProblems.join("; ")}`);
  }
  if (!ai || !aiAllowed || baseline.proposal.activities.length === 0) {
    return { plan: baseline, usage, aiAttempts: 0, aiFailure: ai && !aiAllowed ? "quota" : null };
  }

  let problems: string[] | undefined;
  let failure = "invalid_output";
  for (let attempt = 1; attempt <= 2; attempt++) {
    const result = await ai.propose(answers, week, baseline.proposal, problems);
    usage.inputTokens += result.usage.inputTokens;
    usage.outputTokens += result.usage.outputTokens;
    if (!result.ok) {
      failure = result.reason;
      break;
    }
    const found = validateProposal(result.proposal, answers, week);
    if (found.length === 0) {
      return {
        plan: {
          proposal: result.proposal as PlanProposal,
          source: "ai",
          generatorVersion: AI_PLANNER_VERSION,
          conflicts: baseline.conflicts,
          warnings: baseline.warnings.filter((warning) => !warning.includes("outside the times")),
        },
        usage,
        aiAttempts: attempt,
        aiFailure: null,
      };
    }
    problems = found.slice(0, 20);
    failure = "failed_validation";
  }
  return {
    plan: {
      ...baseline,
      warnings: [
        ...baseline.warnings,
        failure === "failed_validation" || failure === "invalid_output" || failure === "unparseable" || failure === "truncated"
          ? "The AI planner couldn't produce a plan that fits all your constraints, so this plan was built by our scheduling rules instead."
          : "AI planning wasn't available just now, so this plan was built by our scheduling rules. You can regenerate later.",
      ],
    },
    usage,
    aiAttempts: problems ? 2 : 1,
    aiFailure: failure,
  };
}
