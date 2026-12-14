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
        -- Premium (0004). This file is re-run after every migration, so these run
        -- once the tables exist: codes and audit are invisible to the API role,
        -- entitlements are read-only, and redemption goes through one function.
        IF to_regclass('public.redemption_codes') IS NOT NULL THEN
            REVOKE ALL ON redemption_codes, premium_audit_events FROM app_api;
            REVOKE INSERT, UPDATE, DELETE ON premium_entitlements FROM app_api;
            GRANT EXECUTE ON FUNCTION redeem_founder_code(bytea) TO app_api;
        END IF;
        -- Google Play billing (0006): the API role reads its own subscription rows,
        -- never the encrypted token, and writes nothing. Verification writes through
        -- the owner role after Google confirms a purchase.
        IF to_regclass('public.play_subscriptions') IS NOT NULL THEN
            REVOKE ALL ON play_subscriptions, play_billing_events, play_notifications_seen FROM app_api;
            GRANT SELECT (id, user_id, product_id, base_plan_id, state, auto_renewing, expires_at,
                          acknowledged, test_purchase, last_verified_at, created_at, updated_at)
                ON play_subscriptions TO app_api;
        END IF;
    END IF;
END $$;
