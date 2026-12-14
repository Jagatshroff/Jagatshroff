-- 0006_google_play_billing.sql
-- Google Play subscriptions, verified by the API with the Play Developer API.
--
--   users.play_account_id   SHA-256 of the user id. The app passes it to Google Play
--                           as the obfuscated account id, so every purchase names the
--                           Ascend account it was made for. Not personal data.
--   play_subscriptions      one row per purchase token: Google's last answer for it.
--                           The token itself is stored encrypted (AES-256-GCM, bound
--                           to the user id); lookups use its SHA-256.
--   play_billing_events     audit trail. Token hashes only, never tokens.
--   play_notifications_seen Pub/Sub message ids, so a redelivered notification is
--                           processed once.
--
-- Access still comes only from premium_entitlements. Each Play subscription owns at
-- most one entitlement row, linked by play_purchase_token_hash. The API role can read
-- its own subscription rows (without the encrypted token) and can write none of this:
-- verification writes through the owner role after Google has confirmed the purchase.

ALTER TABLE users
    ADD COLUMN play_account_id text
    GENERATED ALWAYS AS (encode(sha256(('ascend-play:' || id::text)::bytea), 'hex')) STORED;
CREATE UNIQUE INDEX users_play_account_id ON users (play_account_id);

CREATE TABLE play_subscriptions (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    purchase_token_hash bytea NOT NULL UNIQUE CHECK (octet_length(purchase_token_hash) = 32),
    purchase_token_enc  bytea NOT NULL,
    product_id          text NOT NULL,
    base_plan_id        text NOT NULL,
    -- Google's subscriptionState, lower-cased without the prefix, plus 'revoked'
    -- (refunded and access withdrawn) and 'superseded' (replaced by a newer token).
    state               text NOT NULL CHECK (state IN (
                            'pending', 'active', 'in_grace_period', 'on_hold', 'paused',
                            'canceled', 'expired', 'pending_purchase_canceled',
                            'revoked', 'superseded')),
    auto_renewing       boolean NOT NULL DEFAULT false,
    expires_at          timestamptz,
    acknowledged        boolean NOT NULL DEFAULT false,
    test_purchase       boolean NOT NULL DEFAULT false,
    linked_token_hash   bytea CHECK (linked_token_hash IS NULL OR octet_length(linked_token_hash) = 32),
    latest_order_id     text,
    last_verified_at    timestamptz NOT NULL DEFAULT now(),
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX play_subscriptions_user ON play_subscriptions (user_id, updated_at DESC);

ALTER TABLE play_subscriptions ENABLE ROW LEVEL SECURITY;
CREATE POLICY play_subscriptions_self ON play_subscriptions FOR SELECT
    USING (user_id = app_current_user_id());

CREATE TABLE play_billing_events (
    id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id           uuid REFERENCES users (id) ON DELETE SET NULL,
    token_hash        bytea,
    event             text NOT NULL CHECK (event IN ('verify', 'restore', 'notification', 'acknowledge', 'refresh')),
    outcome           text NOT NULL,
    state             text,
    notification_type integer,
    created_at        timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX play_billing_events_user ON play_billing_events (user_id, created_at);
CREATE INDEX play_billing_events_token ON play_billing_events (token_hash, created_at);

CREATE TABLE play_notifications_seen (
    message_id  text PRIMARY KEY,
    received_at timestamptz NOT NULL DEFAULT now()
);
