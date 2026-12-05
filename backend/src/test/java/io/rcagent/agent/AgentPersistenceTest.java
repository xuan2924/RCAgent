package io.rcagent.agent;

import io.rcagent.agent.tools.DiagnosticTools;
import io.rcagent.agent.store.AgentEventMapper;
import io.rcagent.agent.store.AgentEvidenceMapper;
import io.rcagent.agent.store.AgentLeaseMapper;
import io.rcagent.agent.store.AgentAttemptsMapper;
import io.rcagent.agent.store.AgentReportMapper;
import io.rcagent.agent.store.InvocationLedger;
import io.rcagent.agent.store.MyBatisAgentJournal;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.task.*;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.util.*;

/** Mapping and application fencing checks; does not claim PostgreSQL concurrency verification. */
class AgentPersistenceTest {
    @Test
    void everyInRunWriteIsASingleStatementLeaseConditionalInsert() throws Exception {
        var configuration = new Configuration();
        configuration.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        for (String resource :
                List.of(
                        "mappers/AgentEvidenceMapper.xml",
                        "mappers/AgentLeaseMapper.xml",
                        "mappers/AgentEventMapper.xml",
                        "mappers/AgentAttemptsMapper.xml",
                        "mappers/AgentReportMapper.xml",
                        "mappers/TaskMapper.xml")) {
            try (var input = getClass().getClassLoader().getResourceAsStream(resource)) {
                new XMLMapperBuilder(
                                input, configuration, resource, configuration.getSqlFragments())
                        .parse();
            }
        }
        var params = new HashMap<String, Object>();
        params.put("task", UUID.randomUUID());
        params.put("run", UUID.randomUUID());
        params.put("timeout", 600);
        params.put("id", UUID.randomUUID());
        params.put("invocation", UUID.randomUUID());
        params.put("type", "TOOL_STARTED");
        params.put("summary", "x");
        params.put("source", "CLICKHOUSE_LOGS");
        params.put("content", "{}");
        params.put("observed", false);
        params.put("scope", "{}");
        for (String statement :
                List.of(
                        "io.rcagent.agent.store.AgentEventMapper.event",
                        "io.rcagent.agent.store.AgentEventMapper.toolEvent",
                        "io.rcagent.agent.store.AgentEvidenceMapper.evidence",
                        "io.rcagent.agent.store.AgentReportMapper.report")) {
            String sql = configuration.getMappedStatement(statement).getBoundSql(params).getSql();
            assertThat(sql.replaceAll("\\s+", " "))
                    .as(statement)
                    .contains("INSERT INTO", "SELECT", "WHERE EXISTS", "lease_token=?", "status='RUNNING'", "clock_timestamp()");
        }
        String active =
                configuration
                        .getMappedStatement("io.rcagent.agent.store.AgentLeaseMapper.active")
                        .getBoundSql(params)
                        .getSql();
        assertThat(active)
                .contains("lease_token=?", "status='RUNNING'", "clock_timestamp()")
                .doesNotContain("FOR UPDATE");
        String completed =
                configuration
                        .getMappedStatement("io.rcagent.agent.store.AgentReportMapper.completedRun")
                        .getBoundSql(params)
                        .getSql();
        assertThat(completed).contains("completed_run", "status='COMPLETED'").doesNotContain("JOIN");
        String report =
                configuration
                        .getMappedStatement("io.rcagent.agent.store.AgentReportMapper.reportForRun")
                        .getBoundSql(params)
                        .getSql();
        assertThat(report).contains("task_id=? AND run_id=?").doesNotContain("JOIN");
        var mapper = mock(AgentReportMapper.class, CALLS_REAL_METHODS);
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        when(mapper.completedRun(task)).thenReturn(Optional.of(run));
        when(mapper.reportForRun(task, run))
                .thenReturn(Optional.of(new AgentReportMapper.PublishedReport(run, "report")));
        assertThat(mapper.finalReport(task))
                .contains(new AgentReportMapper.PublishedReport(run, "report"));
        String finish =
                configuration
                        .getMappedStatement("io.rcagent.task.TaskMapper.finish")
                        .getBoundSql(Map.of())
                        .getSql();
        assertThat(finish)
                .contains("completed_run=CASE WHEN replay_safe AND", "WHEN NOT replay_safe THEN 'NEEDS_ATTENTION'",
                        "WHEN NOT replay_safe THEN 'SIDE_EFFECT_UNCERTAIN'", "lease_token=?", "status='RUNNING'",
                        "lease_until>clock_timestamp()", "started_at>clock_timestamp()",
                        "EXISTS (", "FROM agent_report r", "r.run_id=?");
        String cancel = configuration.getMappedStatement("io.rcagent.task.TaskMapper.cancel").getBoundSql(Map.of()).getSql();
        assertThat(cancel).contains("WHEN NOT replay_safe THEN 'NEEDS_ATTENTION'", "lease_token=NULL", "SIDE_EFFECT_UNCERTAIN");
        String recover =
                configuration
                        .getMappedStatement("io.rcagent.task.TaskMapper.recover")
                        .getBoundSql(Map.of("maxAttempts", 3, "timeoutSeconds", 600))
                        .getSql();
        assertThat(recover)
                .contains("WHEN NOT replay_safe THEN 'NEEDS_ATTENTION'", "runtime_config WHERE version=diagnosis_task.config_version", "d.status='RUNNING'")
                .doesNotContain("resume_from", "checkpoint_used");
        String evidenceList =
                configuration
                        .getMappedStatement("io.rcagent.agent.store.AgentEvidenceMapper.evidenceList")
                        .getBoundSql(params)
                        .getSql();
        assertThat(evidenceList).contains("LIMIT 128");
        String attempts =
                configuration
                        .getMappedStatement("io.rcagent.agent.store.AgentAttemptsMapper.attempts")
                        .getBoundSql(params)
                        .getSql();
        assertThat(attempts)
                .contains("attempts", "replay_safe", "status", "failure")
                .doesNotContain("resume_from", "checkpoint_used");
    }

