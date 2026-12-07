-- Semantic chunks: one long runbook fans out into bounded, heading-scoped retrieval units instead
-- of a single oversized vector. The table also owns worker claiming so multi-node indexing uses
-- FOR UPDATE SKIP LOCKED rather than duplicated embedding calls.
CREATE TABLE knowledge_chunk (
    id uuid PRIMARY KEY,
    entry_id uuid NOT NULL REFERENCES knowledge_entry(id) ON DELETE CASCADE,
    entry_version bigint NOT NULL CHECK (entry_version > 0),
    chunk_index int NOT NULL CHECK (chunk_index >= 0),
    heading_path varchar(500) NOT NULL DEFAULT '',
    content text NOT NULL CHECK (length(btrim(content)) > 0),
    char_count int NOT NULL CHECK (char_count > 0),
    index_attempts int NOT NULL DEFAULT 0 CHECK (index_attempts >= 0),
    index_state varchar(16) NOT NULL DEFAULT 'PENDING' CHECK (index_state IN ('PENDING', 'FAILED')),
    last_error varchar(64),
    claimed_until timestamptz,
    claimed_by uuid,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (entry_id, chunk_index)
);
CREATE INDEX knowledge_chunk_entry ON knowledge_chunk(entry_id, chunk_index);
-- Chinese bigram/keyword retrieval on the chunk expression; source stays on the entry and gets
-- its own trigram index so the OR branch also stays indexed.
CREATE INDEX knowledge_chunk_trgm ON knowledge_chunk USING gin ((heading_path || ' ' || content) gin_trgm_ops);
CREATE INDEX knowledge_entry_source_trgm ON knowledge_entry USING gin (source gin_trgm_ops);
