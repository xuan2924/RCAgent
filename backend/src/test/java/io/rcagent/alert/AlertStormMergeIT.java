package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.task.*;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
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
 * Real PostgreSQL: alerts of one storm (same source, service and group labels) that arrive in separate requests
 * inside the cooldown window converge on one diagnosis task, whether the requests are sequential or concurrent.
 * Does not exercise Alertmanager or HTTP.
 */
@Testcontainers
class AlertStormMergeIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));
    static final Instant NOW = Instant.parse("2026-01-01T00:30:00Z");
    static final int ROUNDS = 20;

    static HikariDataSource ds;
    static JdbcTemplate db;
    static AlertMapper mapper;
    static MyBatisAlertStore store;

    /** Clock the test advances between requests. */
    static final class StepClock extends Clock {
        volatile Instant now = NOW;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @BeforeAll
    static void setUp() throws Exception {
        ds = new HikariDataSource();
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
        mapper = session.getMapper(AlertMapper.class);
        store = new MyBatisAlertStore(mapper,
                new MyBatisTaskStore(session.getMapper(TaskMapper.class), SchedulingProperties.defaults()));
        db = new JdbcTemplate(ds);
    }

    @AfterAll
    static void tearDown() {
        if (ds != null) ds.close();
    }

    @BeforeEach
    void clean() {
        db.execute("TRUNCATE task_alert_context, alert_event, alert_record, alert_group, diagnosis_task CASCADE");
    }

    static AlertIngestion ingestion(Clock clock) {
        return new AlertIngestion(new AlertNormalizer(new ObjectMapper(), "primary"),
                AlertStormSupport.planner(),
                store, new TransactionTemplate(new DataSourceTransactionManager(ds)), clock);
    }

    /** One alert of the orders storm; every request carries a different alert of the same group. */
    static AlertWebhook storm(String alertName) {
        return new AlertWebhook("4", "orders-group", "firing", "rcagent", Map.of("service_name", "orders"), 0L,
                List.of(new AlertWebhook.Alert("firing", Map.of("alertname", alertName, "service_name", "orders"),
                        Map.of("summary", alertName), NOW.minusSeconds(60), null, null)));
    }

    int count(String sql) {
        return db.queryForObject(sql, Integer.class);
    }

    void assertOneTaskOwnsEveryEvent(int events) {
        assertThat(count("SELECT count(*) FROM diagnosis_task")).as("one task per storm").isEqualTo(1);
        var task = db.queryForObject("SELECT id FROM diagnosis_task", UUID.class);
        assertThat(db.queryForList("SELECT DISTINCT task_id FROM alert_group", UUID.class)).as("group points at the task").containsExactly(task);
        assertThat(count("SELECT count(*) FROM alert_event")).isEqualTo(events);
        assertThat(db.queryForList("SELECT task_id FROM task_alert_context", UUID.class)).as("every event linked to the task")
                .hasSize(events).containsOnly(task);
        assertThat(count("SELECT count(*) FROM diagnosis_task t WHERE NOT EXISTS (SELECT 1 FROM task_alert_context c WHERE c.task_id=t.id)"))
                .as("no orphan task").isZero();
    }

    @Test
    void sequentialRequestsOfOneStormInsideTheWindowShareOneTask() {
        var clock = new StepClock();
        var intake = ingestion(clock);
        intake.accept(storm("PoolWaiting"));
        clock.now = NOW.plusSeconds(30);
        intake.accept(storm("ErrorRate"));
        assertOneTaskOwnsEveryEvent(2);
    }

    @Test
    void alertsMergedDuringCooldownAreReadableAndTheFrozenSnapshotStaysUntouched() {
        var clock = new StepClock();
        var intake = ingestion(clock);
        intake.accept(storm("PoolWaiting"));
        UUID task = db.queryForObject("SELECT id FROM diagnosis_task", UUID.class);
        String snapshot = db.queryForObject("SELECT input_snapshot FROM diagnosis_task WHERE id=?", String.class, task);
        clock.now = NOW.plusSeconds(30);
        intake.accept(storm("ErrorRate"));
        clock.now = NOW.plusSeconds(60);
        intake.accept(storm("Latency"));

        var context = new AlertContextQueries(mapper).forTask(task);

        assertThat(context).extracting(AlertContextQueries.Context::name)
                .containsExactly("PoolWaiting", "ErrorRate", "Latency");
        assertThat(context).extracting(AlertContextQueries.Context::summary)
                .containsExactly("PoolWaiting", "ErrorRate", "Latency");
        assertThat(context).extracting(AlertContextQueries.Context::disposition)
                .containsExactly("TRIGGER", "MERGED_IN_COOLDOWN", "MERGED_IN_COOLDOWN");
        assertThat(db.queryForObject("SELECT input_snapshot FROM diagnosis_task WHERE id=?", String.class, task))
                .as("the intake snapshot is immutable").isEqualTo(snapshot);
        assertThat(db.queryForObject("SELECT jsonb_array_length(input_snapshot::jsonb->'events') FROM diagnosis_task WHERE id=?",
                Integer.class, task)).isEqualTo(1);
    }

    @Test
    void concurrentRequestsOfOneStormShareOneTaskEveryRound() throws Exception {
        var intake = ingestion(Clock.fixed(NOW, ZoneOffset.UTC));
        var pool = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(4));
        var violations = new ArrayList<String>();
        try {
            for (int round = 0; round < ROUNDS; round++) {
                clean();
                var barrier = new CyclicBarrier(2);
                var jobs = new ArrayList<Future<?>>();
                for (var name : List.of("PoolWaiting-" + round, "ErrorRate-" + round)) {
                    jobs.add(pool.submit(() -> {
                        barrier.await(10, TimeUnit.SECONDS);
                        return intake.accept(storm(name));
                    }));
                }
                for (var job : jobs) job.get(60, TimeUnit.SECONDS);
                int tasks = count("SELECT count(*) FROM diagnosis_task");
                if (tasks != 1) violations.add("round " + round + ": " + tasks + " tasks");
                else assertOneTaskOwnsEveryEvent(2);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(violations).as("rounds with more than one task for one storm").isEmpty();
    }
}
