package io.rcagent.remediation;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskMapper;
import io.rcagent.task.TaskService;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

@Service
public class RemediationService {
    public record Confirmation(
            UUID requestId,
            UUID runId,
            UUID sourceEpoch,
            long expectedRevision,
            boolean confirmed) {}

    public record Catalog(
            boolean configured,
            boolean eligible,
            UUID runId,
            String action,
            String target,
            MockControl.State source,
            String note) {}

    public record Action(
            UUID id,
            UUID runId,
            String action,
            String target,
            UUID sourceEpoch,
            long expectedRevision,
            String state,
            String actor,
            Instant confirmedAt,
            Instant completedAt,
            String receipt,
            String failure) {}

    private final TaskService tasks;
    private final TaskMapper taskMapper;
    private final RemediationMapper reports;
    private final MockControl control;
    private final RemediationStore store;

    public RemediationService(
            TaskService tasks,
            TaskMapper taskMapper,
            RemediationMapper reports,
            MockControl control,
            RemediationStore store) {
        this.tasks = tasks;
        this.taskMapper = taskMapper;
        this.reports = reports;
        this.control = control;
        this.store = store;
    }

    public Catalog catalog(UUID task) {
        var view = tasks.get(task);
        var report = taskMapper.completedRun(task).filter(run -> reports.reportExists(task, run));
        boolean eligible =
                Set.of("mock-orders", "mock-gateway").contains(view.service())
                        && report.isPresent();
        boolean configured = control.configured();
        return new Catalog(
                configured,
                eligible,
                report.orElse(null),
                "RESTORE_MOCK_OUTPUT",
                "mock-orders",
                eligible && configured ? control.snapshot() : null,
                "仅恢复此模拟源的后续正常数据输出，影响mock-orders及上游mock-gateway的新帧；不执行报告命令，不触碰真实业务。动作成功不等于观测恢复，仅支持已发布报告的mock任务。");
    }

    public List<Action> list(UUID task) {
        tasks.get(task);
        return store.list(task).stream().map(RemediationService::view).toList();
    }

    public Action confirm(UUID task, Confirmation input, String actor) {
        if (!input.confirmed()) throw error("REMEDIATION_CONFIRMATION_REQUIRED");
        if (input.requestId() == null
                || input.runId() == null
                || input.sourceEpoch() == null
                || input.expectedRevision() < 0
                || input.expectedRevision() >= 9007199254740991L)
            throw error("REMEDIATION_INPUT_INVALID");
        var previous = store.find(task, input.requestId());
        if (previous.isPresent()) {
            RemediationStore.matches(previous.get(), input);
            return view(previous.get());
        }
        var catalog = catalog(task);
        if (!catalog.configured() || !catalog.eligible() || !input.runId().equals(catalog.runId()))
            throw error("REMEDIATION_NOT_AVAILABLE");
        var state = catalog.source();
        if (!input.sourceEpoch().equals(state.epoch())
                || input.expectedRevision() != state.revision()
                || state.phase() != MockControl.Phase.POOL_TIMEOUT)
            throw error("MOCK_STATE_CHANGED");
        var prepared = store.prepare(task, input, actor);
        if (!prepared.execute()) return view(prepared.row());
        // Durable intent exists before the only side-effect call. No automatic retry, even after
        // timeout/restart.
        MockControl.Result result;
        try {
            result =
                    control.restore(
                            input.requestId(), input.sourceEpoch(), input.expectedRevision());
            if (result == null
                    || !Set.of("APPLIED", "REJECTED", "UNCERTAIN").contains(result.state())
                    || "APPLIED".equals(result.state())
                            && (result.receipt() == null
                                    || !result.receipt()
                                            .matches(
                                                    input.requestId(),
                                                    input.sourceEpoch(),
                                                    input.expectedRevision())))
                result = new MockControl.Result("UNCERTAIN", null);
        } catch (RuntimeException uncertain) {
            result = new MockControl.Result("UNCERTAIN", null);
        }
        return view(store.finish(task, input.requestId(), result));
    }

    private static Action view(RemediationMapper.Row row) {
        return new Action(
                row.id(),
                row.runId(),
                row.action(),
                row.target(),
                row.sourceEpoch(),
                row.expectedRevision(),
                row.state(),
                row.actor(),
                row.confirmedAt(),
                row.completedAt(),
                row.receipt(),
                row.failure());
    }

    static BusinessException error(String code) {
        return new BusinessException(code, "模拟动作未获授权、参数已变化或结果须人工核对；不会自动重放", HttpStatus.CONFLICT);
    }
}
