-- 0004_premium_entitlements.sql
-- Premium access, decided only by the server.
--
--   redemption_codes      hashed single-use codes (today: one founder code). The API
--                         role cannot read or write this table at all.
--   premium_entitlements  what a user has: Google Play monthly/yearly, or founder
--                         lifetime. The API role can only SELECT its own rows.
--   premium_audit_events  provisioning, redemption attempts and revocations, without
--                         any secret.
--
-- The API redeems through redeem_founder_code(), a SECURITY DEFINER function that
-- locks the code row, so simultaneous attempts are serialised and only one can win.

CREATE TABLE redemption_codes (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    -- HMAC-SHA256 of the normalised code with a server-side pepper. Never the code.
    code_hash           bytea NOT NULL UNIQUE CHECK (octet_length(code_hash) = 32),
    entitlement_type    text NOT NULL CHECK (entitlement_type = 'founder_lifetime'),
    is_single_use       boolean NOT NULL DEFAULT true CHECK (is_single_use),
    status              text NOT NULL DEFAULT 'available' CHECK (status IN ('available', 'redeemed', 'revoked')),
    -- Kept NULL after the redeemer deletes their account; the code stays used.
    redeemed_by_user_id uuid REFERENCES users (id) ON DELETE SET NULL,
    redeemed_at         timestamptz,
    revoked_at          timestamptz,
    created_at          timestamptz NOT NULL DEFAULT now(),
    CHECK (status <> 'available' OR (redeemed_at IS NULL AND redeemed_by_user_id IS NULL AND revoked_at IS NULL)),
    CHECK (status <> 'redeemed' OR (redeemed_at IS NOT NULL AND revoked_at IS NULL)),
    CHECK (status <> 'revoked' OR revoked_at IS NOT NULL)
);

-- At most one founder code that isn't revoked: a second one can't be provisioned.
CREATE UNIQUE INDEX redemption_codes_one_founder_code
    ON redemption_codes (entitlement_type) WHERE status <> 'revoked';

CREATE TABLE premium_entitlements (
    id                 uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id            uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    type               text NOT NULL CHECK (type IN ('google_play_monthly', 'google_play_yearly', 'founder_lifetime')),
    source             text NOT NULL CHECK (source IN ('google_play', 'founder_code')),
    status             text NOT NULL CHECK (status IN ('active', 'expired', 'revoked')),
    expires_at         timestamptz,
    redemption_code_id uuid UNIQUE REFERENCES redemption_codes (id) ON DELETE RESTRICT,
    -- Google Play rows (written by purchase verification, not built yet).
    play_product_id    text,
    play_purchase_token_hash bytea UNIQUE,
    created_at         timestamptz NOT NULL DEFAULT now(),
    updated_at         timestamptz NOT NULL DEFAULT now(),
    CHECK ((type = 'founder_lifetime') = (source = 'founder_code')),
    -- Founder lifetime never expires and always comes from exactly one code.
    CHECK (type <> 'founder_lifetime' OR (expires_at IS NULL AND redemption_code_id IS NOT NULL)),
    -- Subscriptions always expire and never come from a code.
    CHECK (type = 'founder_lifetime' OR (expires_at IS NOT NULL AND redemption_code_id IS NULL))
);

CREATE UNIQUE INDEX premium_entitlements_one_founder_per_user
    ON premium_entitlements (user_id) WHERE type = 'founder_lifetime';
CREATE INDEX premium_entitlements_user ON premium_entitlements (user_id, status);

ALTER TABLE premium_entitlements ENABLE ROW LEVEL SECURITY;
CREATE POLICY premium_entitlements_self ON premium_entitlements FOR SELECT
    USING (user_id = app_current_user_id());

