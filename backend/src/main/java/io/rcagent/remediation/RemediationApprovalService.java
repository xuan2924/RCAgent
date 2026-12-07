package io.rcagent.remediation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskService;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * Zero-thread approval state machine: PENDING waits only as a database row, an APPROVER decision
 * conditionally advances it, and one CAS consume claims the single dispatch attempt. The external
 * webhook call runs outside every transaction and is never automatically replayed.
 */
@Service
public class RemediationApprovalService {
    private static final int MAX_PARAMETERS_BYTES = 2048;
    private static final int MAX_RECEIPT_CHARS = 4096;
    private static final Set<String> DECISIONS = Set.of("APPROVE", "REJECT");

    private final TaskService tasks;
    private final RemediationRequestStore store;
    private final ActionDispatcher dispatcher;
    private final ActionDispatcherProperties properties;
    private final RemediationActions actions;
    private final ObjectMapper json;

    public RemediationApprovalService(
            TaskService tasks,
            RemediationRequestStore store,
            ActionDispatcher dispatcher,
            ActionDispatcherProperties properties,
            RemediationActions actions,
            ObjectMapper json) {
        this.tasks = tasks;
        this.store = store;
        this.dispatcher = dispatcher;
        this.properties = properties;
        this.actions = actions;
        this.json = json;
    }

    public RemediationCatalog catalog(UUID task) {
        var view = tasks.get(task);
        var run = store.publishedRun(task);
        boolean eligible = "COMPLETED".equals(view.status()) && run.isPresent();
        return new RemediationCatalog(
                dispatcher.configured(),
                eligible,
                run.orElse(null),
                view.service(),
                actions.options());
    }

    public List<RemediationRequestView> list(UUID task) {
        tasks.get(task);
        return store.list(task).stream().map(this::view).toList();
    }

    public RemediationRequestView create(
            UUID task, RemediationCreateCommand input, String actor) {
        if (input == null
                || input.requestId() == null
                || actions.find(input.action()).isEmpty()) {
            throw badRequest("ACTION_NOT_SUPPORTED", "处突动作不在预定义目录内");
        }
        var view = tasks.get(task);
        var parameters = canonicalParameters(input.parameters(), view.service());
        var parametersText = write(parameters);
        if (parametersText.getBytes(StandardCharsets.UTF_8).length > MAX_PARAMETERS_BYTES) {
            throw badRequest("ACTION_PARAMETERS_INVALID", "动作参数超过 2 KiB 上限");
        }
        if (!dispatcher.configured()) {
            throw conflict("ACTION_DISPATCH_NOT_CONFIGURED", "未配置动作下发端点，不能发起处突申请");
        }
        var run =
                store.publishedRun(task)
                        .orElseThrow(
                                () ->
                                        conflict(
                                                "REPORT_NOT_PUBLISHED",
                                                "只有已发布报告的任务可以发起处突申请"));
        var fingerprint = fingerprint(json, input.action(), parameters);
        boolean inserted =
                store.insert(
                        input.requestId(),
                        task,
                        run,
                        input.action(),
                        parametersText,
                        fingerprint,
                        actor,
                        properties.approvalTtlSeconds());
        var row =
                store.find(task, input.requestId())
                        .orElseThrow(
                                () ->
                                        conflict(
                                                "REMEDIATION_REQUEST_CONFLICT",
                                                "处突申请未能持久化，请刷新后重试"));
        if (!inserted
                && (!row.action().equals(input.action())
                        || !row.fingerprint().equals(fingerprint)
                        || !row.requestedBy().equals(actor))) {
            throw conflict("REMEDIATION_REQUEST_ID_REUSED", "该请求标识已用于其他处突申请");
        }
        return view(row);
    }

    public RemediationRequestView decide(
            UUID task, UUID id, RemediationDecision input, String actor) {
        if (input == null || !DECISIONS.contains(input.decision())) {
            throw badRequest("INVALID_DECISION", "审批决定必须为 APPROVE 或 REJECT");
        }
        if (input.fingerprint() == null || !input.fingerprint().matches("[0-9a-f]{64}")) {
            throw conflict("FINGERPRINT_MISMATCH", "审批指纹缺失或格式不正确");
        }
        var row = requireRow(task, id);
        verifyFingerprint(row, input.fingerprint());
        if (row.requestedBy().equals(actor)) {
            throw conflict("FOUR_EYES_VIOLATION", "审批人不能是申请人本人");
        }
        var state = RemediationState.fromWire(row.state());
        if (state == RemediationState.EXPIRED) {
            store.expireOverdue(task, id);
            throw conflict("APPROVAL_EXPIRED", "审批已过期，不能再使用");
        }
        if (state != RemediationState.PENDING) {
            throw conflict("APPROVAL_NOT_PENDING", "该处突申请已不在待审批状态");
        }
        if ("APPROVE".equals(input.decision()) && !dispatcher.configured()) {
            throw conflict("ACTION_DISPATCH_NOT_CONFIGURED", "未配置动作下发端点，不能批准");
        }
        int updated =
                store.decide(task, id, input.decision(), actor, input.fingerprint());
        if (updated != 1) {
            throw decisionConflict(task, id, actor);
        }
        var decided = requireRow(task, id);
        return "APPROVE".equals(input.decision()) ? dispatch(task, id) : view(decided);
    }

