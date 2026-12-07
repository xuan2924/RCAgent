package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;

import io.rcagent.common.mybatis.UuidTypeHandler;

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

import java.time.Instant;
import java.util.UUID;

/** Real PostgreSQL proves append-only versioning and the conditional claim/lease state machine. */
@Testcontainers
class RecoveryVerificationPersistenceIT {
    @Container
    static final PostgreSQLContainer<?> pg =
            new PostgreSQLContainer<>(
                    DockerImageName.parse("pgvector/pgvector:0.8.0-pg17")
                            .asCompatibleSubstituteFor("postgres"));

    final UUID task = UUID.randomUUID();
    final UUID run = UUID.randomUUID();
    HikariDataSource ds;
    JdbcTemplate db;
    RecoveryVerificationStore store;

    @BeforeEach
    void setup() throws Exception {
        ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl());
        ds.setUsername(pg.getUsername());
        ds.setPassword(pg.getPassword());
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute(
                "TRUNCATE recovery_verification_job, recovery_verification, remediation_request,"
                        + " agent_report, diagnosis_task CASCADE");
        db.update(
                "INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,status,created_by,created_at,completed_run)"
                        + " VALUES (?,?,?,clock_timestamp()-interval '1 hour',clock_timestamp(),'COMPLETED','operator',clock_timestamp(),?)",
                task,
                "symptom",
                "orders",
                run);
        db.update(
                "INSERT INTO agent_report(run_id,task_id,content,created_at) VALUES (?,?,'{}',clock_timestamp())",
                run,
                task);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setTypeHandlers(new UuidTypeHandler());
        factory.setMapperLocations(
                new ClassPathResource("mappers/RecoveryVerificationMapper.xml"));
        var mapper =
                new SqlSessionTemplate(factory.getObject())
                        .getMapper(RecoveryVerificationMapper.class);
        store = new RecoveryVerificationStore(mapper, io.rcagent.outbox.OutboundEventRecorder.noop());
    }

    @AfterEach
    void close() {
        ds.close();
    }

    @Test
    void everyRecheckAppendsAVersionAndKeepsPriorHistoryQueryable() {
        UUID request = dispatched("not-json{{{");
        assertThat(store.scheduleMissing(0)).isOne();
        var job = store.claimDue(4, 30).getFirst();

        assertThat(
                        store.appendVersion(
                                job.requestId(),
                                job.taskId(),
                                "baseline-health-v1",
                                Instant.parse("2026-01-01T00:09:00Z"),
                                Instant.parse("2026-01-01T00:10:00Z"),
                                "RECOVERED",
                                "ALL_RULES_MET",
                                "{\"round\":1}"))
                .isOne();
        assertThat(
                        store.appendVersion(
                                job.requestId(),
                                job.taskId(),
                                "baseline-health-v1",
                                Instant.parse("2026-01-01T00:10:00Z"),
                                Instant.parse("2026-01-01T00:11:00Z"),
                                "NOT_RECOVERED",
                                "RULE_NOT_MET:pending",
                                "{\"round\":2}"))
                .as("appendVersion returns the appended version")
                .isEqualTo(2);

        var history = store.history(task, request);
        assertThat(history).hasSize(2);
        assertThat(history.get(0).version()).isEqualTo(1);
        assertThat(history.get(0).verdict()).isEqualTo("RECOVERED");
        assertThat(history.get(0).observations()).isEqualTo("{\"round\": 1}");
        assertThat(history.get(1).version()).isEqualTo(2);
        assertThat(history.get(1).verdict()).isEqualTo("NOT_RECOVERED");
        assertThat(history).extracting(RecoveryVerificationMapper.Row::terminal)
                .as("an unfinished schedule never reports a terminal verdict")
                .containsExactly(false, false);
        assertThat(
                        db.queryForObject(
                                "SELECT count(*) FROM recovery_verification WHERE request_id=?",
                                Integer.class,
                                request))
                .isEqualTo(2);
    }

    @Test
    void aClaimIsFencedByItsTokenAndFinishAdvancesAttempts() {
        UUID request = dispatched("{\"status\":\"APPLIED\"}");
        store.scheduleMissing(0);
        var first = store.claimDue(1, 30).getFirst();
        assertThat(first.dispatchedAt())
                .as("the observation window starts at the real dispatch time, not job creation")
                .isEqualTo(
                        db.queryForObject(
                                        "SELECT consumed_at FROM remediation_request WHERE id=?",
                                        java.sql.Timestamp.class,
                                        request)
                                .toInstant());
        assertThat(store.claimDue(1, 30)).as("locked job is skipped").isEmpty();

        assertThat(store.finish(request, UUID.randomUUID(), "NOT_RECOVERED", 30, false)).isZero();
        assertThat(store.finish(request, first.lockToken(), "INSUFFICIENT_DATA", 30, false)).isOne();
        assertThat(
                        db.queryForObject(
                                "SELECT last_verdict FROM recovery_verification_job WHERE request_id=?",
                                String.class,
                                request))
                .isEqualTo("INSUFFICIENT_DATA");
        assertThat(
                        db.queryForObject(
                                "SELECT attempts FROM recovery_verification_job WHERE request_id=?",
                                Integer.class,
                                request))
                .isEqualTo(1);
        assertThat(
                        db.queryForObject(
                                "SELECT completed_at IS NULL FROM recovery_verification_job WHERE request_id=?",
                                Boolean.class,
                                request))
                .isTrue();

        db.update(
                "UPDATE recovery_verification_job SET next_check_at=clock_timestamp()-interval '1 second' WHERE request_id=?",
                request);
        var retry = store.claimDue(1, 30).getFirst();
        assertThat(retry.attempts()).isEqualTo(1);
        store.finish(request, retry.lockToken(), "RECOVERED", 30, true);
        assertThat(
                        db.queryForObject(
                                "SELECT completed_at IS NOT NULL FROM recovery_verification_job WHERE request_id=?",
                                Boolean.class,
                                request))
                .isTrue();
        db.update(
                "UPDATE recovery_verification_job SET next_check_at=clock_timestamp()-interval '1 second' WHERE request_id=?",
                request);
        assertThat(store.claimDue(1, 30)).as("completed job is never reclaimed").isEmpty();
    }

    @Test
    void aClaimedWorkerPersistsTheVersionItsEventAndTheScheduleInOneStep() {
        UUID request = dispatched("{\"status\":\"APPLIED\"}");
        store.scheduleMissing(0);
        var job = store.claimDue(1, 30).getFirst();

        boolean recorded =
                store.recordVerdict(
                        job,
                        "baseline-health-v1",
                        Instant.parse("2026-01-01T00:09:00Z"),
                        Instant.parse("2026-01-01T00:10:00Z"),
                        "RECOVERED",
                        "ALL_RULES_MET",
                        "{\"round\":1}",
                        30,
                        true);

        assertThat(recorded).isTrue();
        assertThat(store.history(task, request)).singleElement().satisfies(version -> {
            assertThat(version.verdict()).isEqualTo("RECOVERED");
            assertThat(version.terminal()).isTrue();
        });
        assertThat(
                        db.queryForObject(
                                "SELECT attempts FROM recovery_verification_job WHERE request_id=?",
                                Integer.class,
                                request))
                .isEqualTo(1);
    }

    @Test
    void aLeaseThatExpiredBeforePersistenceCannotAppendAVerdict() {
        UUID request = dispatched("{\"status\":\"APPLIED\"}");
        store.scheduleMissing(0);
        var job = store.claimDue(1, 30).getFirst();
        db.update(
                "UPDATE recovery_verification_job SET lock_until=clock_timestamp()-interval '1 second'"
                        + " WHERE request_id=?",
                request);

        boolean recorded =
                store.recordVerdict(
                        job,
                        "baseline-health-v1",
                        Instant.parse("2026-01-01T00:09:00Z"),
                        Instant.parse("2026-01-01T00:10:00Z"),
                        "RECOVERED",
                        "ALL_RULES_MET",
                        "{\"round\":1}",
                        30,
                        true);

        assertThat(recorded)
                .as("a stale worker must not duplicate a verdict after its lease expired")
                .isFalse();
        assertThat(
                        db.queryForObject(
                                "SELECT count(*) FROM recovery_verification WHERE request_id=?",
                                Integer.class,
                                request))
                .isZero();
        assertThat(
                        db.queryForObject(
                                "SELECT last_verdict FROM recovery_verification_job WHERE request_id=?",
                                String.class,
                                request))
                .isNull();
    }

    @Test
    void onlyDispatchedRequestsAreScheduled() {
        UUID dispatched = dispatched("{\"status\":\"APPLIED\"}");
        UUID pending = pending();

        store.scheduleMissing(0);

        assertThat(
                        db.queryForObject(
                                "SELECT count(*) FROM recovery_verification_job WHERE request_id=?",
                                Integer.class,
                                dispatched))
                .isOne();
        assertThat(
                        db.queryForObject(
                                "SELECT count(*) FROM recovery_verification_job WHERE request_id=?",
                                Integer.class,
                                pending))
                .isZero();
    }

    private UUID dispatched(String receipt) {
        return insert(receipt, "DISPATCHED");
    }

    private UUID pending() {
        return insert(null, "PENDING");
    }

    private UUID insert(String receipt, String state) {
        UUID request = UUID.randomUUID();
        db.update(
                "INSERT INTO remediation_request(id,task_id,run_id,action,parameters,fingerprint,state,"
                        + "requested_by,deadline_at,consumed_at,receipt)"
                        + " VALUES (?,?,?,'EXPAND_DB_POOL','{\"service\":\"orders\"}'::jsonb,? ,?,"
                        + "'operator',clock_timestamp()+interval '10 minutes',"
                        + " CASE WHEN ?='DISPATCHED' THEN clock_timestamp()-interval '90 seconds' ELSE NULL END,"
                        + " ?)",
                request,
                task,
                run,
                "a".repeat(64),
                state,
                state,
                receipt);
        return request;
    }
}
