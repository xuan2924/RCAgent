package io.rcagent.task;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import io.rcagent.telemetry.DiagnosticRateLimit;
import org.springframework.dao.DataIntegrityViolationException;
import java.nio.charset.StandardCharsets;
import java.security.*;

import java.time.*;
import java.util.*;

@Service
public class TaskService {
    private final TaskStore store;
    private final ExecutionStore execution;

    private final DiagnosticRateLimit limits;

    public TaskService(TaskStore store, ExecutionStore execution, DiagnosticRateLimit limits) {
        this.limits = limits;
        this.store = store;
        this.execution = execution;
    }

    public void cancel(UUID id) {
        execution.cancel(id);
    }

    public TaskView create(TaskRequest request, String administrator) {
        if (request.start() == null
                || request.end() == null
                || !request.start().isBefore(request.end())
                || Duration.between(request.start(), request.end()).compareTo(Duration.ofHours(24))
                        > 0) {
            throw new BusinessException(
                    "INVALID_WINDOW", "时间范围须递增且不超过 24 小时", HttpStatus.BAD_REQUEST);
        }
        String digest = digest(request);
        var receipt = store.findManual(administrator, request.requestId());
        if (receipt.isPresent()) return replay(receipt.get(), digest);
        limits.admit(administrator, request.requestId());
        var task =
                new TaskView(
                        UUID.randomUUID(),
                        request.symptom(),
                        request.service(),
                        request.start(),
                        request.end(),
                        TaskStatus.QUEUED.name(),
                        administrator,
                        Instant.now(),
                        null);
        try {
            store.insertManual(task, request.requestId(), digest);
            return task;
        } catch (DataIntegrityViolationException collision) {
            // insertManual's transaction has rolled back; read the committed winner.
            return replay(store.findManual(administrator, request.requestId()).orElseThrow(() -> collision), digest);
        }
    }

    private TaskView replay(TaskStore.ManualReceipt receipt, String digest) {
        if (!digest.equals(receipt.digest())) throw new BusinessException("TASK_IDEMPOTENCY_CONFLICT", "该请求标识已用于其他建单参数", HttpStatus.CONFLICT);
        return get(receipt.id());
    }

    private static String digest(TaskRequest request) {
        // The first three fields cannot contain newlines; free-form symptom is last.
        String payload = String.join("\n", request.start().toString(), request.end().toString(), request.service(), request.symptom());
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    public TaskView get(UUID id) {
        return store.find(id)
                .orElseThrow(
                        () ->
                                new BusinessException(
                                        "TASK_NOT_FOUND", "诊断任务不存在", HttpStatus.NOT_FOUND));
    }

    public List<TaskView> list(UUID before, int limit) {
        if (limit < 1 || limit > 100)
            throw new BusinessException("INVALID_LIMIT", "每页须为 1–100 条", HttpStatus.BAD_REQUEST);
        if (before != null) get(before); // Invalid cursors are errors, not apparently empty pages.
        return store.list(before, limit);
    }
}
