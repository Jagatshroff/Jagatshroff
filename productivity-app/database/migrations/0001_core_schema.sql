-- 0001_core_schema.sql
-- Core relational schema. Conventions:
--   * Every private table carries user_id (denormalised where a parent already has it)
--     so ownership can be enforced by a single predicate and by row-level security.
--   * Day of week uses ISO numbering: 1 = Monday ... 7 = Sunday.
--   * "Local" dates/times are the user's wall-clock values in users.time_zone.
--     Instants are timestamptz.
--   * Points are never written by clients; only the task-completion transaction
--     inserts leaderboard_score_events.

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- ---------------------------------------------------------------------------
-- Identity and profile
-- ---------------------------------------------------------------------------
CREATE TABLE users (
    id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    clerk_user_id     text NOT NULL UNIQUE,
    onboarding_status text NOT NULL DEFAULT 'not_started'
                      CHECK (onboarding_status IN ('not_started', 'in_progress', 'completed')),
    deletion_requested_at timestamptz,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE user_profiles (
    user_id      uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    display_name text NOT NULL CHECK (char_length(display_name) BETWEEN 1 AND 60),
    avatar_url   text CHECK (avatar_url IS NULL OR avatar_url ~ '^https://'),
    time_zone    text NOT NULL DEFAULT 'UTC',
    age_range    text CHECK (age_range IN ('13-15', '16-17', '18-24', '25-34', '35-44', '45-54', '55+')),
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE user_preferences (
    user_id               uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    theme                 text NOT NULL DEFAULT 'system' CHECK (theme IN ('system', 'light', 'dark')),
    reduce_motion         boolean NOT NULL DEFAULT false,
    remind_tasks          boolean NOT NULL DEFAULT false,
    remind_routines       boolean NOT NULL DEFAULT false,
    remind_habits         boolean NOT NULL DEFAULT false,
    remind_focus_end      boolean NOT NULL DEFAULT true,
    quiet_hours_start     time,
    quiet_hours_end       time,
    leaderboard_visible   boolean NOT NULL DEFAULT true,
    updated_at            timestamptz NOT NULL DEFAULT now()
);

-- ---------------------------------------------------------------------------
-- Onboarding (draft answers per section, then normalised on completion)
-- ---------------------------------------------------------------------------
CREATE TABLE onboarding_sessions (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id      uuid NOT NULL UNIQUE REFERENCES users(id) ON DELETE CASCADE,
    current_step text NOT NULL DEFAULT 'profile',
    version      integer NOT NULL DEFAULT 1,
    completed_at timestamptz,
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE onboarding_responses (
    session_id uuid NOT NULL REFERENCES onboarding_sessions(id) ON DELETE CASCADE,
    user_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    section    text NOT NULL CHECK (section IN ('profile', 'sleep', 'commitments', 'goals', 'availability',
                                                 'activities', 'routine_style', 'challenges', 'notifications')),
    answers    jsonb NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (session_id, section)
);

CREATE TABLE user_commitments (
    id             uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id        uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name           text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 80),
    kind           text NOT NULL DEFAULT 'other'
                   CHECK (kind IN ('school', 'work', 'college', 'class', 'tuition', 'appointment', 'other')),
    start_time     time NOT NULL,
    end_time       time NOT NULL,
    days           smallint[] NOT NULL CHECK (cardinality(days) BETWEEN 1 AND 7 AND days <@ ARRAY[1,2,3,4,5,6,7]::smallint[]),
    location       text,
    travel_minutes smallint NOT NULL DEFAULT 0 CHECK (travel_minutes BETWEEN 0 AND 240),
    created_at     timestamptz NOT NULL DEFAULT now(),
    CHECK (end_time > start_time)
);
CREATE INDEX user_commitments_user_idx ON user_commitments(user_id);

-- One row per weekday: sleep window, goal time budget and preferred windows.
CREATE TABLE user_availability (
    user_id           uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    day_of_week       smallint NOT NULL CHECK (day_of_week BETWEEN 1 AND 7),
    wake_time         time NOT NULL,
    sleep_time        time NOT NULL,
    goal_minutes      smallint NOT NULL CHECK (goal_minutes BETWEEN 0 AND 720),
    preferred_windows text[] NOT NULL DEFAULT '{}'
                      CHECK (preferred_windows <@ ARRAY['morning','afternoon','evening','night']),
    PRIMARY KEY (user_id, day_of_week)
);

CREATE TABLE user_goal_preferences (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    category    text NOT NULL CHECK (category IN ('academics', 'fitness', 'personal_development', 'reading',
                                                  'skill_development', 'career', 'creativity', 'productivity', 'other')),
    label       text NOT NULL CHECK (char_length(label) BETWEEN 1 AND 80),
    is_primary  boolean NOT NULL DEFAULT false,
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX user_goal_preferences_one_primary ON user_goal_preferences(user_id) WHERE is_primary;

-- ---------------------------------------------------------------------------
-- Goals (declared before plans/tasks/habits, which can reference a goal)
-- ---------------------------------------------------------------------------
CREATE TABLE goals (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id       uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name          text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 100),
    description   text,
    category      text NOT NULL CHECK (category IN ('academic', 'fitness', 'personal_development', 'career',
                                                    'financial', 'creative', 'reading', 'skill', 'other')),
    measurement   text NOT NULL CHECK (measurement IN ('milestones', 'numeric', 'percent')),
    target_value  numeric(12,2) CHECK (target_value IS NULL OR target_value > 0),
    current_value numeric(12,2) NOT NULL DEFAULT 0 CHECK (current_value >= 0),
    unit          text,
    deadline      date,
    priority      text NOT NULL DEFAULT 'medium' CHECK (priority IN ('low', 'medium', 'high', 'critical')),
    status        text NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'paused', 'completed', 'archived')),
    completed_at  timestamptz,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    CHECK (measurement = 'milestones' OR target_value IS NOT NULL)
);
CREATE INDEX goals_user_status_idx ON goals(user_id, status);

