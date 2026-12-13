import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { withUser } from "../../src/db/pool.ts";
import { type TestContext, createTestApp, signIn } from "../helpers.ts";

let ctx: TestContext;
beforeAll(async () => {
  ctx = await createTestApp();
});
afterAll(async () => ctx.close());

describe("data isolation", () => {
  it("returns not found for another user's records through every route", async () => {
    const a = await signIn(ctx);
    const b = await signIn(ctx);
    const task = await a.call("POST", "/v1/tasks", { title: "Private", date: "2026-12-13" });
    const habit = await a.call("POST", "/v1/habits", { name: "Water", measurement: "binary", frequency: { type: "daily" } });
    const goal = await a.call("POST", "/v1/goals", { name: "Finish course", category: "academic", measurement: "milestones" });
    expect(task.status).toBe(201);
    expect(habit.status).toBe(201);
    expect(goal.status).toBe(201);

    expect((await b.call("GET", `/v1/tasks/${task.body.id}`)).status).toBe(404);
    expect((await b.call("PATCH", `/v1/tasks/${task.body.id}`, { title: "Hijacked", expectedVersion: 1 })).status).toBe(404);
    expect((await b.call("DELETE", `/v1/tasks/${task.body.id}`)).status).toBe(404);
    expect((await b.call("PATCH", `/v1/habits/${habit.body.id}`, { name: "x" })).status).toBe(404);
    expect((await b.call("PUT", `/v1/habits/${habit.body.id}/logs/2026-12-13`, {})).status).toBe(404);
    expect((await b.call("GET", `/v1/goals/${goal.body.id}`)).status).toBe(404);
    expect((await b.call("GET", "/v1/habits")).body.habits).toHaveLength(0);

    // A's records are untouched.
    expect((await a.call("GET", `/v1/tasks/${task.body.id}`)).body.title).toBe("Private");
  });

  it("enforces isolation in the database even if a query forgets its user filter", async () => {
    const a = await signIn(ctx);
    const b = await signIn(ctx);
    await a.call("POST", "/v1/tasks", { title: "Only A", date: "2026-12-13" });
    const seenByB = await withUser(ctx.db.api, { userId: b.userId }, (client) => client.query("SELECT title FROM tasks"));
    expect(seenByB.rows.find((r: { title: string }) => r.title === "Only A")).toBeUndefined();
    const seenWithoutContext = await ctx.db.api.query("SELECT count(*)::int AS n FROM tasks");
    expect(seenWithoutContext.rows[0].n).toBe(0);
  });

  it("prevents writing rows on behalf of another user", async () => {
    const a = await signIn(ctx);
    const b = await signIn(ctx);
    await expect(
      withUser(ctx.db.api, { userId: b.userId }, (client) =>
        client.query("INSERT INTO tasks (user_id, title, start_date) VALUES ($1, 'forged', '2026-12-13')", [a.userId]),
      ),
    ).rejects.toThrow(/row-level security/);
  });

  it("does not let the runtime role change challenge definitions", async () => {
    await expect(ctx.db.api.query("UPDATE challenges SET daily_target = 1")).rejects.toThrow(/permission denied/);
  });
});
