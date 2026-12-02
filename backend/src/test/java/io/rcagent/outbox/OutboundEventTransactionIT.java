package io.rcagent.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;

import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.remediation.RecoveryVerificationMapper;
import io.rcagent.remediation.RecoveryVerificationStore;
import io.rcagent.remediation.RemediationRequestMapper;
import io.rcagent.remediation.RemediationRequestStore;
import io.rcagent.task.MyBatisExecutionStore;
import io.rcagent.task.SchedulingProperties;
import io.rcagent.task.TaskMapper;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.util.UUID;

/**
 * Real PostgreSQL proves the outbox row joins the domain transaction: commit publishes exactly one
 * event, rollback leaves neither the domain change nor an event, and repeated transitions never
 * duplicate it.
 */
@Testcontainers
class OutboundEventTransactionIT {
    static final String FINGERPRINT = "a".repeat(64);

    @Container
    static final PostgreSQLContainer<?> pg =
            new PostgreSQLContainer<>(
                    DockerImageName.parse("pgvector/pgvector:0.8.0-pg17")
                            .asCompatibleSubstituteFor("postgres"));

    @EnableTransactionManagement(proxyTargetClass = true)
    static class Config {
        @Bean
        HikariDataSource dataSource() {
            var ds = new HikariDataSource();
            ds.setJdbcUrl(pg.getJdbcUrl());
            ds.setUsername(pg.getUsername());
            ds.setPassword(pg.getPassword());
            return ds;
        }

        @Bean
        DataSourceTransactionManager transactions(HikariDataSource ds) {
            return new DataSourceTransactionManager(ds);
        }

        @Bean
        SqlSessionTemplate session(HikariDataSource ds) throws Exception {
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(ds);
            factory.setTypeHandlers(new UuidTypeHandler());
            factory.setMapperLocations(
                    new ClassPathResource("mappers/TaskMapper.xml"),
                    new ClassPathResource("mappers/RemediationRequestMapper.xml"),
                    new ClassPathResource("mappers/RecoveryVerificationMapper.xml"),
                    new ClassPathResource("mappers/OutboundEventMapper.xml"));
            return new SqlSessionTemplate(factory.getObject());
        }

        @Bean
        ObjectMapper json() {
            return new ObjectMapper().findAndRegisterModules();
        }

        @Bean
        OutboundEventRecorder recorder(SqlSessionTemplate session, ObjectMapper json) {
            return new MyBatisOutboundEventRecorder(
                    session.getMapper(OutboundEventMapper.class), json);
        }

        @Bean
        MyBatisExecutionStore publication(
                SqlSessionTemplate session, OutboundEventRecorder recorder) {
            return new MyBatisExecutionStore(
                    session.getMapper(TaskMapper.class), SchedulingProperties.defaults(), recorder);
        }

        @Bean
        RemediationRequestStore approvals(
                SqlSessionTemplate session, OutboundEventRecorder recorder) {
            return new RemediationRequestStore(
                    session.getMapper(RemediationRequestMapper.class), recorder);
        }

        @Bean
        RecoveryVerificationStore verifications(
                SqlSessionTemplate session, OutboundEventRecorder recorder) {
            return new RecoveryVerificationStore(
                    session.getMapper(RecoveryVerificationMapper.class), recorder);
        }

        @Bean
        TransactionTemplate transactionTemplate(DataSourceTransactionManager transactions) {
            return new TransactionTemplate(transactions);
        }
    }

    AnnotationConfigApplicationContext ctx;
    JdbcTemplate db;
    MyBatisExecutionStore publication;
    RemediationRequestStore approvals;
    RecoveryVerificationStore verifications;
    TransactionTemplate template;

    final UUID task = UUID.randomUUID();
    final UUID run = UUID.randomUUID();

    @BeforeEach
    void setup() {
        ctx = new AnnotationConfigApplicationContext(Config.class);
        var ds = ctx.getBean(HikariDataSource.class);
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute(
                "TRUNCATE outbound_event, recovery_verification_job, recovery_verification,"
                        + " remediation_request, agent_report, diagnosis_task CASCADE");
        publication = ctx.getBean(MyBatisExecutionStore.class);
        approvals = ctx.getBean(RemediationRequestStore.class);
        verifications = ctx.getBean(RecoveryVerificationStore.class);
        template = ctx.getBean(TransactionTemplate.class);
    }

