package io.rcagent.agent.store;

import io.rcagent.agent.AgentJournal;
import io.rcagent.agent.DiagnosticReport;
import io.rcagent.agent.TaskEventCreated;
import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.tools.DiagnosticTools;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.task.*;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Every write is a single conditional statement keyed by task, lease token and RUNNING status.
 * Zero affected rows means the worker no longer owns the run, so it fails immediately and the
 * surrounding transaction rolls back: a stale worker can never leave a partial write behind.
 */
@Repository
public class MyBatisAgentJournal implements AgentJournal {
    private final AgentEventMapper eventMapper;
    private final AgentEvidenceMapper evidenceMapper;
    private final AgentReportMapper reportMapper;
    private final AgentLeaseMapper leaseMapper;
    private final TaskMapper tasks;
    private final SchedulingProperties scheduling;
    private final ObjectMapper json;
    private final ApplicationEventPublisher events;
    private final io.rcagent.alert.AlertContextQueries alerts;
    private final InvocationLedger ledger;

    @Autowired
    public MyBatisAgentJournal(AgentEventMapper eventMapper, AgentEvidenceMapper evidenceMapper,
            AgentReportMapper reportMapper, AgentLeaseMapper leaseMapper,
            TaskMapper tasks, SchedulingProperties scheduling,
            ObjectMapper json, ApplicationEventPublisher events,
            io.rcagent.alert.AlertContextQueries alerts, InvocationLedger ledger) {
        this.eventMapper = eventMapper;
        this.evidenceMapper = evidenceMapper;
        this.reportMapper = reportMapper;
        this.leaseMapper = leaseMapper;
        this.tasks = tasks;
        this.scheduling = scheduling;
        this.json = json;
        this.events = events;
        this.alerts = alerts;
        this.ledger = ledger;
    }

    public List<AgentJournal.AlertContext> alertContext(UUID task) {
        return alerts.forTask(task).stream()
                .map(row -> new AgentJournal.AlertContext(row.eventId(), row.alertId(), row.source(), row.startsAt(),
                        row.receivedAt(), row.name(), row.statusAtIntake(), row.summary(), row.upstreamTruncated()))
                .toList();
    }

    public TaskView checkActive(UUID task, UUID run) {
        requireNotInterrupted();
        if (leaseMapper.active(task, run, scheduling.timeoutSeconds()).isEmpty()) throw lost();
        return tasks.find(task).orElseThrow(MyBatisAgentJournal::lost);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void modelStart(UUID id, UUID task, UUID run, int round, String mode) {
        requireNotInterrupted();
        if (ledger.start(id, task, run, round, mode, scheduling.timeoutSeconds()) != 1)
            throw lost();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void modelFinish(UUID id, String state, DiagnosticModel.Usage usage, long ms) {
        finishModel(id, state, usage, ms, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void modelFinish(
            UUID id, String state, DiagnosticModel.Usage usage, long ms, String model) {
        finishModel(id, state, usage, ms, model);
    }

    private void finishModel(
            UUID id, String state, DiagnosticModel.Usage usage, long ms, String model) {
        requireNotInterrupted();
        if (ledger.finish(id, state, usage, ms, scheduling.timeoutSeconds(), model) == 1) return;
        // Zero rows either means the invocation was already closed or the lease is gone.
        if (Thread.currentThread().isInterrupted()) throw interrupted();
        if (leaseMapper.activeForInvocation(id, scheduling.timeoutSeconds()).isEmpty()) throw lost();
    }

    @Transactional
    public void event(UUID task, UUID run, String type, String summary) {
        writeEvent(task, run, type, summary, null);
    }

    @Transactional
    public void event(UUID task, UUID run, String type, String summary, UUID invocation) {
        writeEvent(task, run, type, summary, invocation);
    }

    private void writeEvent(UUID task, UUID run, String type, String summary, UUID invocation) {
        requireNotInterrupted();
        int rows = invocation == null
                ? eventMapper.event(task, run, type, summary, scheduling.timeoutSeconds())
                : eventMapper.toolEvent(task, run, type, summary, invocation, scheduling.timeoutSeconds());
        if (rows != 1) throw lost();
        events.publishEvent(new TaskEventCreated(task));
    }

    @Transactional
    public UUID evidence(UUID task, UUID run, DiagnosticTools.Result result, UUID invocation) {
        requireNotInterrupted();
        UUID id = UUID.randomUUID();
        com.fasterxml.jackson.databind.node.ObjectNode scope =
                result.scope() == null ? json.createObjectNode() : json.valueToTree(result.scope());
        scope.put("collectedRunId", run.toString());
        if (evidenceMapper.evidence(
                        id,
                        task,
                        run,
                        result.source(),
                        result.content(),
                        result.hasObservations(),
                        invocation,
                        scope.toString(),
                        scheduling.timeoutSeconds())
                != 1) throw lost();
        if (eventMapper.toolEvent(
                        task,
                        run,
                        "EVIDENCE_SAVED",
                        id + ": " + result.source()
                                + (result.hasObservations() ? " 有观测；覆盖未知" : " 未获得观测"),
                        invocation,
                        scheduling.timeoutSeconds())
                != 1) throw lost();
        events.publishEvent(new TaskEventCreated(task));
        return id;
    }

    @Transactional
    public void report(UUID task, UUID run, DiagnosticReport report) {
        requireNotInterrupted();
        try {
            if (reportMapper.report(task, run, json.writeValueAsString(report), scheduling.timeoutSeconds()) != 1)
                throw lost();
        } catch (JsonProcessingException e) {
            throw new BusinessException(
                    "REPORT_SERIALIZATION_FAILED", "报告无法保存", HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private static void requireNotInterrupted() {
        if (Thread.currentThread().isInterrupted()) throw interrupted();
    }

    private static BusinessException interrupted() {
        return new BusinessException("AGENT_INTERRUPTED", "诊断运行已被中断", HttpStatus.CONFLICT);
    }

    private static BusinessException lost() {
        return new BusinessException("LEASE_LOST", "诊断运行已失去执行权限", HttpStatus.CONFLICT);
    }
}
