package io.rcagent.knowledge;

import static org.assertj.core.api.Assertions.*;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** Real disposable PostgreSQL/pgvector: batch worker, retry, version fencing and Chinese keywords. */
@Testcontainers
class KnowledgeIndexIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));

    // No @Configuration: test classes are on the component-scan path of ApplicationWiringTest.
    @EnableTransactionManagement(proxyTargetClass = true)
    static class Config {
        @Bean HikariDataSource dataSource() {
            var ds = new HikariDataSource();
            ds.setJdbcUrl(pg.getJdbcUrl());
            ds.setUsername(pg.getUsername());
            ds.setPassword(pg.getPassword());
            ds.setMaximumPoolSize(8);
            return ds;
        }
        @Bean DataSourceTransactionManager transactions(HikariDataSource ds) { return new DataSourceTransactionManager(ds); }
        @Bean SqlSessionTemplate session(HikariDataSource ds) throws Exception {
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(ds);
            factory.setTypeHandlers(new UuidTypeHandler());
            factory.setMapperLocations(new ClassPathResource("mappers/EmbeddingMapper.xml"),
                    new ClassPathResource("mappers/KnowledgeMapper.xml"));
            return new SqlSessionTemplate(factory.getObject());
        }
        @Bean EmbeddingMapper embeddingMapper(SqlSessionTemplate session) { return session.getMapper(EmbeddingMapper.class); }
        @Bean KnowledgeMapper knowledgeMapper(SqlSessionTemplate session) { return session.getMapper(KnowledgeMapper.class); }
    }

    static final class DeterministicProvider implements EmbeddingProvider {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicBoolean failedOnce = new AtomicBoolean();
        volatile String failOnceMarker;
        volatile boolean available = true;

        public boolean configured() { return available; }
        public String identity() { return "it-provider"; }
        public float[] embed(EmbeddingSettings settings, String text) {
            calls.incrementAndGet();
            if (available && failOnceMarker != null && text.contains(failOnceMarker) && failedOnce.compareAndSet(false, true))
                throw new BusinessException("EMBEDDING_PROVIDER_FAILED", "sanitized", HttpStatus.BAD_GATEWAY);
            return vector(text);
        }
        public float[] embedQuery(EmbeddingSettings settings, String text) { return vector(text); }
        static float[] vector(String text) {
            float[] values = new float[1536];
            int hash = text.hashCode();
            values[0] = 1;
            values[1] = hash == 0 ? 1 : hash;
            return values;
        }
    }

    AnnotationConfigApplicationContext ctx;
    JdbcTemplate db;
    EmbeddingMapper mapper;
    KnowledgeMapper knowledge;
    DataSourceTransactionManager transactions;
    DeterministicProvider provider;
    KnowledgeIndexWorker worker;
    EmbeddingConfigurationService configuration;
    HybridKnowledgeSearch search;

    @BeforeEach void setup() {
        ctx = new AnnotationConfigApplicationContext(Config.class);
        var ds = ctx.getBean(HikariDataSource.class);
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute("TRUNCATE knowledge_entry CASCADE");
        db.execute("TRUNCATE embedding_audit");
        db.execute("UPDATE embedding_configuration SET version=1,enabled=false,model='text-embedding-3-small',dimensions=1536,minimum_score=0.0,provider_identity=''");
        mapper = ctx.getBean(EmbeddingMapper.class);
        knowledge = ctx.getBean(KnowledgeMapper.class);
        transactions = ctx.getBean(DataSourceTransactionManager.class);
        provider = new DeterministicProvider();
        worker = new KnowledgeIndexWorker(mapper, knowledge, provider, transactions);
        configuration = new EmbeddingConfigurationService(mapper, provider, worker);
        search = new HybridKnowledgeSearch(knowledge, mapper, provider, configuration);
    }

    @AfterEach void close() { ctx.close(); }

    UUID insert(String title, String content) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO knowledge_entry(id,title,content,source,created_by,updated_by) VALUES(?,?,?,'runbook','admin','admin')",
                id, title, content);
        return id;
    }

    EmbeddingSettings configure(boolean enabled, String model) {
        var current = mapper.settings();
        return new TransactionTemplate(transactions).execute(status -> configuration.configure(
                new EmbeddingConfigurationService.EmbeddingUpdate(current.version(), enabled, model, 1536, 0.0, true), "admin")).settings();
    }

    long vectors() { return db.queryForObject("SELECT COUNT(*) FROM knowledge_vector", Long.class); }
    long vectors(long version) {
        return db.queryForObject("SELECT COUNT(*) FROM knowledge_vector WHERE configuration_version=?", Long.class, version);
    }

    @Test void indexesSeventyEntriesInBatchesOfSixtyFourAndCountsWithSql() {
        var settings = configure(true, "test");
        var entries = new ArrayList<UUID>();
        for (int index = 0; index < 70; index++) entries.add(insert("手册 " + index, "连接池排查步骤 " + index));

        var first = Instant.parse("2026-01-01T00:00:00Z");
        worker.run(first);

        assertThat(configuration.counts(settings.version())).isEqualTo(new EmbeddingConfigurationService.EmbeddingCounts(70, 64, 6));
        assertThat(vectors(settings.version())).isEqualTo(64);
        assertThat(knowledge.pendingBatch(settings.version(), 64)).hasSize(6);
        assertThat(worker.state().lastBatchSize()).isEqualTo(64);
        assertThat(worker.state().lastPublished()).isEqualTo(64);

        worker.run(first.plusSeconds(1));

        assertThat(configuration.counts(settings.version())).isEqualTo(new EmbeddingConfigurationService.EmbeddingCounts(70, 70, 0));
        assertThat(vectors(settings.version())).isEqualTo(70);
        assertThat(knowledge.pendingBatch(settings.version(), 64)).isEmpty();
        assertThat(provider.calls).hasValue(70);
        assertThat(entries).hasSize(70);
    }

    @Test void configurationSwitchInvalidatesRebuildsAndNeverMixesVectorSpaces() {
        var first = configure(true, "test");
        UUID entry = insert("连接池手册", "HikariCP 连接池耗尽时先看等待时间");
        worker.run(Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(vectors(first.version())).isEqualTo(1);
        assertThat(db.queryForObject("SELECT indexname FROM pg_indexes WHERE tablename='knowledge_vector' AND indexname='knowledge_vector_hnsw'", String.class))
                .isEqualTo("knowledge_vector_hnsw");

        var second = configure(true, "next-model");

        assertThat(second.version()).isEqualTo(first.version() + 1);
        assertThat(vectors()).isZero();
        var queryVector = EmbeddingVector.literal(DeterministicProvider.vector("连接池"), 1536);
        assertThat(mapper.nearest(first.version(), queryVector, -1.0, 20)).isEmpty();

        // Even if a stale row survives elsewhere, retrieval filtered by the current space cannot see it.
        db.update("INSERT INTO knowledge_vector(entry_id,entry_version,configuration_version,embedding) VALUES(?,1,?,CAST(? AS vector))",
                entry, first.version(), queryVector);
        assertThat(mapper.nearest(second.version(), queryVector, -1.0, 20)).isEmpty();
        assertThat(mapper.nearest(first.version(), queryVector, -1.0, 20)).hasSize(1);

        worker.run(Instant.parse("2026-01-02T00:00:00Z"));
        assertThat(vectors(second.version())).isEqualTo(1);
        assertThat(mapper.nearest(second.version(), queryVector, -1.0, 20))
                .extracting(EmbeddingMapper.Scored::entryId).containsExactly(entry);
    }

    @Test void chineseKeywordSearchHitsThroughTrigramIlikeAndReportsDegradation() {
        UUID pool = insert("订单服务连接池耗尽排查", "HikariCP 连接池等待超时，检查最大连接数与慢 SQL");
        insert("磁盘容量告警", "清理旧日志与归档文件");
        configure(false, "text-embedding-3-small");

        var result = search.search("连接池", 3);

        assertThat(result.mode()).isEqualTo("KEYWORD");
        assertThat(result.degradedReason()).isEqualTo("EMBEDDING_NOT_CONFIGURED");
        assertThat(result.matches()).extracting(match -> match.entry().id()).containsExactly(pool);
        assertThat(result.matches().getFirst().entry().title()).contains("连接池");
    }

    @Test void keywordPatternsTreatPercentAndUnderscoreLiterally() {
        UUID percent = insert("容量达到 100% 的告警", "磁盘使用率 100%");
        UUID underscore = insert("错误码 E_CONN_RESET", "连接被重置");
        insert("无关条目", "普通内容");
        configure(false, "text-embedding-3-small");

        assertThat(search.search("%", 5).matches()).extracting(match -> match.entry().id()).containsExactly(percent);
        assertThat(search.search("_", 5).matches()).extracting(match -> match.entry().id()).containsExactly(underscore);
    }

    @Test void transientProviderFailureBacksOffThenRetriesWithoutDuplicates() {
        var settings = configure(true, "test");
        UUID broken = insert("E_CONN_RESET 手册", "连接被重置的处理步骤");
        UUID healthy = insert("普通手册", "无关内容");
        provider.failOnceMarker = "E_CONN_RESET";

        var now = Instant.parse("2026-01-01T00:00:00Z");
        worker.run(now);
        assertThat(vectors(settings.version())).isEqualTo(1);
        assertThat(worker.state().lastFailed()).isEqualTo(1);
        assertThat(worker.state().lastErrorCode()).isEqualTo("EMBEDDING_PROVIDER_FAILED");

        worker.run(now.plusSeconds(1));
        assertThat(vectors(settings.version())).isEqualTo(1);

        worker.run(now.plusSeconds(6));
        assertThat(vectors(settings.version())).isEqualTo(2);
        assertThat(db.queryForObject("SELECT entry_version FROM knowledge_vector WHERE entry_id=?", Long.class, broken)).isEqualTo(1L);
        assertThat(db.queryForObject("SELECT entry_version FROM knowledge_vector WHERE entry_id=?", Long.class, healthy)).isEqualTo(1L);
        assertThat(worker.state().lastPublished()).isEqualTo(1);
    }

    @Test void concurrentWorkersPublishEachEntryOnceWithMatchingVersions() throws Exception {
        var settings = configure(true, "test");
        for (int index = 0; index < 20; index++) insert("并发手册 " + index, "并发索引内容 " + index);
        var started = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> left = pool.submit(() -> { await(started); worker.run(Instant.parse("2026-01-01T00:00:00Z")); });
            Future<?> right = pool.submit(() -> { await(started); worker.run(Instant.parse("2026-01-01T00:00:00Z")); });
            started.countDown();
            left.get(30, TimeUnit.SECONDS);
            right.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(vectors(settings.version())).isEqualTo(20);
        assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM knowledge_vector v JOIN knowledge_entry e ON e.id=v.entry_id
                WHERE v.entry_version=e.version AND v.configuration_version=?
                """, Long.class, settings.version())).isEqualTo(20);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM (SELECT entry_id FROM knowledge_vector GROUP BY entry_id HAVING COUNT(*)>1) duplicates", Long.class))
                .isZero();
    }

    private static void await(CountDownLatch latch) {
        try { latch.await(); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
    }
}
