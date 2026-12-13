import type { FastifyInstance } from "fastify";
import type { Client } from "../db/pool.ts";
import { type AppDeps, type AuthContext, idParam, parse, requireAuth, today, userTx } from "../http/context.ts";
import { AppError, notFound } from "../http/errors.ts";
import { addDays, toMinutes } from "../lib/time.ts";
import { loadAnswers } from "../onboarding/routes.ts";
import type { CompleteAnswers } from "../onboarding/schema.ts";
import { reviewAnswers } from "../onboarding/validate.ts";
import { MATERIALIZE_DAYS, materializeInstances } from "../tasks/recurrence.ts";
import { buildWeek } from "./day-model.ts";
import { generatePlan } from "./generate.ts";
import { PlanProposal } from "./proposal.ts";
import { validateProposal } from "./validate-proposal.ts";

interface PlanRow {
  id: string;
  status: string;
  title: string;
  summary: string;
  primary_goal: string;
  secondary_goals: string[];
  daily_available_minutes: number;
  routine_style: string;
  source: string;
  proposal: unknown;
  warnings: unknown;
  created_at: Date;
  approved_at: Date | null;
}

const PLAN_COLUMNS = `id, status, title, summary, primary_goal, secondary_goals, daily_available_minutes,
  routine_style, source, proposal, warnings, created_at, approved_at`;

function toPlan(row: PlanRow) {
  return {
    id: row.id,
    status: row.status,
    title: row.title,
    summary: row.summary,
    primaryGoal: row.primary_goal,
    secondaryGoals: row.secondary_goals,
    dailyAvailableMinutes: row.daily_available_minutes,
    routineStyle: row.routine_style,
    source: row.source,
    proposal: row.proposal,
    warnings: row.warnings,
    createdAt: row.created_at,
    approvedAt: row.approved_at,
  };
}

async function completedAnswers(client: Client, userId: string): Promise<CompleteAnswers> {
  const review = reviewAnswers(await loadAnswers(client, userId));
  if (!review.ok || !review.answers) {
    throw new AppError("unprocessable", "Finish onboarding before generating a plan.", review.errors);
  }
  return review.answers;
}

async function aiAllowed(client: Client, deps: AppDeps, auth: AuthContext): Promise<boolean> {
  if (!deps.planAi) return false;
  const usage = await client.query<{ requests: number; output_tokens: number }>(
    "SELECT requests, output_tokens FROM ai_usage WHERE user_id = $1 AND usage_date = $2",
    [auth.userId, today(deps, auth)],
  );
  const row = usage.rows[0];
  return (
    !row ||
    (row.requests < deps.config.AI_DAILY_REQUESTS_PER_USER && row.output_tokens < deps.config.AI_DAILY_OUTPUT_TOKENS_PER_USER)
  );
}

const ROUTINE_BUCKETS = [
  { name: "Morning routine", before: 12 * 60 },
  { name: "Afternoon routine", before: 17 * 60 },
  { name: "Evening routine", before: 24 * 60 },
];

