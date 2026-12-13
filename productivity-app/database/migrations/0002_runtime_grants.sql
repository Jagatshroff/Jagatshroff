-- 0002_runtime_grants.sql
-- The API runs as a separate, non-owner role so row-level security applies to it.
-- Create the role once per cluster (see database/setup-roles.sql); this migration
-- only grants privileges, and is a no-op when the role does not exist yet.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'app_api') THEN
        GRANT USAGE ON SCHEMA public TO app_api;
        GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO app_api;
        REVOKE INSERT, UPDATE, DELETE ON challenges FROM app_api;
        REVOKE ALL ON schema_migrations FROM app_api;
        GRANT SELECT ON leaderboard_public TO app_api;
        GRANT EXECUTE ON FUNCTION app_current_user_id() TO app_api;
    END IF;
END $$;