    RemediationRequestView dispatch(UUID task, UUID id) {
        var row = requireRow(task, id);
        verifyFingerprint(row, row.fingerprint());
        var state = RemediationState.fromWire(row.state());
        if (state != RemediationState.APPROVED) {
            if (state == RemediationState.EXPIRED) {
                store.expireOverdue(task, id);
                throw conflict("APPROVAL_EXPIRED", "审批已过期，不能再下发");
            }
            throw conflict("APPROVAL_NOT_APPROVED", "只有已批准的处突申请可以下发");
        }
        var run =
                store.publishedRun(task)
                        .orElseThrow(
                                () ->
                                        conflict(
                                                "REPORT_NOT_PUBLISHED",
                                                "报告不再处于已发布状态，不能下发动作"));
        if (!run.equals(row.runId())) {
            throw conflict("REPORT_NOT_PUBLISHED", "处突申请绑定的已发布运行已变化");
        }
        if (!dispatcher.configured()) {
            throw conflict("ACTION_DISPATCH_NOT_CONFIGURED", "未配置动作下发端点");
        }
        if (store.consume(task, id, row.fingerprint()) != 1) {
            throw consumeConflict(task, id);
        }
        var consumed = requireRow(task, id);
        var parameters = readParameters(consumed);
        var service = parameters.path("service").asText();
        ActionDispatcher.Result result;
        try {
            result =
                    dispatcher.dispatch(
                            new ActionDispatcher.Command(
                                    consumed.id(),
                                    consumed.taskId(),
                                    consumed.runId(),
                                    service,
                                    consumed.action(),
                                    parameters,
                                    consumed.fingerprint(),
                                    consumed.requestedBy(),
                                    consumed.decidedBy(),
                                    consumed.decidedAt(),
                                    consumed.deadlineAt()));
        } catch (RuntimeException uncertain) {
            result = ActionDispatcher.Result.uncertain("DISPATCH_EXCEPTION");
        }
        var resultState =
                result == null ? null : RemediationState.fromWire(result.state());
        if (resultState == null || !resultState.dispatchResult()) {
            result = ActionDispatcher.Result.uncertain("DISPATCH_RESULT_INVALID");
            resultState = RemediationState.UNCERTAIN;
        }
        if (resultState == RemediationState.DISPATCHED
                && (result.receipt() == null || result.receipt().isBlank())) {
            result = ActionDispatcher.Result.uncertain("DISPATCH_RECEIPT_MISSING");
        }
        store.complete(
                task,
                id,
                consumed.version(),
                result.state(),
                receipt(result.receipt()),
                result.failure());
        return view(requireRow(task, id));
    }

    private BusinessException decisionConflict(UUID task, UUID id, String actor) {
        var latest = store.find(task, id);
        if (latest.isEmpty()) return notFound();
        var state = RemediationState.fromWire(latest.get().state());
        if (state == RemediationState.EXPIRED) {
            store.expireOverdue(task, id);
            return conflict("APPROVAL_EXPIRED", "审批已过期，不能再使用");
        }
        if (latest.get().requestedBy().equals(actor)) {
            return conflict("FOUR_EYES_VIOLATION", "审批人不能是申请人本人");
        }
        if (state != RemediationState.PENDING) {
            return conflict("APPROVAL_NOT_PENDING", "该处突申请已不在待审批状态");
        }
        return conflict("APPROVAL_CONFLICT", "审批状态已变化，请刷新后重试");
    }

    private BusinessException consumeConflict(UUID task, UUID id) {
        var latest = store.find(task, id);
        if (latest.isEmpty()) return notFound();
        if (RemediationState.fromWire(latest.get().state()) == RemediationState.EXPIRED) {
            store.expireOverdue(task, id);
            return conflict("APPROVAL_EXPIRED", "审批已过期，不能再下发");
        }
        return conflict("APPROVAL_NOT_APPROVED", "审批已被消费或状态已变化");
    }

