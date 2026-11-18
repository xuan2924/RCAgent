package io.rcagent.knowledge;

import io.rcagent.common.mybatis.UuidTypeHandler;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/** Parser/SQL contracts only: real PostgreSQL migration and race verification remain separate. */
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
    @Test void singleTableQueriesAndAtomicRequestFenceAreParameterized() throws Exception {
        var config = configuration();
        String source = resource("mappers/EmbeddingMapper.xml");
        assertThat(source.toUpperCase(Locale.ROOT)).doesNotContain(" JOIN ", "CLAIM_TOKEN", "LEASE_UNTIL");
        for (String operation : List.of("lockConfiguration", "lockRequest")) {
            assertThat(config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper." + operation)
                .getBoundSql(Map.of()).getSql()).contains("FOR UPDATE");
        }
        String finish = config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.finishRequest").getBoundSql(Map.of()).getSql();
        assertThat(finish).contains("request_id=? AND state='RUNNING'", "finished_at=clock_timestamp()");
        String recover = config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.recoverRequests").getBoundSql(Map.of()).getSql();
        assertThat(recover).contains("state='UNCERTAIN'", "state='RUNNING'", "interval '60 seconds' <= clock_timestamp()");
        String nearest = config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.nearest").getBoundSql(Map.of()).getSql();
        assertThat(nearest).contains("MATERIALIZED", "configuration_version=?", "vector_dims(embedding)=?", "CAST(? AS vector)", "LIMIT ?");
        String lexical = config.getMappedStatement("io.rcagent.knowledge.KnowledgeMapper.lexicalCandidates")
            .getBoundSql(Map.of("terms", List.of("pool", "e_conn_reset"))).getSql();
        assertThat(lexical).contains("THEN 3 ELSE 0 END", "THEN 1 ELSE 0 END", "LIMIT 20").doesNotContain("e_conn_reset");
        String batch = config.getMappedStatement("io.rcagent.knowledge.KnowledgeMapper.findAll")
            .getBoundSql(Map.of("ids", List.of(UUID.randomUUID(), UUID.randomUUID()))).getSql();
        assertThat(batch).contains("WHERE id IN").doesNotContain("JOIN");
    }
    @Test void failedVersionSkipsToSecondEntryUntilExplicitRetryAndRetainsFailureHistory() throws Exception {
        var source = new org.h2.jdbcx.JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL");
        var config = configuration();
        config.setEnvironment(new org.apache.ibatis.mapping.Environment("test", new org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory(), source));
        try (var session = new org.apache.ibatis.session.SqlSessionFactoryBuilder().build(config).openSession(true);
             var sql = session.getConnection().createStatement()) {
            UUID first = UUID.randomUUID(), second = UUID.randomUUID();
            sql.execute("CREATE TABLE knowledge_entry(id uuid,version bigint,updated_at integer)");
            sql.execute("CREATE TABLE knowledge_vector(configuration_version bigint,entry_id uuid,entry_version bigint)");
            sql.execute("CREATE TABLE embedding_request(configuration_version bigint,entry_id uuid,entry_version bigint,state varchar,retry_released boolean default false)");
            sql.execute("INSERT INTO knowledge_entry VALUES ('" + first + "',3,1),('" + second + "',1,2)");
            var entries = session.getMapper(KnowledgeMapper.class);
            assertThat(entries.nextPending(1)).contains(new KnowledgeMapper.Version(first, 3));
            sql.execute("INSERT INTO embedding_request(configuration_version,entry_id,entry_version,state) VALUES (1,'" + first + "',3,'FAILED')");
            session.clearCache();
            assertThat(entries.nextPending(1)).contains(new KnowledgeMapper.Version(second, 1));
            assertThat(entries.nextPending(2)).contains(new KnowledgeMapper.Version(first, 3));
            assertThat(session.getMapper(EmbeddingMapper.class).releaseFailed(1)).isOne();
            assertThat(entries.nextPending(1)).contains(new KnowledgeMapper.Version(first, 3));
            try (var result = sql.executeQuery("SELECT state FROM embedding_request")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString(1)).isEqualTo("FAILED");
            }
        }
    }

    @Test void incrementalMigrationRemovesBusinessForeignKeysAndSecondExecutionLedger() throws Exception {
        String migration = resource("db/migration/V18__v0_convergence_simplification.sql");
        assertThat(migration).contains("pg_constraint", "contype = 'f'", "spring_session_attributes", "DROP CONSTRAINT %I",
            "DROP TABLE IF EXISTS workspace_network", "DROP COLUMN claim_token", "DROP COLUMN lease_until",
            "DROP COLUMN error_code", "DROP COLUMN state", "AFTER UPDATE OR DELETE ON knowledge_entry",
            "DELETE FROM knowledge_vector WHERE entry_id = OLD.id", "WHERE state = 'RUNNING'",
            "'RUNNING','READY','FAILED','STALE','NO_PENDING','UNCERTAIN'", "ADD COLUMN entry_version bigint",
            "ADD COLUMN actor", "ADD COLUMN finished_at");
        assertThat(migration).doesNotContain("ALTER TABLE workspace_operation", "REFERENCES", "VALUES(NEW.id");
        // Prior deployed migrations are not rewritten to hide the old model.
        assertThat(resource("db/migration/V8__knowledge_vectors.sql")).contains("claim_token", "'INDEXING'");
        assertThat(resource("db/migration/V17__embedding_request_identity.sql")).contains("WHERE state='PROCESSING'");
    }
}
