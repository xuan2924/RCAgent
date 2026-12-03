package io.rcagent.agent;

import io.rcagent.common.BusinessException;
import io.swagger.v3.oas.annotations.media.Schema;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Read-side attempt view. An interrupted run is retried as a fresh run; there is no checkpoint to
 * adopt and no resume-from-evidence state to expose.
 */
@Service
public class TaskRecoveryService {
    @Schema(name = "TaskRecoveryView")
    public record View(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attempts,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int recoveries,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int maxAttempts,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptTimeoutSeconds,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean replaySafe,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String reason) {}

    private final AgentRecoveryMapper mapper;

    public TaskRecoveryService(AgentRecoveryMapper mapper) {
        this.mapper = mapper;
    }

    public View view(UUID task) {
        var row =
                mapper.recovery(task)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                "TASK_NOT_FOUND", "诊断任务不存在", HttpStatus.NOT_FOUND));
        return new View(
                row.attempts(),
                Math.max(0, row.attempts() - 1),
                row.maxAttempts(),
                row.timeoutSeconds(),
                row.replaySafe(),
                row.status(),
                row.failure());
    }
}