    private RemediationRequestMapper.Row requireRow(UUID task, UUID id) {
        return store.find(task, id).orElseThrow(RemediationApprovalService::notFound);
    }

    private void verifyFingerprint(RemediationRequestMapper.Row row, String presented) {
        if (presented == null || !presented.matches("[0-9a-f]{64}")) {
            throw conflict("FINGERPRINT_MISMATCH", "审批指纹缺失或格式不正确");
        }
        String recomputed;
        try {
            recomputed = fingerprint(json, row.action(), json.readTree(row.parameters()));
        } catch (JsonProcessingException invalid) {
            throw conflict("FINGERPRINT_MISMATCH", "动作参数已损坏，无法验证审批指纹");
        }
        if (!constantTimeEquals(presented, row.fingerprint())
                || !constantTimeEquals(recomputed, row.fingerprint())) {
            throw conflict("FINGERPRINT_MISMATCH", "动作参数与审批指纹不匹配，申请已拒绝");
        }
    }

    private JsonNode canonicalParameters(JsonNode parameters, String service) {
        if (parameters == null || !parameters.isObject()) {
            throw badRequest("ACTION_PARAMETERS_INVALID", "动作参数必须是 JSON 对象");
        }
        var target = parameters.get("service");
        if (target == null || !target.isTextual() || !service.equals(target.asText())) {
            throw badRequest("ACTION_PARAMETERS_INVALID", "动作参数必须绑定当前任务服务");
        }
        return canonicalize(parameters);
    }

    private static JsonNode canonicalize(JsonNode node) {
        if (node.isObject()) {
            var sorted = new TreeMap<String, JsonNode>();
            node.properties().forEach(entry -> sorted.put(entry.getKey(), entry.getValue()));
            ObjectNode out = JsonNodeFactory.instance.objectNode();
            sorted.forEach((key, value) -> out.set(key, canonicalize(value)));
            return out;
        }
        if (node.isArray()) {
            var out = JsonNodeFactory.instance.arrayNode();
            node.forEach(value -> out.add(canonicalize(value)));
            return out;
        }
        return node;
    }

    static String fingerprint(ObjectMapper json, String action, JsonNode parameters) {
        ObjectNode payload = JsonNodeFactory.instance.objectNode();
        payload.put("action", action);
        payload.set("parameters", canonicalize(parameters));
        try {
            byte[] digest =
                    MessageDigest.getInstance("SHA-256")
                            .digest(json.writeValueAsBytes(payload));
            return HexFormat.of().formatHex(digest);
        } catch (JsonProcessingException | NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Cannot fingerprint action parameters", impossible);
        }
    }

    private static boolean constantTimeEquals(String left, String right) {
        return left != null
                && right != null
                && MessageDigest.isEqual(
                        left.getBytes(StandardCharsets.UTF_8),
                        right.getBytes(StandardCharsets.UTF_8));
    }

    private String write(JsonNode node) {
        try {
            return json.writeValueAsString(node);
        } catch (JsonProcessingException impossible) {
            throw new IllegalStateException("Cannot serialize action parameters", impossible);
        }
    }

    private JsonNode readParameters(RemediationRequestMapper.Row row) {
        try {
            return json.readTree(row.parameters());
        } catch (JsonProcessingException invalid) {
            throw new BusinessException(
                    "REMEDIATION_REQUEST_CORRUPT", "处突申请参数已损坏", HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private RemediationRequestView view(RemediationRequestMapper.Row row) {
        return new RemediationRequestView(
                row.id(),
                row.taskId(),
                row.runId(),
                row.action(),
                readParameters(row),
                row.fingerprint(),
                row.state(),
                row.version(),
                row.requestedBy(),
                row.requestedAt(),
                row.decidedBy(),
                row.decidedAt(),
                row.deadlineAt(),
                row.consumedAt(),
                row.receipt(),
                row.failure());
    }

    private static String receipt(String receipt) {
        if (receipt == null) return null;
        return receipt.length() <= MAX_RECEIPT_CHARS
                ? receipt
                : receipt.substring(0, MAX_RECEIPT_CHARS);
    }

    private static BusinessException conflict(String code, String message) {
        return new BusinessException(code, message, HttpStatus.CONFLICT);
    }

    private static BusinessException badRequest(String code, String message) {
        return new BusinessException(code, message, HttpStatus.BAD_REQUEST);
    }

    private static BusinessException notFound() {
        return new BusinessException(
                "REMEDIATION_REQUEST_NOT_FOUND", "处突申请不存在", HttpStatus.NOT_FOUND);
    }
}
