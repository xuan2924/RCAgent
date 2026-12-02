package io.rcagent.remediation;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

public record RemediationCreateCommand(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID requestId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String action,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) JsonNode parameters) {}
