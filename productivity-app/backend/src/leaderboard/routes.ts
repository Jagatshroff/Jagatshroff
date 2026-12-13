import type { FastifyInstance } from "fastify";
import { z } from "zod";
import { type AppDeps, parse, requireAuth, userTx } from "../http/context.ts";
import { rankOf } from "./scoring.ts";

const Query = z.object({
  scope: z.enum(["all_time"]).default("all_time"),
  limit: z.coerce.number().int().min(1).max(100).default(50),
  offset: z.coerce.number().int().min(0).max(1_000_000).default(0),
});

export function leaderboardRoutes(app: FastifyInstance, deps: AppDeps) {
  /**
   * Ranked list of players who opted in. Other players are identified only by
   * display name and avatar; internal ids are never returned.
   */
  app.get("/v1/leaderboard", async (request) => {
    const auth = requireAuth(request);
    const query = parse(Query, request.query);
    return userTx(deps, auth, async (client) => {
      const page = await client.query<{
        user_id: string;
        points: number;
        rank: number;
        display_name: string;
        avatar_url: string | null;
      }>(
        `SELECT user_id, points, display_name, avatar_url,
                rank() OVER (ORDER BY points DESC) AS rank
           FROM leaderboard_public
          WHERE scope = $1
          ORDER BY points DESC, first_reached_at ASC, user_id ASC
          LIMIT $2 OFFSET $3`,
        [query.scope, query.limit, query.offset],
      );
      const total = await client.query<{ n: number }>("SELECT count(*) AS n FROM leaderboard_public WHERE scope = $1", [
        query.scope,
      ]);
      const mine = await client.query<{ points: number }>(
        "SELECT points FROM leaderboard_entries WHERE scope = $1 AND user_id = $2",
        [query.scope, auth.userId],
      );
      const visible = await client.query<{ leaderboard_visible: boolean }>(
        "SELECT leaderboard_visible FROM user_preferences WHERE user_id = $1",
        [auth.userId],
      );
      const points = mine.rows[0]?.points ?? 0;
      return {
        scope: query.scope,
        total: total.rows[0]!.n,
        limit: query.limit,
        offset: query.offset,
        entries: page.rows.map((row) => ({
          rank: row.rank,
          points: row.points,
          displayName: row.display_name,
          avatarUrl: row.avatar_url,
          isCurrentUser: row.user_id === auth.userId,
        })),
        me: { points, rank: await rankOf(client, auth.userId, points, query.scope), visible: visible.rows[0]?.leaderboard_visible ?? true },
      };
    });
  });
}
