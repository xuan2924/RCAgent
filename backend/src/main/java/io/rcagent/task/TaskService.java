package io.rcagent.task;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

@Service
public class TaskService {
    private final TaskStore store;
    private final ExecutionStore execution;

    public TaskService(TaskStore store, ExecutionStore execution) {
        this.store = store;
        this.execution = execution;
    }

    public void cancel(UUID id) {
        execution.cancel(id);
    }

    @Transactional
    public TaskView create(TaskRequest request, String administrator) {
        if (request.start() == null
                || request.end() == null
                || !request.start().isBefore(request.end())
                || Duration.between(request.start(), request.end()).compareTo(Duration.ofHours(24))
                        > 0) {
            throw new BusinessException(
                    "INVALID_WINDOW", "时间范围须递增且不超过 24 小时", HttpStatus.BAD_REQUEST);
        }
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
        store.insert(task);
        return task;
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
