package io.rcagent.agent;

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
    void mappingsUseBoundParametersAndFinalReportRequiresCompletedRunIdentity() throws Exception {
        var configuration = new Configuration();
        configuration.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        for (String resource :
                List.of(
                        "mappers/AgentEvidenceMapper.xml",
                        "mappers/AgentLeaseMapper.xml",
                        "mappers/AgentRecoveryMapper.xml",
                        "mappers/AgentReportMapper.xml",
                        "mappers/TaskMapper.xml")) {
            try (var input = getClass().getClassLoader().getResourceAsStream(resource)) {
                new XMLMapperBuilder(
                                input, configuration, resource, configuration.getSqlFragments())
                        .parse();
            }
        }
        var params =
                Map.of(
                        "task",
                        UUID.randomUUID(),
                        "run",
                        UUID.randomUUID(),
                        "timeout",
                        600,
                        "lock",
                        true);
        String active =
                configuration
                        .getMappedStatement("io.rcagent.agent.AgentLeaseMapper.active")
                        .getBoundSql(params)
                        .getSql();
        assertThat(active)
                .contains(
                        "FOR UPDATE",
                        "lease_token=?",
                        "status IN ('RUNNING','WAITING_APPROVAL')",
                        "clock_timestamp()");
        String completed =
                configuration
                        .getMappedStatement("io.rcagent.agent.AgentReportMapper.completedRun")
                        .getBoundSql(params)
                        .getSql();
        assertThat(completed)
                .contains("completed_run", "status='COMPLETED'")
                .doesNotContain("JOIN");
        String report =
                configuration
                        .getMappedStatement("io.rcagent.agent.AgentReportMapper.reportForRun")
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
                .contains(
                        "completed_run=CASE WHEN replay_safe AND",
                        "WHEN NOT replay_safe THEN 'NEEDS_ATTENTION'",
                        "WHEN NOT replay_safe THEN 'SIDE_EFFECT_UNCERTAIN'",
                        "lease_token=?",
                        "status='RUNNING'",
                        "lease_until>clock_timestamp()",
                        "started_at>clock_timestamp()");
        String cancel = configuration.getMappedStatement("io.rcagent.task.TaskMapper.cancel").getBoundSql(Map.of()).getSql();
        assertThat(cancel).contains("WHEN NOT replay_safe THEN 'NEEDS_ATTENTION'", "lease_token=NULL", "SIDE_EFFECT_UNCERTAIN");
        String lock =
                configuration
                        .getMappedStatement("io.rcagent.task.TaskMapper.lockExecution")
                        .getBoundSql(Map.of())
                        .getSql();
        assertThat(lock).contains("FOR UPDATE", "lease_token=?");
        String recover =
                configuration
                        .getMappedStatement("io.rcagent.task.TaskMapper.recover")
                        .getBoundSql(Map.of("maxAttempts", 3, "timeoutSeconds", 600))
                        .getSql();
        assertThat(recover)
                .contains(
                        "WHEN NOT replay_safe THEN 'NEEDS_ATTENTION'",
                        "status='WAITING_APPROVAL'",
                        "runtime_config WHERE version=diagnosis_task.config_version",
                        "resume_from=CASE WHEN replay_safe AND status='RUNNING'",
                        "checkpoint_used IS NULL AND resume_from IS NOT NULL THEN resume_from ELSE"
                            + " lease_token END ELSE NULL END",
                        "checkpoint_used=NULL",
                        "d.status IN ('RUNNING','WAITING_APPROVAL')");
        String evidence =
                configuration
                        .getMappedStatement("io.rcagent.agent.AgentEvidenceMapper.evidenceList")
                        .getBoundSql(params)
                        .getSql();
        assertThat(evidence).contains("LIMIT 128"); // 64 adopted + shared 64-call fresh budget.
        String source =
                configuration
                        .getMappedStatement("io.rcagent.agent.AgentRecoveryMapper.resumeFrom")
                        .getBoundSql(params)
                        .getSql();
        assertThat(source).contains("replay_safe", "checkpoint_used IS NULL");
        String adopted =
                configuration
                        .getMappedStatement("io.rcagent.agent.AgentRecoveryMapper.adopted")
                        .getBoundSql(params)
                        .getSql();
        assertThat(adopted)
                .contains(
                        "lease_token=?", "resume_from=?", "checkpoint_used IS NULL", "replay_safe");
    }

    @Test
    void journalPublishesWakeupInsideEachEventWritingTransaction() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID(), previous = UUID.randomUUID();
        var events = mock(AgentEventMapper.class);
        var evidence = mock(AgentEvidenceMapper.class);
        var recovery = mock(AgentRecoveryMapper.class);
        var reports = mock(AgentReportMapper.class);
        var leases = mock(AgentLeaseMapper.class);
        var publisher = mock(org.springframework.context.ApplicationEventPublisher.class);
        when(leases.active(eq(task), eq(run), eq(600), anyBoolean())).thenReturn(Optional.of(task));
        when(recovery.resumeFrom(task)).thenReturn(Optional.of(previous));
        when(recovery.checkpoints(task, previous)).thenReturn(List.of());
        when(recovery.adopted(task, run, previous)).thenReturn(1);
        var journal =
                new MyBatisAgentJournal(
                        events,
                        evidence,
                        recovery,
                        reports,
                        leases,
                        mock(TaskMapper.class),
                        SchedulingProperties.defaults(),
                        new ObjectMapper(),
                        publisher,
                        mock(io.rcagent.alert.AlertMapper.class),
                        mock(InvocationLedger.class));
        UUID invocation=UUID.randomUUID();
        journal.event(task, run, "TOOL_STARTED", "query", invocation);
        journal.evidence(
                task, run, new DiagnosticTools.Result("CLICKHOUSE_LOGS", "empty", false, Set.of()), false, invocation);
        verify(events).toolEvent(eq(task), eq(run), eq("EVIDENCE_SAVED"), anyString(),eq(invocation));
        journal.resume(task, run);
        verify(publisher, times(3)).publishEvent(new TaskEventCreated(task));
        verify(leases, times(3)).active(task, run, 600, true);
    }

    @Test
    void leaseLostWhileWaitingForLockPreventsEvidenceAndEventWrites() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        var events = mock(AgentEventMapper.class);
        var evidence = mock(AgentEvidenceMapper.class);
        var recovery = mock(AgentRecoveryMapper.class);
        var reports = mock(AgentReportMapper.class);
        var leases = mock(AgentLeaseMapper.class);
        var tasks = mock(TaskMapper.class);
        when(leases.active(task, run, 600, true)).thenReturn(Optional.of(task));
        when(leases.active(task, run, 600, false)).thenReturn(Optional.empty());
        var journal =
                new MyBatisAgentJournal(
                        events,
                        evidence,
                        recovery,
                        reports,
                        leases,
                        tasks,
                        SchedulingProperties.defaults(),
                        new ObjectMapper(),
                        event -> {},
                        mock(io.rcagent.alert.AlertMapper.class),
                        mock(InvocationLedger.class));
        assertThatThrownBy(
                        () ->
                                journal.evidence(
                                        task,
                                        run,
                                        new DiagnosticTools.Result(
                                                "logs", "empty", false, Set.of())))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("LEASE_LOST");
        verify(leases).active(task, run, 600, true);
        verify(leases).active(task, run, 600, false);
        verifyNoMoreInteractions(leases);
    }
}
