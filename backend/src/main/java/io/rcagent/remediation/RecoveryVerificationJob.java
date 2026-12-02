package io.rcagent.remediation;

import java.time.Instant;
import java.util.UUID;

/** One durably claimed verification attempt; the lock token fences concurrent workers. */
public record RecoveryVerificationJob(
        UUID requestId,
        UUID taskId,
        String service,
        String action,
        int attempts,
        Instant dispatchedAt,
        String receipt,
        UUID lockToken) {}
