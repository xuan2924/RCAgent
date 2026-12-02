package io.rcagent.agent;

import io.rcagent.common.BusinessException;
import io.rcagent.task.SchedulingProperties;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.UUID;

/** Read-side recovery view; the controller never sees the persistence row. */
@Service
public class TaskRecoveryService {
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

    private final AgentRecoveryMapper mapper;
    private final SchedulingProperties scheduling;

    public TaskRecoveryService(AgentRecoveryMapper mapper, SchedulingProperties scheduling) {
        this.mapper = mapper;
        this.scheduling = scheduling;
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
                scheduling.maxAttempts(),
                scheduling.timeoutSeconds(),
                row.resumeFrom(),
                row.checkpointUsed(),
                row.replaySafe(),
                row.status(),
                row.failure());
    }
}
