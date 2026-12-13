import { createHmac, randomUUID } from "node:crypto";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { type TestContext, createTestApp, signIn } from "../helpers.ts";

let ctx: TestContext;
const NOW = new Date("2026-12-13T18:00:00Z");
beforeAll(async () => {
  ctx = await createTestApp();
});
beforeEach(() => {
  ctx.clock.now = NOW;
});
afterAll(async () => ctx.close());

describe("Break the Cycle", () => {
  it("encrypts labels and notes at rest and keeps them private", async () => {
    const a = await signIn(ctx);
    const b = await signIn(ctx);
    const goal = await a.call("POST", "/v1/behaviour/goals", {
      label: "Doomscrolling at night",
      approach: "reduce",
      dailyLimit: 1,
      triggers: [{ kind: "late_night" }, { kind: "boredom", label: "Waiting for the bus" }],
    });
    expect(goal.status).toBe(201);
    expect(goal.body.label).toBe("Doomscrolling at night");
    const log = await a.call("POST", `/v1/behaviour/goals/${goal.body.id}/logs`, {
      kind: "resisted",
      occurredAt: "2026-12-13T17:30:00Z",
      triggerIds: [goal.body.triggers[0].id],
      toolUsed: "breathing",
      note: "Went for a walk instead",
    });
    expect(log.status).toBe(201);

    const raw = await ctx.db.owner.query("SELECT label_ciphertext::text AS l FROM behaviour_goals WHERE id = $1", [goal.body.id]);
    expect(raw.rows[0].l).not.toContain("Doomscrolling");
    const rawNote = await ctx.db.owner.query("SELECT note_ciphertext FROM behaviour_logs WHERE behaviour_goal_id = $1", [goal.body.id]);
    expect(Buffer.from(rawNote.rows[0].note_ciphertext).toString("utf8")).not.toContain("walk");

    expect((await b.call("GET", "/v1/behaviour/goals")).body.goals).toHaveLength(0);
    expect((await b.call("GET", `/v1/behaviour/goals/${goal.body.id}/logs`)).status).toBe(404);

    const insights = await a.call("GET", `/v1/behaviour/goals/${goal.body.id}/insights`);
    expect(insights.body.resisted).toBe(1);
    const logs = await a.call("GET", `/v1/behaviour/goals/${goal.body.id}/logs`);
    expect(logs.body.logs[0].note).toBe("Went for a walk instead");
  });

  it("deletes everything on request and never mixes into reports or leaderboards", async () => {
    const a = await signIn(ctx);
    await a.call("POST", "/v1/behaviour/goals", { label: "Gaming", approach: "stop" });
    const report = await a.call("GET", "/v1/reports/week");
    expect(JSON.stringify(report.body)).not.toMatch(/behaviour|Gaming/i);
    expect((await a.call("DELETE", "/v1/behaviour")).status).toBe(204);
    const left = await ctx.db.owner.query("SELECT count(*)::int AS n FROM behaviour_goals WHERE user_id = $1", [a.userId]);
    expect(left.rows[0].n).toBe(0);
  });
});

