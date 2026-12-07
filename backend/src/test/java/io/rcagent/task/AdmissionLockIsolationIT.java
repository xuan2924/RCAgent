package io.rcagent.task;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.mybatis.UuidTypeHandler;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.mybatis.spring.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;

import java.time.*;
import java.util.UUID;
import java.util.concurrent.*;

/**
 * Real PostgreSQL: an admitted alert storm holds the ALERT admission lock. Because manual and alert quotas are
 * independent columns, a manual emergency submission must commit without waiting for the storm transaction.
 */
@Testcontainers
class AdmissionLockIsolationIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));

    private static HikariDataSource ds;
    private static MyBatisTaskStore tasks;
    private static TransactionTemplate transactions;
    private final ExecutorService pool = Executors.newFixedThreadPool(2);

    @BeforeAll
    static void setUp() throws Exception {
        ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl());
        ds.setUsername(pg.getUsername());
        ds.setPassword(pg.getPassword());
        ds.setMaximumPoolSize(4);
        Flyway.configure().dataSource(ds).load().migrate();
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setTypeHandlers(new UuidTypeHandler());
        var configuration = new org.apache.ibatis.session.Configuration();
        configuration.setMapUnderscoreToCamelCase(true);
        factory.setConfiguration(configuration);
        factory.setMapperLocations(new ClassPathResource("mappers/TaskMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        tasks = new MyBatisTaskStore(session.getMapper(TaskMapper.class), SchedulingProperties.defaults());
        transactions = new TransactionTemplate(new DataSourceTransactionManager(ds));
    }

    @AfterAll
    static void tearDown() {
        if (ds != null) ds.close();
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    @Test
    void holdingTheAlertAdmissionLockDoesNotBlockAManualSubmission() throws Exception {
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var alertTransaction = pool.submit(() -> transactions.executeWithoutResult(status -> {
            tasks.lockAdmission("ALERT");
            held.countDown();
            await(release);
        }));
        assertThat(held.await(5, TimeUnit.SECONDS)).as("alert admission lock is held").isTrue();
        try {
            var submission = pool.submit(() -> transactions.execute(status -> {
                var now = Instant.parse("2026-01-01T00:00:00Z");
                return tasks.insertManual(new TaskView(UUID.randomUUID(), "manual emergency", "orders",
                        now.minusSeconds(60), now, TaskStatus.QUEUED.name(), "admin", now, null), "req-1", "digest-1");
            }));
            assertThat(submission.get(2, TimeUnit.SECONDS)).as("manual submission is independent of alert admission")
                    .isNotNull();
        } finally {
            release.countDown();
            alertTransaction.get(10, TimeUnit.SECONDS);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