export function planRoutes(app: FastifyInstance, deps: AppDeps) {
  app.post(
    "/v1/plans/generate",
    { config: { rateLimit: { max: 10, timeWindow: "1 hour" } } },
    async (request, reply) => {
      const auth = requireAuth(request);
      // Read inputs, then call the AI outside any transaction so no database
      // connection is held while waiting on the network.
      const { answers, allowed } = await userTx(deps, auth, async (client) => ({
        answers: await completedAnswers(client, auth.userId),
        allowed: await aiAllowed(client, deps, auth),
      }));
      const week = buildWeek(answers);
      const outcome = await generatePlan(answers, week, deps.planAi, allowed);
      const { plan } = outcome;
      request.log.info(
        { source: plan.source, aiAttempts: outcome.aiAttempts, aiFailure: outcome.aiFailure, usage: outcome.usage },
        "plan generated",
      );
      const row = await userTx(deps, auth, async (client) => {
        if (outcome.aiAttempts > 0) {
          await client.query(
            `INSERT INTO ai_usage (user_id, usage_date, requests, input_tokens, output_tokens) VALUES ($1, $2, $3, $4, $5)
             ON CONFLICT (user_id, usage_date) DO UPDATE SET requests = ai_usage.requests + EXCLUDED.requests,
               input_tokens = ai_usage.input_tokens + EXCLUDED.input_tokens,
               output_tokens = ai_usage.output_tokens + EXCLUDED.output_tokens`,
            [auth.userId, today(deps, auth), outcome.aiAttempts, outcome.usage.inputTokens, outcome.usage.outputTokens],
          );
        }
        // Earlier unapproved drafts are superseded; approved plans are never touched here.
        await client.query("DELETE FROM plans WHERE user_id = $1 AND status = 'draft'", [auth.userId]);
        const averageBudget = Math.round(week.reduce((sum, day) => sum + day.budgetMinutes, 0) / 7);
        const inserted = await client.query<PlanRow>(
          `INSERT INTO plans (user_id, title, summary, primary_goal, secondary_goals, daily_available_minutes, routine_style,
                              source, generator_version, proposal, warnings)
           VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11) RETURNING ${PLAN_COLUMNS}`,
          [
            auth.userId,
            plan.proposal.title,
            plan.proposal.summary,
            answers.goals.primary.label,
            answers.goals.selected.filter((goal) => goal.label !== answers.goals.primary.label).map((goal) => goal.label),
            averageBudget,
            answers.routine_style.feel,
            plan.source,
            plan.generatorVersion,
            JSON.stringify(plan.proposal),
            JSON.stringify({ conflicts: plan.conflicts, messages: plan.warnings }),
          ],
        );
        return inserted.rows[0]!;
      });
      reply.status(201);
      return toPlan(row);
    },
  );

  app.get("/v1/plans/current", async (request) => {
    const auth = requireAuth(request);
    return userTx(deps, auth, async (client) => {
      const active = await client.query<PlanRow>(
        `SELECT ${PLAN_COLUMNS} FROM plans WHERE user_id = $1 AND status = 'active'`,
        [auth.userId],
      );
      const draft = await client.query<PlanRow>(
        `SELECT ${PLAN_COLUMNS} FROM plans WHERE user_id = $1 AND status = 'draft' ORDER BY created_at DESC LIMIT 1`,
        [auth.userId],
      );
      return {
        active: active.rows[0] ? toPlan(active.rows[0]) : null,
        draft: draft.rows[0] ? toPlan(draft.rows[0]) : null,
      };
    });
  });

  app.get("/v1/plans/:id", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    return userTx(deps, auth, async (client) => {
      const result = await client.query<PlanRow>(`SELECT ${PLAN_COLUMNS} FROM plans WHERE id = $1 AND user_id = $2`, [
        id,
        auth.userId,
      ]);
      if (!result.rows[0]) throw notFound("Plan");
      return toPlan(result.rows[0]);
    });
  });

  // User edits to a draft. The edited plan is re-validated against the real constraints.
  app.put("/v1/plans/:id/proposal", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    const proposal = parse(PlanProposal, (request.body as { proposal?: unknown } | null)?.proposal);
    return userTx(deps, auth, async (client) => {
      const existing = await client.query<{ status: string }>(
        "SELECT status FROM plans WHERE id = $1 AND user_id = $2 FOR UPDATE",
        [id, auth.userId],
      );
      if (!existing.rows[0]) throw notFound("Plan");
      if (existing.rows[0].status !== "draft") {
        throw new AppError("conflict", "This plan is already approved. Edit your routines and tasks instead.");
      }
      const answers = await completedAnswers(client, auth.userId);
      const problems = validateProposal(proposal, answers, buildWeek(answers));
      if (problems.length > 0) {
        throw new AppError("unprocessable", "These changes don't fit your schedule.", problems.map((message) => ({ message })));
      }
      const updated = await client.query<PlanRow>(
        `UPDATE plans SET proposal = $3, title = $4, summary = $5 WHERE id = $1 AND user_id = $2 RETURNING ${PLAN_COLUMNS}`,
        [id, auth.userId, JSON.stringify(proposal), proposal.title, proposal.summary],
      );
      return toPlan(updated.rows[0]!);
    });
  });

  app.post("/v1/plans/:id/approve", async (request) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    return userTx(deps, auth, async (client) => {
      const existing = await client.query<PlanRow>(
        `SELECT ${PLAN_COLUMNS} FROM plans WHERE id = $1 AND user_id = $2 FOR UPDATE`,
        [id, auth.userId],
      );
      const plan = existing.rows[0];
      if (!plan) throw notFound("Plan");
      if (plan.status === "active") return { plan: toPlan(plan), replacedPlanId: null };
      if (plan.status !== "draft") throw new AppError("conflict", "This plan can no longer be approved.");

      const answers = await completedAnswers(client, auth.userId);
      const problems = validateProposal(plan.proposal, answers, buildWeek(answers));
      if (problems.length > 0) {
        throw new AppError(
          "unprocessable",
          "Your schedule changed since this plan was made. Generate a new plan.",
          problems.map((message) => ({ message })),
        );
      }
      const proposal = plan.proposal as PlanProposal;
      const startDate = today(deps, auth);

      // Retire the previous plan: its routines and generated tasks are archived
      // and only its future, untouched instances are cancelled. Tasks the user
      // created themselves are never affected.
      const previous = await client.query<{ id: string }>(
        "UPDATE plans SET status = 'archived', archived_at = now() WHERE user_id = $1 AND status = 'active' RETURNING id",
        [auth.userId],
      );
      const replacedPlanId = previous.rows[0]?.id ?? null;
      if (replacedPlanId) {
        await client.query("UPDATE routines SET archived_at = now() WHERE plan_id = $1 AND archived_at IS NULL", [replacedPlanId]);
        await client.query(
          `UPDATE task_instances SET status = 'cancelled', updated_at = now()
            WHERE task_id IN (SELECT id FROM tasks WHERE plan_id = $1) AND status = 'pending' AND scheduled_date >= $2`,
          [replacedPlanId, startDate],
        );
        await client.query("UPDATE tasks SET archived_at = now() WHERE plan_id = $1 AND archived_at IS NULL", [replacedPlanId]);
      }

      const routineIds = new Map<string, string>();
      const activityIds = new Map<string, string>();
      const sorted = [...proposal.activities].sort((a, b) => toMinutes(a.startTime) - toMinutes(b.startTime));
      for (const activity of sorted) {
        const bucket = ROUTINE_BUCKETS.find((b) => toMinutes(activity.startTime) < b.before)!;
        let routineId = routineIds.get(bucket.name);
        if (!routineId) {
          const routine = await client.query<{ id: string }>(
            "INSERT INTO routines (user_id, plan_id, name, position) VALUES ($1, $2, $3, $4) RETURNING id",
            [auth.userId, id, bucket.name, ROUTINE_BUCKETS.indexOf(bucket)],
          );
          routineId = routine.rows[0]!.id;
          routineIds.set(bucket.name, routineId);
        }
        const position = [...activityIds.keys()].length;
        const inserted = await client.query<{ id: string }>(
          `INSERT INTO routine_activities (routine_id, user_id, name, description, start_time, end_time, days, goal_category, position)
           VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9) RETURNING id`,
          [
            routineId,
            auth.userId,
            activity.name,
            activity.description,
            activity.startTime,
            activity.endTime,
            activity.days,
            activity.goalCategory,
            position,
          ],
        );
        activityIds.set(activity.ref, inserted.rows[0]!.id);
      }

      const goal = await client.query<{ id: string }>(
        `INSERT INTO goals (user_id, name, description, category, measurement, priority)
         VALUES ($1, $2, $3, $4, 'milestones', 'high') RETURNING id`,
        [auth.userId, plan.primary_goal, "Your top priority from onboarding.", goalCategoryFor(answers.goals.primary.category)],
      );
      const goalId = goal.rows[0]!.id;
      for (const [index, milestone] of proposal.milestones.entries()) {
        await client.query(
          "INSERT INTO goal_milestones (goal_id, user_id, title, target_date, position) VALUES ($1, $2, $3, $4, $5)",
          [goalId, auth.userId, milestone.title, addDays(startDate, milestone.weekOffset * 7), index],
        );
      }

      for (const task of proposal.tasks) {
        const activity = proposal.activities.find((a) => a.ref === task.activityRef)!;
        await client.query(
          `INSERT INTO tasks (user_id, plan_id, routine_activity_id, goal_id, title, description, category, priority,
                              estimated_minutes, start_date, start_time, recurrence)
           VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12)`,
          [
            auth.userId,
            id,
            activityIds.get(task.activityRef),
            activity.goalCategory === answers.goals.primary.category ? goalId : null,
            task.title,
            task.description,
            task.category,
            task.priority,
            task.estimatedMinutes,
            startDate,
            activity.startTime,
            JSON.stringify({ freq: "weekly", days: activity.days }),
          ],
        );
      }
      await materializeInstances(client, auth.userId, addDays(startDate, MATERIALIZE_DAYS - 1));

      const approved = await client.query<PlanRow>(
        `UPDATE plans SET status = 'active', approved_at = now() WHERE id = $1 RETURNING ${PLAN_COLUMNS}`,
        [id],
      );
      return { plan: toPlan(approved.rows[0]!), replacedPlanId };
    });
  });
}

function goalCategoryFor(onboardingCategory: string): string {
  const map: Record<string, string> = {
    academics: "academic",
    fitness: "fitness",
    personal_development: "personal_development",
    reading: "reading",
    skill_development: "skill",
    career: "career",
    creativity: "creative",
    productivity: "personal_development",
  };
  return map[onboardingCategory] ?? "other";
}

