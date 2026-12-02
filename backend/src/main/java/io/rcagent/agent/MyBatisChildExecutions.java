package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.*;
import io.rcagent.task.SchedulingProperties;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Repository
public class MyBatisChildExecutions implements ChildExecutions {
    private final ChildMapper children;
    private final AgentLeaseMapper leases;
    private final AgentEventMapper journal;
    private final SchedulingProperties scheduling;
    private final ObjectMapper json;

    private final org.springframework.context.ApplicationEventPublisher events;

    public MyBatisChildExecutions(
            ChildMapper children,
            AgentLeaseMapper leases,
            AgentEventMapper journal,
            SchedulingProperties scheduling,
            ObjectMapper json, org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
        this.children = children;
        this.leases = leases;
        this.journal = journal;
        this.scheduling = scheduling;
        this.json = json;
    }

    @Transactional
    public UUID begin(UUID task, UUID run, DiagnosticRole role, String goal) {
        fence(task, run);
        UUID id = UUID.randomUUID();
        children.begin(id, task, run, role.name(), ObservationRedaction.redact(goal));
        journal.event(task, run, "CHILD_STARTED", role + " " + id + "：开始独立分析");
        events.publishEvent(new TaskEventCreated(task));
        return id;
    }

    @Transactional
    public void finish(UUID task, UUID run, UUID child, DiagnosticReport report, String failure) {
        fence(task, run);
        if (report == null && failure == null)
            throw new IllegalArgumentException("Child result missing");
        String encoded = null;
        try {
            if (report != null) encoded = json.writeValueAsString(report);
        } catch (JsonProcessingException e) {
            throw invalid();
        }
        if (children.finish(task, run, child, encoded, failure) != 1) throw invalid();
        journal.event(
                task,
                run,
                failure == null ? "CHILD_COMPLETED" : "CHILD_FAILED",
                child + (failure == null ? "：分析完成；不是任务最终报告" : "：分析失败 " + failure));
        events.publishEvent(new TaskEventCreated(task));
    }

    public List<View> list(UUID task) {
        var rows = children.list(task, scheduling.timeoutSeconds());
        var activeRun = children.activeRun(task, scheduling.timeoutSeconds());
        return rows.stream()
                .map(
                        row -> {
                            DiagnosticReport report = null;
                            try {
                                if (row.report() != null)
                                    report = json.readValue(row.report(), DiagnosticReport.class);
                            } catch (JsonProcessingException e) {
                                throw invalid();
                            }
                            String status =
                                    "RUNNING".equals(row.status())
                                                    && !activeRun
                                                            .filter(row.runId()::equals)
                                                            .isPresent()
                                            ? "INTERRUPTED"
                                            : row.status();
                            return new View(
                                    row.id(),
                                    row.runId(),
                                    DiagnosticRole.valueOf(row.role()),
                                    row.goal(),
                                    status,
                                    report,
                                    row.failure(),
                                    row.createdAt(),
                                    row.completedAt());
                        })
                .toList();
    }

    private void fence(UUID task, UUID run) {
        if (Thread.currentThread().isInterrupted()
                || leases.active(task, run, scheduling.timeoutSeconds(), true).isEmpty()
                || leases.active(task, run, scheduling.timeoutSeconds(), false).isEmpty())
            throw new BusinessException("LEASE_LOST", "子角色已失去父任务执行权限", HttpStatus.CONFLICT);
    }

    private static BusinessException invalid() {
        return new BusinessException("CHILD_RESULT_INVALID", "子角色执行记录无法处理", HttpStatus.CONFLICT);
    }
}
