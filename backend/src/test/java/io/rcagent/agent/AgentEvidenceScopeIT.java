package io.rcagent.agent;

import io.rcagent.agent.tools.DiagnosticTools;
import io.rcagent.agent.store.AgentEventMapper;
import io.rcagent.agent.store.AgentEvidenceMapper;
import io.rcagent.agent.store.AgentLeaseMapper;
import io.rcagent.agent.store.AgentAttemptsMapper;
import io.rcagent.agent.store.AgentReportMapper;
import io.rcagent.agent.store.InvocationLedger;
import io.rcagent.agent.store.MyBatisAgentJournal;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;

import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.task.SchedulingProperties;
import io.rcagent.task.TaskMapper;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * I6 in a real PostgreSQL: evidence persisted for a run still cannot expand query authority from a
 * clipped topology, a knowledge reference cannot masquerade as an observation, and every report
 * reference must belong to the same run ({@code allMatch}).
 */
@Testcontainers
class AgentEvidenceScopeIT {
    @Container
    static final PostgreSQLContainer<?> pg =
            new PostgreSQLContainer<>(
                    DockerImageName.parse("pgvector/pgvector:0.8.0-pg17")
                            .asCompatibleSubstituteFor("postgres"));

    @Test
    void persistedEvidenceCannotExpandScopeOrCrossRunReferences() throws Exception {
        try (var ds = new HikariDataSource()) {
            ds.setJdbcUrl(pg.getJdbcUrl());
            ds.setUsername(pg.getUsername());
            ds.setPassword(pg.getPassword());
            Flyway.configure().dataSource(ds).load().migrate();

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
                    new ClassPathResource("mappers/AgentReportMapper.xml"),
                    new ClassPathResource("mappers/AgentLeaseMapper.xml"),
                    new ClassPathResource("mappers/AgentAttemptsMapper.xml"));
            var session = new SqlSessionTemplate(factory.getObject());
            var evidenceMapper = session.getMapper(AgentEvidenceMapper.class);
            var journal =
                    new MyBatisAgentJournal(
                            session.getMapper(AgentEventMapper.class),
                            evidenceMapper,
                            session.getMapper(AgentReportMapper.class),
                            session.getMapper(AgentLeaseMapper.class),
                            session.getMapper(TaskMapper.class),
                            new ObjectMapper(),
                            event -> {},
                            null,
                            session.getMapper(InvocationLedger.class));
            var db = new JdbcTemplate(ds);
            var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            UUID task = UUID.randomUUID(), run = UUID.randomUUID();
            UUID otherTask = UUID.randomUUID(), otherRun = UUID.randomUUID();
            runningTask(db, task, run, "orders");
            runningTask(db, otherTask, otherRun, "orders");

            String clippedTopology =
                    "{\"truncated\":true,\"observations\":{"
                            + "\"nodes\":[{\"service\":\"orders\"},{\"service\":\"db\"}],"
                            + "\"edges\":[{\"source\":\"orders\",\"target\":\"db\"}]}}";
            UUID clipped =
                    tx.execute(status ->
                            journal.evidence(
                                    task,
                                    run,
                                    new DiagnosticTools.Result(
                                            "CLICKHOUSE_QUERY_TOPOLOGY",
                                            clippedTopology,
                                            true,
                                            Set.of("orders", "db")),
                                    null));
            var persistedClipped = evidenceMapper.evidenceList(task, run).getFirst();
            assertThat(persistedClipped.id()).isEqualTo(clipped);
            assertThat(persistedClipped.content()).isEqualTo(clippedTopology);

            var ledger = new RunEvidence(task, run);
            ledger.initializeService("orders");
            ledger.restored(
                    persistedClipped.id(),
                    new DiagnosticTools.Result(
                            persistedClipped.source(),
                            persistedClipped.content(),
                            persistedClipped.hasObservations(),
                            Set.of("orders", "db")));
            assertThat(ledger.investigationServices()).containsOnlyKeys("orders");
            assertThatThrownBy(() -> ledger.requireQueryableService("db"))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.code()).isEqualTo("AGENT_SCOPE_DENIED"));

            UUID knowledge =
                    tx.execute(status ->
                            journal.evidence(
                                    task,
                                    run,
                                    new DiagnosticTools.Result(
                                            "KNOWLEDGE",
                                            "{\"mode\":\"KEYWORD\",\"matches\":[{\"title\":\"历史手册\"}]}",
                                            false,
                                            Set.of()),
                                    null));
            var knowledgeRow = evidenceMapper.evidenceList(task, run).stream()
                    .filter(row -> row.id().equals(knowledge))
                    .findFirst()
                    .orElseThrow();
            ledger.saved(
                    knowledge,
                    new DiagnosticTools.Result(
                            knowledgeRow.source(),
                            knowledgeRow.content(),
                            knowledgeRow.hasObservations(),
                            Set.of()));
            // Reconstructed ledgers mirror a run where the evidence was actually read.
            ledger.viewed(knowledge);

            var knowledgeOnlyCandidates =
                    new DiagnosticReport(
                            DiagnosticReport.Verdict.CANDIDATES,
                            "历史案例",
                            List.of(),
                            List.of(new DiagnosticReport.Hypothesis("手册提示连接池问题", List.of(knowledge))),
                            List.of(),
                            List.of("覆盖未知"),
                            List.of(),
                            List.of());
            assertThatThrownBy(() -> ledger.validate(knowledgeOnlyCandidates))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.code()).isEqualTo("REPORT_SUPPORT_MISSING"));

            UUID foreign =
                    tx.execute(status ->
                            journal.evidence(
                                    otherTask,
                                    otherRun,
                                    new DiagnosticTools.Result(
                                            "CLICKHOUSE_LOGS",
                                            "{\"rows\":[{\"body\":\"timeout\"}]}",
                                            true,
                                            Set.of("orders")),
                                    null));
            assertThat(foreign).isNotNull();
            var mixedReport =
                    new DiagnosticReport(
                            DiagnosticReport.Verdict.CANDIDATES,
                            "混合引用",
                            List.of("orders"),
                            List.of(new DiagnosticReport.Hypothesis("候选", List.of(foreign))),
                            List.of(),
                            List.of("覆盖未知"),
                            List.of(),
                            List.of());
            assertThatThrownBy(() -> ledger.validate(mixedReport))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.code()).isEqualTo("REPORT_REFERENCE_INVALID"));
            assertThat(evidenceMapper.evidenceList(task, run)).hasSize(2);
            assertThat(evidenceMapper.evidenceList(otherTask, otherRun)).hasSize(1);
        }
    }

    private static void runningTask(JdbcTemplate db, UUID task, UUID run, String service) {
        db.update(
                "INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,status,created_by,created_at,started_at,lease_until,lease_token,input_digest,config_version) "
                        + "VALUES (?,'symptom',?,now()-interval '1 minute',now(),'RUNNING','admin',now(),now(),now()+interval '1 minute',?,'digest',1)",
                task,
                service,
                run);
    }
}
