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

/** Real disposable PostgreSQL/pgvector: chunking, blue/green versions, multi-node claims and dead letters. */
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
        volatile String poisonMarker;
        volatile boolean available = true;

        public boolean configured() { return available; }
        public String identity() { return "it-provider"; }
        public float[] embed(EmbeddingSettings settings, String text) {
            calls.incrementAndGet();
            if (available && poisonMarker != null && text.contains(poisonMarker))
                throw new BusinessException("EMBEDDING_PROVIDER_FAILED", "sanitized", HttpStatus.BAD_GATEWAY);
            if (available && failOnceMarker != null && text.contains(failOnceMarker) && failedOnce.compareAndSet(false, true))
                throw new BusinessException("EMBEDDING_PROVIDER_FAILED", "sanitized", HttpStatus.BAD_GATEWAY);
            return vector(text, settings.dimensions());
        }
        public float[] embedQuery(EmbeddingSettings settings, String text) { return vector(text, settings.dimensions()); }
        static float[] vector(String text, int dimensions) {
            float[] values = new float[dimensions];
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
    KnowledgeService service;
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
        service = new KnowledgeService(knowledge);
        configuration = new EmbeddingConfigurationService(mapper, provider, new KnowledgeIndexWorker(
                mapper, knowledge, provider, transactions, new KnowledgeIndexProperties(24, 5, 60),
                java.time.Clock.systemUTC()));
        search = new HybridKnowledgeSearch(knowledge, mapper, provider, configuration);
    }

    @AfterEach void close() { ctx.close(); }

    UUID create(String title, String content) {
        return service.create(new KnowledgeService.Write(title, content, "runbook", null, true), "admin").id();
    }

    EmbeddingSettings configure(boolean enabled, String model, int dimensions) {
        var current = mapper.settings();
        return new TransactionTemplate(transactions).execute(status -> configuration.configure(
                new EmbeddingConfigurationService.EmbeddingUpdate(current.version(), enabled, model, dimensions, 0.0, true), "admin")).settings();
    }

    long chunks() { return db.queryForObject("SELECT COUNT(*) FROM knowledge_chunk", Long.class); }
    long vectors() { return db.queryForObject("SELECT COUNT(*) FROM knowledge_chunk_vector", Long.class); }
    long vectors(long version) {
        return db.queryForObject("SELECT COUNT(*) FROM knowledge_chunk_vector WHERE configuration_version=?", Long.class, version);
    }

    KnowledgeIndexWorker worker(int batchSize, int maxAttempts) {
        return new KnowledgeIndexWorker(mapper, knowledge, provider,
                transactions, new KnowledgeIndexProperties(batchSize, maxAttempts, 60),
                java.time.Clock.systemUTC());
    }

    void indexAll(KnowledgeIndexWorker worker) {
        var now = Instant.parse("2026-01-01T00:00:00Z");
        for (int tick = 0; tick < 200; tick++) {
            worker.run(now.plusSeconds(tick));
            if (db.queryForObject("SELECT COUNT(*) FROM knowledge_chunk c WHERE NOT EXISTS "
                    + "(SELECT 1 FROM knowledge_chunk_vector v WHERE v.chunk_id=c.id AND v.entry_version=c.entry_version "
                    + "AND v.configuration_version=(SELECT version FROM embedding_configuration WHERE id=1))", Long.class) == 0) return;
        }
        throw new AssertionError("chunks never fully indexed");
    }

    @Test void longChineseRunbookIsChunkedAndIndexedInBoundedBatches() {
        var settings = configure(true, "test-model", 1536);
        String content = "# 订单服务连接池手册\n\n"
                + "## 排查步骤\n\n" + ("连接池等待超时，先检查最大连接数与慢 SQL。".repeat(80)) + "\n\n"
                + "## 回滚预案\n\n" + ("回滚到上一版本连接池配置并观察等待时间。".repeat(80));
        UUID entry = create("订单服务连接池手册", content);

        assertThat(chunks()).isGreaterThan(1);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM knowledge_chunk WHERE entry_id=? AND entry_version=1",
                Long.class, entry)).isEqualTo(chunks());
        assertThat(chunks()).isLessThanOrEqualTo(32);

        indexAll(worker(4, 5));

        assertThat(vectors(settings.version())).isEqualTo(chunks());
        assertThat(configuration.counts(settings.version()))
                .isEqualTo(new EmbeddingConfigurationService.EmbeddingCounts(chunks(), chunks(), 0));
        assertThat(provider.calls.get()).isGreaterThanOrEqualTo((int) chunks());
    }

    @Test void switchingEmbeddingSpaceKeepsOldVectorsOnlineAndDegradesToKeywordsUntilReady() {
        var first = configure(true, "test-model", 1536);
        UUID entry = create("连接池手册", "# 连接池\n\n" + "HikariCP 连接池耗尽时先看等待时间。".repeat(40));
        indexAll(worker(24, 5));
        long firstVectors = vectors(first.version());
        assertThat(firstVectors).isGreaterThan(0);

        var second = configure(true, "bge-m3", 1024);

        // Blue/green: nothing is deleted when the model changes, so the old version remains served.
        assertThat(second.version()).isEqualTo(first.version() + 1);
        assertThat(vectors(first.version())).isEqualTo(firstVectors);
        assertThat(vectors(second.version())).isZero();
        // While the new space is rebuilding, space-free Chinese recall still answers via keywords.
        var degraded = search.search("连接池耗尽", 3);
        assertThat(degraded.mode()).isEqualTo("KEYWORD");
        assertThat(degraded.degradedReason()).isEqualTo("KNOWLEDGE_INDEX_NOT_READY");
        assertThat(degraded.matches()).isNotEmpty();

        indexAll(worker(4, 5));

        assertThat(vectors(second.version())).isEqualTo(chunks());
        assertThat(db.queryForObject("SELECT COUNT(DISTINCT dimensions) FROM knowledge_chunk_vector WHERE configuration_version=?",
                Integer.class, second.version())).isEqualTo(1);
        assertThat(db.queryForObject("SELECT dimensions FROM knowledge_chunk_vector WHERE configuration_version=? LIMIT 1",
                Integer.class, second.version())).isEqualTo(1024);
        // Superseded versions are cleaned only after the replacement space is fully ready.
        assertThat(vectors(first.version())).isZero();
        assertThat(vectors()).isEqualTo(chunks());
        assertThat(entry).isNotNull();
    }

    @Test void twoWorkersClaimDisjointBatchesAndNeverEmbedAChunkTwice() throws Exception {
        var settings = configure(true, "test-model", 1024);
        create("并发手册", "# 并发\n\n" + "多节点索引排查步骤。".repeat(900));
        assertThat(chunks()).isGreaterThan(4);

        var first = worker(2, 5);
        var second = worker(2, 5);
        var started = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> left = pool.submit(() -> { await(started); indexAll(first); });
            Future<?> right = pool.submit(() -> { await(started); indexAll(second); });
            started.countDown();
            left.get(60, TimeUnit.SECONDS);
            right.get(60, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(vectors(settings.version())).isEqualTo(chunks());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM (SELECT chunk_id FROM knowledge_chunk_vector GROUP BY chunk_id HAVING COUNT(*)>1) duplicates", Long.class))
                .isZero();
        assertThat(provider.calls.get())
                .as("each chunk is embedded exactly once across both workers")
                .isEqualTo((int) chunks());
    }

    @Test void poisonedChunkBecomesADeadLetterAfterMaxAttemptsWithoutBlockingOthers() {
        var settings = configure(true, "test-model", 1536);
        create("正常手册", "# 正常\n\n" + "连接池排查步骤。".repeat(300));
        create("毒化手册", "# 毒化\n\nEDGE_CASE_POISON 无法向量化的内容");
        provider.poisonMarker = "EDGE_CASE_POISON";
        // One poisoned segment must not dead-letter the healthy chunks claimed in the same batch.
        var worker = new KnowledgeIndexWorker(mapper, knowledge, provider, transactions,
                new KnowledgeIndexProperties(4, 3, 60, 0), java.time.Clock.systemUTC());

        var now = Instant.parse("2026-01-01T00:00:00Z");
        for (int tick = 0; tick < 10; tick++) worker.run(now.plusSeconds(tick * 10));

        assertThat(db.queryForObject("SELECT COUNT(*) FROM knowledge_chunk WHERE index_state='FAILED'", Long.class))
                .isEqualTo(1);
        assertThat(db.queryForObject("SELECT index_attempts FROM knowledge_chunk WHERE index_state='FAILED'", Integer.class))
                .isEqualTo(3);
        assertThat(vectors(settings.version())).isEqualTo(chunks() - 1);
        assertThat(configuration.counts(settings.version()).pending()).isEqualTo(1);
    }

    private static void await(CountDownLatch latch) {
        try { latch.await(); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
    }
}
