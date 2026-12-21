-- State of each user's latest Guardian sync, one row per user. A pending row
-- older than the stuck-sync limit is reported as failed when read, so no
-- cleanup job is needed.
CREATE TABLE guardian_sync (
    id           BIGSERIAL PRIMARY KEY,
    user_id      BIGINT NOT NULL UNIQUE REFERENCES app_user(id) ON DELETE CASCADE,
    status       VARCHAR NOT NULL CHECK (status IN ('pending', 'succeeded', 'failed')),
    started_at   TIMESTAMPTZ NOT NULL,
    finished_at  TIMESTAMPTZ,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
