package io.rcagent.knowledge;

import io.rcagent.common.mybatis.UuidTypeHandler;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/** Parser/SQL contracts only: real PostgreSQL migration and race verification live in KnowledgeIndexIT. */
class EmbeddingPersistenceTest {
    String resource(String path) throws Exception {
        try (var stream = getClass().getClassLoader().getResourceAsStream(path)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
    Configuration configuration() throws Exception {
        var config = new Configuration();
        config.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        for (String path : List.of("mappers/EmbeddingMapper.xml", "mappers/KnowledgeMapper.xml")) {
            try (var stream = getClass().getClassLoader().getResourceAsStream(path)) {
                new XMLMapperBuilder(stream, config, path, config.getSqlFragments()).parse();
            }
        }
        return config;
    }
    @Test void chunkIndexingClaimsWithSkipLockedBatchAndSqlCounts() throws Exception {
        var config = configuration();
        String source = resource("mappers/EmbeddingMapper.xml") + resource("mappers/KnowledgeMapper.xml");
        assertThat(source).doesNotContain("embedding_request", "request_id", "retry_released", "index-next");

        String claim = config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.claimPending")
            .getBoundSql(Map.of("version", 2L, "limit", 24, "leaseSeconds", 60))
            .getSql();
        assertThat(claim).contains("FOR UPDATE SKIP LOCKED", "NOT EXISTS", "v.configuration_version=?",
            "RETURNING", "LIMIT ?", "claimed_until", "clock_timestamp()");

        String total = config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.totalChunks")
            .getBoundSql(Map.of()).getSql();
        String ready = config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.readyChunks")
            .getBoundSql(Map.of("version", 2L)).getSql();
        assertThat(total).containsIgnoringCase("COUNT(*)").contains("knowledge_chunk");
        assertThat(ready).containsIgnoringCase("COUNT(*)")
            .contains("v.entry_version=c.entry_version", "v.configuration_version=?");

        String publish = config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.publish")
            .getBoundSql(Map.of()).getSql();
        assertThat(publish).contains("ON CONFLICT(chunk_id,configuration_version)", "dimensions", "CAST(? AS vector)");
        String failure = config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.recordFailure")
            .getBoundSql(Map.of()).getSql();
        assertThat(failure).contains("index_attempts+1", "THEN 'FAILED'", "last_error");
    }
    @Test void nearestUsesPerDimensionHnswExpressionsAndKeywordSearchUsesChunkTrigrams() throws Exception {
        var config = configuration();
        for (int dimensions : List.of(1024, 1536)) {
            String nearest = config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.nearest" + dimensions)
                .getBoundSql(Map.of()).getSql();
            assertThat(nearest).contains("configuration_version=?", "v.dimensions=" + dimensions,
                "ORDER BY (v.embedding::vector(" + dimensions + "))", "LIMIT ?")
                .doesNotContain("MATERIALIZED", "vector_dims", "knowledge_vector ");
        }

        String lexical = config.getMappedStatement("io.rcagent.knowledge.KnowledgeMapper.lexicalChunks")
            .getBoundSql(Map.of("patterns", List.of("%pool%", "%连接%"))).getSql();
        assertThat(lexical).contains("ILIKE ?", "ESCAPE", "c.heading_path", "c.content", "e.title", "LIMIT 20")
            .doesNotContain("%pool%");
        assertThat(HybridKnowledgeSearch.patterns(List.of("a%b_c\\d"))).containsExactly("%a\\%b\\_c\\\\d%");
    }
    @Test void migrationsCreateChunkAndVersionedVectorTablesWithoutLegacyZeroChunkStorage() throws Exception {
        String chunkMigration = resource("db/migration/V8__knowledge_chunk.sql");
        assertThat(chunkMigration).contains("CREATE TABLE knowledge_chunk", "heading_path", "char_count",
            "gin_trgm_ops", "claimed_until", "index_attempts", "index_state");
        String vectorMigration = resource("db/migration/V9__knowledge_chunk_vector.sql");
        assertThat(vectorMigration).contains("CREATE TABLE knowledge_chunk_vector",
            "PRIMARY KEY (chunk_id, configuration_version)", "embedding vector NOT NULL",
            "USING hnsw ((embedding::vector(1024)) vector_cosine_ops)",
            "USING hnsw ((embedding::vector(1536)) vector_cosine_ops)",
            "DROP TABLE IF EXISTS knowledge_vector", "dimensions IN (1024, 1536)");
        assertThat(vectorMigration).doesNotContain("'INDEXING'", "'PROCESSING'", "VALUES(NEW.id",
            "embedding_request", "retry_released");
    }
}