CREATE TABLE goal_milestones (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    goal_id      uuid NOT NULL REFERENCES goals(id) ON DELETE CASCADE,
    user_id      uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title        text NOT NULL CHECK (char_length(title) BETWEEN 1 AND 100),
    target_date  date,
    position     smallint NOT NULL DEFAULT 0,
    completed_at timestamptz,
    created_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX goal_milestones_goal_idx ON goal_milestones(goal_id, position);

CREATE TABLE goal_progress_entries (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    goal_id    uuid NOT NULL REFERENCES goals(id) ON DELETE CASCADE,
    user_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    value      numeric(12,2) NOT NULL CHECK (value >= 0),
    recorded_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX goal_progress_goal_idx ON goal_progress_entries(goal_id, recorded_at);

-- ---------------------------------------------------------------------------
-- Planning. A plan's weekly structure lives in routines/routine_activities with
-- explicit days; fixed commitments live in user_commitments. Separate
-- "schedules"/"schedule_items" tables were evaluated and dropped because they
-- would duplicate both (see docs/DATABASE_SCHEMA.md).
-- ---------------------------------------------------------------------------
CREATE TABLE plans (
    id                     uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id                uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    status                 text NOT NULL DEFAULT 'draft' CHECK (status IN ('draft', 'active', 'archived')),
    title                  text NOT NULL CHECK (char_length(title) BETWEEN 1 AND 100),
    summary                text NOT NULL,
    primary_goal           text NOT NULL,
    secondary_goals        text[] NOT NULL DEFAULT '{}',
    daily_available_minutes smallint NOT NULL CHECK (daily_available_minutes BETWEEN 0 AND 720),
    routine_style          text NOT NULL CHECK (routine_style IN ('flexible', 'moderate', 'structured')),
    source                 text NOT NULL CHECK (source IN ('ai', 'rules')),
    generator_version      text NOT NULL,
    proposal               jsonb NOT NULL,          -- validated proposal shown for review
    warnings               jsonb NOT NULL DEFAULT '[]',
    created_at             timestamptz NOT NULL DEFAULT now(),
    approved_at            timestamptz,
    archived_at            timestamptz
);
CREATE UNIQUE INDEX plans_one_active_per_user ON plans(user_id) WHERE status = 'active';
CREATE INDEX plans_user_created_idx ON plans(user_id, created_at DESC);

CREATE TABLE routines (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    plan_id     uuid REFERENCES plans(id) ON DELETE SET NULL,
    name        text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 80),
    description text,
    position    smallint NOT NULL DEFAULT 0,
    archived_at timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX routines_user_idx ON routines(user_id) WHERE archived_at IS NULL;

CREATE TABLE routine_activities (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    routine_id    uuid NOT NULL REFERENCES routines(id) ON DELETE CASCADE,
    user_id       uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name          text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 80),
    description   text,
    start_time    time NOT NULL,
    end_time      time NOT NULL,
    days          smallint[] NOT NULL CHECK (cardinality(days) BETWEEN 1 AND 7 AND days <@ ARRAY[1,2,3,4,5,6,7]::smallint[]),
    goal_category text,
    position      smallint NOT NULL DEFAULT 0,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    CHECK (end_time > start_time)
);
CREATE INDEX routine_activities_routine_idx ON routine_activities(routine_id, position);
CREATE INDEX routine_activities_user_idx ON routine_activities(user_id);

CREATE TABLE routine_activity_logs (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    activity_id uuid NOT NULL REFERENCES routine_activities(id) ON DELETE CASCADE,
    user_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    local_date  date NOT NULL,
    status      text NOT NULL CHECK (status IN ('completed', 'skipped')),
    logged_at   timestamptz NOT NULL DEFAULT now(),
    UNIQUE (activity_id, local_date)
);
CREATE INDEX routine_activity_logs_user_date_idx ON routine_activity_logs(user_id, local_date);

-- ---------------------------------------------------------------------------
-- Tasks. A task is the definition; task_instances are dated occurrences.
-- A non-recurring task has exactly one instance.
-- ---------------------------------------------------------------------------
CREATE TABLE tasks (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    plan_id             uuid REFERENCES plans(id) ON DELETE SET NULL,
    routine_activity_id uuid REFERENCES routine_activities(id) ON DELETE SET NULL,
    goal_id             uuid REFERENCES goals(id) ON DELETE SET NULL,
    title               text NOT NULL CHECK (char_length(title) BETWEEN 1 AND 140),
    description         text CHECK (description IS NULL OR char_length(description) <= 2000),
    notes               text CHECK (notes IS NULL OR char_length(notes) <= 4000),
    category            text NOT NULL DEFAULT 'general',
    priority            text NOT NULL DEFAULT 'medium' CHECK (priority IN ('low', 'medium', 'high', 'critical')),
    estimated_minutes   smallint CHECK (estimated_minutes IS NULL OR estimated_minutes BETWEEN 1 AND 720),
    start_date          date NOT NULL,
    start_time          time,
    due_time            time,
    recurrence          jsonb,           -- {"freq":"daily"|"weekly","days":[1..7],"until":"YYYY-MM-DD"}
    reminder_minutes_before smallint CHECK (reminder_minutes_before IS NULL OR reminder_minutes_before BETWEEN 0 AND 1440),
    materialized_through date,           -- recurring instances exist up to this local date
    version             integer NOT NULL DEFAULT 1,
    archived_at         timestamptz,
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    CHECK (due_time IS NULL OR start_time IS NULL OR due_time >= start_time)
);
CREATE INDEX tasks_user_idx ON tasks(user_id) WHERE archived_at IS NULL;
CREATE INDEX tasks_title_search_idx ON tasks USING gin (to_tsvector('simple', title));

CREATE TABLE task_instances (
    id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id          uuid NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    user_id          uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    scheduled_date   date NOT NULL,
    start_time       time,
    due_time         time,
    status           text NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'completed', 'skipped', 'cancelled')),
    rescheduled_from date,
    completed_at     timestamptz,
    created_at       timestamptz NOT NULL DEFAULT now(),
    updated_at       timestamptz NOT NULL DEFAULT now(),
    UNIQUE (task_id, scheduled_date)
);
CREATE INDEX task_instances_user_date_idx ON task_instances(user_id, scheduled_date);
CREATE INDEX task_instances_user_status_idx ON task_instances(user_id, status, scheduled_date);

