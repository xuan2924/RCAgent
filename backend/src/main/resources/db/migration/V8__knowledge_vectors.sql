CREATE EXTENSION IF NOT EXISTS vector;
CREATE TABLE embedding_configuration (
    id integer PRIMARY KEY CHECK(id=1), version bigint NOT NULL DEFAULT 1,
    enabled boolean NOT NULL DEFAULT false, model varchar(128) NOT NULL DEFAULT 'text-embedding-3-small',
    dimensions integer NOT NULL DEFAULT 1536 CHECK(dimensions BETWEEN 1 AND 2000),
    minimum_score double precision NOT NULL DEFAULT 0.2 CHECK(minimum_score BETWEEN -1 AND 1),
    provider_identity varchar(64) NOT NULL DEFAULT '', updated_by text NOT NULL DEFAULT 'deployment',
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
INSERT INTO embedding_configuration(id) VALUES(1);
CREATE TABLE knowledge_vector (
    entry_id uuid PRIMARY KEY REFERENCES knowledge_entry(id) ON DELETE CASCADE,
    entry_version bigint NOT NULL, configuration_version bigint NOT NULL,
    state varchar(16) NOT NULL CHECK(state IN ('PENDING','INDEXING','READY','FAILED')),
    embedding vector, claim_token uuid, lease_until timestamptz, error_code varchar(64),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK((state='READY') = (embedding IS NOT NULL))
);
CREATE INDEX knowledge_vector_pending ON knowledge_vector(state,updated_at);
CREATE TABLE embedding_audit (
    id bigserial PRIMARY KEY, configuration_version bigint NOT NULL, action varchar(32) NOT NULL,
    actor text NOT NULL, created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
-- A knowledge mutation invalidates its old vector in the same transaction, including report import.
CREATE FUNCTION invalidate_knowledge_vector() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE generation bigint;
BEGIN
    SELECT version INTO generation FROM embedding_configuration WHERE id=1 FOR SHARE;
    INSERT INTO knowledge_vector(entry_id,entry_version,configuration_version,state)
    VALUES(NEW.id,NEW.version,generation,'PENDING')
    ON CONFLICT(entry_id) DO UPDATE SET entry_version=NEW.version,configuration_version=generation,
        state='PENDING',embedding=NULL,claim_token=NULL,lease_until=NULL,error_code=NULL,updated_at=clock_timestamp();
    RETURN NEW;
END;
$$;
CREATE TRIGGER knowledge_vector_invalidation AFTER INSERT OR UPDATE ON knowledge_entry
FOR EACH ROW EXECUTE FUNCTION invalidate_knowledge_vector();
INSERT INTO knowledge_vector(entry_id,entry_version,configuration_version,state)
SELECT id,version,1,'PENDING' FROM knowledge_entry;
