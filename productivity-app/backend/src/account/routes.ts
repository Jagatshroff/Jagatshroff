import type { FastifyInstance } from "fastify";
import { verifyWebhook } from "@clerk/backend/webhooks";
import { withOwner } from "../db/pool.ts";
import { type AppDeps, idParam, requireAuth, userTx } from "../http/context.ts";
import { AppError, notFound } from "../http/errors.ts";

/** Removes every row belonging to the user (all user tables cascade from users). */
export async function purgeUser(deps: AppDeps, where: { userId?: string; clerkUserId?: string }) {
  await withOwner(deps.db.owner, (client) =>
    where.userId
      ? client.query("DELETE FROM users WHERE id = $1", [where.userId])
      : client.query("DELETE FROM users WHERE clerk_user_id = $1", [where.clerkUserId]),
  );
}

export function accountRoutes(app: FastifyInstance, deps: AppDeps) {
  app.get("/v1/notifications", async (request) => {
    const auth = requireAuth(request);
    return userTx(deps, auth, async (client) => {
      const rows = await client.query(
        "SELECT id, kind, title, body, read_at AS \"readAt\", created_at AS \"createdAt\" FROM notifications WHERE user_id = $1 ORDER BY created_at DESC LIMIT 50",
        [auth.userId],
      );
      return { notifications: rows.rows };
    });
  });

  app.post("/v1/notifications/:id/read", async (request, reply) => {
    const auth = requireAuth(request);
    const id = idParam(request);
    await userTx(deps, auth, async (client) => {
      const updated = await client.query("UPDATE notifications SET read_at = coalesce(read_at, now()) WHERE id = $1 AND user_id = $2", [
        id,
        auth.userId,
      ]);
      if (updated.rowCount === 0) throw notFound("Notification");
    });
    reply.status(204);
  });

  /**
   * Exports the user's data as JSON. Break the Cycle text is decrypted for
   * the export because it is the user's own data.
   */
  app.get("/v1/me/export", { config: { rateLimit: { max: 3, timeWindow: "1 hour" } } }, async (request, reply) => {
    const auth = requireAuth(request);
    const data = await userTx(deps, auth, async (client) => {
      const out: Record<string, unknown[]> = {};
      const tables = [
        "user_profiles",
        "user_preferences",
        "onboarding_responses",
        "user_commitments",
        "user_availability",
        "user_goal_preferences",
        "goals",
        "goal_milestones",
        "goal_progress_entries",
        "plans",
        "routines",
        "routine_activities",
        "routine_activity_logs",
        "tasks",
        "task_instances",
        "task_completions",
        "task_subtasks",
        "habits",
        "habit_logs",
        "focus_sessions",
        "focus_session_apps",
        "focus_session_events",
        "challenge_participants",
        "leaderboard_score_events",
        "notifications",
      ];
      for (const table of tables) {
        const rows = await client.query(`SELECT * FROM ${table} WHERE user_id = $1`, [auth.userId]);
        out[table] = rows.rows;
      }
      // Premium: what the account has, without internal code ids or purchase tokens.
      const premium = await client.query(
        "SELECT type, source, status, expires_at, created_at FROM premium_entitlements WHERE user_id = $1",
        [auth.userId],
      );
      out.premium_entitlements = premium.rows;
      // Names you reported: what you sent, not who the other person is.
      const reports = await client.query(
        "SELECT reported_name, reason, created_at FROM leaderboard_name_reports WHERE reporter_user_id = $1",
        [auth.userId],
      );
      out.leaderboard_name_reports = reports.rows;
      const decrypt = (value: Buffer | null) => (value ? deps.cipher.decrypt(value, auth.userId) : null);
      const goals = await client.query<{ id: string; label_ciphertext: Buffer; approach: string; daily_limit: number | null; started_on: string; status: string }>(
        "SELECT * FROM behaviour_goals WHERE user_id = $1",
        [auth.userId],
      );
      out.behaviour_goals = goals.rows.map(({ label_ciphertext, ...rest }) => ({ ...rest, label: decrypt(label_ciphertext) }));
      const triggers = await client.query<{ label_ciphertext: Buffer | null }>("SELECT * FROM behaviour_triggers WHERE user_id = $1", [auth.userId]);
      out.behaviour_triggers = triggers.rows.map(({ label_ciphertext, ...rest }) => ({ ...rest, label: decrypt(label_ciphertext) }));
      const logs = await client.query<{ note_ciphertext: Buffer | null }>("SELECT * FROM behaviour_logs WHERE user_id = $1", [auth.userId]);
      out.behaviour_logs = logs.rows.map(({ note_ciphertext, ...rest }) => ({ ...rest, note: decrypt(note_ciphertext) }));
      return out;
    });
    reply.header("content-disposition", 'attachment; filename="ascend-export.json"');
    reply.header("cache-control", "no-store");
    return { exportedAt: deps.now().toISOString(), data };
  });

  /**
   * Deletes the account. The user is first marked as deleting (which blocks
   * further API access), then removed from Clerk, then all application data is
   * deleted. If Clerk deletion fails the mark is cleared and nothing is lost.
   */
  app.delete("/v1/me", { config: { rateLimit: { max: 5, timeWindow: "1 hour" } } }, async (request, reply) => {
    const auth = requireAuth(request);
    if (!deps.identity) throw new AppError("internal", "Account deletion isn't configured on this server.");
    await userTx(deps, auth, (client) =>
      client.query("UPDATE users SET deletion_requested_at = now() WHERE id = $1", [auth.userId]),
    );
    try {
      await deps.identity.deleteUser(auth.clerkUserId);
    } catch (error) {
      request.log.error({ err: error }, "identity provider deletion failed");
      await userTx(deps, auth, (client) =>
        client.query("UPDATE users SET deletion_requested_at = NULL WHERE id = $1", [auth.userId]),
      );
      throw new AppError("internal", "We couldn't delete your sign-in account. Nothing was deleted; please try again.");
    }
    await purgeUser(deps, { userId: auth.userId });
    reply.status(204);
  });
}

/**
 * Clerk webhook. Keeps the database in step when a user is deleted outside
 * the app (for example from the Clerk dashboard). Signature verified with the
 * Svix signing secret; the raw body is required for verification.
 */
export async function clerkWebhookRoutes(app: FastifyInstance, deps: AppDeps, signingSecret: string) {
  app.removeAllContentTypeParsers();
  app.addContentTypeParser("*", { parseAs: "string", bodyLimit: 64 * 1024 }, (_request, body, done) => done(null, body));
  app.post("/webhooks/clerk", { config: { rateLimit: false } }, async (request, reply) => {
    const headers = new Headers();
    for (const [key, value] of Object.entries(request.headers)) {
      if (typeof value === "string") headers.set(key, value);
    }
    const webRequest = new Request("http://localhost/webhooks/clerk", {
      method: "POST",
      headers,
      body: typeof request.body === "string" ? request.body : "",
    });
    let event;
    try {
      event = await verifyWebhook(webRequest, { signingSecret });
    } catch {
      throw new AppError("unauthenticated", "Invalid webhook signature.");
    }
    if (event.type === "user.deleted" && typeof event.data.id === "string") {
      await purgeUser(deps, { clerkUserId: event.data.id });
    }
    reply.status(204);
  });
}
