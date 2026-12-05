package io.rcagent.task;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.util.UUID;

/** Idempotency receipt for one manual task-create request. */
public record TaskReceipt(UUID id, String digest) {
    public void requireSameIntent(String expectedDigest) {
        if (!digest.equals(expectedDigest))
            throw new BusinessException(
                    "TASK_IDEMPOTENCY_CONFLICT", "该请求标识已用于其他建单参数", HttpStatus.CONFLICT);
    }
}
