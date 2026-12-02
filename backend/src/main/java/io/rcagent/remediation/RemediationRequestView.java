package io.rcagent.remediation;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/** Queryable approval/dispatch state; an acknowledgement is not evidence of recovery. */
public record RemediationRequestView(
        UUID id,
        UUID taskId,
        UUID runId,
        String action,
        JsonNode parameters,
        String fingerprint,
        String state,
        long version,
        String requestedBy,
        Instant requestedAt,
        String decidedBy,
        Instant decidedAt,
        Instant deadlineAt,
        Instant consumedAt,
        String receipt,
        String failure) {}
