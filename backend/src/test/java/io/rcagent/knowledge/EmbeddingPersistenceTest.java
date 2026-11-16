package io.rcagent.knowledge;

import io.rcagent.common.mybatis.UuidTypeHandler;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/** Parser/SQL contracts only; this does not verify PostgreSQL vector operators, triggers or lock races. */
class EmbeddingPersistenceTest {
    @Test void mutationsAndQueriesAreVersionFencedAndParameterized() throws Exception {
        var config=new Configuration(); config.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        String path="mappers/EmbeddingMapper.xml";
        try(var stream=getClass().getClassLoader().getResourceAsStream(path)) {
            new XMLMapperBuilder(stream,config,path,config.getSqlFragments()).parse();
        }
        for(String operation:new String[]{"complete","fail"}) {
            String sql=config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper."+operation).getBoundSql(Map.of()).getSql();
            assertThat(sql).contains("entry_version=?","configuration_version=?","claim_token=?","lease_until>clock_timestamp()");
        }
        String claim=config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.claim").getBoundSql(Map.of()).getSql();
        assertThat(claim).contains("v.state='PENDING'").doesNotContain("v.state='INDEXING'");
        String finish=config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.finishRequest").getBoundSql(Map.of()).getSql();
        assertThat(finish).contains("request_id=?", "state='PROCESSING'", "locked.lease_until>clock_timestamp()",
            "WITH locked AS MATERIALIZED", "FOR UPDATE", "FROM locked");
        assertThat(config.hasStatement("io.rcagent.knowledge.EmbeddingMapper.requestCount")).isFalse();
        String retry=config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.retry").getBoundSql(Map.of()).getSql();
        assertThat(retry).contains("claim_token=NULL", "lease_until=NULL", "lease_until<=clock_timestamp()");
        try(var stream=getClass().getClassLoader().getResourceAsStream("db/migration/V17__embedding_request_identity.sql")) {
            assertThat(new String(stream.readAllBytes(),StandardCharsets.UTF_8))
                .contains("request_id uuid PRIMARY KEY", "CREATE UNIQUE INDEX", "WHERE state='PROCESSING'");
        }
        String nearest=config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.nearest").getBoundSql(Map.of()).getSql();
        assertThat(nearest).contains("MATERIALIZED","v.entry_version=k.version","c.version=v.configuration_version","CAST(? AS vector)","LIMIT ?");
        assertThat(config.getMappedStatement("io.rcagent.knowledge.EmbeddingMapper.claim").isDirtySelect()).isTrue();
        try(var stream=getClass().getClassLoader().getResourceAsStream("db/migration/V8__knowledge_vectors.sql")) {
            String migration=new String(stream.readAllBytes(),StandardCharsets.UTF_8);
            assertThat(migration).contains("CREATE EXTENSION IF NOT EXISTS vector","ON DELETE CASCADE","AFTER INSERT OR UPDATE ON knowledge_entry",
                "FOR SHARE","embedding=NULL","claim_token=NULL");
        }
    }
}