-- At most one non-revoked completion per instance (the reward anchor).
CREATE TABLE task_completions (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    task_instance_id    uuid NOT NULL REFERENCES task_instances(id) ON DELETE CASCADE,
    user_id             uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    completed_at        timestamptz NOT NULL DEFAULT now(),
    client_completed_at timestamptz,
    points_awarded      smallint NOT NULL CHECK (points_awarded >= 0),
    ineligible_reason   text,
    revoked_at          timestamptz
);
CREATE UNIQUE INDEX task_completions_one_active ON task_completions(task_instance_id) WHERE revoked_at IS NULL;
CREATE INDEX task_completions_user_time_idx ON task_completions(user_id, completed_at);

CREATE TABLE task_subtasks (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id    uuid NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    user_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title      text NOT NULL CHECK (char_length(title) BETWEEN 1 AND 140),
    done       boolean NOT NULL DEFAULT false,
    position   smallint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX task_subtasks_task_idx ON task_subtasks(task_id, position);

-- ---------------------------------------------------------------------------
-- Habits
-- ---------------------------------------------------------------------------
CREATE TABLE habits (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id      uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    goal_id      uuid REFERENCES goals(id) ON DELETE SET NULL,
    name         text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 80),
    description  text,
    category     text NOT NULL DEFAULT 'general',
    measurement  text NOT NULL CHECK (measurement IN ('binary', 'count', 'duration')),
    target_value numeric(10,2) NOT NULL DEFAULT 1 CHECK (target_value > 0),
    target_unit  text,
    frequency    jsonb NOT NULL,     -- {"type":"daily"} | {"type":"weekdays","days":[..]} | {"type":"times_per_week","count":n}
    reminder_time time,
    start_date   date NOT NULL,
    end_date     date,
    status       text NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'paused', 'archived')),
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),
    CHECK (end_date IS NULL OR end_date >= start_date)
);
CREATE INDEX habits_user_status_idx ON habits(user_id, status);

