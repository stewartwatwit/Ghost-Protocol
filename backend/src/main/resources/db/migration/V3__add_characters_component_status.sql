ALTER TABLE linked_destiny_account
    ADD COLUMN characters_component_status VARCHAR NOT NULL DEFAULT 'unknown'
        CHECK (characters_component_status IN ('present', 'absent', 'unknown'));