    @AfterEach
    void close() {
        ctx.close();
    }

    @Test
    void publishedReportAndItsOutboundEventCommitTogether() {
        runningWithReport();

        assertThat(publication.finish(task, run, "COMPLETED", null)).isTrue();

        assertThat(status()).isEqualTo("COMPLETED");
        assertThat(eventCount()).isOne();
        assertThat(eventType()).isEqualTo("REPORT_PUBLISHED");
        assertThat(eventAggregateType()).isEqualTo("DIAGNOSIS_TASK");
        assertThat(eventAggregateId()).isEqualTo(task.toString());
        assertThat(eventPayload()).contains(run.toString()).contains("\"service\"").contains("report");
    }

    @Test
    void aRolledBackPublicationLeavesNeitherCompletionNorEvent() {
        runningWithReport();

        template.executeWithoutResult(
                status -> {
                    assertThat(publication.finish(task, run, "COMPLETED", null)).isTrue();
                    status.setRollbackOnly();
                });

        assertThat(status()).isEqualTo("RUNNING");
        assertThat(eventCount()).isZero();
    }

    @Test
    void approvalDecisionAndItsOutboundEventCommitTogether() {
        completedWithReport();
        UUID request = pendingRequest();

        assertThat(approvals.decide(task, request, "APPROVE", "approver", FINGERPRINT)).isOne();

        assertThat(stateOf(request)).isEqualTo("APPROVED");
        assertThat(eventCount()).isOne();
        assertThat(eventType()).isEqualTo("REMEDIATION_APPROVED");
        assertThat(eventAggregateType()).isEqualTo("REMEDIATION_REQUEST");
        assertThat(eventAggregateId()).isEqualTo(request.toString());
        assertThat(eventPayload()).contains("approver").contains("EXPAND_DB_POOL");
    }

    @Test
    void aRolledBackApprovalDecisionLeavesNeitherTransitionNorEvent() {
        completedWithReport();
        UUID request = pendingRequest();

        template.executeWithoutResult(
                status -> {
                    assertThat(approvals.decide(task, request, "APPROVE", "approver", FINGERPRINT))
                            .isOne();
                    status.setRollbackOnly();
                });

        assertThat(stateOf(request)).isEqualTo("PENDING");
        assertThat(eventCount()).isZero();
    }

    @Test
    void recoveryVerdictAndItsOutboundEventCommitTogether() {
        completedWithReport();
        UUID request = dispatchedRequest();

        int version =
                verifications.appendVersion(
                        request,
                        task,
                        "baseline-health-v1",
                        Instant.parse("2026-01-01T00:09:00Z"),
                        Instant.parse("2026-01-01T00:10:00Z"),
                        "SIMULATED_RECOVERED",
                        "ALL_RULES_MET",
                        "{\"rules\":[]}");

        assertThat(version).isOne();
        assertThat(eventCount()).isOne();
        assertThat(eventType()).isEqualTo("RECOVERY_VERIFIED");
        assertThat(eventAggregateType()).isEqualTo("RECOVERY_VERIFICATION");
        assertThat(eventAggregateId()).isEqualTo(request.toString());
        assertThat(payloadField("version")).isEqualTo("1");
        assertThat(payloadField("verdict")).isEqualTo("SIMULATED_RECOVERED");
        assertThat(payloadField("reason")).isEqualTo("ALL_RULES_MET");
    }

    @Test
    void aRolledBackRecoveryVerdictLeavesNeitherVersionNorEvent() {
        completedWithReport();
        UUID request = dispatchedRequest();

        template.executeWithoutResult(
                status -> {
                    verifications.appendVersion(
                            request,
                            task,
                            "baseline-health-v1",
                            Instant.parse("2026-01-01T00:09:00Z"),
                            Instant.parse("2026-01-01T00:10:00Z"),
                            "NOT_RECOVERED",
                            "RULE_NOT_MET",
                            "{}");
                    status.setRollbackOnly();
                });

        assertThat(
                        db.queryForObject(
                                "SELECT count(*) FROM recovery_verification WHERE request_id=?",
                                Integer.class,
                                request))
                .isZero();
        assertThat(eventCount()).isZero();
    }

