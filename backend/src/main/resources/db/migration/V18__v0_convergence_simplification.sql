-- Business integrity is maintained by application transactions; retain framework session ownership.
DO $$
DECLARE constraint_row record;
BEGIN
    FOR constraint_row IN
        SELECT conrelid::regclass AS relation, conname FROM pg_constraint
        WHERE contype = 'f' AND connamespace = current_schema()::regnamespace
          AND conrelid <> 'spring_session_attributes'::regclass
    LOOP
        EXECUTE format('ALTER TABLE %s DROP CONSTRAINT %I', constraint_row.relation, constraint_row.conname);
    END LOOP;
END;
$$;
DROP TABLE IF EXISTS workspace_network;

-- Absence of a published current-version vector is pending, not a second execution ledger.
DROP TRIGGER knowledge_vector_invalidation ON knowledge_entry;
CREATE OR REPLACE FUNCTION invalidate_knowledge_vector() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM knowledge_vector WHERE entry_id = OLD.id;
    RETURN OLD;
END;
$$;
CREATE TRIGGER knowledge_vector_invalidation AFTER UPDATE OR DELETE ON knowledge_entry
FOR EACH ROW EXECUTE FUNCTION invalidate_knowledge_vector();
DELETE FROM knowledge_vector WHERE state <> 'READY';
ALTER TABLE knowledge_vector DROP COLUMN state, DROP COLUMN claim_token,
    DROP COLUMN lease_until, DROP COLUMN error_code;
ALTER TABLE knowledge_vector ALTER COLUMN embedding SET NOT NULL;

DROP INDEX embedding_request_one_processing;
ALTER TABLE embedding_request DROP CONSTRAINT embedding_request_state_check;
UPDATE embedding_request SET state = 'UNCERTAIN' WHERE state IN ('PROCESSING','RETRY_REQUIRED');
ALTER TABLE embedding_request RENAME COLUMN created_at TO started_at;
ALTER TABLE embedding_request DROP COLUMN lease_until,
    ADD COLUMN entry_version bigint,
    ADD COLUMN actor text NOT NULL DEFAULT 'migration',
    ADD COLUMN error_code varchar(64),
    ADD COLUMN finished_at timestamptz;
UPDATE embedding_request SET finished_at = clock_timestamp();
ALTER TABLE embedding_request ADD CONSTRAINT embedding_request_state_check
    CHECK(state IN ('RUNNING','READY','FAILED','STALE','NO_PENDING','UNCERTAIN'));
CREATE UNIQUE INDEX embedding_request_one_running ON embedding_request ((state)) WHERE state = 'RUNNING';
