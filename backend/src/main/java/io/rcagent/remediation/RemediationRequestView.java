package io.rcagent.remediation;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

public record RemediationRequestView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID taskId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID runId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String action,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) JsonNode parameters,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String fingerprint,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                allowableValues = {"PENDING", "APPROVED", "REJECTED", "EXPIRED", "CONSUMED", "DISPATCHED", "UNCERTAIN", "FAILED"}) String state,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long version,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String requestedBy,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant requestedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String decidedBy,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Instant decidedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Instant deadlineAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Instant consumedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String receipt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String failure) {}
