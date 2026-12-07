-- Blue/green chunk vectors. Vectors are keyed by chunk and configuration version, so switching
-- the embedding model never deletes the vectors that are still serving traffic; the old version is
-- removed only after the new one is fully built. The embedding column is dimension-agnostic with
-- per-dimension partial HNSW indexes for the 1024/1536 enterprise spaces.
CREATE TABLE knowledge_chunk_vector (
    chunk_id uuid NOT NULL REFERENCES knowledge_chunk(id) ON DELETE CASCADE,
    entry_id uuid NOT NULL REFERENCES knowledge_entry(id) ON DELETE CASCADE,
    entry_version bigint NOT NULL,
    chunk_index int NOT NULL,
    configuration_version bigint NOT NULL,
    dimensions int NOT NULL CHECK (dimensions IN (1024, 1536)),
    embedding vector NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (chunk_id, configuration_version)
);
CREATE INDEX knowledge_chunk_vector_version ON knowledge_chunk_vector(configuration_version);
CREATE INDEX knowledge_chunk_vector_hnsw_1024
    ON knowledge_chunk_vector USING hnsw ((embedding::vector(1024)) vector_cosine_ops)
    WHERE dimensions = 1024;
CREATE INDEX knowledge_chunk_vector_hnsw_1536
    ON knowledge_chunk_vector USING hnsw ((embedding::vector(1536)) vector_cosine_ops)
    WHERE dimensions = 1536;

-- The zero-chunk table is replaced by knowledge_chunk + knowledge_chunk_vector. It has no readers
-- after this migration; dropping it also removes its per-update delete trigger.
DROP TRIGGER IF EXISTS knowledge_vector_invalidation ON knowledge_entry;
DROP FUNCTION IF EXISTS invalidate_knowledge_vector();
DROP TABLE IF EXISTS knowledge_vector;

-- Enterprise private embedding models commonly use 1024 dimensions (BGE-M3) or OpenAI's 1536.
ALTER TABLE embedding_configuration DROP CONSTRAINT embedding_configuration_dimensions_check;
ALTER TABLE embedding_configuration
    ADD CONSTRAINT embedding_configuration_dimensions_check CHECK (dimensions IN (1024, 1536));