describe("focus sessions", () => {
  it("accepts a session idempotently and clamps reported time to what the server saw", async () => {
    const user = await signIn(ctx);
    const id = randomUUID();
    const start = { clientSessionId: id, mode: "strict", enforcement: "usage_access", plannedSeconds: 1500, startedAt: "2026-12-13T17:30:00Z", blockedPackages: ["com.example.video"] };
    expect((await user.call("POST", "/v1/focus-sessions", start)).status).toBe(201);
    expect((await user.call("POST", "/v1/focus-sessions", start)).status).toBe(200);

    // The client claims it finished, but only 30 minutes have passed on the server: planned 25 min is the cap.
    const finished = await user.call("POST", `/v1/focus-sessions/${id}/finish`, {
      status: "completed",
      endedAt: "2026-12-13T18:30:00Z",
      blockedAttempts: 2,
      events: [{ type: "blocked_app", occurredAt: "2026-12-13T17:40:00Z", packageName: "com.example.video" }],
    });
    expect(finished.body.actualSeconds).toBe(1500);
    expect(finished.body.status).toBe("completed");

    const retry = await user.call("POST", `/v1/focus-sessions/${id}/finish`, { status: "ended_early", endedAt: "2026-12-13T17:35:00Z" });
    expect(retry.body.status).toBe("completed");

    const stats = await user.call("GET", "/v1/focus/stats?from=2026-12-13&to=2026-12-13");
    expect(stats.body.focusMinutes).toBe(25);
    expect(stats.body.completed).toBe(1);
  });

  it("downgrades a 'completed' claim when the planned time hasn't elapsed", async () => {
    const user = await signIn(ctx);
    const id = randomUUID();
    await user.call("POST", "/v1/focus-sessions", { clientSessionId: id, mode: "standard", plannedSeconds: 3600, startedAt: "2026-12-13T17:50:00Z" });
    const finished = await user.call("POST", `/v1/focus-sessions/${id}/finish`, { status: "completed", endedAt: "2026-12-13T18:50:00Z" });
    expect(finished.body.status).toBe("ended_early");
    expect(finished.body.actualSeconds).toBeLessThanOrEqual(600 + 120);
  });
});

describe("habits", () => {
  it("logs values, distinguishes skipped from missed and reports streaks", async () => {
    const user = await signIn(ctx);
    const habit = await user.call("POST", "/v1/habits", {
      name: "Drink water",
      measurement: "count",
      targetValue: 8,
      targetUnit: "glasses",
      frequency: { type: "daily" },
      startDate: "2026-12-10",
    });
    expect(habit.status).toBe(201);
    const id = habit.body.id;
    expect((await user.call("PUT", `/v1/habits/${id}/logs/2026-12-10`, { value: 8 })).body.status).toBe("done");
    expect((await user.call("PUT", `/v1/habits/${id}/logs/2026-12-11`, { status: "skipped" })).body.status).toBe("skipped");
    expect((await user.call("PUT", `/v1/habits/${id}/logs/2026-12-12`, { value: 5 })).body.status).toBe("partial");
    expect((await user.call("PUT", `/v1/habits/${id}/logs/2026-12-14`, { value: 8 })).status).toBe(400);
    const history = await user.call("GET", `/v1/habits/${id}/history?from=2026-12-10&to=2026-12-13`);
    expect(history.body.stats.skipped).toBe(1);
    expect(history.body.stats.partial).toBe(1);
    expect(history.body.stats.days.at(-1).state).toBe("pending");
    expect((await user.call("POST", `/v1/habits/${id}/pause`, {})).body.status).toBe("paused");
  });
});

describe("challenges", () => {
  it("joins, derives progress from real activity and completes", async () => {
    const user = await signIn(ctx);
    const list = await user.call("GET", "/v1/challenges");
    const focus = list.body.challenges.find((c: { slug: string }) => c.slug === "focus-daily-7");
    expect(focus.progress).toBeNull();
    const joined = await user.call("POST", `/v1/challenges/${focus.id}/join`, {});
    expect(joined.status).toBe(201);
    expect(joined.body.progress.state).toBe("in_progress");
    expect((await user.call("POST", `/v1/challenges/${focus.id}/join`, {})).status).toBe(409);

    const sid = randomUUID();
    await user.call("POST", "/v1/focus-sessions", { clientSessionId: sid, mode: "deep", plannedSeconds: 1800, startedAt: "2026-12-13T17:00:00Z" });
    await user.call("POST", `/v1/focus-sessions/${sid}/finish`, { status: "completed", endedAt: "2026-12-13T17:30:00Z" });
    const after = await user.call("GET", "/v1/challenges");
    const progress = after.body.challenges.find((c: { slug: string }) => c.slug === "focus-daily-7").progress;
    expect(progress.qualifyingDays).toBe(1);
    expect(progress.days[0]).toEqual({ date: "2026-12-13", value: 30, qualifies: true });
  });
});