CREATE TABLE habit_logs (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    habit_id   uuid NOT NULL REFERENCES habits(id) ON DELETE CASCADE,
    user_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    local_date date NOT NULL,
    value      numeric(10,2) NOT NULL DEFAULT 0 CHECK (value >= 0),
    status     text NOT NULL CHECK (status IN ('done', 'partial', 'skipped')),
    logged_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (habit_id, local_date)
);
CREATE INDEX habit_logs_user_date_idx ON habit_logs(user_id, local_date);

-- ---------------------------------------------------------------------------
-- Break the Cycle (highly sensitive). Free text is encrypted by the API with
-- AES-256-GCM before it reaches the database (columns *_ciphertext).
-- ---------------------------------------------------------------------------
CREATE TABLE behaviour_goals (
    id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id          uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    label_ciphertext bytea NOT NULL,
    approach         text NOT NULL CHECK (approach IN ('reduce', 'stop')),
    daily_limit      smallint CHECK (daily_limit IS NULL OR daily_limit >= 0),
    started_on       date NOT NULL,
    status           text NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'paused', 'archived')),
    created_at       timestamptz NOT NULL DEFAULT now(),
    updated_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX behaviour_goals_user_idx ON behaviour_goals(user_id);

CREATE TABLE behaviour_triggers (
    id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id          uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    behaviour_goal_id uuid NOT NULL REFERENCES behaviour_goals(id) ON DELETE CASCADE,
    kind             text NOT NULL CHECK (kind IN ('boredom', 'stress', 'loneliness', 'procrastination',
                                                  'late_night', 'specific_app', 'situation', 'other')),
    label_ciphertext bytea,
    created_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX behaviour_triggers_goal_idx ON behaviour_triggers(behaviour_goal_id);

CREATE TABLE behaviour_logs (
    id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id           uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    behaviour_goal_id uuid NOT NULL REFERENCES behaviour_goals(id) ON DELETE CASCADE,
    occurred_at       timestamptz NOT NULL,
    local_date        date NOT NULL,
    kind              text NOT NULL CHECK (kind IN ('urge', 'resisted', 'lapse')),
    intensity         smallint CHECK (intensity IS NULL OR intensity BETWEEN 1 AND 5),
    trigger_ids       uuid[] NOT NULL DEFAULT '{}',
    tool_used         text CHECK (tool_used IS NULL OR tool_used IN ('delay_timer', 'breathing', 'alternative_activity',
                                                                     'goal_reminder', 'reflection', 'progress_review')),
    note_ciphertext   bytea,
    created_at        timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX behaviour_logs_goal_time_idx ON behaviour_logs(behaviour_goal_id, occurred_at);

-- ---------------------------------------------------------------------------
-- Focus
-- ---------------------------------------------------------------------------
CREATE TABLE focus_sessions (
    id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id           uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    client_session_id uuid NOT NULL,
    mode              text NOT NULL CHECK (mode IN ('standard', 'deep', 'task_lock', 'strict', 'attention')),
    enforcement       text NOT NULL DEFAULT 'none'
                      CHECK (enforcement IN ('none', 'usage_access', 'accessibility', 'managed_device')),
    planned_seconds   integer NOT NULL CHECK (planned_seconds BETWEEN 60 AND 43200),
    actual_seconds    integer CHECK (actual_seconds IS NULL OR actual_seconds >= 0),
    started_at        timestamptz NOT NULL,
    ended_at          timestamptz,
    status            text NOT NULL DEFAULT 'active'
                      CHECK (status IN ('active', 'completed', 'ended_early', 'enforcement_failed')),
    task_instance_id  uuid REFERENCES task_instances(id) ON DELETE SET NULL,
    blocked_attempts  integer NOT NULL DEFAULT 0 CHECK (blocked_attempts >= 0),
    reflection        smallint CHECK (reflection IS NULL OR reflection BETWEEN 1 AND 5),
    created_at        timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, client_session_id)
);
CREATE INDEX focus_sessions_user_started_idx ON focus_sessions(user_id, started_at DESC);

CREATE TABLE focus_session_apps (
    session_id   uuid NOT NULL REFERENCES focus_sessions(id) ON DELETE CASCADE,
    user_id      uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    package_name text NOT NULL CHECK (package_name ~ '^[A-Za-z0-9_.]{1,255}$'),
    PRIMARY KEY (session_id, package_name)
);

CREATE TABLE focus_session_events (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    session_id uuid NOT NULL REFERENCES focus_sessions(id) ON DELETE CASCADE,
    user_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    type       text NOT NULL CHECK (type IN ('started', 'blocked_app', 'permission_lost', 'restored_after_restart',
                                             'enforcement_failed', 'completed', 'ended_early')),
    occurred_at timestamptz NOT NULL,
    detail     jsonb NOT NULL DEFAULT '{}'
);
CREATE INDEX focus_session_events_session_idx ON focus_session_events(session_id, occurred_at);

-- ---------------------------------------------------------------------------
-- Challenges and leaderboard
-- ---------------------------------------------------------------------------
CREATE TABLE challenges (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    slug          text NOT NULL UNIQUE,
    title         text NOT NULL,
    description   text NOT NULL,
    metric        text NOT NULL CHECK (metric IN ('focus_minutes', 'habit_days', 'routine_days', 'task_days', 'reading_minutes')),
    daily_target  integer NOT NULL CHECK (daily_target > 0),
    duration_days smallint NOT NULL CHECK (duration_days BETWEEN 1 AND 90),
    required_days smallint NOT NULL CHECK (required_days >= 1),  -- qualifying days needed to complete
    active        boolean NOT NULL DEFAULT true,
    created_at    timestamptz NOT NULL DEFAULT now(),
    CHECK (required_days <= duration_days)
);

CREATE TABLE challenge_participants (
    challenge_id uuid NOT NULL REFERENCES challenges(id) ON DELETE CASCADE,
    user_id      uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    starts_on    date NOT NULL,
    ends_on      date NOT NULL,
    status       text NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'completed', 'left')),
    joined_at    timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (challenge_id, user_id),
    CHECK (ends_on >= starts_on)
);

