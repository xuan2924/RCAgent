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
            boolean confirmed,
            String action) {
        public Confirmation {
            action = (action == null || action.isBlank()) ? "RESTORE_MOCK_OUTPUT" : action;
        }

        public Confirmation(
                UUID requestId,
                UUID runId,
                UUID sourceEpoch,
                long expectedRevision,
                boolean confirmed) {
            this(requestId, runId, sourceEpoch, expectedRevision, confirmed, "RESTORE_MOCK_OUTPUT");
        }

        public String resolvedAction() {
            return action;
        }
    }

    public record ActionOption(String code, String label, String description) {}

    public record Catalog(
            boolean configured,
            boolean eligible,
            UUID runId,
            String action,
            String target,
            MockControl.State source,
            String note,
            List<ActionOption> actions) {
        public Catalog(
                boolean configured,
                boolean eligible,
                UUID runId,
                String action,
                String target,
                MockControl.State source,
                String note) {
            this(configured, eligible, runId, action, target, source, note, PREDEFINED_ACTIONS);
        }
    }

    static final List<ActionOption> PREDEFINED_ACTIONS =
            List.of(
                    new ActionOption("EXPAND_DB_POOL", "扩容/重置数据库连接池", "针对连接池耗尽（POOL_TIMEOUT）释放阻塞并扩容连接池"),
                    new ActionOption("ISOLATE_SLOW_DOWNSTREAM", "熔断/降级慢下游依赖", "针对下游慢级联（DOWNSTREAM_SLOW_CASCADE）隔离 mock-inventory 慢调用"),
                    new ActionOption("ROLLBACK_BAD_DEPLOY", "回滚异常发布版本 v2", "针对错误发布（ERROR_SPIKE_BAD_DEPLOY）将 mock-orders 从 v2 回滚至 v1"),
                    new ActionOption("RELIEVE_CPU_THROTTLE", "解除 CPU 配额限流", "针对 CPU 节流（CPU_THROTTLE_PRESSURE）恢复容器 CPU 配额"),
                    new ActionOption("RESTORE_MOCK_OUTPUT", "通用模拟源复位", "兜底复位模拟源至 NORMAL 阶段"));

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
                "仅执行预定义的模拟预案动作，影响mock-orders及上游mock-gateway的新帧；不执行报告命令，不触碰真实业务。动作执行成功（APPLIED）不等于故障恢复，若预案与真实根因不匹配将在观察窗口校验为 NOT_RECOVERED。",
                PREDEFINED_ACTIONS);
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
                || input.expectedRevision() >= 9007199254740991L
                || !MockControl.ALLOWED_ACTIONS.contains(input.resolvedAction()))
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
                || state.phase() == MockControl.Phase.NORMAL)
            throw error("MOCK_STATE_CHANGED");
        var prepared = store.prepare(task, input, actor);
        if (!prepared.execute()) return view(prepared.row());
        // Durable intent exists before the only side-effect call. No automatic retry, even after
        // timeout/restart.
        MockControl.Result result;
        try {
            result =
                    "RESTORE_MOCK_OUTPUT".equals(input.resolvedAction())
                            ? control.restore(
                                    input.requestId(),
                                    input.sourceEpoch(),
                                    input.expectedRevision())
                            : control.execute(
                                    input.requestId(),
                                    input.sourceEpoch(),
                                    input.expectedRevision(),
                                    input.resolvedAction());
            if (result == null
                    || !Set.of("APPLIED", "REJECTED", "UNCERTAIN").contains(result.state())
                    || "APPLIED".equals(result.state())
                            && (result.receipt() == null
                                    || !result.receipt()
                                            .matches(
                                                    input.requestId(),
                                                    input.sourceEpoch(),
                                                    input.expectedRevision(),
                                                    input.resolvedAction())))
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
