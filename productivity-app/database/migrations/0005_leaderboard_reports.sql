-- 0005_leaderboard_reports.sql
-- Display names on the leaderboard are written by users and seen by others, so
-- anyone can report one. A reported name is hidden from the reporter at once,
-- and from everyone once three different people have reported that same name.
-- Changing the name starts over, because reports are tied to the name reported.

-- A public handle for leaderboard rows, unrelated to the internal user id.
ALTER TABLE user_profiles ADD COLUMN public_ref uuid NOT NULL DEFAULT gen_random_uuid();
CREATE UNIQUE INDEX user_profiles_public_ref_idx ON user_profiles(public_ref);

CREATE TABLE leaderboard_name_reports (
    reporter_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    reported_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    reported_name    text NOT NULL,
    reason           text NOT NULL CHECK (reason IN ('offensive', 'impersonation', 'spam', 'other')),
    created_at       timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (reporter_user_id, reported_user_id),
    CHECK (reporter_user_id <> reported_user_id)
);
CREATE INDEX leaderboard_name_reports_reported_idx ON leaderboard_name_reports(reported_user_id, reported_name);

ALTER TABLE leaderboard_name_reports ENABLE ROW LEVEL SECURITY;
-- A person sees and writes only their own reports; who reported whom stays private.
CREATE POLICY leaderboard_name_reports_own ON leaderboard_name_reports
    USING (reporter_user_id = app_current_user_id())
    WITH CHECK (reporter_user_id = app_current_user_id());

-- The view runs with its owner's rights, so it can count everyone's reports
-- while the API role still can't read them directly.
CREATE OR REPLACE VIEW leaderboard_public AS
    SELECT e.scope, e.user_id, e.points, e.first_reached_at,
           CASE WHEN hidden.n >= 3 THEN NULL ELSE p.display_name END AS display_name,
           CASE WHEN hidden.n >= 3 THEN NULL ELSE p.avatar_url END AS avatar_url,
           p.public_ref,
           p.display_name AS current_name
    FROM leaderboard_entries e
    JOIN user_profiles p ON p.user_id = e.user_id
    JOIN user_preferences pr ON pr.user_id = e.user_id
    JOIN users u ON u.id = e.user_id
    CROSS JOIN LATERAL (
        SELECT count(*) AS n FROM leaderboard_name_reports r
         WHERE r.reported_user_id = e.user_id AND r.reported_name = p.display_name
    ) hidden
    WHERE pr.leaderboard_visible AND u.deletion_requested_at IS NULL;
