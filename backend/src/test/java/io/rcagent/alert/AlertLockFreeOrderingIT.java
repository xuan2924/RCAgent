package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.task.*;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Real PostgreSQL: two concurrent requests that carry the same alerts in opposite order must not deadlock
 * or hit the 2s lock_timeout, because every batch upserts rows in one global primary-key order.
 * Proves ordering of row locks on a real database; it does not exercise Alertmanager or HTTP.
 */
@Testcontainers
class AlertLockFreeOrderingIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));
    static final Instant NOW = Instant.parse("2026-01-01T00:30:00Z");
    static final int ALERTS = 20;
    static final int ROUNDS = 15;

    static AlertWebhook hook(int round, boolean reversed) {
        var starts = NOW.minusSeconds(1500 - round * 60L);
        var list = new ArrayList<AlertWebhook.Alert>();
        for (int i = 0; i < ALERTS; i++) {
            list.add(new AlertWebhook.Alert("firing", Map.of("alertname", "alert-" + i, "service_name", "orders"),
                    Map.of("summary", "s"), starts, null, null));
        }
        if (reversed) Collections.reverse(list);
        return new AlertWebhook("4", "group", "firing", "rcagent", Map.of("service_name", "orders"), 0L, list);
    }

    @Test
    void oppositeOrderBatchesNeitherDeadlockNorLoseEvents() throws Exception {
        try (var ds = new HikariDataSource()) {
            ds.setJdbcUrl(pg.getJdbcUrl());
            ds.setUsername(pg.getUsername());
            ds.setPassword(pg.getPassword());
            ds.setMaximumPoolSize(8);
            Flyway.configure().dataSource(ds).load().migrate();
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(ds);
            factory.setTypeHandlers(new UuidTypeHandler());
            var config = new org.apache.ibatis.session.Configuration();
            config.setMapUnderscoreToCamelCase(true);
            factory.setConfiguration(config);
            factory.setMapperLocations(new ClassPathResource("mappers/TaskMapper.xml"), new ClassPathResource("mappers/AlertMapper.xml"));
            var session = new SqlSessionTemplate(factory.getObject());
            var store = new MyBatisAlertStore(session.getMapper(AlertMapper.class),
                    new MyBatisTaskStore(session.getMapper(TaskMapper.class), SchedulingProperties.defaults()));
            var ingestion = new AlertIngestion(new AlertNormalizer(new ObjectMapper(), "primary"),
                    new AlertPlanner(new AlertTaskPolicy(), Duration.ofMinutes(15), UUID::randomUUID),
                    store, new TransactionTemplate(new DataSourceTransactionManager(ds)), java.time.Clock.fixed(NOW, ZoneOffset.UTC));
            var db = new JdbcTemplate(ds);
            db.execute("TRUNCATE task_alert_context, alert_event, alert_record, alert_group, diagnosis_task CASCADE");
            var pool = Executors.newFixedThreadPool(2);
            var failures = new CopyOnWriteArrayList<Throwable>();
            try {
                for (int round = 0; round < ROUNDS; round++) {
                    var barrier = new CyclicBarrier(2);
                    var forward = hook(round, false);
                    var backward = hook(round, true);
                    var jobs = new ArrayList<Future<?>>();
                    for (var hook : List.of(forward, backward)) {
                        jobs.add(pool.submit(() -> {
                            try {
                                barrier.await(10, TimeUnit.SECONDS);
                                ingestion.accept(hook);
                            } catch (Throwable t) {
                                failures.add(t);
                            }
                        }));
                    }
                    for (var job : jobs) job.get(60, TimeUnit.SECONDS);
                }
            } finally {
                pool.shutdownNow();
            }
            assertThat(failures).as("no deadlock or lock timeout").isEmpty();
            assertThat(db.queryForObject("SELECT count(*) FROM alert_event", Integer.class)).isEqualTo(ALERTS * ROUNDS);
            assertThat(db.queryForObject("SELECT count(*) FROM alert_record", Integer.class)).isEqualTo(ALERTS);
            // Both requests carried every event: each is received exactly twice, whatever the interleaving.
            assertThat(db.queryForList("SELECT DISTINCT deliveries FROM alert_event", Long.class)).containsExactly(2L);
        }
    }
}
