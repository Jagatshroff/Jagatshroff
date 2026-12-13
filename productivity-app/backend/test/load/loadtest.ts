/**
 * Local load test. Boots the API in-process against TEST_DATABASE_* with a
 * locally generated signing key (no Clerk network calls), creates N users with
 * a week of tasks each, then drives a read-heavy mix with autocannon:
 * dashboard, today's tasks, habits and leaderboard reads plus task completions.
 *
 *   LOAD_USERS=200 LOAD_SECONDS=20 LOAD_CONNECTIONS=50 npm run loadtest
 *
 * Results depend on the machine; see docs/TESTING.md for recorded numbers and
 * what they do and don't show.
 */
import autocannon from "autocannon";
import { createTestApp, signIn } from "../helpers.ts";
import setup from "../global-setup.ts";

const USERS = Number(process.env.LOAD_USERS ?? 200);
const SECONDS = Number(process.env.LOAD_SECONDS ?? 20);
const CONNECTIONS = Number(process.env.LOAD_CONNECTIONS ?? 50);

await setup();
const ctx = await createTestApp({ config: { DATABASE_POOL_MAX: "20" } });
const today = new Date().toISOString().slice(0, 10);

console.log(`creating ${USERS} users…`);
const users: { token: string; instances: string[] }[] = [];
for (let i = 0; i < USERS; i++) {
  const user = await signIn(ctx, { displayName: `Load ${i}` });
  for (let t = 0; t < 5; t++) await user.call("POST", "/v1/tasks", { title: `Task ${t}`, date: today });
  await user.call("POST", "/v1/habits", { name: "Water", measurement: "binary", frequency: { type: "daily" } });
  const list = await user.call("GET", `/v1/task-instances?from=${today}&to=${today}`);
  users.push({ token: user.token, instances: list.body.items.map((x: { id: string }) => x.id) });
}

const address = await ctx.app.listen({ port: 0, host: "127.0.0.1" });
let counter = 0;
const result = await autocannon({
  url: address,
  connections: CONNECTIONS,
  duration: SECONDS,
  requests: [
    {
      setupRequest: (request: autocannon.Request) => {
        const n = counter++;
        const user = users[n % users.length]!;
        const pick = n % 10;
        const headers = { ...request.headers, authorization: `Bearer ${user.token}`, "content-type": "application/json" };
        if (pick < 3) return { ...request, method: "GET", path: "/v1/dashboard", headers };
        if (pick < 6) return { ...request, method: "GET", path: `/v1/task-instances?from=${today}&to=${today}`, headers };
        if (pick < 8) return { ...request, method: "GET", path: "/v1/habits", headers };
        if (pick < 9) return { ...request, method: "GET", path: "/v1/leaderboard?limit=50", headers };
        const instance = user.instances[n % user.instances.length]!;
        return { ...request, method: "POST", path: `/v1/task-instances/${instance}/complete`, headers, body: "{}" };
      },
    },
  ],
});

console.log(autocannon.printResult(result));
const errors = result.non2xx + result.errors;
console.log(JSON.stringify({ users: USERS, connections: CONNECTIONS, seconds: SECONDS, rps: result.requests.average, p50: result.latency.p50, p99: result.latency.p99, non2xx: result.non2xx, errors: result.errors }));

// Integrity check: every user's points equal 10 × distinct rewarded completions.
const mismatch = await ctx.db.owner.query(
  `SELECT count(*)::int AS n FROM leaderboard_entries e
    WHERE e.points <> (SELECT coalesce(sum(points), 0) FROM leaderboard_score_events s WHERE s.user_id = e.user_id)`,
);
console.log(`ledger mismatches: ${mismatch.rows[0].n}`);
await ctx.close();
process.exit(errors > 0 || mismatch.rows[0].n > 0 ? 1 : 0);
