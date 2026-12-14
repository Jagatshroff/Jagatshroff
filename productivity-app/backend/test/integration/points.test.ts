import { randomUUID } from "node:crypto";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { type TestContext, createTestApp, signIn } from "../helpers.ts";

let ctx: TestContext;
const TODAY = "2026-12-13";

beforeAll(async () => {
  ctx = await createTestApp({ config: { MAX_REWARDED_TASKS_PER_DAY: "3" } });
});
beforeEach(() => {
  ctx.clock.now = new Date(`${TODAY}T12:00:00Z`);
});
afterAll(async () => ctx.close());

type User = Awaited<ReturnType<typeof signIn>>;

async function instanceFor(user: User, title: string, date = TODAY) {
  const task = await user.call("POST", "/v1/tasks", { title, date });
  expect(task.status).toBe(201);
  const list = await user.call("GET", `/v1/task-instances?from=${date}&to=${date}`);
  return list.body.items.find((i: { taskId: string }) => i.taskId === task.body.id).id as string;
}

async function points(user: User) {
  const rows = await ctx.db.owner.query<{ points: number }>("SELECT points FROM leaderboard_entries WHERE user_id = $1", [user.userId]);
  return rows.rows[0]?.points ?? 0;
}

describe("server-authoritative points", () => {
  it("awards 10 points once per task completion", async () => {
    const user = await signIn(ctx);
    const id = await instanceFor(user, "Read chapter 3");
    const first = await user.call("POST", `/v1/task-instances/${id}/complete`, {});
    expect(first.status).toBe(201);
    expect(first.body.completion.pointsAwarded).toBe(10);
    expect(first.body.score.points).toBe(10);

    const again = await user.call("POST", `/v1/task-instances/${id}/complete`, {});
    expect(again.status).toBe(200);
    expect(again.body.completion.alreadyCompleted).toBe(true);
    // The repeat describes the original completion; it awards nothing new.
    expect(again.body.score.points).toBe(10);
    expect(await points(user)).toBe(10);
  });

  it("rejects points sent by the client", async () => {
    const user = await signIn(ctx);
    const id = await instanceFor(user, "Tidy desk");
    const response = await user.call("POST", `/v1/task-instances/${id}/complete`, { points: 1000 });
    expect(response.status).toBe(400);
    expect(await points(user)).toBe(0);
  });

  it("awards once under concurrent duplicate completions", async () => {
    const user = await signIn(ctx);
    const id = await instanceFor(user, "Concurrent");
    const results = await Promise.all(Array.from({ length: 10 }, () => user.call("POST", `/v1/task-instances/${id}/complete`, {})));
    expect(results.filter((r) => r.status === 201)).toHaveLength(1);
    expect(results.filter((r) => r.status === 200)).toHaveLength(9);
    expect(results.filter((r) => r.body.completion.alreadyCompleted === false)).toHaveLength(1);
    expect(await points(user)).toBe(10);
    const events = await ctx.db.owner.query("SELECT count(*)::int AS n FROM leaderboard_score_events WHERE user_id = $1", [user.userId]);
    expect(events.rows[0].n).toBe(1);
  });

  it("replays the stored response for a repeated Idempotency-Key", async () => {
    const user = await signIn(ctx);
    const id = await instanceFor(user, "Offline completion");
    const key = randomUUID();
    const first = await user.call("POST", `/v1/task-instances/${id}/complete`, {}, { "idempotency-key": key });
    const second = await user.call("POST", `/v1/task-instances/${id}/complete`, {}, { "idempotency-key": key });
    expect(second.headers["idempotent-replay"]).toBe("true");
    expect(second.body).toEqual(first.body);
    expect(await points(user)).toBe(10);
  });

  it("reverses points when a completion is undone, and re-awards on redo without duplication", async () => {
    const user = await signIn(ctx);
    const id = await instanceFor(user, "Undo me");
    await user.call("POST", `/v1/task-instances/${id}/complete`, {});
    const undo = await user.call("POST", `/v1/task-instances/${id}/uncomplete`, {});
    expect(undo.status).toBe(200);
    expect(await points(user)).toBe(0);
    await user.call("POST", `/v1/task-instances/${id}/complete`, {});
    expect(await points(user)).toBe(10);
  });

  it("gives no points for future-dated tasks", async () => {
    const user = await signIn(ctx);
    const id = await instanceFor(user, "Tomorrow", "2026-12-14");
    const response = await user.call("POST", `/v1/task-instances/${id}/complete`, {});
    expect(response.body.completion.pointsAwarded).toBe(0);
    expect(response.body.completion.ineligibleReason).toBe("future_date");
  });

  it("caps rewarded completions per day", async () => {
    const user = await signIn(ctx);
    for (let i = 0; i < 4; i++) {
      const id = await instanceFor(user, `Task ${i}`);
      await user.call("POST", `/v1/task-instances/${id}/complete`, {});
    }
    expect(await points(user)).toBe(30);
  });

  it("does not award points for a deleted task", async () => {
    const user = await signIn(ctx);
    const task = await user.call("POST", "/v1/tasks", { title: "Gone", date: TODAY });
    const list = await user.call("GET", `/v1/task-instances?from=${TODAY}&to=${TODAY}`);
    const id = list.body.items.find((i: { taskId: string }) => i.taskId === task.body.id).id;
    await user.call("DELETE", `/v1/tasks/${task.body.id}`);
    const response = await user.call("POST", `/v1/task-instances/${id}/complete`, {});
    expect(response.status).toBe(409);
    expect(await points(user)).toBe(0);
  });
});

describe("leaderboard", () => {
  it("ranks with ties sharing a rank and hides private users", async () => {
    await ctx.db.owner.query("DELETE FROM users");
    const a = await signIn(ctx, { displayName: "Ana" });
    const b = await signIn(ctx, { displayName: "Ben" });
    const c = await signIn(ctx, { displayName: "Cai" });
    const d = await signIn(ctx, { displayName: "Dee" });
    for (const [user, count] of [[a, 3], [b, 2], [c, 2], [d, 1]] as const) {
      for (let i = 0; i < count; i++) await user.call("POST", `/v1/task-instances/${await instanceFor(user, `t${i}`)}/complete`, {});
    }
    const board = await a.call("GET", "/v1/leaderboard");
    expect(board.status).toBe(200);
    expect(board.body.entries.map((e: { rank: number; points: number }) => [e.rank, e.points])).toEqual([
      [1, 30],
      [2, 20],
      [2, 20],
      [4, 10],
    ]);
    // b reached 20 before c, so b is listed first among the tie.
    expect(board.body.entries[1].displayName).toBe("Ben");
    expect(board.body.entries[0].isCurrentUser).toBe(true);
    expect(JSON.stringify(board.body)).not.toContain(a.userId);
    expect(JSON.stringify(board.body)).not.toContain(a.clerkUserId);

    await b.call("PATCH", "/v1/me/preferences", { leaderboardVisible: false });
    const after = await d.call("GET", "/v1/leaderboard");
    expect(after.body.entries.map((e: { displayName: string }) => e.displayName)).toEqual(["Ana", "Cai", "Dee"]);
    expect(after.body.entries.map((e: { rank: number }) => e.rank)).toEqual([1, 2, 3]);
    expect(after.body.me.rank).toBe(3);

    // Someone with no points yet has no place on the board (not "#1 of 0").
    const newcomer = await signIn(ctx, { displayName: "Eve" });
    const fresh = await newcomer.call("GET", "/v1/leaderboard");
    expect(fresh.body.me).toMatchObject({ points: 0, rank: null });
  });
});
