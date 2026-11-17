package io.rcagent.agent;

import io.rcagent.task.*;

import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/tasks/{task}/recovery")
public class RecoveryController {
    public record View(
            int attempts,
            int recoveries,
            int maxAttempts,
            int attemptTimeoutSeconds,
            UUID sourceRun,
            UUID adoptedCheckpoint,
            boolean replaySafe,
            String status,
            String reason) {}

    private final TaskService tasks;
    private final AgentMapper mapper;
    private final SchedulingProperties scheduling;

    public RecoveryController(
            TaskService tasks, AgentMapper mapper, SchedulingProperties scheduling) {
        this.tasks = tasks;
        this.mapper = mapper;
        this.scheduling = scheduling;
    }

    @GetMapping
    public View view(@PathVariable UUID task) {
        tasks.get(task);
        var row =
                mapper.recovery(task)
                        .orElseThrow(
                                () ->
                                        new io.rcagent.common.BusinessException(
                                                "TASK_NOT_FOUND",
                                                "诊断任务不存在",
                                                org.springframework.http.HttpStatus.NOT_FOUND));
        return new View(
                row.attempts(),
                Math.max(0, row.attempts() - 1),
                scheduling.maxAttempts(),
                scheduling.timeoutSeconds(),
                row.resumeFrom(),
                row.checkpointUsed(),
                row.replaySafe(),
                row.status(),
                row.failure());
    }
}
