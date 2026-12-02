package io.rcagent.task;

import io.rcagent.common.BusinessException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.dao.DataIntegrityViolationException;
import java.nio.charset.StandardCharsets;
import java.security.*;

import java.time.*;
import java.util.*;

@Service
public class TaskService {
    private final MyBatisTaskStore store;
    private final ExecutionStore execution;
    private final ApplicationEventPublisher events;

    private final io.rcagent.alias.ServiceAliasService aliases;

    public TaskService(MyBatisTaskStore store, ExecutionStore execution, io.rcagent.alias.ServiceAliasService aliases) {
        this(store, execution, aliases, event -> {});
    }

    @Autowired
    public TaskService(
            MyBatisTaskStore store,
            ExecutionStore execution,
            io.rcagent.alias.ServiceAliasService aliases,
            ApplicationEventPublisher events) {
        this.store = store;
        this.execution = execution;
        this.aliases = aliases;
        this.events = events;
    }

    /** The event is published after commit so no thread is interrupted for a rolled-back cancel. */
    @Transactional
    public void cancel(UUID id) {
        execution.cancel(id);
        events.publishEvent(new TaskCancelled(id));
    }

    /** Task plus how the requested service name was resolved; the original input is not persisted on the task. */
    public record CreatedTask(TaskView task, io.rcagent.alias.ServiceAliasService.Resolution resolution) {}

    public CreatedTask createResolved(TaskRequest request, String administrator) {
        validateWindow(request);
        var resolution = aliases.resolve(request.service(), request.domain());
        return new CreatedTask(create(request, administrator, resolution), resolution);
    }

    public TaskView create(TaskRequest request, String administrator) {
        validateWindow(request);
        return create(request, administrator, aliases.resolve(request.service(), request.domain()));
    }

    private static void validateWindow(TaskRequest request) {
        if (request.start() == null
                || request.end() == null
                || !request.start().isBefore(request.end())
                || Duration.between(request.start(), request.end()).compareTo(Duration.ofHours(24))
                        > 0) {
            throw new BusinessException(
                    "INVALID_WINDOW", "时间范围须递增且不超过 24 小时", HttpStatus.BAD_REQUEST);
        }
    }

    private TaskView create(TaskRequest request, String administrator, io.rcagent.alias.ServiceAliasService.Resolution resolution) {
        String digest = digest(request);
        var receipt = store.findManual(administrator, request.requestId());
        if (receipt.isPresent()) return replay(receipt.get(), digest);
        String canonicalService = resolution.service();
        var task =
                new TaskView(
                        UUID.randomUUID(),
                        request.symptom(),
                        canonicalService,
                        request.start(),
                        request.end(),
                        TaskStatus.QUEUED.name(),
                        administrator,
                        Instant.now(),
                        null);
        try {
            return store.insertManual(task, request.requestId(), digest);
        } catch (DataIntegrityViolationException collision) {
            // insertManual's transaction has rolled back; read the committed winner.
            return replay(store.findManual(administrator, request.requestId()).orElseThrow(() -> collision), digest);
        }
    }

    private TaskView replay(MyBatisTaskStore.ManualReceipt receipt, String digest) {
        requireSameIntent(receipt,digest);
        return get(receipt.id());
    }
    static void requireSameIntent(MyBatisTaskStore.ManualReceipt receipt,String digest) {
        if (!digest.equals(receipt.digest())) throw new BusinessException("TASK_IDEMPOTENCY_CONFLICT", "该请求标识已用于其他建单参数", HttpStatus.CONFLICT);
    }

    private static String digest(TaskRequest request) {
        // All fields before symptom cannot contain newlines; free-form symptom is last. Absent domain is the empty string.
        String payload = String.join("\n", request.start().toString(), request.end().toString(), request.service(),
                request.domain() == null ? "" : request.domain(), request.symptom());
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
