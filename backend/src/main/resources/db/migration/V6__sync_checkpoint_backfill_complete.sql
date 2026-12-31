-- M4 history sync. Nothing has ever written to sync_checkpoint, so there is
-- no data to migrate.
ALTER TABLE sync_checkpoint
    ADD COLUMN backfill_complete BOOLEAN NOT NULL DEFAULT false;
