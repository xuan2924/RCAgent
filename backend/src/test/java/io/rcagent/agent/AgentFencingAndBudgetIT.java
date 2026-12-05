package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.tools.DiagnosticTools;
import io.rcagent.agent.store.AgentEventMapper;
import io.rcagent.agent.store.AgentEvidenceMapper;
import io.rcagent.agent.store.AgentLeaseMapper;
import io.rcagent.agent.store.AgentAttemptsMapper;
import io.rcagent.agent.store.AgentReportMapper;
import io.rcagent.agent.store.InvocationLedger;
import io.rcagent.agent.store.MyBatisAgentJournal;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;

import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.task.*;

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
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Real PostgreSQL fencing and budget contract: a stale worker cannot write or complete, a report
 * is required for COMPLETED, and concurrent tool results stay paired with their call ids.
 */
@Testcontainers
class AgentFencingAndBudgetIT {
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
            var config = new org.apache.ibatis.session.Configuration();
            config.setMapUnderscoreToCamelCase(true);
            config.addMapper(InvocationLedger.class);
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(ds);
            factory.setConfiguration(config);
            factory.setTypeHandlers(new UuidTypeHandler());
            factory.setMapperLocations(
                    new ClassPathResource("mappers/TaskMapper.xml"),
                    new ClassPathResource("mappers/AgentEventMapper.xml"),
                    new ClassPathResource("mappers/AgentEvidenceMapper.xml"),
                    new ClassPathResource("mappers/AgentAttemptsMapper.xml"),
                    new ClassPathResource("mappers/AgentReportMapper.xml"),
                    new ClassPathResource("mappers/AgentLeaseMapper.xml"));
            return new SqlSessionTemplate(factory.getObject());
        }

        @Bean
        TaskMapper taskMapper(SqlSessionTemplate session) {
            return session.getMapper(TaskMapper.class);
        }

        @Bean
        InvocationLedger ledger(SqlSessionTemplate session) {
            return session.getMapper(InvocationLedger.class);
        }

        @Bean
        MyBatisAgentJournal journal(
                SqlSessionTemplate session, TaskMapper tasks, InvocationLedger ledger) {
            return new MyBatisAgentJournal(
                    session.getMapper(AgentEventMapper.class),
                    session.getMapper(AgentEvidenceMapper.class),
                    session.getMapper(AgentReportMapper.class),
                    session.getMapper(AgentLeaseMapper.class),
                    tasks,
                    SchedulingProperties.defaults(),
                    new ObjectMapper().findAndRegisterModules(),
                    event -> {},
                    new io.rcagent.alert.AlertContextQueries(mock(io.rcagent.alert.AlertMapper.class)),
                    ledger);
        }

        @Bean
        MyBatisExecutionStore store(TaskMapper mapper) {
            return new MyBatisExecutionStore(mapper, SchedulingProperties.defaults(),
                    io.rcagent.outbox.OutboundEventRecorder.noop());
        }
    }

    AnnotationConfigApplicationContext ctx;
    JdbcTemplate db;
    MyBatisAgentJournal journal;
    MyBatisExecutionStore store;
    final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @BeforeEach
    void setup() {
        ctx = new AnnotationConfigApplicationContext(Config.class);
        var ds = ctx.getBean(HikariDataSource.class);
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute("TRUNCATE diagnosis_task, agent_report, agent_evidence, agent_event, agent_model_invocation, agent_run_manifest CASCADE");
        journal = ctx.getBean(MyBatisAgentJournal.class);
        store = ctx.getBean(MyBatisExecutionStore.class);
    }

    @AfterEach
    void close() {
        ctx.close();
    }

    @Test
    void leaseLostWorkerWritesHaveNoEffectAndFailImmediately() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID(), fresh = UUID.randomUUID();
        runningTask(task, run);
        UUID model = UUID.randomUUID(), tool = UUID.randomUUID();
        var result = new DiagnosticTools.Result("CLICKHOUSE_LOGS", "{\"rows\":[]}", false, Set.of());
        var report =
                new DiagnosticReport(
                        DiagnosticReport.Verdict.INSUFFICIENT_EVIDENCE,
                        "无数据",
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of("窗口内无观测"),
                        List.of(),
                        List.of());

        journal.modelStart(model, task, run, 1, "CHAT");
        db.update("UPDATE diagnosis_task SET lease_token=? WHERE id=?", fresh, task);

        assertLeaseLost(() -> journal.event(task, run, "TOOL_STARTED", "stale"));
        assertLeaseLost(() -> journal.evidence(task, run, result, tool));
        assertLeaseLost(() -> journal.report(task, run, report));
        assertLeaseLost(() -> journal.modelStart(UUID.randomUUID(), task, run, 2, "CHAT"));
        assertLeaseLost(() -> journal.modelFinish(model, "COMPLETED", null, 3));

        assertThat(count("agent_event")).isZero();
        assertThat(count("agent_evidence")).isZero();
        assertThat(count("agent_report")).isZero();
        assertThat(db.queryForObject("SELECT state FROM agent_model_invocation WHERE invocation_id=?", String.class, model))
                .isEqualTo("STARTED");
        assertThat(db.queryForObject("SELECT status FROM diagnosis_task WHERE id=?", String.class, task))
                .isEqualTo("RUNNING");
    }

    @Test
    void ledgerRecordsTheModelThatActuallyAnsweredEachInvocation() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID(), invocation = UUID.randomUUID();
        runningTask(task, run);
        journal.modelStart(invocation, task, run, 1, "CHAT");
        journal.modelFinish(
                invocation,
                "COMPLETED",
                new DiagnosticModel.Usage(3, 2, 5, "STOP"),
                22,
                "backup-chat");
        assertThat(
                        db.queryForObject(
                                "SELECT model FROM agent_model_invocation WHERE invocation_id=?",
                                String.class,
                                invocation))
                .isEqualTo("backup-chat");
    }

    @Test
    void taskCannotCompleteWithoutAReportForThisRunThenFailsHonestly() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        runningTask(task, run);
        assertThat(store.finish(task, run, "COMPLETED", null)).isFalse();
        assertThat(db.queryForObject("SELECT status FROM diagnosis_task WHERE id=?", String.class, task))
                .isEqualTo("RUNNING");

        new TaskExecution(store, (id, token) -> {}).executeClaimed(task, run);
        assertThat(db.queryForObject("SELECT status FROM diagnosis_task WHERE id=?", String.class, task))
                .isEqualTo("FAILED");
        assertThat(db.queryForObject("SELECT failure FROM diagnosis_task WHERE id=?", String.class, task))
                .isEqualTo("REPORT_MISSING");
    }

    @Test
    void taskCompletesOnlyAfterItsOwnRunReportExists() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID(), other = UUID.randomUUID();
        runningTask(task, run);
        var report =
                new DiagnosticReport(
                        DiagnosticReport.Verdict.INSUFFICIENT_EVIDENCE,
                        "无数据",
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of("窗口内无观测"),
                        List.of(),
                        List.of());
        journal.report(task, run, report);
        // A report bound to another run cannot unlock completion.
        assertThat(store.finish(task, other, "COMPLETED", null)).isFalse();
        assertThat(store.finish(task, run, "COMPLETED", null)).isTrue();
        assertThat(db.queryForObject("SELECT status FROM diagnosis_task WHERE id=?", String.class, task))
                .isEqualTo("COMPLETED");
        assertThat(db.queryForObject("SELECT completed_run FROM diagnosis_task WHERE id=?", UUID.class, task))
                .isEqualTo(run);
    }

    @Test
    void concurrentToolCallsKeepResultsPairedByCallIdAndPersistTheReport() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        runningTask(task, run);
        var bothStarted = new CountDownLatch(2);
        DiagnosticTools tools =
                (scope, call, active) -> {
                    bothStarted.countDown();
                    try {
                        if (!bothStarted.await(5, TimeUnit.SECONDS)) throw new AssertionError("not concurrent");
                        if (call.id().equals("slow")) Thread.sleep(60);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(e);
                    }
                    return new DiagnosticTools.Result(
                            "CLICKHOUSE_LOGS", "result-" + call.id(), true, Set.of("orders"));
                };
        var round = new AtomicInteger();
        DiagnosticModel model =
                (messages, limits) -> {
                    if (round.getAndIncrement() == 0)
                        return new DiagnosticModel.Turn(
                                null,
                                List.of(
                                        new DiagnosticModel.Call(
                                                "slow", "query_logs", "{\"severity\":\"ERROR\"}"),
                                        new DiagnosticModel.Call(
                                                "fast", "query_logs", "{\"severity\":\"WARN\"}")));
                    var replies = messages.stream().filter(m -> "tool".equals(m.role())).toList();
                    assertThat(replies).extracting(DiagnosticModel.Message::callId)
                            .containsExactly("slow", "fast");
                    assertThat(replies.get(0).content()).contains("result-slow").doesNotContain("result-fast");
                    assertThat(replies.get(1).content()).contains("result-fast").doesNotContain("result-slow");
                    UUID slow = UUID.fromString(parse(replies.get(0).content()).get("evidenceId").asText());
                    UUID fast = UUID.fromString(parse(replies.get(1).content()).get("evidenceId").asText());
                    return new DiagnosticModel.Turn(
                            null,
                            List.of(
                                    submitReport(
                                            new DiagnosticReport(
                                                    DiagnosticReport.Verdict.CANDIDATES,
                                                    "并发结果配对",
                                                    List.of("orders"),
                                                    List.of(new DiagnosticReport.Hypothesis("连接压力", List.of(slow))),
                                                    List.of(new DiagnosticReport.Observation("slow 慢调用", List.of(slow))),
                                                    List.of("覆盖未知"),
                                                    List.of(),
                                                    List.of(),
                                                    List.of(new DiagnosticReport.SuspectedSource("orders", List.of(slow))),
                                                    List.of()))));
                };
        new DiagnosticRuntime(
                        model,
                        tools,
                        journal,
                        json,
                        AgentLimits.defaults(),
                        "diagnose",
                        TestAuthorization.ALLOW)
                .execute(task, run);

        var contents =
                db.queryForList("SELECT content FROM agent_evidence WHERE task_id=? AND run_id=? ORDER BY content", String.class, task, run);
        assertThat(contents).containsExactly("result-fast", "result-slow");
        assertThat(count("agent_report")).isOne();
    }

    @Test
    void oversizedBatchIsRejectedWithoutExecutionAndTheRunStillReportsWithinBudget() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        runningTask(task, run);
        var executed = new AtomicInteger();
        DiagnosticTools tools =
                (scope, call, active) -> {
                    executed.incrementAndGet();
                    return new DiagnosticTools.Result(
                            "CLICKHOUSE_LOGS", "result-" + call.id(), true, Set.of("orders"));
                };
        var round = new AtomicInteger();
        DiagnosticModel model =
                (messages, limits) -> {
                    int current = round.getAndIncrement();
                    if (current == 0)
                        return new DiagnosticModel.Turn(
                                null, List.of(new DiagnosticModel.Call("one", "query_logs", "{}")));
                    if (current == 1)
                        return new DiagnosticModel.Turn(
                                null,
                                List.of(
                                        new DiagnosticModel.Call("a", "query_logs", "{}"),
                                        new DiagnosticModel.Call("b", "query_logs", "{}")));
                    assertThat(messages.getLast().content()).contains("仅生成报告");
                    var replies = messages.stream().filter(m -> "tool".equals(m.role())).toList();
                    UUID id = UUID.fromString(parse(replies.getFirst().content()).get("evidenceId").asText());
                    return new DiagnosticModel.Turn(
                            null,
                            List.of(
                                    submitReport(
                                            new DiagnosticReport(
                                                    DiagnosticReport.Verdict.CANDIDATES,
                                                    "预算内报告",
                                                    List.of("orders"),
                                                    List.of(new DiagnosticReport.Hypothesis("压力", List.of(id))),
                                                    List.of(),
                                                    List.of("覆盖未知"),
                                                    List.of(),
                                                    List.of()))));
                };
        new DiagnosticRuntime(
                        model,
                        tools,
                        journal,
                        json,
                        new AgentLimits(3, 2, 60000, 16000),
                        "diagnose",
                        TestAuthorization.ALLOW)
                .execute(task, run);

        assertThat(executed).hasValue(1);
        assertThat(count("agent_evidence")).isOne();
        assertThat(count("agent_report")).isOne();
    }

    @Test
    void phaseOnePrefetchPersistsThreeRunScopedEvidenceBundlesWithInvocationIdentity() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        runningTask(task, run);
        DiagnosticTools tools =
                (scope, call, active) ->
                        new DiagnosticTools.Result(
                                call.name().equals("list_metrics")
                                        ? "CLICKHOUSE_LIST_METRICS"
                                        : call.name().equals("search_traces")
                                                ? "CLICKHOUSE_SEARCH_TRACES"
                                                : "CLICKHOUSE_LOGS",
                                call.name().equals("list_metrics") ? "{}" : "{\"rows\":[]}",
                                !call.name().equals("list_metrics"),
                                Set.of("orders"));
        var round = new AtomicInteger();
        DiagnosticModel model =
                (messages, limits) -> {
                    if (round.getAndIncrement() == 0) {
                        var prefetched =
                                messages.stream()
                                        .map(DiagnosticModel.Message::content)
                                        .filter(content -> content != null && content.contains("prefetchedEvidenceIndex"))
                                        .findFirst()
                                        .orElseThrow();
                        UUID evidence =
                                UUID.fromString(
                                        parse(prefetched)
                                                .get("prefetchedEvidenceIndex")
                                                .get(0)
                                                .get("evidenceId")
                                                .asText());
                        assertThat(parse(prefetched).get("prefetchedEvidenceIndex")).hasSize(3);
                        return new DiagnosticModel.Turn(
                                null,
                                List.of(
                                        submitReport(
                                                new DiagnosticReport(
                                                        DiagnosticReport.Verdict.CANDIDATES,
                                                        "预取证据",
                                                        List.of("orders"),
                                                        List.of(new DiagnosticReport.Hypothesis("预取线索", List.of(evidence))),
                                                        List.of(),
                                                        List.of("覆盖未知"),
                                                        List.of(),
                                                        List.of()))));
                    }
                    throw new AssertionError("prefetch report should complete the run");
                };
        new DiagnosticRuntime(
                        model,
                        tools,
                        journal,
                        json,
                        AgentLimits.defaults(),
                        "diagnose",
                        TestAuthorization.ALLOW,
                        true)
                .execute(task, run);

        assertThat(db.queryForObject("SELECT count(*) FROM agent_evidence WHERE task_id=? AND run_id=?", Integer.class, task, run))
                .isEqualTo(3);
        assertThat(db.queryForObject("SELECT count(DISTINCT invocation_id) FROM agent_evidence WHERE task_id=? AND run_id=?", Integer.class, task, run))
                .isEqualTo(3);
        assertThat(db.queryForObject("SELECT count(*) FROM agent_event WHERE task_id=? AND run_id=? AND type='TOOL_STARTED' AND invocation_id IS NOT NULL", Integer.class, task, run))
                .isEqualTo(3);
        assertThat(count("agent_report")).isOne();
    }

    private com.fasterxml.jackson.databind.JsonNode parse(String value) {
        try {
            return json.readTree(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new AssertionError(e);
        }
    }

    private DiagnosticModel.Call submitReport(DiagnosticReport report) {
        try {
            return new DiagnosticModel.Call(
                    "report_" + UUID.randomUUID(),
                    "submit_report",
                    json.writeValueAsString(report));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new AssertionError(e);
        }
    }

    private void runningTask(UUID task, UUID run) {
        db.update(
                "INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,status,created_by,created_at,started_at,lease_until,lease_token,input_digest,config_version) "
                        + "VALUES (?,'symptom','orders',now()-interval '1 minute',now(),'RUNNING','admin',now(),now(),now()+interval '1 minute',?,'digest',1)",
                task,
                run);
    }

    private int count(String table) {
        return db.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private static void assertLeaseLost(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo("LEASE_LOST"));
    }
}