    @Test
    void journalPublishesWakeupOnlyForCommittedConditionalWrites() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        var events = mock(AgentEventMapper.class);
        var evidence = mock(AgentEvidenceMapper.class);
        var reports = mock(AgentReportMapper.class);
        var leases = mock(AgentLeaseMapper.class);
        var publisher = mock(org.springframework.context.ApplicationEventPublisher.class);
        when(events.event(any(), any(), any(), any(), anyInt())).thenReturn(1);
        when(events.toolEvent(any(), any(), any(), any(), any(), anyInt())).thenReturn(1);
        when(evidence.evidence(any(), any(), any(), any(), any(), anyBoolean(), any(), any(), anyInt())).thenReturn(1);
        var journal = journal(events, evidence, reports, leases, publisher);
        UUID invocation = UUID.randomUUID();
        journal.event(task, run, "TOOL_STARTED", "query", invocation);
        journal.evidence(task, run, new DiagnosticTools.Result("CLICKHOUSE_LOGS", "empty", false, Set.of()), invocation);
        verify(events).toolEvent(eq(task), eq(run), eq("TOOL_STARTED"), anyString(), eq(invocation), eq(600));
        verify(events).toolEvent(eq(task), eq(run), eq("EVIDENCE_SAVED"), anyString(), eq(invocation), eq(600));
        verify(publisher, times(2)).publishEvent(new TaskEventCreated(task));
    }

    @Test
    void zeroRowConditionalWriteMeansLostLeaseAndPublishesNothing() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        var events = mock(AgentEventMapper.class);
        var evidence = mock(AgentEvidenceMapper.class);
        var reports = mock(AgentReportMapper.class);
        var leases = mock(AgentLeaseMapper.class);
        var publisher = mock(org.springframework.context.ApplicationEventPublisher.class);
        when(events.event(any(), any(), any(), any(), anyInt())).thenReturn(0);
        when(events.toolEvent(any(), any(), any(), any(), any(), anyInt())).thenReturn(0);
        when(evidence.evidence(any(), any(), any(), any(), any(), anyBoolean(), any(), any(), anyInt())).thenReturn(1);
        var journal = journal(events, evidence, reports, leases, publisher);
        assertThatThrownBy(() -> journal.event(task, run, "TOOL_STARTED", "query"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("LEASE_LOST"));
        verifyNoInteractions(publisher);
    }

    @Test
    void modelLedgerZeroRowStartFailsAndFinishDistinguishesClosedFromLost() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID(), invocation = UUID.randomUUID();
        var events = mock(AgentEventMapper.class);
        var evidence = mock(AgentEvidenceMapper.class);
        var reports = mock(AgentReportMapper.class);
        var leases = mock(AgentLeaseMapper.class);
        var ledger = mock(InvocationLedger.class);
        var journal = journal(events, evidence, reports, leases, ledger);
        when(ledger.start(any(), any(), any(), anyInt(), any(), anyInt())).thenReturn(0);
        assertThatThrownBy(() -> journal.modelStart(invocation, task, run, 1, "CHAT"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("LEASE_LOST"));
        when(ledger.finish(eq(invocation), any(), any(), anyLong(), anyInt(), any())).thenReturn(0);
        when(leases.activeForInvocation(invocation, 600)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> journal.modelFinish(invocation, "FAILED", null, 1))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("LEASE_LOST"));
    }

    private static MyBatisAgentJournal journal(
            AgentEventMapper events,
            AgentEvidenceMapper evidence,
            AgentReportMapper reports,
            AgentLeaseMapper leases,
            org.springframework.context.ApplicationEventPublisher publisher) {
        return new MyBatisAgentJournal(
                events,
                evidence,
                reports,
                leases,
                mock(TaskMapper.class),
                SchedulingProperties.defaults(),
                new ObjectMapper(),
                publisher,
                new io.rcagent.alert.AlertContextQueries(mock(io.rcagent.alert.AlertMapper.class)),
                mock(InvocationLedger.class));
    }

    private static MyBatisAgentJournal journal(
            AgentEventMapper events,
            AgentEvidenceMapper evidence,
            AgentReportMapper reports,
            AgentLeaseMapper leases,
            InvocationLedger ledger) {
        return new MyBatisAgentJournal(
                events,
                evidence,
                reports,
                leases,
                mock(TaskMapper.class),
                SchedulingProperties.defaults(),
                new ObjectMapper(),
                event -> {},
                new io.rcagent.alert.AlertContextQueries(mock(io.rcagent.alert.AlertMapper.class)),
                ledger);
    }
}
