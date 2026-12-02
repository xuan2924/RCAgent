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
    @Test void backgroundIndexingUsesCurrentVersionPendingBatchAndSqlCounts() throws Exception {
        var config = configuration();
        String source = resource("mappers/EmbeddingMapper.xml") + resource("mappers/KnowledgeMapper.xml");
        // The manual per-entry ledger is no longer an execution dependency.
        assertThat(source).doesNotContain("embedding_request", "request_id", "retry_released", "index-next");

        String pending = config.getMappedStatement("io.rcagent.knowledge.KnowledgeMapper.pendingBatch")
            .getBoundSql(Map.of("version", 2L, "limit", 64)).getSql();
        assertThat(pending).contains("NOT EXISTS", "v.configuration_version=?", "v.entry_version=e.version", "LIMIT ?");

        String total = config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.totalEntries")
            .getBoundSql(Map.of()).getSql();
        String ready = config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.readyEntries")
            .getBoundSql(Map.of("version", 2L)).getSql();
        assertThat(total).containsIgnoringCase("COUNT(*)");
        assertThat(ready).containsIgnoringCase("COUNT(*)")
            .contains("v.entry_version=e.version", "v.configuration_version=?");

        String publish = config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.publish")
            .getBoundSql(Map.of()).getSql();
        assertThat(publish).contains("ON CONFLICT(entry_id)", "configuration_version=EXCLUDED.configuration_version");
    }
    @Test void nearestUsesOrderedHnswScanAndKeywordSearchUsesTrigramIlike() throws Exception {
        var config = configuration();
        String nearest = config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.nearest")
            .getBoundSql(Map.of()).getSql();
        assertThat(nearest).contains("configuration_version=?", "ORDER BY embedding <=>", "LIMIT ?")
            .doesNotContain("MATERIALIZED", "vector_dims");

        String lexical = config.getMappedStatement("io.rcagent.knowledge.KnowledgeMapper.lexicalCandidates")
            .getBoundSql(Map.of("patterns", List.of("%pool%", "%连接池%"))).getSql();
        assertThat(lexical).contains("ILIKE ?", "ESCAPE", "THEN 3 ELSE 0 END", "THEN 1 ELSE 0 END", "LIMIT 20")
            .doesNotContain("%pool%");
        assertThat(HybridKnowledgeSearch.patterns(List.of("a%b_c\\d"))).containsExactly("%a\\%b\\_c\\\\d%");
    }
    @Test void baselineRetainsFixedVectorSpaceHnswAndLegacyLedgerTable() throws Exception {
        String migration = resource("db/migration/V1__core_schema.sql");
        assertThat(migration).contains("AFTER UPDATE OR DELETE ON knowledge_entry",
            "DELETE FROM knowledge_vector WHERE entry_id = OLD.id", "embedding vector(1536) NOT NULL",
            "USING hnsw (embedding vector_cosine_ops)", "gin_trgm_ops",
            // Legacy table remains in the immutable V1 baseline but is no longer used by application SQL.
            "CREATE TABLE embedding_request");
        assertThat(migration).doesNotContain("'INDEXING'", "'PROCESSING'", "VALUES(NEW.id");
    }
}
