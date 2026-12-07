package io.rcagent.task;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.mybatis.UuidTypeHandler;
import java.time.Instant;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

/** Invariant I1: any task with an uncertain side effect (replay_safe=false) recovers to NEEDS_ATTENTION. */
@Testcontainers
class TaskRecoverInvariantIT {
    @Container
    static final PostgreSQLContainer<?> pg =
            new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));
    static final SchedulingProperties settings = SchedulingProperties.defaults();

    HikariDataSource ds;
    JdbcTemplate db;
    MyBatisTaskStore tasks;
    MyBatisExecutionStore engine;

    @BeforeEach
    void setup() throws Exception {
        ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl());
        ds.setUsername(pg.getUsername());
        ds.setPassword(pg.getPassword());
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute("TRUNCATE diagnosis_task CASCADE");
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setTypeHandlers(new UuidTypeHandler());
        factory.setMapperLocations(new ClassPathResource("mappers/TaskMapper.xml"));
        var mapper = new SqlSessionTemplate(factory.getObject()).getMapper(TaskMapper.class);
        tasks = new MyBatisTaskStore(mapper, settings);
        engine = new MyBatisExecutionStore(mapper, settings,io.rcagent.outbox.OutboundEventRecorder.noop());
    }

    @AfterEach
    void close() {
        ds.close();
    }

    RunIdentity runningUncertainTask() {
        var task = new TaskView(UUID.randomUUID(), "symptom", "orders", Instant.EPOCH, Instant.EPOCH.plusSeconds(60),
                "QUEUED", "admin", Instant.now(), null);
        tasks.insertManual(task, UUID.randomUUID().toString(), "digest");
        var run = engine.claimBatch(1).stream().findFirst().orElseThrow();
        db.update("UPDATE diagnosis_task SET replay_safe=false WHERE id=?", run.taskId());
        return run;
    }

    String[] stateOf(UUID id) {
        return db.queryForObject("SELECT status, failure FROM diagnosis_task WHERE id=?",
                (rs, n) -> new String[] {rs.getString(1), rs.getString(2)}, id);
    }

    @Test
    void uncertainSideEffectWithPassedQueueDeadlineStillNeedsAttention() {
        var run = runningUncertainTask();
        db.update("UPDATE diagnosis_task SET lease_until=clock_timestamp()-interval '1 second',"
                + " queue_deadline_at=clock_timestamp()-interval '1 second' WHERE id=?", run.taskId());
        engine.recover();
        assertThat(stateOf(run.taskId())).containsExactly("NEEDS_ATTENTION", "SIDE_EFFECT_UNCERTAIN");
    }

    @Test
    void runningTaskWithExpiredLeaseAndPassedQueueDeadlineIsRequeuedInsteadOfFailed() {
        var run = runningTask();
        db.update("UPDATE diagnosis_task SET lease_until=clock_timestamp()-interval '1 second',"
                + " queue_deadline_at=clock_timestamp()-interval '1 second' WHERE id=?", run.taskId());

        engine.recover();

        // The queue deadline bounds QUEUED waiting only; a run that already started keeps its retry.
        assertThat(stateOf(run.taskId())).containsExactly("QUEUED", "LEASE_INTERRUPTED");
    }

    @Test
    void runningLeaseRenewalHasADedicatedPartialIndex() {
        String definition = db.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE indexname='diagnosis_task_running_lease'",
                String.class);
        assertThat(definition).contains("lease_token").contains("status");
    }

    RunIdentity runningTask() {
        var task = new TaskView(UUID.randomUUID(), "symptom", "orders", Instant.EPOCH, Instant.EPOCH.plusSeconds(60),
                "QUEUED", "admin", Instant.now(), null);
        tasks.insertManual(task, UUID.randomUUID().toString(), "digest");
        return engine.claimBatch(1).getFirst();
    }
}
