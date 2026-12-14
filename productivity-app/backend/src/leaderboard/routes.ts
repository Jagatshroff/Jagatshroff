import type { FastifyInstance } from "fastify";
import { z } from "zod";
import { type AppDeps, parse, requireAuth, userTx } from "../http/context.ts";
import { AppError, notFound } from "../http/errors.ts";
import { rankOf } from "./scoring.ts";

const Query = z.object({
  scope: z.enum(["all_time"]).default("all_time"),
  limit: z.coerce.number().int().min(1).max(100).default(50),
  offset: z.coerce.number().int().min(0).max(1_000_000).default(0),
});

const HIDDEN_NAME = "Ascend member";

const Report = z
  .object({
    entryId: z.uuid(),
    reason: z.enum(["offensive", "impersonation", "spam", "other"]),
  })
  .strict();

export function leaderboardRoutes(app: FastifyInstance, deps: AppDeps) {
  /**
   * Reports another player's display name. It's hidden from the reporter straight
   * away, and from everyone after three different reports of that same name.
   */
  app.post(
    "/v1/leaderboard/reports",
    { config: { rateLimit: { max: 30, timeWindow: "1 hour" } } },
    async (request, reply) => {
      const auth = requireAuth(request);
      const body = parse(Report, request.body);
      await userTx(deps, auth, async (client) => {
        const target = await client.query<{ user_id: string; current_name: string }>(
          "SELECT user_id, current_name FROM leaderboard_public WHERE public_ref = $1 LIMIT 1",
          [body.entryId],
        );
        const row = target.rows[0];
        if (!row) throw notFound("That entry");
        if (row.user_id === auth.userId) throw new AppError("validation_failed", "You can't report your own name.");
        await client.query(
          `INSERT INTO leaderboard_name_reports (reporter_user_id, reported_user_id, reported_name, reason)
           VALUES ($1, $2, $3, $4)
           ON CONFLICT (reporter_user_id, reported_user_id)
           DO UPDATE SET reported_name = EXCLUDED.reported_name, reason = EXCLUDED.reason, created_at = now()`,
          [auth.userId, row.user_id, row.current_name, body.reason],
        );
      });
      reply.status(204);
    },
  );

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
        display_name: string | null;
        avatar_url: string | null;
        public_ref: string;
        current_name: string;
        reported_by_me: boolean;
      }>(
        `SELECT l.user_id, l.points, l.display_name, l.avatar_url, l.public_ref, l.current_name, l.rank,
                EXISTS (SELECT 1 FROM leaderboard_name_reports r
                         WHERE r.reporter_user_id = $4 AND r.reported_user_id = l.user_id
                           AND r.reported_name = l.current_name) AS reported_by_me
           FROM (SELECT *, rank() OVER (ORDER BY points DESC) AS rank FROM leaderboard_public WHERE scope = $1) l
          ORDER BY l.points DESC, l.first_reached_at ASC, l.user_id ASC
          LIMIT $2 OFFSET $3`,
        [query.scope, query.limit, query.offset, auth.userId],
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
        entries: page.rows.map((row) => {
          const isCurrentUser = row.user_id === auth.userId;
          // Your own name always shows to you; a name you or enough others reported doesn't.
          const hidden = !isCurrentUser && (row.display_name === null || row.reported_by_me);
          return {
            rank: row.rank,
            points: row.points,
            displayName: isCurrentUser ? row.current_name : hidden ? HIDDEN_NAME : row.display_name!,
            avatarUrl: hidden ? null : row.avatar_url,
            isCurrentUser,
            entryId: row.public_ref,
            nameHidden: hidden,
            // Tells you your own name has been hidden from others after reports.
            ...(isCurrentUser ? { hiddenFromOthers: row.display_name === null } : {}),
          };
        }),
        // No points yet means no place on the board: rank is null rather than "#1 of 0".
        me: {
          points,
          rank: points > 0 ? await rankOf(client, auth.userId, points, query.scope) : null,
          visible: visible.rows[0]?.leaderboard_visible ?? true,
        },
      };
    });
  });
}
