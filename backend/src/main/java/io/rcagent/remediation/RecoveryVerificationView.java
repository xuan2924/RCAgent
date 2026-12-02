package io.rcagent.remediation;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/** One appended re-check; versions are immutable and returned oldest first for the timeline. */
public record RecoveryVerificationView(
        UUID requestId,
        int version,
        UUID taskId,
        String ruleKey,
        Instant windowStart,
        Instant windowEnd,
        String verdict,
        String reason,
        JsonNode observations,
        Instant checkedAt,
        boolean terminal) {}
