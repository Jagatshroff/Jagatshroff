import { afterAll, describe, expect, it } from "vitest";
import type { PlanAi } from "../../src/ai/planner-ai.ts";
import { type TestContext, createTestApp, signIn } from "../helpers.ts";
import { studentAnswers } from "../fixtures/answers.ts";

const contexts: TestContext[] = [];
afterAll(async () => {
  for (const ctx of contexts) await ctx.close();
});

async function setup(planAi: PlanAi | null = null) {
  const ctx = await createTestApp({ planAi });
  ctx.clock.now = new Date("2026-12-13T09:00:00Z");
  contexts.push(ctx);
  const user = await signIn(ctx, { profile: false });
  return { ctx, user };
}

async function completeOnboarding(user: Awaited<ReturnType<typeof signIn>>) {
  const answers = studentAnswers();
  for (const [section, value] of Object.entries(answers)) {
    const saved = await user.call("PUT", `/v1/onboarding/sections/${section}`, { answers: value, currentStep: section });
    expect(saved.status, `${section}: ${JSON.stringify(saved.body)}`).toBe(200);
  }
  const review = await user.call("POST", "/v1/onboarding/review", {});
  expect(review.body.ok).toBe(true);
  const done = await user.call("POST", "/v1/onboarding/complete", {});
  expect(done.status).toBe(200);
}

describe("onboarding to approved plan", () => {
  it("resumes onboarding where the user left off", async () => {
    const { user } = await setup();
    await user.call("PUT", "/v1/onboarding/sections/profile", { answers: studentAnswers().profile, currentStep: "sleep" });
    const state = await user.call("GET", "/v1/onboarding");
    expect(state.body.currentStep).toBe("sleep");
    expect(Object.keys(state.body.answers)).toEqual(["profile"]);
  });

  it("rejects invalid answers with field-level messages", async () => {
    const { user } = await setup();
    const response = await user.call("PUT", "/v1/onboarding/sections/sleep", {
      answers: { usual: { wake: "07:00", sleep: "07:00" }, usualDays: [1, 2, 3, 4, 5, 6, 7], sleepGoalHours: 8 },
    });
    expect(response.status).toBe(400);
    expect(response.body.error.details[0].path).toBe("usual.sleep");
  });

  it("refuses to generate a plan before onboarding is complete", async () => {
    const { user } = await setup();
    expect((await user.call("POST", "/v1/plans/generate", {})).status).toBe(422);
  });

  it("generates a rules plan without AI, then approval creates routines, goal and tasks", async () => {
    const { user } = await setup();
    await completeOnboarding(user);
    const draft = await user.call("POST", "/v1/plans/generate", {});
    expect(draft.status).toBe(201);
    expect(draft.body.source).toBe("rules");
    expect(draft.body.status).toBe("draft");

    const approved = await user.call("POST", `/v1/plans/${draft.body.id}/approve`, {});
    expect(approved.status).toBe(200);
    expect(approved.body.plan.status).toBe("active");

    const routines = await user.call("GET", "/v1/routines?date=2026-12-14");
    const activities = routines.body.routines.flatMap((r: { activities: unknown[] }) => r.activities);
    expect(activities.length).toBe(draft.body.proposal.activities.length);
    const goals = await user.call("GET", "/v1/goals");
    expect(goals.body.goals[0].name).toBe("Improve grades");
    const tasks = await user.call("GET", "/v1/task-instances?from=2026-12-14&to=2026-12-20");
    expect(tasks.body.items.length).toBeGreaterThan(0);
    const me = await user.call("GET", "/v1/me");
    expect(me.body.hasActivePlan).toBe(true);
  });

  it("re-validates user edits to a draft", async () => {
    const { user } = await setup();
    await completeOnboarding(user);
    const draft = await user.call("POST", "/v1/plans/generate", {});
    const proposal = structuredClone(draft.body.proposal);
    proposal.activities[0].startTime = "09:00";
    proposal.activities[0].endTime = "10:00";
    proposal.activities[0].days = [1];
    const edited = await user.call("PUT", `/v1/plans/${draft.body.id}/proposal`, { proposal });
    expect(edited.status).toBe(422);
    expect(edited.body.error.details[0].message).toMatch(/clashes with a fixed commitment/);
  });

  it("does not overwrite an approved plan when a new one is generated", async () => {
    const { user } = await setup();
    await completeOnboarding(user);
    const first = await user.call("POST", "/v1/plans/generate", {});
    await user.call("POST", `/v1/plans/${first.body.id}/approve`, {});
    const second = await user.call("POST", "/v1/plans/generate", {});
    const current = await user.call("GET", "/v1/plans/current");
    expect(current.body.active.id).toBe(first.body.id);
    expect(current.body.draft.id).toBe(second.body.id);
  });

  it("uses a valid AI proposal", async () => {
    const ai: PlanAi = {
      async propose(_answers, _week, baseline) {
        return { ok: true, proposal: { ...baseline, title: "AI plan" }, usage: { inputTokens: 100, outputTokens: 50 } };
      },
    };
    const { ctx, user } = await setup(ai);
    await completeOnboarding(user);
    const draft = await user.call("POST", "/v1/plans/generate", {});
    expect(draft.body.source).toBe("ai");
    expect(draft.body.title).toBe("AI plan");
    const usage = await ctx.db.owner.query("SELECT requests FROM ai_usage WHERE user_id = $1", [user.userId]);
    expect(usage.rows[0].requests).toBe(1);
  });

  it("falls back to the rules plan when AI output breaks constraints, after one repair attempt", async () => {
    let calls = 0;
    const ai: PlanAi = {
      async propose(_answers, _week, baseline, problems) {
        calls++;
        if (calls === 2) expect(problems?.length).toBeGreaterThan(0);
        const bad = structuredClone(baseline);
        bad.activities[0] = { ...bad.activities[0]!, startTime: "09:00", endTime: "11:00", days: [1, 2, 3] };
        return { ok: true, proposal: bad, usage: { inputTokens: 10, outputTokens: 10 } };
      },
    };
    const { user } = await setup(ai);
    await completeOnboarding(user);
    const draft = await user.call("POST", "/v1/plans/generate", {});
    expect(calls).toBe(2);
    expect(draft.body.source).toBe("rules");
    expect(JSON.stringify(draft.body.warnings)).toMatch(/rules|couldn't|could not/i);
  });

  it("falls back when the AI is unavailable", async () => {
    const ai: PlanAi = {
      async propose() {
        return { ok: false, reason: "timeout", usage: { inputTokens: 0, outputTokens: 0 } };
      },
    };
    const { user } = await setup(ai);
    await completeOnboarding(user);
    const draft = await user.call("POST", "/v1/plans/generate", {});
    expect(draft.status).toBe(201);
    expect(draft.body.source).toBe("rules");
  });
});