-- Subscription events must never touch founder lifetime access. Changing a founder
-- row needs an explicit administrative switch for the transaction (see the admin
-- script's revoke command); anything else fails loudly instead of expiring it.
CREATE FUNCTION premium_entitlements_guard() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.type = 'founder_lifetime'
       AND coalesce(current_setting('ascend.founder_admin', true), '') <> 'on'
       AND (NEW.status, NEW.expires_at, NEW.type, NEW.source, NEW.user_id, NEW.redemption_code_id)
           IS DISTINCT FROM (OLD.status, OLD.expires_at, OLD.type, OLD.source, OLD.user_id, OLD.redemption_code_id)
    THEN
        RAISE EXCEPTION 'founder lifetime entitlements can only be changed by an administrator'
            USING ERRCODE = 'insufficient_privilege';
    END IF;
    NEW.updated_at := now();
    RETURN NEW;
END $$;

CREATE TRIGGER premium_entitlements_guard BEFORE UPDATE ON premium_entitlements
    FOR EACH ROW EXECUTE FUNCTION premium_entitlements_guard();

CREATE TABLE premium_audit_events (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    uuid REFERENCES users (id) ON DELETE SET NULL,
    code_id    uuid REFERENCES redemption_codes (id) ON DELETE SET NULL,
    event      text NOT NULL CHECK (event IN (
                   'founder_code_provisioned', 'founder_code_redeem_attempt',
                   'founder_code_revoked', 'founder_entitlement_revoked')),
    outcome    text,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX premium_audit_events_user ON premium_audit_events (user_id, created_at);

-- Redeems a founder code for the current user (app.user_id, set by the API from the
-- verified Clerk token). Returns one of:
--   redeemed                  code used now; lifetime entitlement created
--   already_redeemed_by_you   the caller redeemed this code before (idempotent)
--   already_lifetime          the caller already has lifetime access from another code
--   invalid | revoked | redeemed_by_other | locked
-- The API shows one generic message for invalid, revoked and redeemed_by_other.
CREATE FUNCTION redeem_founder_code(p_code_hash bytea) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp AS $$
DECLARE
    v_user    uuid := app_current_user_id();
    v_code    redemption_codes%ROWTYPE;
    v_outcome text;
    v_failures integer;
BEGIN
    IF v_user IS NULL THEN
        RAISE EXCEPTION 'no authenticated user' USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF p_code_hash IS NULL OR octet_length(p_code_hash) <> 32 THEN
        RAISE EXCEPTION 'malformed code hash' USING ERRCODE = 'invalid_parameter_value';
    END IF;

    -- Shared lockout across all API replicas: ten failed attempts in a day.
    SELECT count(*) INTO v_failures FROM premium_audit_events
     WHERE user_id = v_user AND event = 'founder_code_redeem_attempt'
       AND outcome IN ('invalid', 'revoked', 'redeemed_by_other')
       AND created_at > now() - interval '24 hours';
    IF v_failures >= 10 THEN
        INSERT INTO premium_audit_events (user_id, event, outcome) VALUES (v_user, 'founder_code_redeem_attempt', 'locked');
        RETURN 'locked';
    END IF;

    -- Row lock: concurrent attempts on the same code wait here, one at a time.
    SELECT * INTO v_code FROM redemption_codes WHERE code_hash = p_code_hash FOR UPDATE;

    IF NOT FOUND THEN
        v_outcome := 'invalid';
    ELSIF v_code.status = 'revoked' THEN
        v_outcome := 'revoked';
    ELSIF v_code.status = 'redeemed' THEN
        v_outcome := CASE WHEN v_code.redeemed_by_user_id = v_user THEN 'already_redeemed_by_you' ELSE 'redeemed_by_other' END;
    ELSIF EXISTS (SELECT 1 FROM premium_entitlements WHERE user_id = v_user AND type = 'founder_lifetime') THEN
        v_outcome := 'already_lifetime';
    ELSE
        UPDATE redemption_codes
           SET status = 'redeemed', redeemed_by_user_id = v_user, redeemed_at = now()
         WHERE id = v_code.id AND status = 'available';
        INSERT INTO premium_entitlements (user_id, type, source, status, expires_at, redemption_code_id)
        VALUES (v_user, 'founder_lifetime', 'founder_code', 'active', NULL, v_code.id);
        v_outcome := 'redeemed';
    END IF;

    INSERT INTO premium_audit_events (user_id, code_id, event, outcome)
    VALUES (v_user, v_code.id, 'founder_code_redeem_attempt', v_outcome);
    RETURN v_outcome;
END $$;

-- Functions are executable by PUBLIC by default; only the API role may call this.
REVOKE ALL ON FUNCTION redeem_founder_code(bytea) FROM PUBLIC;
REVOKE ALL ON FUNCTION premium_entitlements_guard() FROM PUBLIC;