-- Challenge progress is derived on read from focus sessions, habit logs,
-- routine logs and task completions, so no separate progress table is kept.

-- Append-only ledger. Every scope's score is derivable from these events,
-- so new scopes (weekly, monthly) can be added without touching completion.
CREATE TABLE leaderboard_score_events (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    event_type  text NOT NULL CHECK (event_type IN ('task_completion', 'task_completion_reversal')),
    source_id   uuid NOT NULL,       -- task_completions.id
    points      integer NOT NULL,
    local_date  date NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (event_type, source_id)
);
CREATE INDEX leaderboard_score_events_user_idx ON leaderboard_score_events(user_id, created_at);

-- Materialised running total per scope (currently only 'all_time').
CREATE TABLE leaderboard_entries (
    scope      text NOT NULL CHECK (scope IN ('all_time')),
    user_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    points     integer NOT NULL DEFAULT 0 CHECK (points >= 0),
    first_reached_at timestamptz NOT NULL DEFAULT now(),  -- deterministic tie display order
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (scope, user_id)
);
CREATE INDEX leaderboard_entries_rank_idx ON leaderboard_entries(scope, points DESC, first_reached_at, user_id);

-- ---------------------------------------------------------------------------
-- Notifications, idempotency and AI usage accounting
-- ---------------------------------------------------------------------------
CREATE TABLE notifications (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    kind       text NOT NULL CHECK (kind IN ('challenge_completed', 'milestone_due')),
    title      text NOT NULL,
    body       text NOT NULL,
    read_at    timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX notifications_user_idx ON notifications(user_id, created_at DESC);

-- Reports are computed on read from live data (see backend/src/reports), so
-- edits to past logs are always reflected; no report snapshot table is kept.

CREATE TABLE idempotency_keys (
    user_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    key         text NOT NULL CHECK (char_length(key) BETWEEN 8 AND 100),
    route       text NOT NULL,
    status_code smallint NOT NULL,
    response    jsonb NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, key)
);