describe("reports", () => {
  it("summarises the week with comparisons only when the previous period has data", async () => {
    const user = await signIn(ctx);
    for (const date of ["2026-12-08", "2026-12-09", "2026-12-13"]) {
      const task = await user.call("POST", "/v1/tasks", { title: `T ${date}`, date });
      const items = await user.call("GET", `/v1/task-instances?from=${date}&to=${date}`);
      const instance = items.body.items.find((i: { taskId: string }) => i.taskId === task.body.id);
      if (date !== "2026-12-09") await user.call("POST", `/v1/task-instances/${instance.id}/complete`, {});
    }
    const report = await user.call("GET", "/v1/reports/week?date=2026-12-13");
    expect(report.status).toBe(200);
    expect(report.body.start).toBe("2026-12-07");
    expect(report.body.tasks.planned).toBe(3);
    expect(report.body.tasks.completed).toBe(2);
    expect(report.body.previous).toBeNull();
    expect(report.body.insightSource).toBe("rules");
    for (const insight of report.body.insights) {
      expect(insight.evidence.length).toBeGreaterThan(0);
      expect(["low", "medium", "high"]).toContain(insight.confidence);
    }
    expect((await user.call("GET", "/v1/reports/week?date=2027-01-01")).status).toBe(400);
  });
});

describe("account", () => {
  it("exports the user's own data", async () => {
    const user = await signIn(ctx);
    await user.call("POST", "/v1/behaviour/goals", { label: "Snacking", approach: "reduce" });
    const exported = await user.call("GET", "/v1/me/export");
    expect(exported.status).toBe(200);
    expect(exported.body.data.behaviour_goals[0].label).toBe("Snacking");
    expect(exported.headers["cache-control"]).toBe("no-store");
  });

  it("deletes the account at Clerk and then all data", async () => {
    const deleted: string[] = [];
    const local = await createTestApp({ identity: { deleteUser: async (id) => void deleted.push(id) } });
    try {
      const user = await signIn(local);
      await user.call("POST", "/v1/tasks", { title: "x", date: "2026-12-13" });
      expect((await user.call("DELETE", "/v1/me")).status).toBe(204);
      expect(deleted).toEqual([user.clerkUserId]);
      const rows = await local.db.owner.query("SELECT count(*)::int AS n FROM tasks WHERE user_id = $1", [user.userId]);
      expect(rows.rows[0].n).toBe(0);
    } finally {
      await local.close();
    }
  });

  it("keeps everything if Clerk deletion fails", async () => {
    const local = await createTestApp({
      identity: {
        deleteUser: async () => {
          throw new Error("clerk down");
        },
      },
    });
    try {
      const user = await signIn(local);
      expect((await user.call("DELETE", "/v1/me")).status).toBe(500);
      expect((await user.call("GET", "/v1/me")).status).toBe(200);
    } finally {
      await local.close();
    }
  });

  it("removes data when Clerk reports a deleted user via a signed webhook", async () => {
    const secretBytes = Buffer.from("test-webhook-secret-of-sufficient-length");
    const secret = `whsec_${secretBytes.toString("base64")}`;
    const local = await createTestApp({ config: { CLERK_WEBHOOK_SIGNING_SECRET: secret } });
    try {
      const user = await signIn(local);
      const body = JSON.stringify({ type: "user.deleted", object: "event", data: { id: user.clerkUserId, deleted: true, object: "user" } });
      const send = (signature: string, timestamp = Math.floor(Date.now() / 1000)) =>
        local.app.inject({
          method: "POST",
          url: "/webhooks/clerk",
          headers: { "content-type": "application/json", "svix-id": "msg_1", "svix-timestamp": String(timestamp), "svix-signature": signature },
          payload: body,
        });
      expect((await send("v1,AAAA")).statusCode).toBe(401);
      const timestamp = Math.floor(Date.now() / 1000);
      const signature = createHmac("sha256", secretBytes).update(`msg_1.${timestamp}.${body}`).digest("base64");
      expect((await send(`v1,${signature}`, timestamp)).statusCode).toBe(204);
      const rows = await local.db.owner.query("SELECT count(*)::int AS n FROM users WHERE clerk_user_id = $1", [user.clerkUserId]);
      expect(rows.rows[0].n).toBe(0);
    } finally {
      await local.close();
    }
  });
});
