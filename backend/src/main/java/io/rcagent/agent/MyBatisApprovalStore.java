package io.rcagent.agent;

import io.rcagent.common.BusinessException;
import io.rcagent.task.SchedulingProperties;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Repository
public class MyBatisApprovalStore implements ApprovalStore {
    private final ApprovalMapper approvals;
    private final AgentLeaseMapper leases;
    private final AgentEventMapper journal;
    private final SchedulingProperties scheduling;

    private final org.springframework.context.ApplicationEventPublisher events;

    public MyBatisApprovalStore(
            ApprovalMapper approvals, AgentLeaseMapper leases, AgentEventMapper journal,
            SchedulingProperties scheduling, org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
        this.approvals = approvals;
        this.leases = leases;
        this.journal = journal;
        this.scheduling = scheduling;
    }

    @Transactional
    public UUID request(
            UUID task, UUID run, String tool, String fingerprint, String parameters, int seconds) {
        fence(task, run);
        if (approvals.waiting(task, run, scheduling.timeoutSeconds()) != 1)
            throw conflict("LEASE_LOST");
        UUID id = UUID.randomUUID();
        if (approvals.insert(
                        id,
                        task,
                        run,
                        tool,
                        fingerprint,
                        parameters,
                        seconds,
                        scheduling.timeoutSeconds())
                != 1) throw conflict("LEASE_LOST");
        event(task, run, "APPROVAL_REQUESTED", tool + "：等待人工确认 " + id);
        return id;
    }

    @Transactional
    public State consume(UUID task, UUID run, UUID approval, String fingerprint) {
        fence(task, run);
        var row = find(task, approval);
        if (!row.runId().equals(run) || !row.fingerprint().equals(fingerprint))
            throw conflict("APPROVAL_MISMATCH");
        if (approvals.expire(task, approval) == 1) {
            approvals.resume(task, run, scheduling.timeoutSeconds());
            event(task, run, "APPROVAL_EXPIRED", "申请已过期 " + approval);
            return State.EXPIRED;
        }
        if (row.state() == State.CONSUMED) throw conflict("APPROVAL_ALREADY_USED");
        if (row.state() == State.APPROVED) {
            if (approvals.consume(task, run, approval, fingerprint, scheduling.timeoutSeconds())
                    != 1) throw conflict("APPROVAL_EXPIRED");
            event(task, run, "APPROVAL_CONSUMED", "一次性授权已消费；不代表操作已成功 " + approval);
            return State.CONSUMED;
        }
        return row.state();
    }

    @Transactional
    public View decide(
            UUID task, UUID approval, String fingerprint, boolean approve, String administrator) {
        var first = find(task, approval);
        fence(task, first.runId());
        var row =
                find(
                        task,
                        approval); // Read again after the task lock: another decision may have won
                                   // while waiting.
        if (!row.fingerprint().equals(fingerprint)) throw conflict("APPROVAL_MISMATCH");
        State expected = approve ? State.APPROVED : State.REJECTED;
        if (row.state() != State.PENDING) {
            if (row.state() == expected || approve && row.state() == State.CONSUMED)
                return row.view();
            throw conflict("APPROVAL_ALREADY_DECIDED");
        }
        if (approvals.decide(
                        task,
                        approval,
                        fingerprint,
                        approve,
                        administrator,
                        scheduling.timeoutSeconds())
                != 1) throw conflict("APPROVAL_EXPIRED");
        approvals.resume(task, row.runId(), scheduling.timeoutSeconds());
        event(
                task,
                row.runId(),
                approve ? "APPROVAL_APPROVED" : "APPROVAL_REJECTED",
                "管理员已决策 " + approval);
        return find(task, approval).view();
    }

    private void event(UUID task, UUID run, String type, String summary) {
        journal.event(task, run, type, summary);
        events.publishEvent(new TaskEventCreated(task));
    }

    public List<View> list(UUID task) {
        return approvals.list(task, scheduling.timeoutSeconds()).stream()
                .map(ApprovalMapper.Row::view)
                .toList();
    }

    private ApprovalMapper.Row find(UUID task, UUID approval) {
        return approvals
                .find(task, approval)
                .orElseThrow(
                        () ->
                                new BusinessException(
                                        "APPROVAL_NOT_FOUND", "审批申请不存在", HttpStatus.NOT_FOUND));
    }

    private void fence(UUID task, UUID run) {
        if (Thread.currentThread().isInterrupted()
                || leases.active(task, run, scheduling.timeoutSeconds(), true).isEmpty()
                || leases.active(task, run, scheduling.timeoutSeconds(), false).isEmpty())
            throw conflict("LEASE_LOST");
    }

    private static BusinessException conflict(String code) {
        return new BusinessException(code, "审批不属于当前有效运行或已失效", HttpStatus.CONFLICT);
    }
}