CREATE TABLE ai_usage (
    user_id       uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    usage_date    date NOT NULL,
    requests      integer NOT NULL DEFAULT 0,
    input_tokens  integer NOT NULL DEFAULT 0,
    output_tokens integer NOT NULL DEFAULT 0,
    PRIMARY KEY (user_id, usage_date)
);

-- ---------------------------------------------------------------------------
-- Row-level security. The API connects as a role that does not own these
-- tables, and sets app.user_id (and app.clerk_user_id for identity lookup)
-- per transaction. Ownership is also enforced in every query; RLS is the
-- second line of defence against a missing predicate.
-- ---------------------------------------------------------------------------
CREATE FUNCTION app_current_user_id() RETURNS uuid
    LANGUAGE sql STABLE AS $$ SELECT nullif(current_setting('app.user_id', true), '')::uuid $$;

ALTER TABLE users ENABLE ROW LEVEL SECURITY;
CREATE POLICY users_self ON users
    USING (id = app_current_user_id() OR clerk_user_id = current_setting('app.clerk_user_id', true))
    WITH CHECK (clerk_user_id = current_setting('app.clerk_user_id', true));

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY[
        'user_profiles', 'user_preferences', 'onboarding_sessions', 'onboarding_responses',
        'user_commitments', 'user_availability', 'user_goal_preferences',
        'goals', 'goal_milestones', 'goal_progress_entries',
        'plans', 'routines', 'routine_activities', 'routine_activity_logs',
        'tasks', 'task_instances', 'task_completions', 'task_subtasks',
        'habits', 'habit_logs', 'behaviour_goals', 'behaviour_triggers', 'behaviour_logs',
        'focus_sessions', 'focus_session_apps', 'focus_session_events',
        'challenge_participants', 'leaderboard_score_events',
        'notifications', 'idempotency_keys', 'ai_usage'
    ] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY %I ON %I USING (user_id = app_current_user_id()) WITH CHECK (user_id = app_current_user_id())',
                       t || '_owner', t);
    END LOOP;
END $$;

-- Leaderboard totals are readable by any signed-in user; writes are own-row only.
ALTER TABLE leaderboard_entries ENABLE ROW LEVEL SECURITY;
CREATE POLICY leaderboard_entries_read ON leaderboard_entries FOR SELECT USING (app_current_user_id() IS NOT NULL);
CREATE POLICY leaderboard_entries_write ON leaderboard_entries FOR INSERT WITH CHECK (user_id = app_current_user_id());
CREATE POLICY leaderboard_entries_update ON leaderboard_entries FOR UPDATE
    USING (user_id = app_current_user_id()) WITH CHECK (user_id = app_current_user_id());

-- Public leaderboard projection: only display name and avatar of users who
-- opted in. Runs with the view owner's rights, so it is the only path by
-- which one user can read another user's profile fields.
CREATE VIEW leaderboard_public AS
    SELECT e.scope, e.user_id, e.points, e.first_reached_at,
           p.display_name, p.avatar_url
    FROM leaderboard_entries e
    JOIN user_profiles p ON p.user_id = e.user_id
    JOIN user_preferences pr ON pr.user_id = e.user_id
    JOIN users u ON u.id = e.user_id
    WHERE pr.leaderboard_visible AND u.deletion_requested_at IS NULL;