    @Test
    void repeatedReportCompletionNeverDuplicatesTheEvent() {
        runningWithReport();

        assertThat(publication.finish(task, run, "COMPLETED", null)).isTrue();
        assertThat(publication.finish(task, run, "COMPLETED", null)).isFalse();

        assertThat(eventCount()).isOne();
    }

    @Test
    void repeatedApprovalCreateNeverDuplicatesTheEvent() {
        completedWithReport();
        UUID request = UUID.randomUUID();

        assertThat(insertRequest(request)).isTrue();
        assertThat(insertRequest(request)).isFalse();

        assertThat(
                        db.queryForObject(
                                "SELECT count(*) FROM outbound_event WHERE aggregate_id=?",
                                Integer.class,
                                request.toString()))
                .isOne();
    }

    private boolean insertRequest(UUID request) {
        return approvals.insert(
                request,
                task,
                run,
                "EXPAND_DB_POOL",
                "{\"service\":\"orders\"}",
                FINGERPRINT,
                "operator",
                900);
    }

    private void runningWithReport() {
        db.update(
                "INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,status,created_by,"
                        + " created_at,lease_token,lease_until,started_at,config_version)"
                        + " VALUES (?,?,?,clock_timestamp()-interval '1 hour',clock_timestamp(),'RUNNING',"
                        + " 'operator',clock_timestamp(),?,clock_timestamp()+interval '10 minutes',"
                        + " clock_timestamp(),1)",
                task,
                "symptom",
                "orders",
                run);
        db.update(
                "INSERT INTO agent_report(run_id,task_id,content,created_at)"
                        + " VALUES (?,?,?::jsonb,clock_timestamp())",
                run,
                task,
                "{\"conclusion\":\"CANDIDATES\",\"summary\":\"pool exhausted\"}");
    }

    private void completedWithReport() {
        db.update(
                "INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,status,created_by,"
                        + " created_at,completed_run)"
                        + " VALUES (?,?,?,clock_timestamp()-interval '1 hour',clock_timestamp(),'COMPLETED',"
                        + " 'operator',clock_timestamp(),?)",
                task,
                "symptom",
                "orders",
                run);
        db.update(
                "INSERT INTO agent_report(run_id,task_id,content,created_at)"
                        + " VALUES (?,?,'{}'::jsonb,clock_timestamp())",
                run,
                task);
    }

    private UUID pendingRequest() {
        UUID request = UUID.randomUUID();
        db.update(
                "INSERT INTO remediation_request(id,task_id,run_id,action,parameters,fingerprint,state,"
                        + " requested_by,deadline_at)"
                        + " VALUES (?,?,?,'EXPAND_DB_POOL','{\"service\":\"orders\"}'::jsonb,?,'PENDING',"
                        + " 'operator',clock_timestamp()+interval '10 minutes')",
                request,
                task,
                run,
                FINGERPRINT);
        return request;
    }

    private UUID dispatchedRequest() {
        UUID request = UUID.randomUUID();
        db.update(
                "INSERT INTO remediation_request(id,task_id,run_id,action,parameters,fingerprint,state,"
                        + " requested_by,deadline_at,receipt)"
                        + " VALUES (?,?,?,'EXPAND_DB_POOL','{\"service\":\"orders\"}'::jsonb,?,'DISPATCHED',"
                        + " 'operator',clock_timestamp()+interval '10 minutes','{\"status\":\"APPLIED\"}')",
                request,
                task,
                run,
                FINGERPRINT);
        return request;
    }

    private String status() {
        return db.queryForObject("SELECT status FROM diagnosis_task WHERE id=?", String.class, task);
    }

    private String stateOf(UUID request) {
        return db.queryForObject(
                "SELECT state FROM remediation_request WHERE id=?", String.class, request);
    }

    private int eventCount() {
        return db.queryForObject("SELECT count(*) FROM outbound_event", Integer.class);
    }

    private String eventType() {
        return db.queryForObject("SELECT event_type FROM outbound_event", String.class);
    }

    private String eventAggregateType() {
        return db.queryForObject("SELECT aggregate_type FROM outbound_event", String.class);
    }

    private String eventAggregateId() {
        return db.queryForObject("SELECT aggregate_id FROM outbound_event", String.class);
    }

    private String eventPayload() {
        return db.queryForObject("SELECT payload::text FROM outbound_event", String.class);
    }

    private String payloadField(String field) {
        return db.queryForObject(
                "SELECT payload->>? FROM outbound_event", String.class, field);
    }
}
