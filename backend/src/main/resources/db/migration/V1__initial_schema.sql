-- Initial schema per docs/DATABASE_DESIGN.md. Creates all Phase A tables in
-- dependency order. Manifest-derived tables (weapon_definition,
-- manifest_version) are structure-only here; seeded by the manifest-sync job
-- at runtime, not by migrations.

CREATE TABLE app_user (
    id                     BIGSERIAL PRIMARY KEY,
    bungie_membership_id   VARCHAR NOT NULL UNIQUE,
    display_name           VARCHAR,
    status                 VARCHAR CHECK (status IN ('active', 'deactivated')),
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_login_at          TIMESTAMPTZ
);

CREATE TABLE bungie_oauth_token (
    id                           BIGSERIAL PRIMARY KEY,
    user_id                      BIGINT NOT NULL UNIQUE REFERENCES app_user(id) ON DELETE CASCADE,
    access_token_encrypted       BYTEA NOT NULL,
    refresh_token_encrypted      BYTEA NOT NULL,
    access_token_expires_at      TIMESTAMPTZ NOT NULL,
    refresh_token_expires_at     TIMESTAMPTZ,
    needs_reauth                 BOOLEAN NOT NULL DEFAULT false,
    created_at                   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at                   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_bungie_oauth_token_access_token_expires_at
    ON bungie_oauth_token (access_token_expires_at);

CREATE TABLE linked_destiny_account (
    id                              BIGSERIAL PRIMARY KEY,
    user_id                         BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    destiny_membership_id           VARCHAR NOT NULL,
    membership_type                 SMALLINT NOT NULL,
    is_cross_save_primary           BOOLEAN NOT NULL DEFAULT false,
    is_overridden                   BOOLEAN NOT NULL DEFAULT false,
    cross_save_override_type        SMALLINT,
    applicable_membership_types     SMALLINT[],
    last_profile_sync_at            TIMESTAMPTZ,
    created_at                      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at                      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (destiny_membership_id, membership_type)
);

CREATE INDEX idx_linked_destiny_account_user_primary
    ON linked_destiny_account (user_id, is_cross_save_primary);

CREATE TABLE character (
    id                           BIGSERIAL PRIMARY KEY,
    linked_destiny_account_id   BIGINT NOT NULL REFERENCES linked_destiny_account(id) ON DELETE CASCADE,
    destiny_character_id        VARCHAR NOT NULL,
    class_type                  SMALLINT,
    race_type                   SMALLINT,
    gender_type                 SMALLINT,
    light_level                 INT,
    last_played_at               TIMESTAMPTZ,
    minutes_played_total        INT,
    emblem_path                  VARCHAR,
    profile_minted_at            TIMESTAMPTZ,
    created_at                   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at                   TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (linked_destiny_account_id, destiny_character_id)
);

CREATE INDEX idx_character_destiny_character_id ON character (destiny_character_id);

CREATE TABLE activity (
    id                     BIGSERIAL PRIMARY KEY,
    bungie_instance_id     BIGINT NOT NULL UNIQUE,
    activity_hash          BIGINT NOT NULL,
    mode                   SMALLINT NOT NULL,
    modes                  SMALLINT[],
    period                 TIMESTAMPTZ NOT NULL,
    is_private             BOOLEAN NOT NULL DEFAULT false,
    pgcr_status            VARCHAR NOT NULL DEFAULT 'summary_only'
        CHECK (pgcr_status IN ('summary_only', 'complete', 'retry_pending', 'failed')),
    pgcr_fetch_attempts    SMALLINT NOT NULL DEFAULT 0,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_activity_mode_period ON activity (mode, period DESC);
CREATE INDEX idx_activity_pgcr_status ON activity (pgcr_status);

CREATE TABLE activity_participant (
    id                           BIGSERIAL PRIMARY KEY,
    activity_id                 BIGINT NOT NULL REFERENCES activity(id),
    character_id                 BIGINT REFERENCES character(id) ON DELETE CASCADE,
    bungie_destiny_user_info    JSONB,
    standing                     SMALLINT,
    completed                    BOOLEAN,
    kills                         INT,
    deaths                       INT,
    assists                      INT,
    score                         INT,
    "values"                     JSONB NOT NULL,
    weapon_data_status           VARCHAR NOT NULL DEFAULT 'unknown'
        CHECK (weapon_data_status IN ('present', 'absent', 'unknown')),
    created_at                   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at                   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (character_id IS NOT NULL OR bungie_destiny_user_info IS NOT NULL)
);

CREATE UNIQUE INDEX uq_activity_participant_character
    ON activity_participant (activity_id, character_id)
    WHERE character_id IS NOT NULL;

-- COALESCE to a sentinel so an untracked participant whose JSON snapshot is
-- missing/lacks membershipId still collides on retry instead of silently
-- duplicating (M4's idempotent-upsert design already needs ON CONFLICT
-- handling here regardless).
CREATE UNIQUE INDEX uq_activity_participant_untracked
    ON activity_participant (activity_id, COALESCE(bungie_destiny_user_info->>'membershipId', '__unknown__'))
    WHERE character_id IS NULL;

CREATE INDEX idx_activity_participant_character_id ON activity_participant (character_id);

CREATE TABLE weapon_definition (
    id                 BIGSERIAL PRIMARY KEY,
    item_hash          BIGINT NOT NULL UNIQUE,
    display_name       VARCHAR NOT NULL,
    icon_path          VARCHAR,
    item_type          VARCHAR,
    damage_type        SMALLINT,
    tier_type          SMALLINT,
    manifest_version   VARCHAR NOT NULL,
    is_active          BOOLEAN NOT NULL DEFAULT true,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE manifest_version (
    id           BIGSERIAL PRIMARY KEY,
    version      VARCHAR NOT NULL UNIQUE,
    locale       VARCHAR NOT NULL DEFAULT 'en',
    synced_at    TIMESTAMPTZ NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE activity_weapon_usage (
    id                           BIGSERIAL PRIMARY KEY,
    activity_participant_id     BIGINT NOT NULL REFERENCES activity_participant(id) ON DELETE CASCADE,
    weapon_definition_id         BIGINT NOT NULL REFERENCES weapon_definition(id),
    kills                         INT,
    precision_kills               INT,
    "values"                     JSONB,
    created_at                   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at                   TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (activity_participant_id, weapon_definition_id)
);

CREATE INDEX idx_activity_weapon_usage_weapon_definition_id
    ON activity_weapon_usage (weapon_definition_id);

CREATE TABLE sync_checkpoint (
    id                        BIGSERIAL PRIMARY KEY,
    character_id              BIGINT NOT NULL UNIQUE REFERENCES character(id) ON DELETE CASCADE,
    status                    VARCHAR NOT NULL DEFAULT 'idle'
        CHECK (status IN ('idle', 'in_progress', 'error')),
    last_synced_at            TIMESTAMPTZ,
    newest_period_seen        TIMESTAMPTZ,
    furthest_page_scanned     INT NOT NULL DEFAULT 0,
    last_error                TEXT,
    consecutive_error_count   SMALLINT NOT NULL DEFAULT 0,
    created_at                TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at                TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE sync_job (
    id             BIGSERIAL PRIMARY KEY,
    character_id   BIGINT NOT NULL REFERENCES character(id) ON DELETE CASCADE,
    job_type       VARCHAR NOT NULL,
    status         VARCHAR NOT NULL DEFAULT 'queued'
        CHECK (status IN ('queued', 'running', 'succeeded', 'failed')),
    enqueued_at    TIMESTAMPTZ,
    started_at     TIMESTAMPTZ,
    finished_at    TIMESTAMPTZ,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_sync_job_status_enqueued_at ON sync_job (status, enqueued_at);
