-- M4 save service. Nothing has ever written to these tables, so there is no
-- backfill. A participant is now identified by Bungie's character ID, which
-- also covers one player on two characters and rows with no membership ID.
ALTER TABLE activity
    ADD COLUMN reference_id BIGINT,
    ADD COLUMN was_started_from_beginning BOOLEAN;

ALTER TABLE activity_participant
    ADD COLUMN bungie_character_id VARCHAR NOT NULL,
    ADD COLUMN extended_values JSONB;

DROP INDEX uq_activity_participant_character;
DROP INDEX uq_activity_participant_untracked;

ALTER TABLE activity_participant
    ADD CONSTRAINT uq_activity_participant_bungie_character UNIQUE (activity_id, bungie_character_id);
